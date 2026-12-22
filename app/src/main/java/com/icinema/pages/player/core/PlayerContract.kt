package com.icinema.pages.player

import com.icinema.domain.model.PlaySource
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.cast.CastState
import android.graphics.Bitmap
import com.icinema.pages.player.core.AdPlaybackState

private const val DEFAULT_PLAYBACK_SPEED = 1.0f

object PlayerContract {
    enum class SheetMode {
        Episodes,
        CastDevices
    }

    enum class DownloadRepair { Needed, Queued, Downloading, Failed, Ready }

    data class PresentedEpisode(val sourceKey: String, val index: Int)

    /** High-frequency playback clock — subscribe only where the scrubber/time labels need it. */
    data class ProgressUi(
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val bufferedPositionMs: Long = 0L
    )

    data class UiState(
        val videoId: Long? = null,
        val video: Video? = null,
        val playSources: List<PlaySource> = emptyList(),
        val selectedSourceKey: String? = null,
        val selectedEpisodeIndex: Int = 0,
        val currentEpisode: PlayableEpisode? = null,
        val isLoading: Boolean = false,
        val isPreparing: Boolean = false,
        val isBuffering: Boolean = false,
        val isPlaying: Boolean = false,
        val currentPositionMs: Long = 0,
        val durationMs: Long = 0,
        val bufferedPositionMs: Long = 0,
        val controlsVisible: Boolean = true,
        val error: String? = null,
        val errorDetail: String? = null,
        val canPlayNext: Boolean = false,
        val cacheEnabled: Boolean = true,
        val isFullscreen: Boolean = true,
        val resumePositionMs: Long? = null,
        val activeSheetMode: SheetMode? = null,
        val playbackSpeed: Float = DEFAULT_PLAYBACK_SPEED,
        val autoPlayNextEnabled: Boolean = true,
        val gestureSeekEnabled: Boolean = true,
        val castState: CastState = CastState(),
        /** In-player center toast (e.g. ad skip); cleared by DismissPlayerToast. */
        val playerToast: String? = null,
        val playerToastToken: Long = 0L,
        val isOffline: Boolean = false,
        val downloadRepair: DownloadRepair? = null,
        val presentedEpisode: PresentedEpisode? = null,
        val adPlayback: AdPlaybackState = AdPlaybackState(),
        val playbackMarkers: PlaybackMarkers = PlaybackMarkers(),
        val markerEditing: Boolean = false,
        val markerSaving: Boolean = false,
        val markerDurationMs: Long = 0L
    ) {
        val downloadNeedsRepair: Boolean get() = downloadRepair != null
    }

    sealed interface UiIntent {
        data class Load(
            val videoId: Long,
            val sourceKey: String?,
            val episodeIndex: Int,
            val downloadTaskId: Long? = null
        ) : UiIntent

        data object TogglePlayPause : UiIntent
        data class SeekTo(val positionMs: Long) : UiIntent
        data object SeekForward : UiIntent
        data object SeekBackward : UiIntent
        data class SelectSource(val sourceKey: String) : UiIntent
        data class SelectEpisode(val episodeIndex: Int, val sourceKey: String? = null, val videoId: Long? = null) : UiIntent
        data object PlayNext : UiIntent
        data object PlayPrevious : UiIntent
        data object Retry : UiIntent
        data object RepairDownload : UiIntent
        data object ToggleControls : UiIntent
        data class SetControlsVisible(val visible: Boolean) : UiIntent
        data class OpenSheet(val mode: SheetMode) : UiIntent
        data object DismissSheet : UiIntent
        data object EnterFullscreen : UiIntent
        data object ExitFullscreen : UiIntent
        data object AcceptResume : UiIntent
        data object RestartFromBeginning : UiIntent
        data class SetPlaybackSpeed(val speed: Float) : UiIntent
        data object ToggleAutoPlayNext : UiIntent
        data object ToggleGestureSeek : UiIntent
        data object MarkCurrentSegmentAsAd : UiIntent
        data object BeginMarkerEditing : UiIntent
        data object EndMarkerEditing : UiIntent
        data class PreviewPlaybackMarker(val originalPositionMs: Long) : UiIntent
        data class SavePlaybackMarkerRange(val startMs: Long, val endMs: Long) : UiIntent
        data class GestureSeek(val deltaMs: Long) : UiIntent
        data object OpenCastFlow : UiIntent
        data object RefreshCastDevices : UiIntent
        data class SelectCastDevice(val deviceId: String) : UiIntent
        data object StopCasting : UiIntent
        data object OnLifecycleStart : UiIntent
        data object OnLifecycleStop : UiIntent
        data object DismissPlayerToast : UiIntent
        data object ScrubStarted : UiIntent
        data object ScrubEnded : UiIntent
        data class FrameCaptureAvailable(val capture: (() -> Bitmap?)?, val timestamp: (() -> Long)?) : UiIntent
        data object RetryAdPreparation : UiIntent
    }

    sealed interface UiEffect {
        data class ShowMessage(val message: String) : UiEffect
    }

    sealed interface Mutation {
        data class MarkersChanged(val markers: PlaybackMarkers) : Mutation
        data class MarkerEditingChanged(val editing: Boolean, val durationMs: Long = 0L) : Mutation
        data class MarkerSavingChanged(val saving: Boolean) : Mutation
        data class EpisodePresented(val episode: PresentedEpisode?) : Mutation
        data class PreparationChanged(val preparing: Boolean) : Mutation
        data class LoadStarted(
            val videoId: Long,
            val sourceKey: String?,
            val episodeIndex: Int
        ) : Mutation

        data class LoadSucceeded(
            val videoId: Long,
            val video: Video,
            val playSources: List<PlaySource>,
            val sourceKey: String,
            val episodeIndex: Int,
            val currentEpisode: PlayableEpisode,
            val resumePositionMs: Long?
        ) : Mutation

        data class LoadFailed(val message: String) : Mutation
        data class NetworkChanged(val isOffline: Boolean) : Mutation
        data class SourceSelected(
            val sourceKey: String,
            val episodeIndex: Int,
            val currentEpisode: PlayableEpisode,
            val canPlayNext: Boolean
        ) : Mutation

        data class EpisodeSelected(
            val episodeIndex: Int,
            val currentEpisode: PlayableEpisode,
            val canPlayNext: Boolean
        ) : Mutation

        data class PlaybackChanged(
            val isPlaying: Boolean,
            val isBuffering: Boolean
        ) : Mutation

        data class PositionChanged(
            val currentPositionMs: Long,
            val durationMs: Long,
            val bufferedPositionMs: Long
        ) : Mutation

        data class ControlsVisibilityChanged(val visible: Boolean) : Mutation
        data class SheetModeChanged(val mode: SheetMode?) : Mutation
        data class FullscreenChanged(val isFullscreen: Boolean) : Mutation
        data class ErrorChanged(
            val message: String?,
            val detail: String? = null
        ) : Mutation
        data class DownloadRepairChanged(val repair: DownloadRepair?) : Mutation
        data class ResumePositionChanged(val positionMs: Long?) : Mutation
        data class SettingsLoaded(
            val playbackSpeed: Float,
            val autoPlayNextEnabled: Boolean,
            val gestureSeekEnabled: Boolean
        ) : Mutation
        data class PlaybackSpeedChanged(val speed: Float) : Mutation
        data class AutoPlayNextChanged(val enabled: Boolean) : Mutation
        data class GestureSeekChanged(val enabled: Boolean) : Mutation
        data class CastStateChanged(val castState: CastState) : Mutation
        data class PlayerToastChanged(val message: String?) : Mutation
    }
}
