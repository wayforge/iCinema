package com.icinema.pages.detail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.icinema.cast.ui.CastDeviceSheetContent
import com.icinema.cast.ui.CastMiniController
import com.icinema.pages.detail.DetailContract
import com.icinema.pages.detail.preview.detailPreviewState
import com.icinema.pages.widgets.ErrorScreen
import com.icinema.pages.widgets.LibraryEmptyState
import com.icinema.pages.widgets.LoadingScreen
import com.icinema.pages.widgets.LibraryTopBar
import com.icinema.ui.theme.iCinemaTheme
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailContent(
    state: DetailContract.UiState,
    onBackClick: () -> Unit,
    onIntent: (DetailContract.UiIntent) -> Unit,
    onOpenPlayer: (sourceKey: String?, episodeIndex: Int) -> Unit,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() }
) {
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            LibraryTopBar(
                title = "影片详情",
                onBack = onBackClick,
                actions = {
                    if (state.video != null) {
                        IconButton(
                            onClick = { onIntent(DetailContract.UiIntent.ToggleFavorite) }
                        ) {
                            Icon(
                                imageVector = if (state.isFavorite) {
                                    Icons.Filled.Favorite
                                } else {
                                    Icons.Filled.FavoriteBorder
                                },
                                contentDescription = if (state.isFavorite) "取消收藏" else "收藏",
                                tint = if (state.isFavorite) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.background
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            when {
                state.isLoading -> {
                    LoadingScreen(modifier = Modifier.weight(1f))
                }

                state.video != null -> {
                    if (state.showingSavedDetails || state.isOffline) {
                        Text(
                            if (state.isOffline) "离线 · 显示上次详情，已缓存的剧集仍可播放" else "显示上次详情",
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DetailSuccessContent(
                        state = state,
                        onIntent = onIntent,
                        onCopyEpisodeLink = { label, url ->
                            clipboardManager.setText(AnnotatedString(url))
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("已复制 $label 链接")
                            }
                        },
                        onOpenPlayer = onOpenPlayer,
                        modifier = Modifier.weight(1f)
                    )
                }

                state.isOffline -> LibraryEmptyState(
                    icon = Icons.Outlined.Info,
                    title = "还没有保存这部影片的详情",
                    subtitle = "联网后会自动加载影片详情。已下载的剧集可从下载管理播放。",
                    modifier = Modifier.weight(1f)
                )

                else -> {
                    ErrorScreen(
                        message = state.error ?: "详情暂不可用",
                        onRetry = { onIntent(DetailContract.UiIntent.RetryLoad) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (state.castState.isCasting || state.castState.isConnecting) {
                CastMiniController(
                    state = state.castState,
                    onTogglePlayPause = { onIntent(DetailContract.UiIntent.ToggleCastPlayPause) },
                    onStopCasting = { onIntent(DetailContract.UiIntent.StopCasting) },
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 16.dp)
                )
            }
        }

        if (state.isCastSheetVisible) {
            ModalBottomSheet(
                onDismissRequest = { onIntent(DetailContract.UiIntent.DismissCastFlow) }
            ) {
                CastDeviceSheetContent(
                    state = state.castState,
                    onRefresh = { onIntent(DetailContract.UiIntent.RefreshCastDevices) },
                    onSelectDevice = { deviceId ->
                        onIntent(DetailContract.UiIntent.SelectCastDevice(deviceId))
                    },
                    onStopCasting = { onIntent(DetailContract.UiIntent.StopCasting) }
                )
            }
        }
    }
}

@Composable
private fun DetailSuccessContent(
    state: DetailContract.UiState,
    onIntent: (DetailContract.UiIntent) -> Unit,
    onCopyEpisodeLink: (String, String) -> Unit,
    onOpenPlayer: (sourceKey: String?, episodeIndex: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val video = state.video ?: return
    val playSources = remember(video) { video.playSources }
    val source = playSources.firstOrNull { it.key == state.selectedPlaySource } ?: playSources.firstOrNull()
    val currentSource = source?.key
    val currentEpisodes = source?.episodes.orEmpty()
    val selectedEpisode = currentEpisodes.firstOrNull { it.index == state.selectedEpisode } ?: currentEpisodes.firstOrNull()

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        item(key = "hero") {
            DetailHeroSection(
                video = video,
                currentSource = currentSource,
                selectedEpisode = selectedEpisode,
                hasPlaybackHistory = state.hasPlaybackHistory,
                onOpenCurrentEpisode = {
                    if (currentSource != null) {
                        selectedEpisode?.let { onOpenPlayer(currentSource, it.index) }
                    }
                },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
            )
        }

        item(key = "description") {
            DetailDescription(video, modifier = Modifier.padding(horizontal = 20.dp))
        }
        item(key = "playback") {
            DetailPlaybackSection(
                playSources = playSources,
                onSelectPlaySource = { onIntent(DetailContract.UiIntent.SelectPlaySource(it)) },
                currentSource = currentSource,
                currentEpisodes = currentEpisodes,
                selectedRange = state.selectedRange,
                selectedEpisode = selectedEpisode?.index ?: 0,
                onSelectRange = { range ->
                    onIntent(DetailContract.UiIntent.SelectRange(range))
                },
                onSelectEpisode = { episode ->
                    onIntent(DetailContract.UiIntent.SelectEpisode(episode))
                    onOpenPlayer(currentSource, episode)
                },
                onCopyEpisodeLink = onCopyEpisodeLink,
                onCastEpisode = { episode ->
                    currentSource?.let { source ->
                        onIntent(DetailContract.UiIntent.OpenCastFlow(source, episode))
                    }
                },
                onDownloadEpisode = { episode ->
                    onIntent(DetailContract.UiIntent.DownloadEpisode(episode))
                },
                modifier = Modifier.padding(horizontal = 20.dp)
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF111111)
@Composable
private fun DetailContentPreview() {
    iCinemaTheme {
        DetailContent(
            state = detailPreviewState(),
            onBackClick = {},
            onIntent = {},
            onOpenPlayer = { _, _ -> }
        )
    }
}
