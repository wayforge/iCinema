package com.icinema.pages.favorite

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.icinema.pages.detail.DetailActivity
import com.icinema.pages.widgets.LibraryEmptyState
import com.icinema.pages.widgets.LibraryTopBar
import com.icinema.ui.components.ICinemaMediaRow
import com.icinema.ui.theme.ICinemaDesign
import com.icinema.ui.theme.enableICinemaEdgeToEdge
import com.icinema.ui.theme.iCinemaTheme
import com.icinema.ui.theme.pageContentPadding
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class FavoriteActivity : ComponentActivity() {
    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, FavoriteActivity::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableICinemaEdgeToEdge()
        setContent {
            iCinemaTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    FavoriteScreen(
                        viewModel = viewModel(),
                        onBack = { finish() },
                        onOpenDetail = { DetailActivity.start(this, it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FavoriteScreen(viewModel: FavoriteViewModel, onBack: () -> Unit, onOpenDetail: (Long) -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.handleIntent(FavoriteContract.UiIntent.Load)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is FavoriteContract.UiEffect.OpenDetail -> onOpenDetail(effect.videoId)
            }
        }
    }
    FavoriteContent(state, onBack, { viewModel.handleIntent(FavoriteContract.UiIntent.Load) }) {
        viewModel.handleIntent(FavoriteContract.UiIntent.OpenDetail(it))
    }
}

@Composable
internal fun FavoriteContent(
    state: FavoriteContract.UiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onOpenDetail: (Long) -> Unit
) {
    Scaffold(topBar = { LibraryTopBar("我的收藏", onBack) }) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val gutter = pageContentPadding(maxWidth)
            val listPadding = PaddingValues(start = gutter, end = gutter, top = 12.dp, bottom = 24.dp)
            when {
                state.items.isEmpty() && state.isLoading -> LazyColumn(
                    contentPadding = listPadding,
                    verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.md)
                ) {
                    items(3) { FavoriteRowPlaceholder() }
                }
                state.items.isEmpty() -> LibraryEmptyState(
                    icon = Icons.Outlined.FavoriteBorder,
                    title = if (state.error != null) "收藏加载失败" else "还没有收藏",
                    subtitle = state.error ?: "在影片详情页点亮收藏，喜欢的影片会出现在这里。",
                    onRetry = if (state.error != null) onRetry else null
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = listPadding,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.isLoading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    if (state.error != null) item {
                        Text(state.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = onRetry) { Text("重试") }
                    }
                    items(state.items, key = { it.id }) { item ->
                        ICinemaMediaRow(
                            imageUrl = item.videoPic,
                            title = item.videoName,
                            subtitle = "已收藏 · 查看详情",
                            onClick = { onOpenDetail(item.videoId) },
                            titleMaxLines = if (LocalDensity.current.fontScale >= 1.3f) Int.MAX_VALUE else 2,
                            trailing = {
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FavoriteRowPlaceholder() {
    val color = MaterialTheme.colorScheme.surfaceContainerHigh
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.sm)) {
        Spacer(Modifier.size(64.dp, 96.dp).background(color, MaterialTheme.shapes.medium))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ICinemaDesign.spacing.xs)) {
            Spacer(Modifier.fillMaxWidth(0.7f).height(16.dp).background(color, MaterialTheme.shapes.small))
            Spacer(Modifier.fillMaxWidth(0.45f).height(12.dp).background(color, MaterialTheme.shapes.small))
        }
    }
}
