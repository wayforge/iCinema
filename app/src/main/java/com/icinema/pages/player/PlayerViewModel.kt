package com.icinema.pages.player

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as Media3Player
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.cast.CastState
import com.icinema.data.network.NetworkStatus
import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.PlaySource
import com.icinema.domain.model.Video
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.PlayerContract.DownloadRepair
import com.icinema.pages.player.core.PlaybackMediaSourceFactory
import com.icinema.pages.player.core.PlayerPreloadCoordinator
import com.icinema.pages.player.core.PlaybackSessionCoordinator
import com.icinema.pages.player.core.hls.HlsAdDetectedEvent
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import com.icinema.pages.player.core.hls.HlsProxyFailure
import com.icinema.pages.player.core.hls.HlsProxyTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

private const val PROGRESS_LOOP_INTERVAL_MS = 500L
private const val PROGRESS_SAVE_INTERVAL_TICKS = 10

/** Merge burst ad detections (whole breaks classify together) into one seek. */
private const val AD_SKIP_EVENT_DEBOUNCE_MS = 150L

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val bizPort: PlayerBizPort,
    private val reducer: PlayerReducer,
    private val playbackMediaSourceFactory: PlaybackMediaSourceFactory,
    private val preloadCoordinator: PlayerPreloadCoordinator,
    private val playbackSessions: PlaybackSessionCoordinator,
    private val hlsPlaybackGateway: HlsPlaybackGateway,
    private val castController: CastController,
    private val network: NetworkStatus,
    private val downloadManager: EpisodeDownloadManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlayerContract.UiState(isOffline = !network.online.value))
    val uiState: StateFlow<PlayerContract.UiState> = _uiState.asStateFlow()

    private val _progress = MutableStateFlow(PlayerContract.ProgressUi())
    val progress: StateFlow<PlayerContract.ProgressUi> = _progress.asStateFlow()

    /**
     * Structural player chrome without high-frequency clock fields.
     * Position ticks must not invalidate this flow.
     */
    val chromeUi: StateFlow<PlayerChromeUi> = uiState
        .map { it.toChromeUi() }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), _uiState.value.toChromeUi())

    private val _uiEffect = Channel<PlayerContract.UiEffect>()
    val uiEffect: Flow<PlayerContract.UiEffect> = _uiEffect.receiveAsFlow()

    val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(playbackMediaSourceFactory.createMediaSourceFactory())
        .build()

    private var progressJob: Job? = null
    private var castDiscoveryJob: Job? = null
    private var castProgressJob: Job? = null
    private var playbackRequestJob: Job? = null
    private var playbackRequestId = 0L
    private var mediaSessionId = 0L
    private var activePlayback: PlaybackIdentity? = null
    private var activeCast: PlaybackIdentity? = null
    private var castRequestJob: Job? = null
    private val castRequestMutex = Mutex()
    private val checkpointWriter = PlaybackCheckpointWriter(bizPort)
    private var cleared = false
    private var autoRecoveryUsed = false
    private var refreshOnRetry = false
    private var downloadTaskId: Long? = null
    private var playCompletedDownloadLocally = false
    private var downloadRepairJob: Job? = null
    private var resumeRepairedPlaybackOnStart = false
    private var waitingForNetwork = false
    private var retryPosition: PlaybackStart? = null
    private var screenStarted = true
    private var shouldRefreshHomeOnExit: Boolean = false
    private val scrubbing = AtomicBoolean(false)
    private var lastAdSnapTargetMs: Long? = null

    /** Normalized ad URLs awaiting skip evaluation (debounce window / manual-mark dedup). */
    private val pendingAdSkips = LinkedHashSet<String>()
    private var adSkipFlushJob: Job? = null

    private data class PlaybackStart(val positionMs: Long, val originalPositionMs: Long?)

    private val playerListener = object : Media3Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (cleared) return
            val isBuffering = playbackState == Media3Player.STATE_BUFFERING
            val isPlaying = player.isPlaying
            if (!castController.state.value.isCasting && activePlayback?.let { isSelected(it) } == true) {
                commit(PlayerContract.Mutation.PlaybackChanged(isPlaying, isBuffering))
            }

            if (playbackState == Media3Player.STATE_READY) {
                publishProgress(force = true)
                scheduleAdSkipEvaluation()
            }

            if (playbackState == Media3Player.STATE_ENDED) {
                onPlaybackCompleted()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (cleared) return
            if (!castController.state.value.isCasting && activePlayback?.let { isSelected(it) } == true) {
                commit(
                    PlayerContract.Mutation.PlaybackChanged(
                        isPlaying = isPlaying,
                        isBuffering = player.playbackState == Media3Player.STATE_BUFFERING
                    )
                )
            }
            if (isPlaying) startProgressUpdates() else stopProgressUpdates()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (cleared || castController.state.value.isCasting || activePlayback?.let { isSelected(it) } != true) return
            val response = generateSequence<Throwable>(error) { it.cause }
                .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
            val proxyFailure = response?.headerFields?.entries?.firstOrNull {
                HlsProxyFailure.HEADER.equals(it.key, ignoreCase = true)
            }?.value?.firstOrNull()
            Log.w("iCinemaPlayer", "playback error=${error.errorCodeName} status=${response?.responseCode} hls=$proxyFailure")
            retryPosition = captureCheckpoint()?.let {
                PlaybackStart(it.positionMs, it.identity.timeline?.toOriginalMs(it.positionMs))
            } ?: retryPosition
            if (playCompletedDownloadLocally && proxyFailure == HlsProxyFailure.OFFLINE_MISS) {
                showIncompleteDownloadMessage()
                return
            }
            if (!network.online.value || proxyFailure == HlsProxyFailure.OFFLINE_MISS) {
                showOfflinePlaybackMessage("已播放到本地缓存末尾，联网后可继续")
                return
            }
            val state = _uiState.value
            refreshOnRetry = proxyFailure == HlsProxyFailure.EXPIRED
            val recoverable = refreshOnRetry || (response?.responseCode ?: 0) in 500..599 ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
            if (recoverable && !autoRecoveryUsed && state.selectedSourceKey != null && state.currentEpisode != null) {
                autoRecoveryUsed = true
                val start = retryPosition
                val refresh = refreshOnRetry
                launchPlaybackRequest(keepRecoveryBudget = true) { requestId ->
                    prepareEpisode(
                        sourceKey = state.selectedSourceKey,
                        episode = state.currentEpisode,
                        seekPositionMs = start?.positionMs,
                        originalPositionMs = start?.originalPositionMs,
                        refreshPlaylists = refresh,
                        requestId = requestId
                    )
                }
                return
            }

            val message = if (recoverable) "当前线路播放异常" else "当前线路播放失败"
            commit(PlayerContract.Mutation.ErrorChanged(message, error.toDisplayDetail()))
            emitEffect(PlayerContract.UiEffect.ShowMessage(message))
        }
    }

    init {
        player.addListener(playerListener)
        viewModelScope.launch {
            network.online.collect { online ->
                commit(PlayerContract.Mutation.NetworkChanged(!online))
                if (online && screenStarted && waitingForNetwork) retry()
            }
        }
        viewModelScope.launch {
            castController.state.collect { castState ->
                val identity = castIdentity(castState)
                _uiState.update { current ->
                    val next = reducer.reduce(current, PlayerContract.Mutation.CastStateChanged(castState))
                    if (castState.isCasting && (identity == null || !isSelected(identity, current))) {
                        next.copy(currentPositionMs = current.currentPositionMs, durationMs = current.durationMs)
                    } else {
                        next
                    }
                }
                if (castState.isCasting && identity != null && isSelected(identity)) {
                    _progress.value = PlayerContract.ProgressUi(
                        positionMs = castState.currentPositionMs,
                        durationMs = castState.durationMs.coerceAtLeast(0L),
                        bufferedPositionMs = castState.currentPositionMs
                    )
                }
            }
        }
        viewModelScope.launch {
            val settings = bizPort.loadPlayerSettings()
            commit(
                PlayerContract.Mutation.SettingsLoaded(
                    playbackSpeed = settings.playbackSpeed,
                    autoPlayNextEnabled = settings.autoPlayNextEnabled,
                    gestureSeekEnabled = settings.gestureSeekEnabled
                )
            )
            player.setPlaybackSpeed(settings.playbackSpeed)
        }
        viewModelScope.launch {
            hlsPlaybackGateway.hlsAdDetectedEvents.collect { event ->
                onHlsAdDetected(event)
            }
        }
    }

    fun handleIntent(intent: PlayerContract.UiIntent) {
        when (intent) {
            is PlayerContract.UiIntent.Load -> {
                downloadTaskId = intent.downloadTaskId
                playCompletedDownloadLocally = false
                load(intent.videoId, intent.sourceKey, intent.episodeIndex)
            }
            PlayerContract.UiIntent.TogglePlayPause -> togglePlayPause()
            is PlayerContract.UiIntent.SeekTo -> seekPlaybackTo(intent.positionMs)

            PlayerContract.UiIntent.SeekForward -> seekBy(10_000L)
            PlayerContract.UiIntent.SeekBackward -> seekBy(-10_000L)
            is PlayerContract.UiIntent.SelectSource -> selectSource(intent.sourceKey)
            is PlayerContract.UiIntent.SelectEpisode -> selectEpisode(intent.episodeIndex)
            PlayerContract.UiIntent.PlayNext -> playNext()
            PlayerContract.UiIntent.PlayPrevious -> playPrevious()
            PlayerContract.UiIntent.Retry -> retry()
            PlayerContract.UiIntent.RepairDownload -> repairDownload()
            PlayerContract.UiIntent.ToggleControls -> {
                commit(
                    PlayerContract.Mutation.ControlsVisibilityChanged(
                        !_uiState.value.controlsVisible
                    )
                )
            }

            is PlayerContract.UiIntent.SetControlsVisible -> {
                if (_uiState.value.controlsVisible != intent.visible) {
                    commit(PlayerContract.Mutation.ControlsVisibilityChanged(intent.visible))
                }
            }

            is PlayerContract.UiIntent.OpenSheet -> {
                commit(PlayerContract.Mutation.SheetModeChanged(intent.mode))
            }

            PlayerContract.UiIntent.DismissSheet -> {
                commit(PlayerContract.Mutation.SheetModeChanged(null))
            }

            PlayerContract.UiIntent.EnterFullscreen -> {
                commit(PlayerContract.Mutation.FullscreenChanged(true))
            }

            PlayerContract.UiIntent.ExitFullscreen -> {
                commit(PlayerContract.Mutation.FullscreenChanged(true))
            }

            PlayerContract.UiIntent.AcceptResume -> {
                commit(PlayerContract.Mutation.ResumePositionChanged(null))
            }

            PlayerContract.UiIntent.RestartFromBeginning -> restartFromBeginning()
            is PlayerContract.UiIntent.SetPlaybackSpeed -> setPlaybackSpeed(intent.speed)
            PlayerContract.UiIntent.ToggleAutoPlayNext -> toggleAutoPlayNext()
            PlayerContract.UiIntent.ToggleGestureSeek -> toggleGestureSeek()
            PlayerContract.UiIntent.MarkCurrentSegmentAsAd -> markCurrentSegmentAsAd()
            is PlayerContract.UiIntent.GestureSeek -> seekBy(intent.deltaMs)
            PlayerContract.UiIntent.OpenCastFlow -> openCastFlow()
            PlayerContract.UiIntent.RefreshCastDevices -> startCastDiscovery()
            is PlayerContract.UiIntent.SelectCastDevice -> castToDevice(intent.deviceId)
            PlayerContract.UiIntent.StopCasting -> stopCasting()
            PlayerContract.UiIntent.OnLifecycleStart -> {
                screenStarted = true
                when {
                    _uiState.value.downloadRepair == DownloadRepair.Ready || waitingForNetwork && network.online.value -> retry()
                    resumeRepairedPlaybackOnStart -> {
                        resumeRepairedPlaybackOnStart = false
                        player.play()
                    }
                }
            }
            PlayerContract.UiIntent.OnLifecycleStop -> onStop()
            PlayerContract.UiIntent.DismissPlayerToast -> {
                commit(PlayerContract.Mutation.PlayerToastChanged(null))
            }

            PlayerContract.UiIntent.ScrubStarted -> scrubbing.set(true)
            PlayerContract.UiIntent.ScrubEnded -> {
                scrubbing.set(false)
                publishProgress(force = true)
            }
        }
    }

    private fun load(videoId: Long, requestedSourceKey: String?, requestedEpisodeIndex: Int) {
        launchPlaybackRequest { requestId ->
            commit(PlayerContract.Mutation.LoadStarted(videoId, requestedSourceKey, requestedEpisodeIndex))

            val online = network.online.value
            val taskId = downloadTaskId
            var interrupted = !online
            var completedDownload = false
            var downloadNeedsRepair = false
            val loaded = withContext(Dispatchers.IO) {
                val downloaded = when {
                    taskId != null -> bizPort.loadDownload(taskId)?.takeIf { it.videoId == videoId }
                    !online && requestedSourceKey != null ->
                        bizPort.loadDownloadedEpisode(videoId, requestedSourceKey, requestedEpisodeIndex)
                    else -> null
                }
                val saved = downloaded?.toPlayableEpisode()
                if (downloaded != null && saved != null) {
                    completedDownload = taskId != null && downloaded.status == DownloadTask.STATUS_COMPLETED &&
                        downloaded.progress == 100
                    downloadNeedsRepair = taskId != null && downloaded.needsRepair
                    val video = bizPort.loadCachedVideo(videoId) ?: Video(
                        id = videoId, name = downloaded.videoName, pic = "", picThumb = null,
                        actor = null, director = null, content = null, area = null, year = null,
                        typeId = null, typeName = null, playFrom = null, playUrl = null, total = null
                    )
                    video to listOf(PlaySource(downloaded.sourceKey, listOf(saved)))
                } else if (taskId != null) {
                    null
                } else {
                    val response = network.requestWhileOnline { bizPort.loadVideo(videoId) }
                    interrupted = response == null
                    val video = response?.getOrNull()
                    (video ?: bizPort.loadCachedVideo(videoId))?.let { it to it.toPlaySources() }
                }
            }
            ensurePlaybackRequest(requestId)
            playCompletedDownloadLocally = completedDownload || downloadNeedsRepair
            val offlineLoad = taskId == null && (interrupted || !network.online.value)
            if (loaded == null) {
                val message = when {
                    taskId != null -> "这条下载记录已不可用，请返回下载管理"
                    offlineLoad -> "这部影片还没有可用的离线片源，联网后可继续"
                    else -> "暂时没有获取到播放信息"
                }
                failLoad(message, waitForNetwork = offlineLoad)
                return@launchPlaybackRequest
            }

            val (video, sources) = loaded
            if (sources.isEmpty()) {
                val message = if (offlineLoad) "这部影片还没有可用的离线片源，联网后可继续" else "当前视频没有可用的播放源"
                failLoad(message, waitForNetwork = offlineLoad)
                return@launchPlaybackRequest
            }

            val defaultSource = sources.firstOrNull { source -> source.episodes.any { it.isHls } }
                ?: sources.first()
            val selectedSource = sources.firstOrNull { it.key == requestedSourceKey } ?: defaultSource
            val selectedEpisode = if (requestedSourceKey == null) {
                selectedSource.episodes.firstOrNull { it.isHls } ?: selectedSource.episodes.first()
            } else {
                selectedSource.episodes.firstOrNull { it.index == requestedEpisodeIndex } ?: selectedSource.episodes.first()
            }

            if (offlineLoad && requestedSourceKey != null &&
                (selectedSource.key != requestedSourceKey || selectedEpisode.index != requestedEpisodeIndex)
            ) {
                failLoad("这集还没有可用的离线片源，联网后可继续", waitForNetwork = true)
                return@launchPlaybackRequest
            }

            val resumePosition = withContext(Dispatchers.IO) {
                loadResumePosition(videoId, selectedSource.key, selectedEpisode.index)
            }
            ensurePlaybackRequest(requestId)
            commit(
                PlayerContract.Mutation.LoadSucceeded(
                    videoId = videoId,
                    video = video,
                    playSources = sources,
                    sourceKey = selectedSource.key,
                    episodeIndex = selectedEpisode.index,
                    currentEpisode = selectedEpisode,
                    resumePositionMs = resumePosition?.positionMs
                )
            )
            if (downloadNeedsRepair) {
                retryPosition = PlaybackStart(resumePosition?.positionMs ?: 0L, resumePosition?.originalPositionMs)
                showIncompleteDownloadMessage()
                return@launchPlaybackRequest
            }
            prepareEpisode(
                selectedSource.key, selectedEpisode, resumePosition?.positionMs,
                playWhenReady = !castController.state.value.isCasting,
                requestId = requestId,
                originalPositionMs = resumePosition?.originalPositionMs
            )
        }
    }

    private fun failLoad(message: String, waitForNetwork: Boolean) {
        waitingForNetwork = waitForNetwork
        commit(PlayerContract.Mutation.LoadFailed(message))
        if (waitForNetwork && screenStarted && network.online.value) retry()
    }

    private fun selectSource(sourceKey: String) {
        val state = _uiState.value
        val source = state.playSources.firstOrNull { it.key == sourceKey } ?: return
        val nextEpisode = source.episodes.firstOrNull { it.index == state.selectedEpisodeIndex }
            ?: source.episodes.first()

        val videoId = state.videoId ?: return
        launchPlaybackRequest { requestId ->
            val resumePosition = withContext(Dispatchers.IO) {
                loadResumePosition(
                    videoId = videoId,
                    sourceKey = source.key,
                    episodeIndex = nextEpisode.index
                )
            }
            ensurePlaybackRequest(requestId)
            commit(
                PlayerContract.Mutation.SourceSelected(
                    sourceKey = source.key,
                    episodeIndex = nextEpisode.index,
                    currentEpisode = nextEpisode,
                    canPlayNext = source.episodes.any { it.index > nextEpisode.index }
                )
            )
            commit(PlayerContract.Mutation.ResumePositionChanged(resumePosition?.positionMs))
            prepareEpisode(
                source.key,
                nextEpisode,
                resumePosition?.positionMs,
                playWhenReady = !castController.state.value.isCasting,
                requestId = requestId,
                originalPositionMs = resumePosition?.originalPositionMs
            )
            ensurePlaybackRequest(requestId)
            castCurrentMediaIfNeeded()
        }
    }

    private fun selectEpisode(episodeIndex: Int) {
        val state = _uiState.value
        val source = state.playSources.firstOrNull { it.key == state.selectedSourceKey } ?: return
        val episode = source.episodes.firstOrNull { it.index == episodeIndex } ?: return

        val videoId = state.videoId ?: return
        launchPlaybackRequest { requestId ->
            val resumePosition = withContext(Dispatchers.IO) {
                loadResumePosition(
                    videoId = videoId,
                    sourceKey = source.key,
                    episodeIndex = episode.index
                )
            }
            ensurePlaybackRequest(requestId)
            commit(
                PlayerContract.Mutation.EpisodeSelected(
                    episodeIndex = episode.index,
                    currentEpisode = episode,
                    canPlayNext = source.episodes.any { it.index > episode.index }
                )
            )
            commit(PlayerContract.Mutation.ResumePositionChanged(resumePosition?.positionMs))
            prepareEpisode(
                source.key,
                episode,
                resumePosition?.positionMs,
                playWhenReady = !castController.state.value.isCasting,
                requestId = requestId,
                originalPositionMs = resumePosition?.originalPositionMs
            )
            ensurePlaybackRequest(requestId)
            castCurrentMediaIfNeeded()
        }
    }

    private fun playNext() {
        val state = _uiState.value
        val source = state.playSources.firstOrNull { it.key == state.selectedSourceKey } ?: return
        val nextEpisode = source.episodes.firstOrNull { it.index > state.selectedEpisodeIndex } ?: return
        handleIntent(PlayerContract.UiIntent.SelectEpisode(nextEpisode.index))
    }

    private fun playPrevious() {
        val state = _uiState.value
        val source = state.playSources.firstOrNull { it.key == state.selectedSourceKey } ?: return
        val previous = source.episodes.lastOrNull { it.index < state.selectedEpisodeIndex } ?: return
        handleIntent(PlayerContract.UiIntent.SelectEpisode(previous.index))
    }

    private fun retry() {
        val state = _uiState.value
        if (state.downloadNeedsRepair && state.downloadRepair != DownloadRepair.Ready) return
        val start = retryPosition ?: state.resumePositionMs?.let { PlaybackStart(it, null) }
        val refresh = refreshOnRetry
        val reconnecting = waitingForNetwork
        when {
            state.video == null && state.videoId != null -> {
                handleIntent(
                    PlayerContract.UiIntent.Load(
                        state.videoId,
                        state.selectedSourceKey,
                        state.selectedEpisodeIndex,
                        downloadTaskId
                    )
                )
            }

            state.currentEpisode != null && state.selectedSourceKey != null -> {
                if (state.castState.isCasting) {
                    castCurrentMediaIfNeeded()
                    return
                }
                launchPlaybackRequest(keepRecoveryBudget = reconnecting) { requestId ->
                    prepareEpisode(
                        sourceKey = state.selectedSourceKey,
                        episode = state.currentEpisode,
                        seekPositionMs = start?.positionMs,
                        originalPositionMs = start?.originalPositionMs,
                        refreshPlaylists = refresh,
                        requestId = requestId,
                        resumeAfterRepair = state.downloadRepair == DownloadRepair.Ready
                    )
                }
            }
        }
    }

    /** All selection entry points share one generation; clock capture precedes UI selection changes. */
    private fun launchPlaybackRequest(keepRecoveryBudget: Boolean = false, block: suspend (Long) -> Unit) {
        resumeRepairedPlaybackOnStart = false
        downloadRepairJob?.cancel()
        downloadRepairJob = null
        commit(PlayerContract.Mutation.DownloadRepairChanged(null))
        waitingForNetwork = false
        retryPosition = null
        refreshOnRetry = false
        if (!keepRecoveryBudget) autoRecoveryUsed = false
        persistCheckpoint(captureCheckpoint())
        if (!castController.state.value.isCasting) player.pause()
        activePlayback = null
        playbackRequestId += 1L
        val requestId = playbackRequestId
        playbackRequestJob?.cancel()
        castRequestJob?.cancel()
        playbackSessions.release(this)
        adSkipFlushJob?.cancel()
        adSkipFlushJob = null
        synchronized(pendingAdSkips) { pendingAdSkips.clear() }
        commit(PlayerContract.Mutation.PreparationChanged(false))
        playbackRequestJob = viewModelScope.launch { block(requestId) }
    }

    private suspend fun ensurePlaybackRequest(requestId: Long) {
        currentCoroutineContext().ensureActive()
        if (cleared || requestId != playbackRequestId) throw CancellationException("Playback selection changed")
    }

    private fun togglePlayPause() {
        if (_uiState.value.castState.isCasting) {
            viewModelScope.launch(Dispatchers.IO) {
                val result = if (_uiState.value.castState.isPlaying) {
                    castController.pause()
                } else {
                    castController.play()
                }
                result.onFailure {
                    emitEffect(PlayerContract.UiEffect.ShowMessage(it.message ?: "投屏控制失败"))
                }
            }
            return
        }

        if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    private fun seekBy(deltaMs: Long) {
        val duration = if (_uiState.value.castState.isCasting) {
            _uiState.value.durationMs.coerceAtLeast(0L)
        } else {
            player.duration.coerceAtLeast(0L)
        }
        val current = if (_uiState.value.castState.isCasting) {
            _uiState.value.currentPositionMs
        } else {
            player.currentPosition.coerceAtLeast(0L)
        }
        val newPosition = if (duration > 0L) {
            (current + deltaMs).coerceIn(0L, duration)
        } else {
            (current + deltaMs).coerceAtLeast(0L)
        }
        seekPlaybackTo(newPosition)
    }

    /**
     * Heavy HLS session prep on IO; ExoPlayer mutations only on Main.
     */
    private suspend fun prepareEpisode(
        sourceKey: String,
        episode: com.icinema.domain.model.PlayableEpisode,
        seekPositionMs: Long?,
        playWhenReady: Boolean = true,
        requestId: Long,
        originalPositionMs: Long? = null,
        refreshPlaylists: Boolean = false,
        resumeAfterRepair: Boolean = false
    ) {
        ensurePlaybackRequest(requestId)
        if (!episode.isHls) {
            val message = "当前版本仅支持 HLS 播放源"
            commit(PlayerContract.Mutation.ErrorChanged(message))
            emitEffect(PlayerContract.UiEffect.ShowMessage(message))
            return
        }

        commit(PlayerContract.Mutation.ErrorChanged(null))
        retryPosition = PlaybackStart(seekPositionMs ?: 0L, originalPositionMs)
        refreshOnRetry = refreshPlaylists
        val stateSnapshot = _uiState.value
        val videoId = stateSnapshot.videoId ?: return
        val identity = PlaybackIdentity(
            sessionId = ++mediaSessionId,
            videoId = videoId,
            videoName = stateSnapshot.video?.name.orEmpty(),
            videoPic = stateSnapshot.video?.pic.orEmpty(),
            sourceKey = sourceKey,
            episodeIndex = episode.index,
            episodeTitle = episode.title,
            originUrl = episode.url
        )

        commit(PlayerContract.Mutation.PreparationChanged(true))
        // Ownership changes on Main before IO starts, so cancelled IO cannot retain a stale origin.
        playbackSessions.retain(this, episode.url)
        val downloadOnly = playCompletedDownloadLocally
        var usedOfflinePreparation = false
        val prepareResult = try {
            withContext(Dispatchers.IO) {
                currentCoroutineContext().ensureActive()
                val onlineResult = if (downloadOnly) null else network.requestWhileOnline {
                    hlsPlaybackGateway.prepare(episode.url, HlsProxyTarget.Loopback, refreshPlaylists = refreshPlaylists)
                }
                onlineResult ?: run {
                    usedOfflinePreparation = true
                    hlsPlaybackGateway.prepare(
                        episode.url, HlsProxyTarget.Loopback,
                        allowNetwork = false, positionMs = seekPositionMs ?: 0L,
                        originalPositionMs = originalPositionMs, downloadOnly = downloadOnly
                    )
                }
            }
        } finally {
            if (!cleared && requestId == playbackRequestId) {
                commit(PlayerContract.Mutation.PreparationChanged(false))
            }
        }
        ensurePlaybackRequest(requestId)
        val prepared = prepareResult.getOrElse { error ->
            if (downloadOnly) {
                showIncompleteDownloadMessage()
                return
            }
            if (usedOfflinePreparation || !network.online.value) {
                showOfflinePlaybackMessage("这集还没有可播放的本地片段，联网后可继续")
                return
            }
            val message = error.message ?: "片源准备失败"
            commit(PlayerContract.Mutation.ErrorChanged(message))
            emitEffect(PlayerContract.UiEffect.ShowMessage(message))
            return
        }
        val timeline = prepared.timeline
        val playbackPosition = originalPositionMs?.let { timeline?.toPlaybackMs(it) ?: it } ?: seekPositionMs ?: 0L
        lastAdSnapTargetMs = null
        synchronized(pendingAdSkips) { pendingAdSkips.clear() }

        withContext(Dispatchers.Main.immediate) {
            ensurePlaybackRequest(requestId)
            activePlayback = null
            player.stop()
            player.setMediaItem(
                MediaItem.Builder()
                    .setMediaId(identity.mediaId)
                    .setUri(prepared.playbackUrl)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build()
            )
            activePlayback = identity.copy(timeline = timeline)
            if (playbackPosition > 0L) player.seekTo(playbackPosition)
            player.prepare()
            resumeRepairedPlaybackOnStart = resumeAfterRepair && !screenStarted
            player.playWhenReady = playWhenReady && screenStarted
        }

        ensurePlaybackRequest(requestId)
        if (!downloadOnly && network.online.value) schedulePreload(videoId, sourceKey, episode.index)
    }

    private fun showIncompleteDownloadMessage() {
        if (_uiState.value.downloadNeedsRepair) return
        downloadTaskId?.let(downloadManager::markOfflineCopyMissing)
        waitingForNetwork = false
        commit(PlayerContract.Mutation.PlaybackChanged(isPlaying = false, isBuffering = false))
        commit(PlayerContract.Mutation.DownloadRepairChanged(DownloadRepair.Needed))
    }

    private fun repairDownload() {
        val taskId = downloadTaskId ?: return
        val repair = _uiState.value.downloadRepair
        if (repair != DownloadRepair.Needed && repair != DownloadRepair.Failed) return

        commit(PlayerContract.Mutation.DownloadRepairChanged(DownloadRepair.Queued))
        val queued = downloadManager.resume(taskId)
        downloadRepairJob = viewModelScope.launch {
            queued.join()
            val result = downloadManager.tasks.map { tasks -> tasks.firstOrNull { it.id == taskId } }
                .distinctUntilChanged()
                .first { task ->
                    when (task?.status) {
                        DownloadTask.STATUS_QUEUED -> {
                            commit(PlayerContract.Mutation.DownloadRepairChanged(DownloadRepair.Queued))
                            false
                        }
                        DownloadTask.STATUS_RUNNING -> {
                            commit(PlayerContract.Mutation.DownloadRepairChanged(DownloadRepair.Downloading))
                            false
                        }
                        else -> true
                    }
                }
            if (result?.status == DownloadTask.STATUS_COMPLETED && result.progress == 100) {
                downloadRepairJob = null
                commit(PlayerContract.Mutation.DownloadRepairChanged(DownloadRepair.Ready))
                if (screenStarted) retry()
            } else {
                commit(PlayerContract.Mutation.DownloadRepairChanged(DownloadRepair.Failed))
            }
        }
    }

    private fun showOfflinePlaybackMessage(message: String) {
        waitingForNetwork = true
        commit(PlayerContract.Mutation.PlaybackChanged(isPlaying = false, isBuffering = false))
        commit(PlayerContract.Mutation.ErrorChanged(message))
        if (screenStarted && network.online.value) retry()
    }

    private fun schedulePreload(videoId: Long, sourceKey: String, currentEpisodeIndex: Int) {
        val source = _uiState.value.playSources.firstOrNull { it.key == sourceKey }
        val nextEpisode = source?.episodes?.firstOrNull { it.index > currentEpisodeIndex }
        preloadCoordinator.preload(videoId, sourceKey, nextEpisode)
    }

    private suspend fun loadResumePosition(
        videoId: Long,
        sourceKey: String,
        episodeIndex: Int
    ): PlaybackProgress? {
        val progress = bizPort.loadSavedProgress(videoId, sourceKey, episodeIndex) ?: return null
        if (progress.positionMs < 30_000L) return null
        if (progress.durationMs > 0 && progress.positionMs >= progress.durationMs * 0.95f) return null
        return progress
    }

    private fun onPlaybackCompleted() {
        if (castController.state.value.isCasting) return
        val checkpoint = captureCheckpoint(completed = true) ?: return
        persistCheckpoint(checkpoint)
        if (isSelected(checkpoint.identity) && _uiState.value.autoPlayNextEnabled) {
            playNext()
        }
    }

    private fun onStop() {
        screenStarted = false
        if (!castController.state.value.isCasting) {
            player.pause()
        }
        persistCheckpoint(captureCheckpoint())
    }

    fun consumeHomeRefreshSignal(): Boolean {
        val shouldRefresh = shouldRefreshHomeOnExit
        shouldRefreshHomeOnExit = false
        return shouldRefresh
    }

    private fun restartFromBeginning() {
        val previous = activePlayback ?: return
        val replayIdentity = previous.copy(sessionId = ++mediaSessionId)
        activePlayback = replayIdentity
        activeCast = activeCast?.takeIf { it == previous }?.copy(sessionId = replayIdentity.sessionId)
        player.currentMediaItem?.let { currentItem ->
            player.replaceMediaItem(
                player.currentMediaItemIndex,
                currentItem.buildUpon().setMediaId(replayIdentity.mediaId).build()
            )
        }
        applySeek(0L)
        commit(PlayerContract.Mutation.ResumePositionChanged(null))
        persistCheckpoint(captureCheckpoint())
    }

    private fun setPlaybackSpeed(speed: Float) {
        val nextSpeed = speed.coerceIn(0.75f, 2.0f)
        player.setPlaybackSpeed(nextSpeed)
        commit(PlayerContract.Mutation.PlaybackSpeedChanged(nextSpeed))
        persistPlayerSettings()
    }

    private fun toggleAutoPlayNext() {
        val next = !_uiState.value.autoPlayNextEnabled
        commit(PlayerContract.Mutation.AutoPlayNextChanged(next))
        persistPlayerSettings()
    }

    private fun toggleGestureSeek() {
        val next = !_uiState.value.gestureSeekEnabled
        commit(PlayerContract.Mutation.GestureSeekChanged(next))
        persistPlayerSettings()
    }

    private fun markCurrentSegmentAsAd() {
        val checkpoint = captureCheckpoint()
        if (checkpoint == null || !isSelected(checkpoint.identity)) {
            emitEffect(PlayerContract.UiEffect.ShowMessage("暂无可标记的播放片段"))
            return
        }
        val identity = checkpoint.identity
        viewModelScope.launch {
            // Download/hash TS on IO — never on main.
            val result = withContext(Dispatchers.IO) {
                hlsPlaybackGateway.markCurrentSegmentAsAd(
                    originUrl = identity.originUrl,
                    playbackPositionMs = checkpoint.positionMs,
                    videoTitle = identity.videoName,
                    episodeTitle = identity.episodeTitle,
                    timeline = identity.timeline
                )
            }
            if (captureCheckpoint()?.identity != identity || !isSelected(identity)) return@launch
            result.onSuccess { markedSegment ->
                showPlayerToast(markedSegment.message)
                skipAdsAtPlayhead()
            }.onFailure { error ->
                showPlayerToast(error.message ?: "广告标记失败")
            }
        }
    }

    private fun onHlsAdDetected(event: HlsAdDetectedEvent) {
        val state = _uiState.value
        val episode = state.currentEpisode ?: return
        if (event.rootUrl != episode.url && event.playlistUrl != episode.url) return
        val added = synchronized(pendingAdSkips) { pendingAdSkips.add(event.normalizedSegmentUrl) }
        if (!added) return
        scheduleAdSkipEvaluation()
    }

    private fun scheduleAdSkipEvaluation() {
        if (adSkipFlushJob?.isActive == true) return
        adSkipFlushJob = viewModelScope.launch {
            delay(AD_SKIP_EVENT_DEBOUNCE_MS)
            synchronized(pendingAdSkips) { pendingAdSkips.clear() }
            skipAdsAtPlayhead()
        }
    }

    private suspend fun skipAdsAtPlayhead() {
        if (scrubbing.get()) return
        withContext(Dispatchers.Main.immediate) {
            val checkpoint = captureCheckpoint() ?: return@withContext
            if (scrubbing.get() || !isSelected(checkpoint.identity)) return@withContext
            val snapped = hlsPlaybackGateway.snapOutOfAd(
                checkpoint.identity.originUrl, checkpoint.positionMs, checkpoint.identity.timeline
            )
            if (snapped == checkpoint.positionMs) {
                lastAdSnapTargetMs = null
                return@withContext
            }
            if (lastAdSnapTargetMs == snapped) return@withContext
            lastAdSnapTargetMs = snapped
            applySeek(snapped)
        }
    }

    private fun seekPlaybackTo(positionMs: Long) {
        val checkpoint = captureCheckpoint() ?: return
        if (!isSelected(checkpoint.identity)) return
        val snapped = hlsPlaybackGateway.snapOutOfAd(checkpoint.identity.originUrl, positionMs, checkpoint.identity.timeline)
        lastAdSnapTargetMs = if (snapped == positionMs) null else snapped
        applySeek(snapped)
    }

    private fun applySeek(positionMs: Long) {
        if (_uiState.value.castState.isCasting) {
            seekCastTo(positionMs)
            return
        }
        player.seekTo(positionMs.coerceAtLeast(0L))
        publishProgress(force = true)
    }

    private fun persistPlayerSettings() {
        val state = _uiState.value
        viewModelScope.launch(Dispatchers.IO) {
            bizPort.savePlayerSettings(
                PlayerSettings(
                    playbackSpeed = state.playbackSpeed,
                    autoPlayNextEnabled = state.autoPlayNextEnabled,
                    gestureSeekEnabled = state.gestureSeekEnabled
                )
            )
        }
    }

    /**
     * Publish clock to [progress] only. Avoids heavy HLS buffer scans on the UI path.
     */
    private fun publishProgress(force: Boolean = false) {
        if (castController.state.value.isCasting) return
        if (!force && scrubbing.get()) return
        val checkpoint = captureCheckpoint() ?: return
        publishProgressFromSnapshot(PlaybackSnapshot(checkpoint, player.bufferedPosition.coerceAtLeast(0L)), force)
    }

    private fun startProgressUpdates() {
        if (progressJob?.isActive == true) return
        // Entire loop on Default: main only receives lightweight state / seek results.
        progressJob = viewModelScope.launch(Dispatchers.Default) {
            var saveTick = 0
            while (isActive) {
                val snapshot = capturePlaybackSnapshot()
                if (snapshot != null) {
                    withContext(Dispatchers.Main.immediate) {
                        publishProgressFromSnapshot(snapshot)
                    }
                    skipAdsAtPlayhead()
                }
                saveTick += 1
                if (saveTick >= PROGRESS_SAVE_INTERVAL_TICKS && snapshot != null) {
                    withContext(Dispatchers.Main.immediate) {
                        if (activePlayback == snapshot.checkpoint.identity) persistCheckpoint(snapshot.checkpoint)
                    }
                    saveTick = 0
                }
                delay(PROGRESS_LOOP_INTERVAL_MS)
            }
        }
    }

    private fun stopProgressUpdates() {
        progressJob?.cancel()
        progressJob = null
    }

    private data class PlaybackSnapshot(
        val checkpoint: PlaybackCheckpoint,
        val bufferedMs: Long
    )

    /** Player getters must run on main. */
    private suspend fun capturePlaybackSnapshot(): PlaybackSnapshot? {
        return withContext(Dispatchers.Main.immediate) {
            if (castController.state.value.isCasting) return@withContext null
            val checkpoint = captureCheckpoint() ?: return@withContext null
            PlaybackSnapshot(
                checkpoint = checkpoint,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L)
            )
        }
    }

    private fun publishProgressFromSnapshot(snapshot: PlaybackSnapshot, force: Boolean = false) {
        val checkpoint = snapshot.checkpoint
        if (activePlayback != checkpoint.identity || !isSelected(checkpoint.identity) || castController.state.value.isCasting) return
        if (scrubbing.get() && !force) return
        val next = PlayerContract.ProgressUi(
            positionMs = checkpoint.positionMs,
            durationMs = checkpoint.durationMs,
            bufferedPositionMs = snapshot.bufferedMs
        )
        if (force || next != _progress.value) {
            _progress.value = next
        }
        val state = _uiState.value
        if (
            force ||
            kotlin.math.abs(state.currentPositionMs - next.positionMs) >= 2_000L ||
            state.durationMs != next.durationMs
        ) {
            commit(
                PlayerContract.Mutation.PositionChanged(
                    currentPositionMs = next.positionMs,
                    durationMs = next.durationMs,
                    bufferedPositionMs = next.bufferedPositionMs
                )
            )
        }
    }

    private fun showPlayerToast(message: String) {
        // In-player overlay only — avoid duplicate Snackbar toast.
        commit(PlayerContract.Mutation.PlayerToastChanged(message))
    }

    private fun openCastFlow() {
        commit(PlayerContract.Mutation.SheetModeChanged(PlayerContract.SheetMode.CastDevices))
        startCastDiscovery()
    }

    private fun startCastDiscovery() {
        if (castDiscoveryJob?.isActive == true) return
        castDiscoveryJob = viewModelScope.launch {
            castController.startDiscovery()
        }
    }

    private fun castToDevice(deviceId: String) {
        val requestId = playbackRequestId
        val identity = selectedPlaybackIdentity() ?: return
        castRequestJob?.cancel()
        castRequestJob = viewModelScope.launch {
            val preparingOwner = Any()
            playbackSessions.retain(preparingOwner, identity.originUrl)
            try {
                val (media, castIdentity) = buildCurrentCastMedia(identity, requestId) ?: run {
                    emitEffect(PlayerContract.UiEffect.ShowMessage("片源准备失败或暂不支持投屏"))
                    return@launch
                }
                castRequestMutex.withLock {
                    ensurePlaybackRequest(requestId)
                    val result = playbackSessions.cast(identity.originUrl, deviceId, media)
                    ensurePlaybackRequest(requestId)
                    result.onSuccess {
                        activeCast = castIdentity
                        player.pause()
                        startCastProgressUpdates()
                        emitEffect(PlayerContract.UiEffect.ShowMessage("已开始投屏"))
                    }.onFailure { error ->
                        emitEffect(PlayerContract.UiEffect.ShowMessage(error.message ?: "投屏失败"))
                    }
                }
            } finally {
                playbackSessions.release(preparingOwner)
            }
        }
    }

    private fun castCurrentMediaIfNeeded() {
        val deviceId = _uiState.value.castState.connectedDevice?.id ?: return
        castToDevice(deviceId)
    }

    private fun seekCastTo(positionMs: Long) {
        val duration = _uiState.value.durationMs.coerceAtLeast(0L)
        val target = if (duration > 0L) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        viewModelScope.launch(Dispatchers.IO) {
            castController.seekTo(target)
                .onFailure {
                    emitEffect(PlayerContract.UiEffect.ShowMessage(it.message ?: "投屏控制失败"))
                }
        }
    }

    private fun stopCasting() {
        val castTimeline = activeCast?.timeline
        launchPlaybackRequest { requestId ->
            val result = withContext(Dispatchers.IO) {
                castController.stopCasting()
            }
            ensurePlaybackRequest(requestId)
            result.onSuccess { remotePosition ->
                stopCastProgressUpdates()
                activeCast = null
                val state = _uiState.value
                val episode = state.currentEpisode
                if (episode != null && state.selectedSourceKey != null) {
                    val position = remotePosition ?: state.currentPositionMs
                    prepareEpisode(
                        sourceKey = state.selectedSourceKey,
                        episode = episode,
                        seekPositionMs = position,
                        originalPositionMs = castTimeline?.toOriginalMs(position),
                        playWhenReady = true,
                        requestId = requestId
                    )
                }
                emitEffect(PlayerContract.UiEffect.ShowMessage("已停止投屏"))
            }.onFailure { error ->
                emitEffect(PlayerContract.UiEffect.ShowMessage(error.message ?: "停止投屏失败"))
            }
        }
    }

    private fun startCastProgressUpdates() {
        if (castProgressJob?.isActive == true) return
        castProgressJob = viewModelScope.launch {
            while (isActive && castController.state.value.isCasting) {
                castController.refreshPlaybackPosition()
                skipAdsAtPlayhead()
                persistCheckpoint(captureCheckpoint())
                delay(5_000L)
            }
        }
    }

    private fun stopCastProgressUpdates() {
        castProgressJob?.cancel()
        castProgressJob = null
    }

    private suspend fun buildCurrentCastMedia(identity: PlaybackIdentity, requestId: Long): Pair<CastMedia, PlaybackIdentity>? {
        val positionMs = player.currentPosition.coerceAtLeast(0L)
        val prepared = withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            hlsPlaybackGateway.prepare(
                identity.originUrl,
                HlsProxyTarget.Lan,
                positionMs = positionMs,
                originalPositionMs = identity.timeline?.toOriginalMs(positionMs),
                downloadOnly = playCompletedDownloadLocally
            ).getOrNull()
        } ?: return null
        ensurePlaybackRequest(requestId)
        val checkpoint = captureCheckpoint()?.takeIf { it.identity == identity }
        val position = checkpoint?.positionMs ?: _uiState.value.resumePositionMs ?: 0L
        val original = identity.timeline?.toOriginalMs(position) ?: position
        return CastMedia(
            url = prepared.playbackUrl,
            title = identity.castTitle,
            subtitle = identity.sourceKey,
            imageUrl = identity.videoPic,
            positionMs = prepared.timeline?.toPlaybackMs(original) ?: original,
            durationMs = checkpoint?.durationMs ?: 0L
        ) to identity.copy(timeline = prepared.timeline)
    }

    private fun selectedPlaybackIdentity(): PlaybackIdentity? {
        activePlayback?.takeIf { isSelected(it) }?.let { return it }
        val state = _uiState.value
        val video = state.video ?: return null
        val videoId = state.videoId ?: return null
        if (video.id != videoId) return null
        val sourceKey = state.selectedSourceKey ?: return null
        val episode = state.currentEpisode ?: return null
        return PlaybackIdentity(
            ++mediaSessionId, videoId, video.name, video.pic, sourceKey,
            episode.index, episode.title, episode.url
        )
    }

    /** Main only: capture identity and its own transport clock together, before any suspension. */
    private fun captureCheckpoint(completed: Boolean = false): PlaybackCheckpoint? {
        if (cleared) return null
        val castState = castController.state.value
        if (castState.isCasting) {
            val identity = castIdentity(castState) ?: return null
            return PlaybackCheckpoint(
                identity, castState.currentPositionMs.coerceAtLeast(0L),
                castState.durationMs.coerceAtLeast(0L), completed
            )
        }
        val identity = activePlayback ?: return null
        if (player.currentMediaItem?.mediaId != identity.mediaId) return null
        return PlaybackCheckpoint(
            identity, player.currentPosition.coerceAtLeast(0L),
            player.duration.coerceAtLeast(0L), completed
        )
    }

    private fun persistCheckpoint(checkpoint: PlaybackCheckpoint?) {
        if (checkpoint != null && checkpointWriter.enqueue(checkpoint)) shouldRefreshHomeOnExit = true
    }

    private fun castIdentity(state: CastState): PlaybackIdentity? {
        return activeCast ?: activePlayback?.takeIf {
            state.isCasting && state.currentMediaTitle == it.castTitle && state.currentMediaSubtitle == it.sourceKey
        }?.also { activeCast = it }
    }

    private fun isSelected(identity: PlaybackIdentity, state: PlayerContract.UiState = _uiState.value): Boolean {
        return state.videoId == identity.videoId && state.selectedSourceKey == identity.sourceKey &&
            state.selectedEpisodeIndex == identity.episodeIndex && state.currentEpisode?.url == identity.originUrl
    }

    private fun PlaybackException.toDisplayDetail(): String {
        return buildList {
            var current: Throwable? = this@toDisplayDetail
            while (current != null) {
                val type = current.javaClass.simpleName.ifBlank { current.javaClass.name }
                val message = current.message
                    ?.replace(Regex("""https?://\S+""", RegexOption.IGNORE_CASE), "[媒体地址]")
                    ?.take(800)
                    .orEmpty()
                add(if (message.isBlank()) type else "$type: $message")
                current = current.cause
            }
        }.distinct().joinToString(separator = "\n")
    }

    private fun commit(mutation: PlayerContract.Mutation) {
        _uiState.update { reducer.reduce(it, mutation) }
        when (mutation) {
            is PlayerContract.Mutation.LoadStarted,
            is PlayerContract.Mutation.SourceSelected,
            is PlayerContract.Mutation.EpisodeSelected -> {
                _progress.value = PlayerContract.ProgressUi()
            }
            else -> Unit
        }
    }

    private fun emitEffect(effect: PlayerContract.UiEffect) {
        _uiEffect.trySend(effect)
    }

    override fun onCleared() {
        persistCheckpoint(captureCheckpoint())
        checkpointWriter.close()
        cleared = true
        playbackRequestId += 1L
        playbackRequestJob?.cancel()
        castRequestJob?.cancel()
        adSkipFlushJob?.cancel()
        stopProgressUpdates()
        stopCastProgressUpdates()
        castDiscoveryJob?.cancel()
        playbackSessions.release(this)
        player.removeListener(playerListener)
        player.release()
        super.onCleared()
    }
}
