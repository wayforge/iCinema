package com.icinema.pages.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.cast.CastSessionId
import com.icinema.data.network.NetworkStatus
import com.icinema.data.local.PlaybackMarkerStore
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.download.EpisodeDownloadRequest
import kotlinx.coroutines.CancellationException
import com.icinema.pages.player.core.PlaybackSessionCoordinator
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import com.icinema.pages.player.core.hls.HlsProxyTarget
import com.icinema.pages.widgets.EpisodeTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val bizPort: DetailBizPort,
    private val reducer: DetailReducer,
    private val castController: CastController,
    private val hlsPlaybackGateway: HlsPlaybackGateway,
    private val downloadManager: EpisodeDownloadManager,
    private val playbackSessions: PlaybackSessionCoordinator,
    private val network: NetworkStatus,
    private val markerStore: PlaybackMarkerStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailContract.UiState(isLoading = true, isOffline = !network.online.value))
    val uiState: StateFlow<DetailContract.UiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<DetailContract.UiEffect>()
    val uiEffect: Flow<DetailContract.UiEffect> = _uiEffect.receiveAsFlow()

    private var castDiscoveryJob: Job? = null
    private var loadJob: Job? = null
    private var castProgressJob: Job? = null
    private val castProgressMutex = Mutex()
    private var lastAdSnap: Pair<CastSessionId, Long>? = null
    private var castRequestJob: Job? = null
    private var castPrepareOwner: Any? = null
    private val markerWrites = mutableSetOf<PlaybackMarkerKey>()

    init {
        viewModelScope.launch { downloadManager.tasks.collect { commit(DetailContract.Mutation.DownloadsChanged(it)) } }
        viewModelScope.launch { markerStore.entries.collect { refreshMarkers() } }
        viewModelScope.launch {
            network.online.collectLatest { online ->
                val previous = _uiState.value
                commit(DetailContract.Mutation.NetworkChanged(!online))
                if (online && previous.isOffline) {
                    loadJob?.join()
                    _uiState.value.currentVideoId?.let(::loadVideo)
                }
            }
        }
        viewModelScope.launch {
            castController.state.collect { castState ->
                commit(DetailContract.Mutation.CastStateChanged(castState))
                if (castState.isCasting) {
                    startCastProgressLoop()
                } else {
                    castProgressJob?.cancel()
                    castProgressJob = null
                    lastAdSnap = null
                }
            }
        }
        viewModelScope.launch {
            hlsPlaybackGateway.hlsAdDetectedEvents.collect {
                refreshCastPlayback()
            }
        }
    }

    fun handleIntent(intent: DetailContract.UiIntent) {
        when (intent) {
            is DetailContract.UiIntent.SetPlaybackMarkersEnabled -> setPlaybackMarkersEnabled(intent.key, intent.enabled)
            is DetailContract.UiIntent.LoadVideo -> loadVideo(intent.videoId)
            DetailContract.UiIntent.RetryLoad -> retryLoad()
            DetailContract.UiIntent.RefreshPlayback -> refreshPlayback()
            is DetailContract.UiIntent.SelectPlaySource -> selectPlaySource(intent.source)
            is DetailContract.UiIntent.SelectRange -> selectRange(intent.range)
            is DetailContract.UiIntent.SelectEpisode -> selectEpisode(intent.episode)
            is DetailContract.UiIntent.OpenCastFlow -> openCastFlow(intent.sourceKey, intent.episodeIndex, intent.videoId)
            DetailContract.UiIntent.DismissCastFlow -> {
                dismissCastFlow()
            }

            DetailContract.UiIntent.RefreshCastDevices -> startCastDiscovery()
            is DetailContract.UiIntent.SelectCastDevice -> castToDevice(intent.deviceId)
            DetailContract.UiIntent.ToggleCastPlayPause -> toggleCastPlayPause()
            DetailContract.UiIntent.StopCasting -> stopCasting()
            DetailContract.UiIntent.ToggleFavorite -> toggleFavorite()
            DetailContract.UiIntent.ClearVideo -> clearVideo()
            is DetailContract.UiIntent.DownloadEpisode -> downloadEpisode(intent)
            is DetailContract.UiIntent.DownloadEpisodes -> downloadEpisodes(intent)
        }
    }

    private fun downloadEpisodes(intent: DetailContract.UiIntent.DownloadEpisodes) {
        val state = _uiState.value
        if (state.isBatchSubmitting || intent.episodes.isEmpty()) return
        val video = state.video?.takeIf { it.id == intent.videoId } ?: return
        if (state.selectedPlaySource != intent.sourceKey) return
        val source = video.playSources.firstOrNull { it.key == intent.sourceKey } ?: return
        if (intent.episodes.any { !it.isHls || it !in source.episodes }) return
        val requests = intent.episodes.distinctBy { it.index }.sortedBy { it.index }.map {
            EpisodeDownloadRequest(video.id, video.name, it.title.ifBlank { "第${it.index + 1}集" },
                it.index, source.key, it.url)
        }
        commit(DetailContract.Mutation.BatchSubmitting(true))
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { downloadManager.enqueueBatch(requests) }
                emitEffect(DetailContract.UiEffect.ShowMessage(
                    "已加入 ${result.added} 集，跳过 ${result.skipped} 集" +
                        if (result.failed > 0) "，失败 ${result.failed} 集" else ""))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emitEffect(DetailContract.UiEffect.ShowMessage("批量加入下载失败，请重试"))
            } finally {
                commit(DetailContract.Mutation.BatchSubmitting(false))
            }
        }
    }

    private fun downloadEpisode(intent: DetailContract.UiIntent.DownloadEpisode) {
        val state = _uiState.value
        val video = state.video ?: run {
            emitEffect(DetailContract.UiEffect.ShowMessage("视频未加载"))
            return
        }
        if (intent.videoId != null && intent.videoId != video.id) return
        val episodeIndex = intent.episodeIndex
        val sourceKey = intent.sourceKey ?: state.selectedPlaySource
            ?: video.playSources.firstOrNull()?.key
            ?: run {
                emitEffect(DetailContract.UiEffect.ShowMessage("无可用播放源"))
                return
            }
        val source = video.playSources.firstOrNull { it.key == sourceKey }
        val episode = source?.episodes?.firstOrNull { it.index == episodeIndex }
        if (episode == null) {
            emitEffect(DetailContract.UiEffect.ShowMessage("剧集不存在"))
            return
        }
        if (!episode.isHls) {
            emitEffect(DetailContract.UiEffect.ShowMessage("仅支持 HLS/m3u8 下载"))
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val target = EpisodeTarget(video.id, sourceKey, episodeIndex)
            if (findEpisode(target) != episode) return@launch
            downloadManager.enqueue(
                videoId = video.id,
                videoName = video.name,
                episodeTitle = episode.title.ifBlank { "第${episode.index + 1}集" },
                episodeIndex = episode.index,
                sourceKey = sourceKey,
                sourceUrl = episode.url
            ).onSuccess {
                if (findEpisode(target) == episode) {
                    emitEffect(DetailContract.UiEffect.ShowMessage("已加入下载：${episode.title.ifBlank { "第${episode.index + 1}集" }}"))
                }
            }.onFailure { error ->
                if (findEpisode(target) == episode) emitEffect(DetailContract.UiEffect.ShowMessage(error.message ?: "加入下载失败"))
            }
        }
    }

    private fun loadVideo(videoId: Long) {
        if (_uiState.value.currentVideoId != videoId) dismissCastFlow()
        loadJob?.cancel()
        commit(DetailContract.Mutation.LoadStarted(videoId))
        loadJob = viewModelScope.launch {
            val result = network.requestWhileOnline { bizPort.loadVideo(videoId) }
            if (!isActive) return@launch
            val video = result?.getOrNull()
            if (video != null) {
                showVideo(video, fromCache = false)
                return@launch
            }
            // Cached details are a fallback, not an intermediate network loading state.
            if (_uiState.value.video?.id != videoId) {
                bizPort.loadCachedVideo(videoId)?.let { showVideo(it, fromCache = true) }
            }
            if (!isActive) return@launch
            commit(DetailContract.Mutation.LoadFailed(videoId,
                if (result == null) "联网后会自动加载影片详情" else "暂时没有获取到影片详情"))
        }
    }

    private suspend fun showVideo(video: Video, fromCache: Boolean) {
        val isFavorite = bizPort.isFavorite(video.id).getOrDefault(false)
        val latestPlayback = bizPort.loadLatestPlayback(video.id).getOrNull()
        val state = _uiState.value
        if (state.currentVideoId != video.id || !currentCoroutineContext().isActive) return
        val pendingTarget = state.pendingCastTarget
        val oldPendingEpisode = pendingTarget?.let(::findEpisode)
        val selection = resolvePreferredSelection(video, latestPlayback)
        val replaceCachedFallback = !fromCache && state.showingSavedDetails && state.restoredByFallback
        val keepSelection = !replaceCachedFallback && state.video?.id == video.id && video.playSources.any { source ->
            source.key == state.selectedPlaySource && source.episodes.any { it.index == state.selectedEpisode }
        }
        commit(DetailContract.Mutation.LoadSucceeded(
            videoId = video.id,
            video = video,
            preferredSource = if (keepSelection) state.selectedPlaySource else selection.sourceKey,
            preferredEpisode = if (keepSelection) state.selectedEpisode else selection.episodeIndex,
            preferredRange = if (keepSelection) state.selectedRange else selection.rangeIndex,
            isFavorite = isFavorite,
            hasPlaybackHistory = latestPlayback != null,
            restoredByFallback = if (keepSelection) state.restoredByFallback else selection.restoredByFallback,
            fromCache = fromCache,
            playbackHistory = latestPlayback
        ))
        val pending = _uiState.value.pendingCastTarget
        if (pending != null && findEpisode(pending) != oldPendingEpisode) dismissCastFlow()
    }

    private fun retryLoad() {
        val videoId = _uiState.value.currentVideoId
        if (videoId == null) {
            emitEffect(DetailContract.UiEffect.ShowMessage("缺少视频标识，无法重试"))
            return
        }
        handleIntent(DetailContract.UiIntent.LoadVideo(videoId))
    }

    private fun refreshPlayback() {
        val video = _uiState.value.video ?: return
        viewModelScope.launch {
            val latest = bizPort.loadLatestPlayback(video.id).getOrElse { return@launch }
            if (_uiState.value.video != video) return@launch
            val selection = resolvePreferredSelection(video, latest)
            commit(DetailContract.Mutation.PlaybackRestored(
                sourceKey = selection.sourceKey,
                episodeIndex = selection.episodeIndex,
                rangeIndex = selection.rangeIndex,
                hasPlaybackHistory = latest != null,
                restoredByFallback = selection.restoredByFallback,
                playbackHistory = latest
            ))
        }
    }

    private fun selectPlaySource(source: String) {
        if (_uiState.value.selectedPlaySource != source) {
            commit(DetailContract.Mutation.PlaySourceChanged(source))
        }
    }

    private fun selectRange(range: Int) {
        if (_uiState.value.selectedRange != range) {
            commit(DetailContract.Mutation.RangeChanged(range))
        }
    }

    private fun selectEpisode(episode: Int) {
        val state = _uiState.value
        if (state.selectedEpisode != episode || state.restoredByFallback) {
            commit(DetailContract.Mutation.EpisodeChanged(episode))
        }
        val episodes = state.video?.playSources?.firstOrNull { it.key == state.selectedPlaySource }?.episodes.orEmpty()
        val range = detailEpisodeRangeIndex(episodes.indexOfFirst { it.index == episode }.coerceAtLeast(0), episodes.size)
        if (_uiState.value.selectedRange != range) {
            commit(DetailContract.Mutation.RangeChanged(range))
        }
    }

    private fun openCastFlow(sourceKey: String, episodeIndex: Int, videoId: Long?) {
        val video = _uiState.value.video
        if (videoId != null && videoId != video?.id) return
        val source = video?.playSources?.firstOrNull { it.key == sourceKey }
        val episode = source?.episodes?.firstOrNull { it.index == episodeIndex }
        if (episode == null || !episode.isHls) {
            emitEffect(DetailContract.UiEffect.ShowMessage("当前剧集暂不支持投屏，仅支持 HLS/m3u8"))
            return
        }
        dismissCastFlow()
        commit(
            DetailContract.Mutation.CastSheetChanged(
                visible = true,
                sourceKey = sourceKey,
                episodeIndex = episodeIndex,
                target = EpisodeTarget(video.id, sourceKey, episodeIndex)
            )
        )
        startCastDiscovery()
    }

    private fun dismissCastFlow() {
        castRequestJob?.cancel()
        castRequestJob = null
        castPrepareOwner?.let(playbackSessions::release)
        castPrepareOwner = null
        commit(DetailContract.Mutation.CastSheetChanged(visible = false))
    }

    private fun findEpisode(target: EpisodeTarget): PlayableEpisode? = _uiState.value.video
        ?.takeIf { it.id == target.videoId }?.playSources
        ?.firstOrNull { it.key == target.sourceKey }?.episodes
        ?.firstOrNull { it.index == target.episodeIndex }

    private fun startCastDiscovery() {
        if (castDiscoveryJob?.isActive == true) return
        castDiscoveryJob = viewModelScope.launch {
            castController.startDiscovery()
        }
    }

    private fun castToDevice(deviceId: String) {
        val target = _uiState.value.pendingCastTarget ?: return
        val video = _uiState.value.video ?: return
        val episode = findEpisode(target)?.takeIf { it.isHls } ?: return
        castRequestJob?.cancel()
        castPrepareOwner?.let(playbackSessions::release)
        val owner = Any()
        castPrepareOwner = owner
        castRequestJob = viewModelScope.launch {
            playbackSessions.retain(owner, episode.url)
            try {
                val media = buildCastMedia(video, episode, target.sourceKey)
                if (!isActive || !isCurrentCastRequest(owner, target, episode)) return@launch
                if (media == null) {
                    emitEffect(DetailContract.UiEffect.ShowMessage("片源准备失败或暂不支持投屏"))
                    return@launch
                }

                // The coordinator retains the origin through commit, even if this screen dismisses.
                playbackSessions.cast(episode.url, deviceId, media)
                    .onSuccess {
                        if (!isActive || !isCurrentCastRequest(owner, target, episode)) return@onSuccess
                        commit(DetailContract.Mutation.CastSheetChanged(visible = false))
                        emitEffect(DetailContract.UiEffect.ShowMessage("已开始投屏"))
                    }
                    .onFailure { error ->
                        if (isActive && isCurrentCastRequest(owner, target, episode)) {
                            emitEffect(DetailContract.UiEffect.ShowMessage(error.message ?: "投屏失败"))
                        }
                    }
            } finally {
                playbackSessions.release(owner)
                if (castPrepareOwner === owner) castPrepareOwner = null
            }
        }
    }

    private fun isCurrentCastRequest(owner: Any, target: EpisodeTarget, episode: PlayableEpisode): Boolean =
        castPrepareOwner === owner && _uiState.value.pendingCastTarget == target && findEpisode(target) == episode

    private fun toggleCastPlayPause() {
        viewModelScope.launch {
            val result = if (_uiState.value.castState.isPlaying) {
                castController.pause()
            } else {
                castController.play()
            }
            result.onFailure {
                emitEffect(DetailContract.UiEffect.ShowMessage(it.message ?: "投屏控制失败"))
            }
        }
    }

    private fun stopCasting() {
        dismissCastFlow()
        viewModelScope.launch {
            castController.stopCasting()
                .onSuccess {
                    emitEffect(DetailContract.UiEffect.ShowMessage("已断开投屏"))
                }
                .onFailure { error ->
                    emitEffect(DetailContract.UiEffect.ShowMessage(error.message ?: "断开投屏失败"))
                }
        }
    }

    private fun toggleFavorite() {
        val video = _uiState.value.video ?: return
        viewModelScope.launch {
            bizPort.toggleFavorite(video)
                .onSuccess { isFavorite ->
                    commit(DetailContract.Mutation.FavoriteChanged(isFavorite))
                    emitEffect(
                        DetailContract.UiEffect.ShowMessage(
                            if (isFavorite) "已加入收藏" else "已取消收藏"
                        )
                    )
                }
                .onFailure {
                    emitEffect(DetailContract.UiEffect.ShowMessage(it.message ?: "收藏操作失败"))
                }
        }
    }

    private fun clearVideo() {
        loadJob?.cancel()
        dismissCastFlow()
        commit(DetailContract.Mutation.VideoCleared)
    }

    private data class PreferredSelection(
        val sourceKey: String?,
        val episodeIndex: Int,
        val rangeIndex: Int,
        val restoredByFallback: Boolean
    )

    private fun resolvePreferredSelection(
        video: Video,
        latestPlayback: WatchHistoryItem?
    ): PreferredSelection {
        val playSources = video.playSources
        if (playSources.isEmpty()) {
            return PreferredSelection(sourceKey = null, episodeIndex = 0, rangeIndex = 0, restoredByFallback = false)
        }

        val defaultSource = playSources.firstOrNull { source ->
            source.episodes.any { it.isHls }
        } ?: playSources.first()
        val defaultEpisode = defaultSource.episodes.firstOrNull { it.isHls } ?: defaultSource.episodes.first()

        if (latestPlayback == null) {
            return PreferredSelection(
                sourceKey = defaultSource.key,
                episodeIndex = defaultEpisode.index,
                rangeIndex = 0,
                restoredByFallback = false
            )
        }

        val matchedSource = playSources.firstOrNull { it.key == latestPlayback.sourceKey }
            ?: return PreferredSelection(
                sourceKey = defaultSource.key,
                episodeIndex = defaultEpisode.index,
                rangeIndex = 0,
                restoredByFallback = true
            )

        val targetEpisode = matchedSource.episodes.firstOrNull { it.index == latestPlayback.episodeIndex }

        if (targetEpisode == null) {
            val fallbackEpisode = matchedSource.episodes.firstOrNull { it.isHls } ?: matchedSource.episodes.first()
            return PreferredSelection(
                sourceKey = matchedSource.key,
                episodeIndex = fallbackEpisode.index,
                rangeIndex = 0,
                restoredByFallback = true
            )
        }

        if (latestPlayback.completed) {
            val nextEpisode = matchedSource.episodes.firstOrNull { it.index > targetEpisode.index }
            if (nextEpisode != null) {
                return PreferredSelection(
                    sourceKey = matchedSource.key,
                    episodeIndex = nextEpisode.index,
                    rangeIndex = calculateRangeIndex(matchedSource.episodes.indexOf(nextEpisode), matchedSource.episodes.size),
                    restoredByFallback = false
                )
            }
        }

        return PreferredSelection(
            sourceKey = matchedSource.key,
            episodeIndex = targetEpisode.index,
            rangeIndex = calculateRangeIndex(matchedSource.episodes.indexOf(targetEpisode), matchedSource.episodes.size),
            restoredByFallback = false
        )
    }

    private fun calculateRangeIndex(episodeIndex: Int, totalEpisodes: Int): Int {
        return detailEpisodeRangeIndex(episodeIndex, totalEpisodes)
    }

    private fun currentEpisodeCount(state: DetailContract.UiState): Int {
        val video = state.video ?: return 0
        val sourceKey = state.selectedPlaySource
        val source = video.playSources.firstOrNull { it.key == sourceKey }
            ?: video.playSources.firstOrNull()
        return source?.episodes?.size ?: 0
    }

    private fun commit(mutation: DetailContract.Mutation) {
        _uiState.value = reducer.reduce(_uiState.value, mutation)
        when (mutation) {
            is DetailContract.Mutation.LoadStarted,
            is DetailContract.Mutation.LoadSucceeded,
            is DetailContract.Mutation.PlaySourceChanged,
            is DetailContract.Mutation.PlaybackRestored,
            DetailContract.Mutation.VideoCleared -> refreshMarkers()
            else -> Unit
        }
    }

    private fun currentMarkerKey(): PlaybackMarkerKey? {
        val state = _uiState.value
        val video = state.video ?: return null
        val source = video.playSources.firstOrNull { it.key == state.selectedPlaySource } ?: video.playSources.firstOrNull() ?: return null
        return PlaybackMarkerKey(video.id, source.key)
    }

    private fun refreshMarkers() {
        val key = currentMarkerKey()
        commit(DetailContract.Mutation.MarkersChanged(key?.let(markerStore::get) ?: PlaybackMarkers(), key in markerWrites))
    }

    private fun setPlaybackMarkersEnabled(key: PlaybackMarkerKey, enabled: Boolean) {
        if (key != currentMarkerKey() || !markerWrites.add(key)) return
        refreshMarkers()
        viewModelScope.launch {
            try {
                val previous = markerStore.get(key)
                if (previous.isEmpty) {
                    emitEffect(DetailContract.UiEffect.ShowToast("尚未设置，请在播放器「更多 → 片头片尾」中设置"))
                    return@launch
                }
                markerStore.put(key, previous.copy(introEnabled = enabled, outroEnabled = enabled))
                if (key == currentMarkerKey()) emitEffect(DetailContract.UiEffect.ShowToast(
                    if (enabled) "已启用片头片尾 · 仅本片当前线路" else "已停用片头片尾，保留时间设定"))
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                emitEffect(DetailContract.UiEffect.ShowToast(error.message ?: "设置保存失败，请重试"))
            } finally {
                markerWrites.remove(key)
                refreshMarkers()
            }
        }
    }

    private fun emitEffect(effect: DetailContract.UiEffect) {
        _uiEffect.trySend(effect)
    }

    private suspend fun buildCastMedia(video: Video, episode: PlayableEpisode, sourceKey: String): CastMedia? {
        if (!episode.isHls) return null
        val castUrl = withContext(Dispatchers.IO) {
            hlsPlaybackGateway.prepare(episode.url, HlsProxyTarget.Lan).getOrNull()?.playbackUrl
        } ?: return null

        return CastMedia(
            url = castUrl,
            title = buildCastTitle(video, episode),
            subtitle = sourceKey,
            imageUrl = video.picThumb?.takeIf { it.isNotBlank() }
                ?: video.pic.takeIf { it.isNotBlank() }
                ?: ""
        )
    }

    private fun buildCastTitle(video: Video, episode: PlayableEpisode): String {
        return listOf(
            video.name.takeIf { it.isNotBlank() },
            episode.title.takeIf { it.isNotBlank() }
        ).filterNotNull()
            .joinToString(" - ")
            .ifBlank { "iCinema" }
    }

    private fun startCastProgressLoop() {
        if (castProgressJob?.isActive == true) return
        castProgressJob = viewModelScope.launch {
            while (isActive && castController.state.value.isCasting) {
                refreshCastPlayback()
                delay(1_000L)
            }
        }
    }

    private suspend fun refreshCastPlayback() = castProgressMutex.withLock {
        val before = castController.state.value
        if (!before.isCasting) return@withLock
        val session = playbackSessions.activeCastSession()
        if (castController.refreshPlaybackPosition().isFailure) return@withLock
        if (!currentCoroutineContext().isActive || session == null) return@withLock

        val current = castController.state.value
        if (current.mediaSessionId !== before.mediaSessionId || playbackSessions.activeCastSession() !== session) {
            return@withLock
        }
        val positionMs = current.currentPositionMs
        val snapped = hlsPlaybackGateway.snapOutOfAd(session.origin, positionMs)
        if (snapped == positionMs) {
            lastAdSnap = null
            return@withLock
        }
        val snap = session.id to snapped
        if (lastAdSnap != snap && castController.seekTo(snapped, current.mediaSessionId).isSuccess) {
            lastAdSnap = snap
        }
    }

    override fun onCleared() {
        castRequestJob?.cancel()
        castPrepareOwner?.let(playbackSessions::release)
        castDiscoveryJob?.cancel()
        castProgressJob?.cancel()
        super.onCleared()
    }
}
