package com.icinema.pages.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.data.network.NetworkStatus
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.core.PlaybackSessionCoordinator
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import com.icinema.pages.player.core.hls.HlsProxyTarget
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
import kotlinx.coroutines.withContext

@HiltViewModel
class DetailViewModel @Inject constructor(
    private val bizPort: DetailBizPort,
    private val reducer: DetailReducer,
    private val castController: CastController,
    private val hlsPlaybackGateway: HlsPlaybackGateway,
    private val downloadManager: EpisodeDownloadManager,
    private val playbackSessions: PlaybackSessionCoordinator,
    private val network: NetworkStatus
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailContract.UiState(isOffline = !network.online.value))
    val uiState: StateFlow<DetailContract.UiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<DetailContract.UiEffect>()
    val uiEffect: Flow<DetailContract.UiEffect> = _uiEffect.receiveAsFlow()

    private var castDiscoveryJob: Job? = null
    private var loadJob: Job? = null
    private var castSkipJob: Job? = null
    private var lastAdSnapTargetMs: Long? = null

    init {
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
                    startCastSkipLoop()
                } else {
                    castSkipJob?.cancel()
                    lastAdSnapTargetMs = null
                }
            }
        }
        viewModelScope.launch {
            hlsPlaybackGateway.hlsAdDetectedEvents.collect {
                snapCastOutOfAd()
            }
        }
    }

    fun handleIntent(intent: DetailContract.UiIntent) {
        when (intent) {
            is DetailContract.UiIntent.LoadVideo -> loadVideo(intent.videoId)
            DetailContract.UiIntent.RetryLoad -> retryLoad()
            DetailContract.UiIntent.RefreshPlayback -> refreshPlayback()
            is DetailContract.UiIntent.SelectPlaySource -> selectPlaySource(intent.source)
            is DetailContract.UiIntent.SelectRange -> selectRange(intent.range)
            is DetailContract.UiIntent.SelectEpisode -> selectEpisode(intent.episode)
            is DetailContract.UiIntent.OpenCastFlow -> openCastFlow(intent.sourceKey, intent.episodeIndex)
            DetailContract.UiIntent.DismissCastFlow -> {
                playbackSessions.release(this)
                commit(DetailContract.Mutation.CastSheetChanged(visible = false))
            }

            DetailContract.UiIntent.RefreshCastDevices -> startCastDiscovery()
            is DetailContract.UiIntent.SelectCastDevice -> castToDevice(intent.deviceId)
            DetailContract.UiIntent.ToggleCastPlayPause -> toggleCastPlayPause()
            DetailContract.UiIntent.StopCasting -> stopCasting()
            DetailContract.UiIntent.ToggleFavorite -> toggleFavorite()
            DetailContract.UiIntent.ClearVideo -> clearVideo()
            is DetailContract.UiIntent.DownloadEpisode -> downloadEpisode(intent.episodeIndex)
        }
    }

    private fun downloadEpisode(episodeIndex: Int) {
        val state = _uiState.value
        val video = state.video ?: run {
            emitEffect(DetailContract.UiEffect.ShowMessage("视频未加载"))
            return
        }
        val sourceKey = state.selectedPlaySource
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
            downloadManager.enqueue(
                videoId = video.id,
                videoName = video.name,
                episodeTitle = episode.title.ifBlank { "第${episode.index + 1}集" },
                episodeIndex = episode.index,
                sourceKey = sourceKey,
                sourceUrl = episode.url
            ).onSuccess {
                emitEffect(DetailContract.UiEffect.ShowMessage("已加入下载：${episode.title.ifBlank { "第${episode.index + 1}集" }}"))
            }.onFailure { error ->
                emitEffect(DetailContract.UiEffect.ShowMessage(error.message ?: "加入下载失败"))
            }
        }
    }

    private fun loadVideo(videoId: Long) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            commit(DetailContract.Mutation.LoadStarted(videoId))
            if (_uiState.value.video?.id != videoId) {
                bizPort.loadCachedVideo(videoId)?.let { showVideo(it, fromCache = true) }
            }
            val result = network.requestWhileOnline { bizPort.loadVideo(videoId) }
            if (result == null) {
                commit(DetailContract.Mutation.LoadFailed(videoId, "联网后会自动加载影片详情"))
                return@launch
            }
            result
                .onSuccess { if (isActive) showVideo(it, fromCache = false) }
                .onFailure {
                    if (isActive) commit(DetailContract.Mutation.LoadFailed(videoId, "暂时没有获取到影片详情"))
                }
        }
    }

    private suspend fun showVideo(video: Video, fromCache: Boolean) {
        val isFavorite = bizPort.isFavorite(video.id).getOrDefault(false)
        val latestPlayback = bizPort.loadLatestPlayback(video.id).getOrNull()
        val state = _uiState.value
        if (state.currentVideoId != video.id || !currentCoroutineContext().isActive) return
        val selection = resolvePreferredSelection(video, latestPlayback)
        val keepSelection = state.video?.id == video.id && video.playSources.any { source ->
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
            fromCache = fromCache
        ))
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
            if (_uiState.value.video?.id != video.id) return@launch
            val selection = resolvePreferredSelection(video, latest)
            commit(DetailContract.Mutation.PlaybackRestored(
                sourceKey = selection.sourceKey,
                episodeIndex = selection.episodeIndex,
                rangeIndex = selection.rangeIndex,
                hasPlaybackHistory = latest != null,
                restoredByFallback = selection.restoredByFallback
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
        if (state.selectedEpisode != episode) {
            commit(DetailContract.Mutation.EpisodeChanged(episode))
        }
        val episodes = state.video?.playSources?.firstOrNull { it.key == state.selectedPlaySource }?.episodes.orEmpty()
        val range = detailEpisodeRangeIndex(episodes.indexOfFirst { it.index == episode }.coerceAtLeast(0), episodes.size)
        if (_uiState.value.selectedRange != range) {
            commit(DetailContract.Mutation.RangeChanged(range))
        }
    }

    private fun openCastFlow(sourceKey: String, episodeIndex: Int) {
        val video = _uiState.value.video
        val source = video?.playSources?.firstOrNull { it.key == sourceKey }
        val episode = source?.episodes?.firstOrNull { it.index == episodeIndex }
        if (episode == null || !episode.isHls) {
            emitEffect(DetailContract.UiEffect.ShowMessage("当前剧集暂不支持投屏，仅支持 HLS/m3u8"))
            return
        }
        if (_uiState.value.selectedPlaySource != sourceKey) {
            commit(DetailContract.Mutation.PlaySourceChanged(sourceKey))
        }
        selectEpisode(episodeIndex)
        commit(
            DetailContract.Mutation.CastSheetChanged(
                visible = true,
                sourceKey = sourceKey,
                episodeIndex = episodeIndex
            )
        )
        startCastDiscovery()
        playbackSessions.retain(this, episode.url)
        // Warm the shared playback cache without changing offline download tasks.
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { hlsPlaybackGateway.prepare(episode.url, HlsProxyTarget.Lan) }
        }
    }

    private fun startCastDiscovery() {
        if (castDiscoveryJob?.isActive == true) return
        castDiscoveryJob = viewModelScope.launch {
            castController.startDiscovery()
        }
    }

    private fun castToDevice(deviceId: String) {
        viewModelScope.launch {
            val state = _uiState.value
            val sourceKey = state.pendingCastSourceKey ?: state.selectedPlaySource
            val episodeIndex = state.pendingCastEpisodeIndex ?: state.selectedEpisode
            val media = if (sourceKey != null) {
                buildCastMedia(sourceKey, episodeIndex)
            } else {
                null
            }
            if (media == null) {
                emitEffect(DetailContract.UiEffect.ShowMessage("片源准备失败或暂不支持投屏"))
                return@launch
            }

            val origin = state.video?.playSources?.firstOrNull { it.key == sourceKey }
                ?.episodes?.firstOrNull { it.index == episodeIndex }?.url ?: return@launch
            playbackSessions.cast(origin, deviceId, media)
                .onSuccess {
                    playbackSessions.release(this@DetailViewModel)
                    commit(DetailContract.Mutation.CastSheetChanged(visible = false))
                    emitEffect(DetailContract.UiEffect.ShowMessage("已开始投屏"))
                }
                .onFailure { error ->
                    playbackSessions.release(this@DetailViewModel)
                    emitEffect(DetailContract.UiEffect.ShowMessage(error.message ?: "投屏失败"))
                }
        }
    }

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
        viewModelScope.launch {
            castController.stopCasting()
                .onSuccess {
                    commit(DetailContract.Mutation.CastSheetChanged(visible = false))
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
        playbackSessions.release(this)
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
    }

    private fun emitEffect(effect: DetailContract.UiEffect) {
        _uiEffect.trySend(effect)
    }

    private suspend fun buildCastMedia(sourceKey: String, episodeIndex: Int): CastMedia? {
        val video = _uiState.value.video ?: return null
        val source = video.playSources.firstOrNull { it.key == sourceKey } ?: return null
        val episode = source.episodes.firstOrNull { it.index == episodeIndex }
            ?: return null
        if (!episode.isHls) return null
        val castUrl = withContext(Dispatchers.IO) {
            hlsPlaybackGateway.prepare(episode.url, HlsProxyTarget.Lan).getOrNull()?.playbackUrl
        } ?: return null

        return CastMedia(
            url = castUrl,
            title = buildCastTitle(video, episode),
            subtitle = source.key,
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

    private fun startCastSkipLoop() {
        if (castSkipJob?.isActive == true) return
        castSkipJob = viewModelScope.launch {
            while (isActive && _uiState.value.castState.isCasting) {
                snapCastOutOfAd()
                delay(1_000L)
            }
        }
    }

    private suspend fun snapCastOutOfAd() {
        if (!_uiState.value.castState.isCasting) return
        val episodeUrl = currentCastEpisodeUrl() ?: return
        castController.refreshPlaybackPosition()
        val positionMs = castController.state.value.currentPositionMs
        val snapped = hlsPlaybackGateway.snapOutOfAd(episodeUrl, positionMs)
        if (snapped == positionMs) {
            lastAdSnapTargetMs = null
            return
        }
        if (lastAdSnapTargetMs == snapped) return
        lastAdSnapTargetMs = snapped
        castController.seekTo(snapped)
    }

    private fun currentCastEpisodeUrl(): String? {
        val state = _uiState.value
        val sourceKey = state.pendingCastSourceKey ?: state.selectedPlaySource
        val episodeIndex = state.pendingCastEpisodeIndex ?: state.selectedEpisode
        return state.video
            ?.playSources
            ?.firstOrNull { it.key == sourceKey }
            ?.episodes
            ?.let { eps ->
                eps.firstOrNull { it.index == episodeIndex }
            }
            ?.url
    }

    override fun onCleared() {
        playbackSessions.release(this)
        castDiscoveryJob?.cancel()
        castSkipJob?.cancel()
        super.onCleared()
    }
}
