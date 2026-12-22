package com.icinema.pages.player

import javax.inject.Inject
import com.icinema.domain.model.PlaybackMarkers

class PlayerReducer @Inject constructor() {
    fun reduce(
        current: PlayerContract.UiState,
        mutation: PlayerContract.Mutation
    ): PlayerContract.UiState {
        return when (mutation) {
            is PlayerContract.Mutation.MarkersChanged -> current.copy(playbackMarkers = mutation.markers)
            is PlayerContract.Mutation.MarkerEditingChanged -> current.copy(
                markerEditing = mutation.editing,
                controlsVisible = if (mutation.editing) true else current.controlsVisible,
                markerDurationMs = if (mutation.editing) mutation.durationMs else 0L
            )
            is PlayerContract.Mutation.MarkerSavingChanged -> current.copy(markerSaving = mutation.saving)
            is PlayerContract.Mutation.EpisodePresented -> current.copy(presentedEpisode = mutation.episode)
            is PlayerContract.Mutation.PreparationChanged -> current.copy(isPreparing = mutation.preparing)
            is PlayerContract.Mutation.LoadStarted -> {
                current.copy(
                    videoId = mutation.videoId,
                    isLoading = true,
                    isPreparing = false,
                    presentedEpisode = current.presentedEpisode.takeIf { current.videoId == mutation.videoId },
                    error = null,
                    downloadRepair = null,
                    selectedSourceKey = mutation.sourceKey,
                    selectedEpisodeIndex = mutation.episodeIndex,
                    currentPositionMs = 0,
                    durationMs = 0,
                    bufferedPositionMs = 0,
                    resumePositionMs = null,
                    playbackMarkers = PlaybackMarkers(),
                    markerEditing = false,
                    markerSaving = false,
                    markerDurationMs = 0L
                )
            }

            is PlayerContract.Mutation.LoadSucceeded -> {
                current.copy(
                    videoId = mutation.videoId,
                    video = mutation.video,
                    playSources = mutation.playSources,
                    selectedSourceKey = mutation.sourceKey,
                    selectedEpisodeIndex = mutation.episodeIndex,
                    currentEpisode = mutation.currentEpisode,
                    isLoading = false,
                    error = null,
                    downloadRepair = null,
                    canPlayNext = mutation.playSources
                        .firstOrNull { it.key == mutation.sourceKey }
                        ?.episodes
                        ?.any { it.index > mutation.episodeIndex } == true,
                    resumePositionMs = mutation.resumePositionMs
                )
            }

            is PlayerContract.Mutation.NetworkChanged -> current.copy(isOffline = mutation.isOffline)

            is PlayerContract.Mutation.LoadFailed -> {
                current.copy(
                    isLoading = false,
                    error = mutation.message,
                    isPreparing = false,
                    isPlaying = false,
                    isBuffering = false
                )
            }

            is PlayerContract.Mutation.SourceSelected -> {
                current.copy(
                    selectedSourceKey = mutation.sourceKey,
                    selectedEpisodeIndex = mutation.episodeIndex,
                    currentEpisode = mutation.currentEpisode,
                    canPlayNext = mutation.canPlayNext,
                    error = null,
                    currentPositionMs = 0,
                    durationMs = 0,
                    bufferedPositionMs = 0,
                    resumePositionMs = null,
                    activeSheetMode = null,
                    playbackMarkers = PlaybackMarkers(),
                    markerEditing = false,
                    markerSaving = false,
                    markerDurationMs = 0L
                )
            }

            is PlayerContract.Mutation.EpisodeSelected -> {
                current.copy(
                    selectedEpisodeIndex = mutation.episodeIndex,
                    currentEpisode = mutation.currentEpisode,
                    canPlayNext = mutation.canPlayNext,
                    error = null,
                    currentPositionMs = 0,
                    durationMs = 0,
                    bufferedPositionMs = 0,
                    resumePositionMs = null,
                    activeSheetMode = null,
                    markerEditing = false,
                    markerSaving = false,
                    markerDurationMs = 0L
                )
            }

            is PlayerContract.Mutation.PlaybackChanged -> {
                current.copy(
                    isPlaying = mutation.isPlaying,
                    isBuffering = mutation.isBuffering
                )
            }

            is PlayerContract.Mutation.PositionChanged -> {
                current.copy(
                    currentPositionMs = mutation.currentPositionMs,
                    durationMs = mutation.durationMs,
                    bufferedPositionMs = mutation.bufferedPositionMs
                )
            }

            is PlayerContract.Mutation.ControlsVisibilityChanged -> {
                current.copy(controlsVisible = mutation.visible)
            }

            is PlayerContract.Mutation.SheetModeChanged -> {
                current.copy(activeSheetMode = mutation.mode)
            }

            is PlayerContract.Mutation.FullscreenChanged -> {
                current.copy(isFullscreen = mutation.isFullscreen)
            }

            is PlayerContract.Mutation.ErrorChanged -> {
                current.copy(
                    error = mutation.message,
                    errorDetail = mutation.detail
                )
            }

            is PlayerContract.Mutation.DownloadRepairChanged -> current.copy(downloadRepair = mutation.repair)

            is PlayerContract.Mutation.ResumePositionChanged -> {
                current.copy(resumePositionMs = mutation.positionMs)
            }

            is PlayerContract.Mutation.SettingsLoaded -> {
                current.copy(
                    playbackSpeed = mutation.playbackSpeed,
                    autoPlayNextEnabled = mutation.autoPlayNextEnabled,
                    gestureSeekEnabled = mutation.gestureSeekEnabled
                )
            }

            is PlayerContract.Mutation.PlaybackSpeedChanged -> {
                current.copy(playbackSpeed = mutation.speed)
            }

            is PlayerContract.Mutation.AutoPlayNextChanged -> {
                current.copy(autoPlayNextEnabled = mutation.enabled)
            }

            is PlayerContract.Mutation.GestureSeekChanged -> {
                current.copy(gestureSeekEnabled = mutation.enabled)
            }

            is PlayerContract.Mutation.CastStateChanged -> {
                val castState = mutation.castState
                current.copy(
                    castState = castState,
                    isPlaying = if (castState.isCasting) castState.isPlaying else current.isPlaying,
                    isBuffering = if (castState.isCasting) castState.isConnecting else current.isBuffering,
                    currentPositionMs = if (castState.isCasting) {
                        castState.currentPositionMs
                    } else {
                        current.currentPositionMs
                    },
                    durationMs = if (castState.isCasting && castState.durationMs > 0L) {
                        castState.durationMs
                    } else {
                        current.durationMs
                    }
                )
            }

            is PlayerContract.Mutation.PlayerToastChanged -> {
                if (mutation.message.isNullOrBlank()) {
                    current.copy(playerToast = null)
                } else {
                    current.copy(
                        playerToast = mutation.message,
                        playerToastToken = current.playerToastToken + 1L
                    )
                }
            }
        }
    }

    private fun Int?.orMinusOne(): Int = this ?: -1
}
