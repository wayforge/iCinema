package com.icinema.pages.detail.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.icinema.cast.ui.CastDeviceSheetContent
import com.icinema.cast.ui.CastMiniController
import com.icinema.pages.detail.DetailContract
import com.icinema.pages.detail.episodeDownloadState
import com.icinema.pages.detail.preview.detailPreviewState
import com.icinema.pages.widgets.ErrorScreen
import com.icinema.pages.widgets.LibraryEmptyState
import com.icinema.pages.widgets.LoadingScreen
import com.icinema.pages.widgets.EpisodeBrowseState
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.ui.theme.iCinemaTheme
import com.icinema.ui.components.ICinemaScaffold
import com.icinema.ui.components.ICinemaTopBar
import com.icinema.ui.components.ICinemaIconAction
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

    ICinemaScaffold(
        topBar = {
            ICinemaTopBar(
                title = "影片详情",
                onBack = onBackClick,
                actions = {
                    if (state.video != null) {
                        ICinemaIconAction(
                            label = if (state.isFavorite) "取消收藏" else "收藏",
                            icon = if (state.isFavorite) {
                                Icons.Filled.Favorite
                            } else {
                                Icons.Filled.FavoriteBorder
                            },
                            onClick = { onIntent(DetailContract.UiIntent.ToggleFavorite) },
                            selected = state.isFavorite
                        )
                    }
                }
            )
        },
        snackbar = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (state.castState.isCasting || state.castState.isConnecting) {
                CastMiniController(
                    state = state.castState,
                    onTogglePlayPause = { onIntent(DetailContract.UiIntent.ToggleCastPlayPause) },
                    onStopCasting = { onIntent(DetailContract.UiIntent.StopCasting) },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp)
                )
            }
        }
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
    val downloadStates = remember(video.id, currentSource, currentEpisodes, state.downloadTasks) {
        currentEpisodes.associate { it.index to episodeDownloadState(video.id, currentSource.orEmpty(), it, state.downloadTasks) }
    }
    val selectedEpisode = currentEpisodes.firstOrNull { it.index == state.selectedEpisode } ?: currentEpisodes.firstOrNull()
    var episodeBrowse by remember(video.id, currentSource) { mutableStateOf(EpisodeBrowseState()) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = 32.dp)
    ) {
        item(key = "hero") {
            DetailHeroSection(
                video = video,
                currentSource = currentSource,
                selectedEpisode = selectedEpisode,
                history = state.playbackHistory,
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
                videoId = video.id,
                currentSource = currentSource,
                currentEpisodes = currentEpisodes,
                selectedEpisode = selectedEpisode?.index ?: 0,
                history = state.playbackHistory,
                browseState = episodeBrowse,
                onBrowseChange = { episodeBrowse = it },
                onPlay = { target ->
                    onIntent(DetailContract.UiIntent.SelectEpisode(target.episodeIndex))
                    onOpenPlayer(target.sourceKey, target.episodeIndex)
                },
                onCopyEpisodeLink = onCopyEpisodeLink,
                onCast = { target ->
                    onIntent(DetailContract.UiIntent.OpenCastFlow(target.sourceKey, target.episodeIndex, target.videoId))
                },
                onDownload = { target ->
                    onIntent(DetailContract.UiIntent.DownloadEpisode(target.episodeIndex, target.sourceKey, target.videoId))
                },
                videoTitle = video.name,
                markers = state.playbackMarkers,
                markerSaving = state.markerSaving,
                onToggleMarkers = { enabled ->
                    currentSource?.let { onIntent(DetailContract.UiIntent.SetPlaybackMarkersEnabled(PlaybackMarkerKey(video.id, it), enabled)) }
                },
                modifier = Modifier.padding(horizontal = 20.dp),
                downloadStates = downloadStates,
                batchSubmitting = state.isBatchSubmitting,
                onDownloadBatch = { episodes ->
                    currentSource?.let { onIntent(DetailContract.UiIntent.DownloadEpisodes(video.id, it, episodes)) }
                }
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
