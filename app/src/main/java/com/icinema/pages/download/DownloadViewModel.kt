package com.icinema.pages.download

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.data.network.NetworkStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class DownloadViewModel @Inject constructor(
    private val downloadManager: EpisodeDownloadManager,
    network: NetworkStatus
) : ViewModel() {

    private val _uiState = MutableStateFlow(DownloadContract.UiState(isOffline = !network.online.value))
    val uiState: StateFlow<DownloadContract.UiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<DownloadContract.UiEffect>(Channel.BUFFERED)
    val uiEffect: Flow<DownloadContract.UiEffect> = _uiEffect.receiveAsFlow()

    init {
        viewModelScope.launch {
            network.online.collect { online -> _uiState.update { it.copy(isOffline = !online) } }
        }
        viewModelScope.launch {
            downloadManager.tasks.collect { tasks ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        tasks = tasks,
                        adDetectedTotal = tasks.sumOf { t -> t.adSegmentsDetected },
                        adRemovedTotal = tasks.sumOf { t -> t.adSegmentsRemoved },
                        contentSegmentsTotal = tasks.sumOf { t -> t.contentSegments.coerceAtLeast(0) }
                    )
                }
            }
        }
        viewModelScope.launch {
            downloadManager.cacheBytes.collect { bytes ->
                _uiState.update { it.copy(cacheBytes = bytes) }
            }
        }
        downloadManager.refreshCacheBytes()
    }

    fun handleIntent(intent: DownloadContract.UiIntent) {
        when (intent) {
            DownloadContract.UiIntent.Refresh -> downloadManager.refreshCacheBytes()
            is DownloadContract.UiIntent.Pause -> {
                downloadManager.pause(intent.taskId)
                emit("已暂停")
            }
            is DownloadContract.UiIntent.Resume -> {
                val needsRepair = _uiState.value.tasks.any { it.id == intent.taskId && it.needsRepair }
                downloadManager.resume(intent.taskId)
                emit(when {
                    _uiState.value.isOffline -> "已排队，联网后继续下载"
                    needsRepair -> "已加入下载队列"
                    else -> "继续下载"
                })
            }
            is DownloadContract.UiIntent.Play -> {
                val task = _uiState.value.tasks.firstOrNull { it.id == intent.taskId }
                if (task == null || !task.canPlay) {
                    emit("暂无可播放缓存")
                    return
                }
                _uiEffect.trySend(
                    DownloadContract.UiEffect.OpenPlayer(
                        taskId = task.id,
                        videoId = task.videoId,
                        sourceKey = task.sourceKey.takeIf { it.isNotBlank() },
                        episodeIndex = task.episodeIndex
                    )
                )
            }
            is DownloadContract.UiIntent.Delete -> {
                downloadManager.deleteTask(intent.taskId)
                emit("已删除任务")
            }
            DownloadContract.UiIntent.RequestClearAll -> {
                _uiState.update { it.copy(confirmClear = true) }
            }
            DownloadContract.UiIntent.DismissClearAll -> {
                _uiState.update { it.copy(confirmClear = false) }
            }
            DownloadContract.UiIntent.ConfirmClearAll -> {
                _uiState.update { it.copy(confirmClear = false) }
                downloadManager.clearAllTasksAndCache { result ->
                    emit(if (result.isSuccess) "已清空下载任务与本地缓存" else "清空失败，请重试")
                }
            }
        }
    }

    private fun emit(message: String) {
        _uiEffect.trySend(DownloadContract.UiEffect.ShowMessage(message))
    }
}
