package com.icinema.pages.detail

import javax.inject.Inject

class DetailReducer @Inject constructor() {
    fun reduce(
        current: DetailContract.UiState,
        mutation: DetailContract.Mutation
    ): DetailContract.UiState {
        return when (mutation) {
            is DetailContract.Mutation.DownloadsChanged -> current.copy(downloadTasks = mutation.tasks)
            is DetailContract.Mutation.BatchSubmitting -> current.copy(isBatchSubmitting = mutation.submitting)
            is DetailContract.Mutation.MarkersChanged -> current.copy(playbackMarkers = mutation.markers, markerSaving = mutation.saving)
            is DetailContract.Mutation.LoadStarted -> {
                if (current.video?.id == mutation.videoId) return current.copy(isLoading = true, error = null)
                current.copy(
                    currentVideoId = mutation.videoId,
                    isLoading = true,
                    video = null,
                    error = null,
                    selectedPlaySource = null,
                    selectedEpisode = 0,
                    selectedRange = 0,
                    hasPlaybackHistory = false,
                    playbackHistory = null,
                    isCastSheetVisible = false,
                    pendingCastTarget = null,
                    pendingCastSourceKey = null,
                    pendingCastEpisodeIndex = null,
                    restoredByFallback = false,
                    showingSavedDetails = false
                )
            }

            is DetailContract.Mutation.LoadSucceeded -> {
                current.copy(
                    currentVideoId = mutation.videoId,
                    isLoading = false,
                    video = mutation.video,
                    error = null,
                    selectedPlaySource = mutation.preferredSource,
                    selectedEpisode = mutation.preferredEpisode,
                    selectedRange = mutation.preferredRange,
                    isFavorite = mutation.isFavorite,
                    hasPlaybackHistory = mutation.hasPlaybackHistory,
                    playbackHistory = mutation.playbackHistory,
                    restoredByFallback = mutation.restoredByFallback,
                    showingSavedDetails = mutation.fromCache
                )
            }

            is DetailContract.Mutation.LoadFailed -> {
                if (current.video?.id == mutation.videoId) {
                    return current.copy(isLoading = false, showingSavedDetails = true)
                }
                current.copy(
                    currentVideoId = mutation.videoId,
                    isLoading = false,
                    video = null,
                    error = mutation.message,
                    selectedPlaySource = null,
                    selectedEpisode = 0,
                    selectedRange = 0
                )
            }

            is DetailContract.Mutation.NetworkChanged -> current.copy(isOffline = mutation.isOffline)

            is DetailContract.Mutation.PlaySourceChanged -> {
                current.copy(
                    selectedPlaySource = mutation.source,
                    selectedEpisode = current.video?.playSources?.firstOrNull { it.key == mutation.source }
                        ?.episodes?.firstOrNull()?.index ?: 0,
                    selectedRange = 0,
                    restoredByFallback = false
                )
            }

            is DetailContract.Mutation.RangeChanged -> {
                current.copy(selectedRange = mutation.range)
            }

            is DetailContract.Mutation.EpisodeChanged -> {
                current.copy(selectedEpisode = mutation.episode, restoredByFallback = false)
            }

            is DetailContract.Mutation.PlaybackRestored -> current.copy(
                selectedPlaySource = mutation.sourceKey,
                selectedEpisode = mutation.episodeIndex,
                selectedRange = mutation.rangeIndex,
                hasPlaybackHistory = mutation.hasPlaybackHistory,
                playbackHistory = mutation.playbackHistory,
                restoredByFallback = mutation.restoredByFallback
            )

            is DetailContract.Mutation.CastSheetChanged -> {
                current.copy(
                    isCastSheetVisible = mutation.visible,
                    pendingCastSourceKey = mutation.sourceKey,
                    pendingCastEpisodeIndex = mutation.episodeIndex,
                    pendingCastTarget = mutation.target
                )
            }

            is DetailContract.Mutation.CastStateChanged -> {
                current.copy(castState = mutation.castState)
            }

            is DetailContract.Mutation.FavoriteChanged -> {
                current.copy(isFavorite = mutation.isFavorite)
            }

            DetailContract.Mutation.VideoCleared -> {
                DetailContract.UiState(downloadTasks = current.downloadTasks, isBatchSubmitting = current.isBatchSubmitting)
            }
        }
    }
}
