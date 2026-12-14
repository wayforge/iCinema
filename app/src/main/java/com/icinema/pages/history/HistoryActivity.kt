package com.icinema.pages.history

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.icinema.pages.detail.DetailActivity
import com.icinema.pages.widgets.LibraryEmptyState
import com.icinema.pages.widgets.LibraryMediaRow
import com.icinema.pages.widgets.LibraryTopBar
import com.icinema.ui.theme.enableICinemaEdgeToEdge
import com.icinema.ui.theme.iCinemaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class HistoryActivity : ComponentActivity() {
    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, HistoryActivity::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableICinemaEdgeToEdge()
        setContent {
            iCinemaTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    HistoryScreen(viewModel(), { finish() }, { DetailActivity.start(this, it) })
                }
            }
        }
    }
}

@Composable
private fun HistoryScreen(viewModel: HistoryViewModel, onBack: () -> Unit, onOpenDetail: (Long) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.handleIntent(HistoryContract.UiIntent.Load)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is HistoryContract.UiEffect.ShowMessage -> snackbarHostState.showSnackbar(effect.message)
                is HistoryContract.UiEffect.OpenDetail -> onOpenDetail(effect.videoId)
            }
        }
    }
    HistoryContent(
        state = state,
        onBack = onBack,
        onRetry = { viewModel.handleIntent(HistoryContract.UiIntent.Load) },
        onOpenDetail = { viewModel.handleIntent(HistoryContract.UiIntent.OpenDetail(it)) },
        onDelete = { viewModel.handleIntent(HistoryContract.UiIntent.DeleteItem(it)) },
        onClear = { viewModel.handleIntent(HistoryContract.UiIntent.ClearAll) },
        snackbarHostState = snackbarHostState
    )
}

@Composable
internal fun HistoryContent(
    state: HistoryContract.UiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onClear: () -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清空观看历史？") },
            text = { Text("将移除全部观看记录和对应的观看进度。") },
            confirmButton = { TextButton(onClick = { showClearConfirm = false; onClear() }) { Text("清空") } },
            dismissButton = { TextButton(onClick = { showClearConfirm = false }) { Text("取消") } }
        )
    }
    pendingDeleteId?.let { id ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("移除这条观看记录？") },
            text = { Text("将移除此条记录及其观看进度，其他剧集不受影响。") },
            confirmButton = { TextButton(onClick = { pendingDeleteId = null; onDelete(id) }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text("取消") } }
        )
    }
    Scaffold(
        topBar = {
            LibraryTopBar("观看历史", onBack) {
                if (state.items.isNotEmpty()) TextButton(onClick = { showClearConfirm = true }) { Text("清空") }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        when {
            state.items.isEmpty() && state.isLoading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            state.items.isEmpty() -> LibraryEmptyState(
                icon = Icons.Outlined.History,
                title = if (state.error != null) "历史加载失败" else "还没有观看记录",
                subtitle = state.error ?: "开始播放后，这里会记录你的剧集和观看进度。",
                onRetry = if (state.error != null) onRetry else null,
                modifier = Modifier.padding(padding)
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (state.error != null) item {
                    Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onRetry) { Text("重试") }
                }
                items(state.items, key = { it.id }) { item ->
                    val progressLabel = when {
                        item.completed -> "已看完"
                        item.durationMs > 0 -> "已观看 ${(item.progress * 100).toInt()}%"
                        else -> "已有观看记录"
                    }
                    LibraryMediaRow(
                        imageUrl = item.videoPic,
                        title = item.videoName,
                        subtitle = listOf(item.episodeTitle, progressLabel, "查看详情").filter { it.isNotBlank() }.joinToString(" · "),
                        progress = if (item.completed) 1f else item.progress.takeIf { item.durationMs > 0 },
                        onClick = { onOpenDetail(item.videoId) },
                        trailing = {
                            IconButton(onClick = { pendingDeleteId = item.id }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除${item.videoName} ${item.episodeTitle}的观看记录")
                            }
                        }
                    )
                }
            }
        }
    }
}
