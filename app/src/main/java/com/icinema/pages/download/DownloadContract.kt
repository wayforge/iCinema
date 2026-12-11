package com.icinema.pages.download

import com.icinema.domain.model.DownloadTask

object DownloadContract {
    data class UiState(
        val isLoading: Boolean = true,
        val tasks: List<DownloadTask> = emptyList(),
        val cacheBytes: Long = 0L,
        val confirmClear: Boolean = false,
        val adDetectedTotal: Int = 0,
        val adRemovedTotal: Int = 0,
        val contentSegmentsTotal: Int = 0,
        val isOffline: Boolean = false
    )

    sealed interface UiIntent {
        data object Refresh : UiIntent
        data class Pause(val taskId: Long) : UiIntent
        data class Resume(val taskId: Long) : UiIntent
        data class Play(val taskId: Long) : UiIntent
        data class Delete(val taskId: Long) : UiIntent
        data object RequestClearAll : UiIntent
        data object DismissClearAll : UiIntent
        data object ConfirmClearAll : UiIntent
    }

    sealed interface UiEffect {
        data class ShowMessage(val message: String) : UiEffect
        data class OpenPlayer(
            val taskId: Long,
            val videoId: Long,
            val sourceKey: String?,
            val episodeIndex: Int
        ) : UiEffect
    }
}
