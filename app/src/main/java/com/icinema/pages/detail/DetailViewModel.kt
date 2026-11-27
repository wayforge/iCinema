package com.icinema.pages.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import com.icinema.pages.player.core.hls.HlsProxyTarget
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    private val downloadManager: EpisodeDownloadManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(DetailContract.UiState())
    val uiState: StateFlow<DetailContract.UiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<DetailContract.UiEffect>()
    val uiEffect: Flow<DetailContract.UiEffect> = _uiEffect.receiveAsFlow()

    private var castDiscoveryJob: Job? = null
    private var castSkipJob: Job? = null
    private var lastAdSnapTargetMs: Long? = null

    init {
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
            is DetailContract.UiIntent.SelectPlaySource -> selectPlaySource(intent.source)
            is DetailContract.UiIntent.SelectRange -> selectRange(intent.range)
            is DetailContract.UiIntent.SelectEpisode -> selectEpisode(intent.episode)
            is DetailContract.UiIntent.OpenCastFlow -> openCastFlow(intent.sourceKey, intent.episodeIndex)
            DetailContract.UiIntent.DismissCastFlow -> {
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
            ?: source?.episodes?.getOrNull(episodeIndex)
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
        viewModelScope.launch {
            commit(DetailContract.Mutation.LoadStarted(videoId))
            bizPort.loadVideo(videoId)
                .onSuccess { video ->
                    val isFavorite = bizPort.isFavorite(videoId).getOrDefault(false)
                    val latestPlayback = bizPort.loadLatestPlayback(videoId).getOrNull()
                    val selection = resolvePreferredSelection(video, latestPlayback)
                    commit(
                        DetailContract.Mutation.LoadSucceeded(
                            videoId = videoId,
                            video = video,
                            preferredSource = selection.sourceKey,
                            preferredEpisode = selection.episodeIndex,
                            preferredRange = selection.rangeIndex,
                            isFavorite = isFavorite,
                            hasPlaybackHistory = latestPlayback != null,
                            restoredByFallback = selection.restoredByFallback
                        )
                    )
                }
                .onFailure { exception ->
                    val message = exception.message ?: "详情加载失败"
                    commit(DetailContract.Mutation.LoadFailed(videoId, message))
                    emitEffect(DetailContract.UiEffect.ShowMessage(message))
                }
        }
    }

    private fun retryLoad() {
        val videoId = _uiState.value.currentVideoId
        if (videoId == null) {
            emitEffect(DetailContract.UiEffect.ShowMessage("缺少视频标识，无法重试"))
            return
        }
        handleIntent(DetailContract.UiIntent.LoadVideo(videoId))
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
        val total = currentEpisodeCount(state)
        val range = detailEpisodeRangeIndex(episode, total)
        if (_uiState.value.selectedRange != range) {
            commit(DetailContract.Mutation.RangeChanged(range))
        }
    }

    private fun openCastFlow(sourceKey: String, episodeIndex: Int) {
        val video = _uiState.value.video
        val source = video?.playSources?.firstOrNull { it.key == sourceKey }
        val episode = source?.episodes?.firstOrNull { it.index == episodeIndex }
            ?: source?.episodes?.getOrNull(episodeIndex)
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
        // Register download task + warm cache while user picks a device.
        viewModelScope.launch(Dispatchers.IO) {
            val video = _uiState.value.video
            if (video != null) {
                downloadManager.ensureForPlayback(
                    videoId = video.id,
                    videoName = video.name,
                    episodeTitle = episode.title.ifBlank { "第${episode.index + 1}集" },
                    episodeIndex = episode.index,
                    sourceKey = sourceKey,
                    sourceUrl = episode.url
                )
            }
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

            castController.cast(deviceId, media)
                .onSuccess {
                    commit(DetailContract.Mutation.CastSheetChanged(visible = false))
                    emitEffect(DetailContract.UiEffect.ShowMessage("已开始投屏"))
                }
                .onFailure { error ->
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
            // Pause download tied to the cast episode when cast ends (no local player).
            val state = _uiState.value
            val sourceKey = state.pendingCastSourceKey ?: state.selectedPlaySource
            val episodeIndex = state.pendingCastEpisodeIndex ?: state.selectedEpisode
            val episodeUrl = state.video
                ?.playSources
                ?.firstOrNull { it.key == sourceKey }
                ?.episodes
                ?.let { eps ->
                    eps.firstOrNull { it.index == episodeIndex } ?: eps.getOrNull(episodeIndex)
                }
                ?.url
            episodeUrl?.let { downloadManager.pauseBySourceUrl(it) }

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
                rangeIndex = calculateRangeIndex(defaultEpisode.index, defaultSource.episodes.size),
                restoredByFallback = false
            )
        }

        val matchedSource = playSources.firstOrNull { it.key == latestPlayback.sourceKey }
            ?: return PreferredSelection(
                sourceKey = defaultSource.key,
                episodeIndex = defaultEpisode.index,
                rangeIndex = calculateRangeIndex(defaultEpisode.index, defaultSource.episodes.size),
                restoredByFallback = true
            )

        val targetEpisode = matchedSource.episodes.firstOrNull { it.index == latestPlayback.episodeIndex }

        if (targetEpisode == null) {
            val fallbackEpisode = matchedSource.episodes.firstOrNull { it.isHls } ?: matchedSource.episodes.first()
            return PreferredSelection(
                sourceKey = matchedSource.key,
                episodeIndex = fallbackEpisode.index,
                rangeIndex = calculateRangeIndex(fallbackEpisode.index, matchedSource.episodes.size),
                restoredByFallback = true
            )
        }

        if (latestPlayback.completed) {
            val nextEpisode = matchedSource.episodes.getOrNull(targetEpisode.index + 1)
            if (nextEpisode != null) {
                return PreferredSelection(
                    sourceKey = matchedSource.key,
                    episodeIndex = nextEpisode.index,
                    rangeIndex = calculateRangeIndex(nextEpisode.index, matchedSource.episodes.size),
                    restoredByFallback = false
                )
            }
        }

        return PreferredSelection(
            sourceKey = matchedSource.key,
            episodeIndex = targetEpisode.index,
            rangeIndex = calculateRangeIndex(targetEpisode.index, matchedSource.episodes.size),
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
            ?: source.episodes.getOrNull(episodeIndex)
            ?: return null
        if (!episode.isHls) return null
        val castUrl = withContext(Dispatchers.IO) {
            downloadManager.ensureForPlayback(
                videoId = video.id,
                videoName = video.name,
                episodeTitle = episode.title.ifBlank { "第${episode.index + 1}集" },
                episodeIndex = episode.index,
                sourceKey = sourceKey,
                sourceUrl = episode.url
            )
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
                eps.firstOrNull { it.index == episodeIndex } ?: eps.getOrNull(episodeIndex)
            }
            ?.url
    }

    override fun onCleared() {
        castDiscoveryJob?.cancel()
        castSkipJob?.cancel()
        super.onCleared()
    }
}
