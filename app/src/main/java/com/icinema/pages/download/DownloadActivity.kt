package com.icinema.pages.download

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.icinema.domain.model.DownloadTask
import com.icinema.pages.player.PlayerActivity
import com.icinema.pages.widgets.LibraryEmptyState
import com.icinema.pages.widgets.LibraryTopBar
import com.icinema.ui.components.ICinemaSectionHeader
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
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    DownloadScreen(
                        viewModel = viewModel(),
                        onBack = { finish() },
                        onOpenPlayer = { task ->
                            startActivity(PlayerActivity.createIntent(this, task.videoId, task.sourceKey, task.episodeIndex, task.taskId))
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadScreen(
    viewModel: DownloadViewModel,
    onBack: () -> Unit,
    onOpenPlayer: (DownloadContract.UiEffect.OpenPlayer) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is DownloadContract.UiEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message)
                is DownloadContract.UiEffect.OpenPlayer -> onOpenPlayer(effect)
            }
        }
    }
    DownloadContent(state, onBack, viewModel::handleIntent, snackbarHostState)
}

@Composable
internal fun DownloadContent(
    state: DownloadContract.UiState,
    onBack: () -> Unit,
    onIntent: (DownloadContract.UiIntent) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    var showMenu by remember { mutableStateOf(false) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    if (state.confirmClear) {
        AlertDialog(
            onDismissRequest = { onIntent(DownloadContract.UiIntent.DismissClearAll) },
            title = { Text("清空下载与缓存？") },
            text = { Text("将移除全部下载任务并删除本地缓存，之后需要重新下载。此操作不可恢复。") },
            confirmButton = { TextButton(onClick = { onIntent(DownloadContract.UiIntent.ConfirmClearAll) }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { onIntent(DownloadContract.UiIntent.DismissClearAll) }) { Text("取消") } }
        )
    }
    pendingDeleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("移除下载任务？") },
            text = { Text("将停止下载并移除此任务，已下载的缓存会保留。要释放空间，请使用「清空下载与缓存」。") },
            confirmButton = {
                TextButton(onClick = { pendingDeleteId = null; onIntent(DownloadContract.UiIntent.Delete(id)) }) { Text("移除") }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text("取消") } }
        )
    }
    Scaffold(
        topBar = {
            LibraryTopBar("下载管理", onBack) {
                IconButton(onClick = { showMenu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "更多操作") }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("清空下载与缓存") },
                        onClick = { showMenu = false; onIntent(DownloadContract.UiIntent.RequestClearAll) }
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        val (downloaded, unfinished) = state.tasks.partition { it.isFullyDownloaded }
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "summary") { CacheSummaryCard(state.cacheBytes, state.tasks.size) }
            if (state.isLoading) item(key = "loading") {
                if (state.tasks.isEmpty()) CircularProgressIndicator(Modifier.padding(20.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.tasks.isEmpty() && !state.isLoading) item(key = "empty") {
                LibraryEmptyState(
                    icon = Icons.Outlined.Download,
                    title = "还没有下载任务",
                    subtitle = "在影片详情页打开剧集菜单，选择「下载」即可添加。",
                    modifier = Modifier.fillParentMaxHeight(0.6f)
                )
            }
            for ((title, tasks) in listOf("未完成" to unfinished, "已下载" to downloaded)) {
                if (tasks.isNotEmpty()) {
                    item(key = title) { ICinemaSectionHeader(title) }
                    items(tasks, key = { it.id }) { task ->
                        DownloadTaskCard(
                            task = task,
                            onPause = { onIntent(DownloadContract.UiIntent.Pause(task.id)) },
                            onResume = { onIntent(DownloadContract.UiIntent.Resume(task.id)) },
                            onPlay = { onIntent(DownloadContract.UiIntent.Play(task.id)) },
                            onDelete = { pendingDeleteId = task.id },
                            isOffline = state.isOffline
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CacheSummaryCard(bytes: Long, taskCount: Int) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("已用空间 ${formatBytes(bytes)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text("$taskCount 个下载任务", style = MaterialTheme.typography.bodyMedium)
            Text(
                "缓存无自动容量上限，可在右上角清空释放空间。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadTaskCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    isOffline: Boolean = false
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                listOf(task.videoName, task.episodeTitle).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { "下载任务" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            val status = when {
                task.isFullyDownloaded -> "已下载"
                task.status == DownloadTask.STATUS_COMPLETED -> "下载未完成"
                isOffline && task.canPause -> "等待联网"
                isOffline && task.canResume -> "下载未完成"
                else -> task.statusLabel
            }
            Text(
                if (task.needsRepair) task.statusLabel else "$status · ${task.progress}%",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (task.status == DownloadTask.STATUS_RUNNING || task.status == DownloadTask.STATUS_QUEUED || task.status == DownloadTask.STATUS_PAUSED) {
                LinearProgressIndicator(progress = { (task.progress / 100f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            }
            if (!isOffline && task.errorMessage != null) {
                Text("下载暂未完成，可以继续下载。", style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (task.canPlay) TextButton(onClick = onPlay) {
                    Icon(Icons.Filled.PlayCircle, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text(if (task.isFullyDownloaded || !isOffline) "播放" else "播放已缓存片段")
                }
                if (task.canPause) TextButton(onClick = onPause) {
                    Icon(Icons.Filled.Pause, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text("暂停")
                }
                if (task.canResume) TextButton(onClick = onResume) {
                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.padding(end = 4.dp))
                    Text(when {
                        task.needsRepair -> if (isOffline) "联网后恢复" else "恢复离线播放"
                        isOffline -> "联网后继续"
                        task.status == DownloadTask.STATUS_FAILED -> "重试"
                        else -> "继续"
                    })
                }
                TextButton(onClick = onDelete) { Text("移除任务") }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}
