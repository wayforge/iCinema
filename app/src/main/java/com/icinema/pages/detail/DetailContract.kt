package com.icinema.pages.detail

import com.icinema.cast.CastState
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.DownloadTask
import com.icinema.pages.widgets.EpisodeTarget

object DetailContract {
    data class UiState(
        val currentVideoId: Long? = null,
        val isLoading: Boolean = false,
        val video: Video? = null,
        val error: String? = null,
        val selectedPlaySource: String? = null,
        val selectedEpisode: Int = 0,
        val selectedRange: Int = 0,
        val isFavorite: Boolean = false,
        val hasPlaybackHistory: Boolean = false,
        val playbackHistory: WatchHistoryItem? = null,
        val restoredByFallback: Boolean = false,
        val castState: CastState = CastState(),
        val isCastSheetVisible: Boolean = false,
        val pendingCastSourceKey: String? = null,
        val pendingCastEpisodeIndex: Int? = null,
        val pendingCastTarget: EpisodeTarget? = null,
        val isOffline: Boolean = false,
        val showingSavedDetails: Boolean = false,
        val playbackMarkers: PlaybackMarkers = PlaybackMarkers(),
        val markerSaving: Boolean = false,
        val downloadTasks: List<DownloadTask> = emptyList(),
        val isBatchSubmitting: Boolean = false
    )

    sealed interface UiIntent {
        data class SetPlaybackMarkersEnabled(val key: PlaybackMarkerKey, val enabled: Boolean) : UiIntent
        data class LoadVideo(val videoId: Long) : UiIntent
        data object RetryLoad : UiIntent
        data object RefreshPlayback : UiIntent
        data class SelectPlaySource(val source: String) : UiIntent
        data class SelectRange(val range: Int) : UiIntent
        data class SelectEpisode(val episode: Int) : UiIntent
        data class OpenCastFlow(
            val sourceKey: String,
            val episodeIndex: Int,
            val videoId: Long? = null
        ) : UiIntent

        data object DismissCastFlow : UiIntent
        data object RefreshCastDevices : UiIntent
        data class SelectCastDevice(val deviceId: String) : UiIntent
        data object ToggleCastPlayPause : UiIntent
        data object StopCasting : UiIntent
        data object ToggleFavorite : UiIntent
        data object ClearVideo : UiIntent
        data class DownloadEpisode(val episodeIndex: Int, val sourceKey: String? = null, val videoId: Long? = null) : UiIntent
        data class DownloadEpisodes(val videoId: Long, val sourceKey: String, val episodes: List<PlayableEpisode>) : UiIntent
    }

    sealed interface UiEffect {
        data class ShowToast(val message: String) : UiEffect
        data class ShowMessage(val message: String) : UiEffect
    }

    sealed interface Mutation {
        data class DownloadsChanged(val tasks: List<DownloadTask>) : Mutation
        data class BatchSubmitting(val submitting: Boolean) : Mutation
        data class MarkersChanged(val markers: PlaybackMarkers, val saving: Boolean) : Mutation
        data class LoadStarted(val videoId: Long) : Mutation
        data class LoadSucceeded(
            val videoId: Long,
            val video: Video,
            val preferredSource: String?,
            val preferredEpisode: Int,
            val preferredRange: Int,
            val isFavorite: Boolean,
            val hasPlaybackHistory: Boolean,
            val restoredByFallback: Boolean,
            val fromCache: Boolean = false,
            val playbackHistory: WatchHistoryItem? = null
        ) : Mutation

        data class LoadFailed(
            val videoId: Long,
            val message: String
        ) : Mutation
        data class NetworkChanged(val isOffline: Boolean) : Mutation

        data class PlaySourceChanged(val source: String) : Mutation
        data class RangeChanged(val range: Int) : Mutation
        data class EpisodeChanged(val episode: Int) : Mutation
        data class PlaybackRestored(
            val sourceKey: String?,
            val episodeIndex: Int,
            val rangeIndex: Int,
            val hasPlaybackHistory: Boolean,
            val restoredByFallback: Boolean,
            val playbackHistory: WatchHistoryItem? = null
        ) : Mutation
        data class CastSheetChanged(
            val visible: Boolean,
            val sourceKey: String? = null,
            val episodeIndex: Int? = null,
            val target: EpisodeTarget? = null
        ) : Mutation

        data class CastStateChanged(val castState: CastState) : Mutation
        data class FavoriteChanged(val isFavorite: Boolean) : Mutation
        data object VideoCleared : Mutation
    }
}
