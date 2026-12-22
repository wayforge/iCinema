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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.cast.CastSessionId
import com.icinema.cast.CastState
import com.icinema.data.network.NetworkStatus
import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.PlaySource
import com.icinema.domain.model.Video
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.data.local.PlaybackMarkerStore
import com.icinema.pages.player.core.PlaybackMarkerPolicy
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.PlayerContract.DownloadRepair
import com.icinema.pages.player.core.PlaybackMediaSourceFactory
import com.icinema.pages.player.core.PlayerPreloadCoordinator
import com.icinema.pages.player.core.PlaybackSessionCoordinator
import com.icinema.pages.player.core.hls.HlsAdDetectedEvent
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import com.icinema.pages.player.core.hls.HlsProxyFailure
import com.icinema.pages.player.core.hls.HlsProxyTarget
import com.icinema.pages.player.core.hls.HlsPlaybackInspection
import com.icinema.pages.player.core.hls.HlsInspectionCacheMiss
import com.icinema.pages.player.core.AdPlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
    private val downloadManager: EpisodeDownloadManager,
    private val playbackInspection: HlsPlaybackInspection,
    private val markerStore: PlaybackMarkerStore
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
        // Disk caching alone cannot make a rewind an in-buffer seek. Retain recent
        // compressed samples from a keyframe without changing forward loading thresholds.
        .setLoadControl(DefaultLoadControl.Builder().setBackBuffer(30_000, true).build())
        .build()
    private val adPlayback = AdPlaybackController(player, playbackInspection, viewModelScope)

    private var progressJob: Job? = null
    private var castDiscoveryJob: Job? = null
    private var castProgressJob: Job? = null
    private var playbackRequestJob: Job? = null
    private var playbackRequestId = 0L
    private var mediaSessionId = 0L
    private var activePlayback: PlaybackIdentity? = null
    private var outgoingPlayback: PlaybackIdentity? = null
    private var activeCast: CastPlayback? = null
    private var committingCast: CastPlayback? = null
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
    private var markerPolicy = PlaybackMarkerPolicy()
    private class MarkerEditor(var identity: PlaybackIdentity, val resume: Boolean)
    private var markerEditor: MarkerEditor? = null

    /** Normalized ad URLs awaiting skip evaluation (debounce window / manual-mark dedup). */
    private val pendingAdSkips = LinkedHashSet<String>()
    private var adSkipFlushJob: Job? = null

    private data class PlaybackStart(val positionMs: Long, val originalPositionMs: Long?)
    private class CastPlayback(val sessionId: CastSessionId, val identity: PlaybackIdentity) {
        val finished = CompletableDeferred<Unit>()
    }

    private val playerListener = object : Media3Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (cleared) return
            val isBuffering = playbackState == Media3Player.STATE_BUFFERING
            val isPlaying = player.isPlaying
            if (!castController.state.value.isCasting && activePlayback?.let { isSelected(it) } == true) {
                commit(PlayerContract.Mutation.PlaybackChanged(isPlaying, isBuffering))
            }

            if (playbackState == Media3Player.STATE_READY) {
                if (!castController.state.value.isCasting) presentEpisode(readyLocalPlayback())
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
            if (activePlayback === outgoingPlayback) return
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
                val editing = markerEditor != null
                launchPlaybackRequest(keepRecoveryBudget = true, preserveMarkerEditor = editing) { requestId ->
                    prepareEpisode(
                        sourceKey = state.selectedSourceKey,
                        episode = state.currentEpisode,
                        seekPositionMs = start?.positionMs,
                        originalPositionMs = start?.originalPositionMs,
                        playWhenReady = !editing,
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
            adPlayback.state.collect { state ->
                _uiState.update { it.copy(adPlayback = state) }
                if (state.cacheMissing && playCompletedDownloadLocally) showIncompleteDownloadMessage()
                publishProgress(force = true)
            }
        }
        viewModelScope.launch {
            network.online.collect { online ->
                commit(PlayerContract.Mutation.NetworkChanged(!online))
                if (online && screenStarted && waitingForNetwork) retry()
            }
        }
        viewModelScope.launch {
            markerStore.entries.collect { refreshMarkers() }
        }
        viewModelScope.launch {
            castController.state.collect { castState ->
                val wasCasting = _uiState.value.castState.isCasting
                val identity = castIdentity(castState)
                if (castState.isCasting) presentEpisode(identity)
                else if (wasCasting) {
                    activeCast = null
                    presentEpisode(readyLocalPlayback())
                }
                commit(PlayerContract.Mutation.CastStateChanged(castState))
                if (castState.isCasting) {
                    endMarkerEditing(resume = false)
                    adPlayback.detach()
                    _progress.value = PlayerContract.ProgressUi(
                        positionMs = castState.currentPositionMs,
                        durationMs = castState.durationMs.coerceAtLeast(0L),
                        bufferedPositionMs = castState.currentPositionMs
                    )
                    startCastProgressUpdates()
                } else if (!castState.isCasting) {
                    stopCastProgressUpdates()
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
            is PlayerContract.UiIntent.SelectEpisode -> selectEpisode(intent)
            PlayerContract.UiIntent.PlayNext -> playNext()
            PlayerContract.UiIntent.PlayPrevious -> playPrevious()
            PlayerContract.UiIntent.Retry -> retry()
            PlayerContract.UiIntent.RepairDownload -> repairDownload()
            PlayerContract.UiIntent.ToggleControls -> {
                if (_uiState.value.markerEditing) return
                commit(
                    PlayerContract.Mutation.ControlsVisibilityChanged(
                        !_uiState.value.controlsVisible
                    )
                )
            }

            is PlayerContract.UiIntent.SetControlsVisible -> {
                if (_uiState.value.markerEditing && !intent.visible) return
                if (_uiState.value.controlsVisible != intent.visible) {
                    commit(PlayerContract.Mutation.ControlsVisibilityChanged(intent.visible))
                }
            }

            is PlayerContract.UiIntent.OpenSheet -> {
                if (_uiState.value.downloadNeedsRepair && intent.mode != PlayerContract.SheetMode.CastDevices) return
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
            PlayerContract.UiIntent.BeginMarkerEditing -> beginMarkerEditing()
            PlayerContract.UiIntent.EndMarkerEditing -> endMarkerEditing()
            is PlayerContract.UiIntent.PreviewPlaybackMarker -> previewPlaybackMarker(intent.originalPositionMs)
            is PlayerContract.UiIntent.SavePlaybackMarkerRange -> savePlaybackMarkerRange(intent.startMs, intent.endMs)
            is PlayerContract.UiIntent.GestureSeek -> seekBy(intent.deltaMs)
            PlayerContract.UiIntent.OpenCastFlow -> openCastFlow()
            PlayerContract.UiIntent.RefreshCastDevices -> startCastDiscovery()
            is PlayerContract.UiIntent.SelectCastDevice -> castToDevice(intent.deviceId)
            PlayerContract.UiIntent.StopCasting -> stopCasting()
            PlayerContract.UiIntent.OnLifecycleStart -> {
                screenStarted = true
                adPlayback.setForeground(true)
                when {
                    _uiState.value.downloadRepair == DownloadRepair.Ready || waitingForNetwork && network.online.value -> retry()
                    resumeRepairedPlaybackOnStart -> {
                        resumeRepairedPlaybackOnStart = false
                        if (adPlayback.enabled) adPlayback.playWhenPermitted() else player.play()
                    }
                }
            }
            PlayerContract.UiIntent.OnLifecycleStop -> onStop()
            PlayerContract.UiIntent.DismissPlayerToast -> {
                commit(PlayerContract.Mutation.PlayerToastChanged(null))
            }

            PlayerContract.UiIntent.ScrubStarted -> scrubbing.set(true)
            is PlayerContract.UiIntent.FrameCaptureAvailable -> {
                adPlayback.captureFrame = intent.capture
                adPlayback.surfaceTimestamp = intent.timestamp
            }
            PlayerContract.UiIntent.RetryAdPreparation -> {
                val identity = activePlayback
                val refresh = identity?.let { hlsPlaybackGateway.needsAddressRefresh(it.originUrl) } == true
                if (network.online.value && (adPlayback.preparedOffline && !playCompletedDownloadLocally || refresh)) {
                    val target = adPlayback.pendingTargetMs ?: captureCheckpoint()?.positionMs ?: 0L
                    retryPosition = PlaybackStart(target, identity?.timeline?.toOriginalMs(target))
                    refreshOnRetry = refresh
                    retry()
                } else adPlayback.recheck()
            }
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
                    completedDownload = taskId != null && downloaded.isFullyDownloaded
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
                originalPositionMs = resumePosition?.originalPositionMs,
                applyIntro = true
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
        if (state.downloadNeedsRepair) return
        val source = state.playSources.firstOrNull { it.key == sourceKey } ?: return
        val nextEpisode = source.episodes.firstOrNull { it.index == state.selectedEpisodeIndex }
            ?: source.episodes.first()

        val videoId = state.videoId ?: return
        launchPlaybackRequest(keepInstalledUntilSelection = true) { requestId ->
            val resumePosition = withContext(Dispatchers.IO) {
                loadResumePosition(
                    videoId = videoId,
                    sourceKey = source.key,
                    episodeIndex = nextEpisode.index
                )
            }
            ensurePlaybackRequest(requestId)
            detachLocalPlayback()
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
                originalPositionMs = resumePosition?.originalPositionMs,
                applyIntro = true
            )
            ensurePlaybackRequest(requestId)
            castCurrentMediaIfNeeded()
        }
    }

    private fun selectEpisode(intent: PlayerContract.UiIntent.SelectEpisode) {
        val state = _uiState.value
        val videoId = state.videoId ?: return
        if (intent.videoId != null && intent.videoId != videoId) return
        val source = state.playSources.firstOrNull { it.key == (intent.sourceKey ?: state.selectedSourceKey) } ?: return
        val episode = source.episodes.firstOrNull { it.index == intent.episodeIndex } ?: return

        commit(PlayerContract.Mutation.SheetModeChanged(null))
        if (state.downloadNeedsRepair) return
        val sameSource = source.key == state.selectedSourceKey
        val sameSelection = sameSource && episode.index == state.selectedEpisodeIndex
        val castState = castController.state.value
        val installed = if (castState.isCasting) castIdentity(castState) else installedLocalPlayback()
        val sameOutput = installed?.let {
            it.videoId == videoId && it.sourceKey == source.key && it.episodeIndex == episode.index && it.originUrl == episode.url
        } == true
        if (sameOutput && (castState.isCasting || (state.error == null && player.playerError == null))) {
            if (!sameSelection || playbackRequestJob?.isActive == true) {
                playbackRequestId += 1L
                playbackRequestJob?.cancel()
                outgoingPlayback = null
            }
            val pendingHandoff = committingCast?.takeUnless { it.sessionId === castState.mediaSessionId }
            val pendingCastJob = castRequestJob
            if (!sameSelection || pendingHandoff != null) pendingCastJob?.cancel()
            if (!sameSelection) {
                playbackSessions.release(this)
                commit(PlayerContract.Mutation.PreparationChanged(false))
                commit(PlayerContract.Mutation.SourceSelected(source.key, episode.index, episode,
                    source.episodes.any { it.index > episode.index }))
            }
            if (pendingHandoff != null && installed != null && castState.connectedDevice != null) {
                val requestId = playbackRequestId
                playbackRequestJob = viewModelScope.launch {
                    restoreCastAfterHandoff(requestId, pendingHandoff, installed, castState)
                }
            }
            return
        }
        if (sameSelection && state.isPreparing) return
        launchPlaybackRequest(keepInstalledUntilSelection = true) { requestId ->
            val resumePosition = withContext(Dispatchers.IO) {
                loadResumePosition(
                    videoId = videoId,
                    sourceKey = source.key,
                    episodeIndex = episode.index
                )
            }
            ensurePlaybackRequest(requestId)
            detachLocalPlayback()
            val canPlayNext = source.episodes.any { it.index > episode.index }
            commit(if (sameSource) PlayerContract.Mutation.EpisodeSelected(episode.index, episode, canPlayNext)
                else PlayerContract.Mutation.SourceSelected(source.key, episode.index, episode, canPlayNext))
            commit(PlayerContract.Mutation.ResumePositionChanged(resumePosition?.positionMs))
            prepareEpisode(
                source.key,
                episode,
                resumePosition?.positionMs,
                playWhenReady = !castController.state.value.isCasting,
                requestId = requestId,
                originalPositionMs = resumePosition?.originalPositionMs,
                applyIntro = true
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
                val editing = markerEditor != null
                launchPlaybackRequest(keepRecoveryBudget = reconnecting, preserveMarkerEditor = editing) { requestId ->
                    prepareEpisode(
                        sourceKey = state.selectedSourceKey,
                        episode = state.currentEpisode,
                        seekPositionMs = start?.positionMs,
                        originalPositionMs = start?.originalPositionMs,
                        playWhenReady = !editing,
                        refreshPlaylists = refresh,
                        requestId = requestId,
                        resumeAfterRepair = state.downloadRepair == DownloadRepair.Ready
                    )
                }
            }
        }
    }

    /** All selection entry points share one generation; clock capture precedes UI selection changes. */
    private fun launchPlaybackRequest(
        keepRecoveryBudget: Boolean = false,
        keepInstalledUntilSelection: Boolean = false,
        preserveMarkerEditor: Boolean = false,
        block: suspend (Long) -> Unit
    ) {
        if (!preserveMarkerEditor) endMarkerEditing(resume = false)
        resumeRepairedPlaybackOnStart = false
        downloadRepairJob?.cancel()
        downloadRepairJob = null
        commit(PlayerContract.Mutation.DownloadRepairChanged(null))
        waitingForNetwork = false
        retryPosition = null
        refreshOnRetry = false
        if (!keepRecoveryBudget) autoRecoveryUsed = false
        persistCheckpoint(captureCheckpoint())
        outgoingPlayback = activePlayback.takeIf { keepInstalledUntilSelection }
        if (!keepInstalledUntilSelection) detachLocalPlayback(saveCheckpoint = false)
        playbackRequestId += 1L
        val requestId = playbackRequestId
        playbackRequestJob?.cancel()
        castRequestJob?.cancel()
        adSkipFlushJob?.cancel()
        adSkipFlushJob = null
        synchronized(pendingAdSkips) { pendingAdSkips.clear() }
        commit(PlayerContract.Mutation.PreparationChanged(false))
        playbackRequestJob = viewModelScope.launch { block(requestId) }
    }

    private fun detachLocalPlayback(saveCheckpoint: Boolean = true) {
        if (saveCheckpoint) persistCheckpoint(captureCheckpoint())
        adPlayback.detach()
        if (!castController.state.value.isCasting) player.pause()
        activePlayback = null
        outgoingPlayback = null
        playbackSessions.release(this)
    }

    private suspend fun ensurePlaybackRequest(requestId: Long) {
        currentCoroutineContext().ensureActive()
        if (cleared || requestId != playbackRequestId) throw CancellationException("Playback selection changed")
    }

    private fun togglePlayPause() {
        if (_uiState.value.markerEditing) return
        val castState = castController.state.value
        if (castState.isCasting) {
            viewModelScope.launch(Dispatchers.IO) {
                val result = castController.setPlaying(!castState.isPlaying, castState.mediaSessionId)
                result.onFailure {
                    emitEffect(PlayerContract.UiEffect.ShowMessage(it.message ?: "投屏控制失败"))
                }
            }
            return
        }

        if (adPlayback.toggle()) return
        val identity = installedLocalPlayback()
        val state = _uiState.value
        if (identity?.timeline?.inspectionEnabled == true && state.currentEpisode != null && state.selectedSourceKey != null) {
            val position = player.currentPosition.coerceAtLeast(0L)
            launchPlaybackRequest { requestId ->
                prepareEpisode(state.selectedSourceKey, state.currentEpisode, position, requestId = requestId,
                    originalPositionMs = identity.timeline.toOriginalMs(position))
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
        val castState = castController.state.value
        val duration = if (castState.isCasting) {
            castState.durationMs.coerceAtLeast(0L)
        } else {
            player.duration.coerceAtLeast(0L)
        }
        val current = if (castState.isCasting) {
            castState.currentPositionMs
        } else {
            (adPlayback.pendingTargetMs ?: player.currentPosition).coerceAtLeast(0L)
        }
        val newPosition = if (duration > 0L) {
            (current + deltaMs).coerceIn(0L, duration)
        } else {
            (current + deltaMs).coerceAtLeast(0L)
        }
        seekPlaybackTo(newPosition, castState)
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
        resumeAfterRepair: Boolean = false,
        applyIntro: Boolean = false
    ) {
        ensurePlaybackRequest(requestId)
        // A new logical episode owns its policy even if preparation fails before installation.
        // Retrying that episode must not inherit the previous episode's one-shot/exemption state.
        if (applyIntro) markerPolicy = PlaybackMarkerPolicy()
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
        val resumeOriginal = originalPositionMs ?: timeline?.toOriginalMs(seekPositionMs ?: 0L) ?: seekPositionMs ?: 0L
        val originalDuration = timeline?.let { it.toOriginalMs(it.durationMs) } ?: 0L
        val startOriginal = if (applyIntro) markerStore.get(PlaybackMarkerKey(videoId, sourceKey))
            .startPosition(resumeOriginal, originalDuration) else resumeOriginal
        val requestedPosition = timeline?.toPlaybackMs(startOriginal) ?: startOriginal
        val playbackPosition = try {
            adPlayback.prepare(episode.url, timeline, requestedPosition,
                allowNetwork = !usedOfflinePreparation && !downloadOnly, playWhenReady = playWhenReady && screenStarted)
        } catch (error: Exception) {
            if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
            ensurePlaybackRequest(requestId)
            if (downloadOnly && error is HlsInspectionCacheMiss) {
                showIncompleteDownloadMessage()
                return
            }
            commit(PlayerContract.Mutation.ErrorChanged(error.message ?: "片段检查失败，请重试或切换线路"))
            return
        }
        ensurePlaybackRequest(requestId)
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
            // A retry replaces the media session, while the same paused editor and draft remain open.
            markerEditor?.takeIf { isSelected(it.identity) }?.identity = activePlayback!!
            if (playbackPosition > 0L) player.seekTo(playbackPosition)
            adPlayback.installed()
            player.prepare()
            resumeRepairedPlaybackOnStart = resumeAfterRepair && !screenStarted
            player.playWhenReady = playWhenReady && screenStarted && !adPlayback.enabled
        }

        ensurePlaybackRequest(requestId)
        if (!downloadOnly && network.online.value) schedulePreload(videoId, sourceKey, episode.index)
    }

    private fun showIncompleteDownloadMessage() {
        if (_uiState.value.downloadNeedsRepair) return
        captureCheckpoint()?.let { checkpoint ->
            val target = adPlayback.pendingTargetMs ?: checkpoint.positionMs
            retryPosition = PlaybackStart(target, checkpoint.identity.timeline?.toOriginalMs(target))
        }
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
            if (result?.isFullyDownloaded == true) {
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
        return bizPort.loadSavedProgress(videoId, sourceKey, episodeIndex)?.resumePoint()
    }

    private fun onPlaybackCompleted() {
        if (castController.state.value.isCasting || _uiState.value.markerEditing) return
        val checkpoint = captureCheckpoint(completed = true) ?: return
        persistCheckpoint(checkpoint)
        if (isSelected(checkpoint.identity) && _uiState.value.autoPlayNextEnabled && activePlayback !== outgoingPlayback) {
            playNext()
        }
    }

    private fun onStop() {
        screenStarted = false
        endMarkerEditing(resume = false)
        adPlayback.setForeground(false)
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
        val castState = castController.state.value
        if (castState.isCasting) {
            if (castIdentity(castState)?.let { isSelected(it) } != true) return
            seekCastTo(0L, castState)
            commit(PlayerContract.Mutation.ResumePositionChanged(null))
            return
        }
        val previous = activePlayback ?: return
        val replayIdentity = previous.copy(sessionId = ++mediaSessionId)
        activePlayback = replayIdentity
        player.currentMediaItem?.let { currentItem ->
            player.replaceMediaItem(
                player.currentMediaItemIndex,
                currentItem.buildUpon().setMediaId(replayIdentity.mediaId).build()
            )
        }
        seekPlaybackTo(0L)
        commit(PlayerContract.Mutation.ResumePositionChanged(null))
        persistCheckpoint(captureCheckpoint())
    }

    private fun setPlaybackSpeed(speed: Float) {
        val nextSpeed = speed.coerceIn(0.75f, 2.0f)
        player.setPlaybackSpeed(nextSpeed)
        adPlayback.speedChanged()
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
                if (adPlayback.enabled) {
                    adPlayback.recheck()
                    return@onSuccess
                }
                skipAdsAtPlayhead()
            }.onFailure { error ->
                showPlayerToast(error.message ?: "广告标记失败")
            }
        }
    }

    private fun onHlsAdDetected(event: HlsAdDetectedEvent) {
        if (adPlayback.enabled) return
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
        if (adPlayback.enabled) return
        if (scrubbing.get()) return
        withContext(Dispatchers.Main.immediate) {
            val castState = castController.state.value
            val checkpoint = captureCheckpoint(castState = castState) ?: return@withContext
            if (scrubbing.get() || (!castState.isCasting && !isSelected(checkpoint.identity))) return@withContext
            val snapped = hlsPlaybackGateway.snapOutOfAd(
                checkpoint.identity.originUrl, checkpoint.positionMs, checkpoint.identity.timeline
            )
            if (snapped == checkpoint.positionMs) {
                lastAdSnapTargetMs = null
                return@withContext
            }
            if (lastAdSnapTargetMs == snapped) return@withContext
            lastAdSnapTargetMs = snapped
            applySeek(snapped, castState)
        }
    }

    private fun seekPlaybackTo(positionMs: Long, castState: CastState = castController.state.value) {
        val identity = captureCheckpoint(castState = castState)?.identity
        if (!castState.isCasting && (identity == null || !isSelected(identity))) return
        if (!castState.isCasting) markerPolicy.onSeek(_uiState.value.playbackMarkers,
            identity?.timeline?.toOriginalMs(positionMs) ?: positionMs)
        if (!castState.isCasting && adPlayback.seek(positionMs)) return
        val snapped = identity?.let { hlsPlaybackGateway.snapOutOfAd(it.originUrl, positionMs, it.timeline) }
            ?: positionMs
        lastAdSnapTargetMs = if (snapped == positionMs) null else snapped
        applySeek(snapped, castState)
    }

    private fun applySeek(positionMs: Long, castState: CastState = castController.state.value) {
        if (castState.isCasting) {
            seekCastTo(positionMs, castState)
            return
        }
        if (adPlayback.seek(positionMs)) return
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
            bufferedPositionMs = adPlayback.bufferedUntil(checkpoint.positionMs, snapshot.bufferedMs)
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
        evaluateOutro(checkpoint)
    }

    private fun evaluateOutro(checkpoint: PlaybackCheckpoint) {
        val state = _uiState.value
        if (state.markerEditing || state.markerSaving || scrubbing.get() || !screenStarted || !player.isPlaying ||
            state.isPreparing || state.error != null || adPlayback.state.value.holding ||
            activePlayback === outgoingPlayback || playbackRequestJob?.isActive == true) return
        val timeline = checkpoint.identity.timeline
        val position = timeline?.toOriginalMs(checkpoint.positionMs) ?: checkpoint.positionMs
        val duration = timeline?.toOriginalMs(checkpoint.durationMs) ?: checkpoint.durationMs
        if (markerPolicy.shouldAdvance(state.playbackMarkers, position, duration, state.canPlayNext, state.autoPlayNextEnabled)) {
            onPlaybackCompleted()
        }
    }

    private fun refreshMarkers() {
        val state = _uiState.value
        val key = state.videoId?.let { id -> state.selectedSourceKey?.let { PlaybackMarkerKey(id, it) } }
        commit(PlayerContract.Mutation.MarkersChanged(key?.let(markerStore::get) ?: PlaybackMarkers()))
    }

    private fun beginMarkerEditing() {
        val state = _uiState.value
        if (state.markerEditing || state.isLoading || state.isPreparing || state.error != null || state.downloadNeedsRepair ||
            player.playbackState != Media3Player.STATE_READY ||
            castController.state.value.isCasting || castController.state.value.isConnecting || adPlayback.state.value.holding) return
        val checkpoint = captureCheckpoint()?.takeIf { isSelected(it.identity) && it.durationMs > 0L } ?: run {
            showPlayerToast("画面准备好后可标记片头片尾")
            return
        }
        markerEditor = MarkerEditor(checkpoint.identity, player.playWhenReady)
        if (adPlayback.enabled && adPlayback.state.value.willResume) adPlayback.toggle()
        player.pause()
        val duration = checkpoint.identity.timeline?.toOriginalMs(checkpoint.durationMs) ?: checkpoint.durationMs
        commit(PlayerContract.Mutation.MarkerEditingChanged(true, duration))
        commit(PlayerContract.Mutation.ResumePositionChanged(null))
        publishProgress(force = true)
    }

    private fun endMarkerEditing(resume: Boolean = true) {
        if (resume && _uiState.value.markerSaving) return
        val editor = markerEditor ?: return
        markerEditor = null
        commit(PlayerContract.Mutation.MarkerEditingChanged(false))
        if (resume && editor.resume && screenStarted && activePlayback == editor.identity && isSelected(editor.identity) &&
            !castController.state.value.isCasting && !castController.state.value.isConnecting && _uiState.value.error == null) {
            if (adPlayback.enabled) adPlayback.playWhenPermitted() else player.play()
        }
    }

    private fun previewPlaybackMarker(originalPositionMs: Long) {
        val editor = markerEditor ?: return
        if (_uiState.value.markerSaving || !isSelected(editor.identity) || installedLocalPlayback() != editor.identity) return
        val original = originalPositionMs.coerceIn(0L, _uiState.value.markerDurationMs)
        seekPlaybackTo(editor.identity.timeline?.toPlaybackMs(original) ?: original)
    }

    private fun savePlaybackMarkerRange(startMs: Long, endMs: Long) {
        val editor = markerEditor ?: return
        val state = _uiState.value
        if (state.markerSaving || !isSelected(editor.identity) || installedLocalPlayback() != editor.identity ||
            player.playbackState != Media3Player.STATE_READY || adPlayback.state.value.holding || scrubbing.get()) return
        val updated = PlaybackMarkers.fromRange(startMs, endMs, state.markerDurationMs) ?: run {
            showPlayerToast("片头结束须早于片尾开始，且时间需在片内")
            return
        }
        val key = PlaybackMarkerKey(editor.identity.videoId, editor.identity.sourceKey)
        val policy = markerPolicy
        commit(PlayerContract.Mutation.MarkerSavingChanged(true))
        viewModelScope.launch {
            try {
                markerStore.put(key, updated)
                policy.onMarkersEdited()
                if (markerEditor == editor && isSelected(editor.identity)) {
                    commit(PlayerContract.Mutation.MarkerSavingChanged(false))
                    showPlayerToast(if (updated.isEmpty) "已清除片头片尾设定" else "已保存 · 应用于本片当前线路各集")
                    endMarkerEditing()
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (markerEditor == editor) showPlayerToast(error.message ?: "标记保存失败，请重试")
            } finally {
                if (activePlayback == editor.identity && isSelected(editor.identity)) commit(PlayerContract.Mutation.MarkerSavingChanged(false))
            }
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
                    val result = commitCast(deviceId, media, castIdentity)
                    ensurePlaybackRequest(requestId)
                    result.onSuccess {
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

    /** Called with castRequestMutex held; the renderer can confirm even after the caller cancels. */
    private suspend fun commitCast(deviceId: String, media: CastMedia, identity: PlaybackIdentity): Result<Unit> {
        val attempt = CastPlayback(CastSessionId(), identity)
        committingCast = attempt
        return try {
            playbackSessions.cast(identity.originUrl, deviceId, media.copy(sessionId = attempt.sessionId))
        } finally {
            val confirmed = castController.state.value
            if (confirmed.isCasting && confirmed.mediaSessionId === attempt.sessionId) {
                activeCast = attempt
                player.pause()
                presentEpisode(identity)
                startCastProgressUpdates()
            }
            committingCast = null
            attempt.finished.complete(Unit)
        }
    }

    private suspend fun restoreCastAfterHandoff(
        requestId: Long,
        handoff: CastPlayback,
        incumbent: PlaybackIdentity,
        previousState: CastState
    ) {
        val deviceId = previousState.connectedDevice?.id ?: return
        handoff.finished.await()
        ensurePlaybackRequest(requestId)
        // If the renderer never accepted the cancelled request, the incumbent is still intact.
        if (castController.state.value.mediaSessionId !== handoff.sessionId) return

        val position = previousState.currentPositionMs
        val original = incumbent.timeline?.toOriginalMs(position) ?: position
        val owner = Any()
        playbackSessions.retain(owner, incumbent.originUrl)
        try {
            val prepared = withContext(Dispatchers.IO) {
                hlsPlaybackGateway.prepare(incumbent.originUrl, HlsProxyTarget.Lan,
                    positionMs = position, originalPositionMs = original, downloadOnly = playCompletedDownloadLocally)
            }
            ensurePlaybackRequest(requestId)
            prepared.onSuccess { session ->
                castRequestMutex.withLock {
                    ensurePlaybackRequest(requestId)
                    if (castController.state.value.mediaSessionId !== handoff.sessionId) return@withLock
                    val media = CastMedia(
                        url = session.playbackUrl, title = incumbent.castTitle, subtitle = incumbent.sourceKey,
                        imageUrl = incumbent.videoPic, positionMs = session.timeline?.toPlaybackMs(original) ?: original,
                        durationMs = previousState.durationMs, playWhenReady = previousState.isPlaying
                    )
                    commitCast(deviceId, media, incumbent.copy(timeline = session.timeline)).onFailure {
                        emitEffect(PlayerContract.UiEffect.ShowMessage(it.message ?: "恢复投屏失败"))
                    }
                }
            }.onFailure {
                emitEffect(PlayerContract.UiEffect.ShowMessage(it.message ?: "恢复投屏失败"))
            }
        } finally {
            playbackSessions.release(owner)
        }
    }

    private fun castCurrentMediaIfNeeded() {
        val deviceId = _uiState.value.castState.connectedDevice?.id ?: return
        castToDevice(deviceId)
    }

    private fun seekCastTo(positionMs: Long, castState: CastState) {
        val duration = castState.durationMs.coerceAtLeast(0L)
        val target = if (duration > 0L) positionMs.coerceIn(0L, duration) else positionMs.coerceAtLeast(0L)
        viewModelScope.launch(Dispatchers.IO) {
            castController.seekTo(target, castState.mediaSessionId)
                .onFailure {
                    emitEffect(PlayerContract.UiEffect.ShowMessage(it.message ?: "投屏控制失败"))
                }
        }
    }

    private fun stopCasting() {
        val castState = castController.state.value
        val stoppedCast = castIdentity(castState)
        val state = _uiState.value
        val localStart = installedLocalPlayback()?.takeIf { isSelected(it, state) }?.let {
            val position = player.currentPosition.coerceAtLeast(0L)
            PlaybackStart(position, it.timeline?.toOriginalMs(position))
        }
        launchPlaybackRequest { requestId ->
            val result = withContext(Dispatchers.IO) {
                castController.stopCasting(castState.mediaSessionId)
            }
            ensurePlaybackRequest(requestId)
            result.onSuccess { remotePosition ->
                stopCastProgressUpdates()
                activeCast = null
                val episode = state.currentEpisode
                if (episode != null && state.selectedSourceKey != null) {
                    val position = remotePosition?.takeIf { stoppedCast?.let { identity -> isSelected(identity, state) } == true }
                    val start = position?.let { PlaybackStart(it, stoppedCast?.timeline?.toOriginalMs(it)) } ?: localStart
                    prepareEpisode(
                        sourceKey = state.selectedSourceKey,
                        episode = episode,
                        seekPositionMs = start?.positionMs ?: state.resumePositionMs,
                        originalPositionMs = start?.originalPositionMs,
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
    private fun captureCheckpoint(
        completed: Boolean = false,
        castState: CastState = castController.state.value
    ): PlaybackCheckpoint? {
        if (cleared) return null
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
            identity, (adPlayback.heldPositionMs ?: player.currentPosition).coerceAtLeast(0L),
            player.duration.coerceAtLeast(0L), completed
        )
    }

    private fun persistCheckpoint(checkpoint: PlaybackCheckpoint?) {
        if (checkpoint != null && checkpointWriter.enqueue(checkpoint)) shouldRefreshHomeOnExit = true
    }

    private fun castIdentity(state: CastState): PlaybackIdentity? {
        if (!state.isCasting) return null
        return activeCast?.takeIf { it.sessionId === state.mediaSessionId }?.identity
            ?: committingCast?.takeIf { it.sessionId === state.mediaSessionId }?.identity
    }

    private fun installedLocalPlayback(): PlaybackIdentity? = activePlayback?.takeIf {
        player.currentMediaItem?.mediaId == it.mediaId
    }

    private fun readyLocalPlayback(): PlaybackIdentity? =
        installedLocalPlayback()?.takeIf { player.playbackState == Media3Player.STATE_READY }

    private fun presentEpisode(identity: PlaybackIdentity?) {
        val presented = identity?.takeIf { it.videoId == _uiState.value.videoId }
            ?.let { PlayerContract.PresentedEpisode(it.sourceKey, it.episodeIndex) }
        commit(PlayerContract.Mutation.EpisodePresented(presented))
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
            is PlayerContract.Mutation.LoadSucceeded,
            is PlayerContract.Mutation.SourceSelected,
            is PlayerContract.Mutation.EpisodeSelected -> {
                if (!castController.state.value.isCasting) _progress.value = PlayerContract.ProgressUi()
                refreshMarkers()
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
        adPlayback.detach()
        adPlayback.captureFrame = null
        adPlayback.surfaceTimestamp = null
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
