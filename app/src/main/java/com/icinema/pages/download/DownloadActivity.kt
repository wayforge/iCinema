package com.icinema.pages.download

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.icinema.domain.model.DownloadTask
import com.icinema.pages.player.PlayerActivity
import com.icinema.ui.theme.enableICinemaEdgeToEdge
import com.icinema.ui.theme.iCinemaTheme
import dagger.hilt.android.AndroidEntryPoint
import java.util.Locale

@AndroidEntryPoint
class DownloadActivity : ComponentActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, DownloadActivity::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableICinemaEdgeToEdge()
        setContent {
            iCinemaTheme {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    DownloadScreen(
                        viewModel = viewModel(),
                        onBack = { finish() },
                        onOpenPlayer = { videoId, sourceKey, episodeIndex ->
                            PlayerActivity.start(
                                context = this,
                                videoId = videoId,
                                sourceKey = sourceKey,
                                episodeIndex = episodeIndex
                            )
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadScreen(
    viewModel: DownloadViewModel,
    onBack: () -> Unit,
    onOpenPlayer: (videoId: Long, sourceKey: String?, episodeIndex: Int) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is DownloadContract.UiEffect.ShowMessage -> {
                    snackbarHostState.showSnackbar(effect.message)
                }
                is DownloadContract.UiEffect.OpenPlayer -> {
                    onOpenPlayer(effect.videoId, effect.sourceKey, effect.episodeIndex)
                }
            }
        }
    }

    if (state.confirmClear) {
        AlertDialog(
            onDismissRequest = {
                viewModel.handleIntent(DownloadContract.UiIntent.DismissClearAll)
            },
            title = { Text("清空下载与缓存") },
            text = { Text("将删除全部下载任务，并清空本地 HLS 缓存文件。此操作不可恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.handleIntent(DownloadContract.UiIntent.ConfirmClearAll)
                    }
                ) { Text("清空") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        viewModel.handleIntent(DownloadContract.UiIntent.DismissClearAll)
                    }
                ) { Text("取消") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("下载管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            viewModel.handleIntent(DownloadContract.UiIntent.RequestClearAll)
                        }
                    ) {
                        Text("清空缓存")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CacheSummaryCard(
                bytes = state.cacheBytes,
                taskCount = state.tasks.size,
                adDetected = state.adDetectedTotal,
                adRemoved = state.adRemovedTotal,
                contentSegments = state.contentSegmentsTotal
            )

            when {
                state.isLoading -> {
                    BoxCenter { CircularProgressIndicator() }
                }

                state.tasks.isEmpty() -> {
                    BoxCenter {
                        Text(
                            text = "暂无下载任务\n在详情页选集菜单中点「下载」",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(state.tasks, key = { it.id }) { task ->
                            DownloadTaskCard(
                                task = task,
                                onPause = {
                                    viewModel.handleIntent(DownloadContract.UiIntent.Pause(task.id))
                                },
                                onResume = {
                                    viewModel.handleIntent(DownloadContract.UiIntent.Resume(task.id))
                                },
                                onPlay = {
                                    viewModel.handleIntent(DownloadContract.UiIntent.Play(task.id))
                                },
                                onDelete = {
                                    viewModel.handleIntent(DownloadContract.UiIntent.Delete(task.id))
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CacheSummaryCard(
    bytes: Long,
    taskCount: Int,
    adDetected: Int,
    adRemoved: Int,
    contentSegments: Int
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "本地缓存 ${formatBytes(bytes)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "$taskCount 个下载任务 · 无自动容量上限，由本页清空",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "广告识别 $adDetected 片 · 已去除 $adRemoved 片 · 正片保留约 $contentSegments 片",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "可暂停/继续下载；有缓存即可播放（走本地 HLS 代理）。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = listOf(task.videoName, task.episodeTitle)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                    .ifBlank { "下载任务" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append(task.statusLabel)
                    append(" · ")
                    append("${task.progress}%")
                    if (task.totalSegments > 0) {
                        append(" · 处理 ${task.cachedSegments + task.adSegmentsDetected}/${task.totalSegments}")
                    }
                    if (task.sourceKey.isNotBlank()) {
                        append(" · ${task.sourceKey}")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (task.adSegmentsDetected > 0 || task.adSegmentsRemoved > 0 || task.contentSegments > 0) {
                Text(
                    text = "广告识别 ${task.adSegmentsDetected} · 已去除 ${task.adSegmentsRemoved} · 正片 ${task.contentSegments}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            if (
                task.status == DownloadTask.STATUS_RUNNING ||
                task.status == DownloadTask.STATUS_QUEUED ||
                task.status == DownloadTask.STATUS_PAUSED
            ) {
                LinearProgressIndicator(
                    progress = { task.progress / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            task.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (task.canPlay) {
                    TextButton(onClick = onPlay) {
                        Icon(
                            Icons.Filled.PlayCircle,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        Text("播放")
                    }
                }
                if (task.canPause) {
                    TextButton(onClick = onPause) {
                        Icon(
                            Icons.Filled.Pause,
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        Text("暂停")
                    }
                }
                if (task.canResume) {
                    TextButton(onClick = onResume) {
                        Icon(
                            if (task.status == DownloadTask.STATUS_PAUSED ||
                                task.status == DownloadTask.STATUS_CANCELLED ||
                                task.status == DownloadTask.STATUS_FAILED
                            ) {
                                Icons.Filled.Download
                            } else {
                                Icons.Filled.PlayArrow
                            },
                            contentDescription = null,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        Text(
                            when (task.status) {
                                DownloadTask.STATUS_FAILED -> "重试"
                                DownloadTask.STATUS_CANCELLED -> "继续"
                                else -> "继续"
                            }
                        )
                    }
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除任务")
                }
            }
        }
    }
}

@Composable
private fun BoxCenter(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        content()
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}
