package com.icinema.pages.home.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.Video

@OptIn(ExperimentalMaterialApi::class)
@Composable
internal fun VideoGrid(
    videos: List<Video>,
    isLoading: Boolean,
    isBackgroundLoading: Boolean,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    hasMorePages: Boolean,
    onRetry: (() -> Unit)?,
    onRefresh: (() -> Unit)?,
    onVideoClick: (Long) -> Unit,
    onLoadMore: () -> Unit,
    emptyContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enablePullRefresh: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    showErrorInHeader: Boolean = false,
    isOffline: Boolean = false
) {
    val gridState = rememberLazyGridState()
    val pullRefreshState = if (!isOffline && enablePullRefresh && onRefresh != null) {
        rememberPullRefreshState(
            refreshing = isRefreshing,
            onRefresh = onRefresh
        )
    } else {
        null
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(104.dp),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (pullRefreshState != null) {
                        Modifier.pullRefresh(pullRefreshState)
                    } else {
                        Modifier
                    }
                ),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (header != null) {
                item(key = "header", span = { GridItemSpan(maxLineSpan) }) { header() }
            }
            when {
                isLoading && videos.isEmpty() -> {
                    items(6) {
                        VideoCardSkeleton()
                    }
                }

                error != null && videos.isEmpty() && !showErrorInHeader -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        SimpleErrorState(
                            message = error,
                            onRetry = onRetry,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp)
                        )
                    }
                }

                videos.isEmpty() && !isLoading -> {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            emptyContent()
                        }
                    }
                }

                else -> {
                    items(
                        items = videos,
                        key = { it.id }
                    ) { video ->
                        PosterCard(
                            video = video,
                            onClick = { onVideoClick(video.id) }
                        )
                    }

                    if (error != null && !showErrorInHeader) {
                        item(key = "retry", span = { GridItemSpan(maxLineSpan) }) {
                            SimpleErrorState(message = error, onRetry = onRetry)
                        }
                    }

                    if (isLoadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp
                                )
                                Text(
                                    text = "正在加载更多...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (!isOffline && error == null && !isLoadingMore && videos.isNotEmpty() && !hasMorePages) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "已显示全部影片",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "共 ${videos.size} 个视频",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        if (pullRefreshState != null) {
            PullRefreshIndicator(
                refreshing = isRefreshing,
                state = pullRefreshState,
                contentColor = MaterialTheme.colorScheme.primary,
                backgroundColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }

        if (isBackgroundLoading) {
            LinearProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            )
        }
    }

    LaunchedEffect(
        gridState,
        videos.size,
        isLoading,
        isBackgroundLoading,
        isLoadingMore,
        isRefreshing,
        error,
        hasMorePages,
        isOffline
    ) {
        snapshotFlow {
            val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            val totalItems = gridState.layoutInfo.totalItemsCount
            lastVisible to totalItems
        }.collect { (lastVisible, totalItems) ->
            if (lastVisible != null &&
                videos.isNotEmpty() &&
                totalItems > 0 &&
                lastVisible >= totalItems - 4 &&
                !isLoading &&
                !isBackgroundLoading &&
                !isLoadingMore &&
                !isRefreshing &&
                !isOffline &&
                error == null &&
                hasMorePages
            ) {
                onLoadMore()
            }
        }
    }
}
