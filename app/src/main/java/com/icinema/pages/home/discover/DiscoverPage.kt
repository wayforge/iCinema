package com.icinema.pages.home.discover

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import com.icinema.domain.model.Category
import com.icinema.pages.home.HomeContract
import com.icinema.pages.home.components.SimpleEmptyState
import com.icinema.pages.home.components.VideoGrid
import kotlinx.coroutines.flow.distinctUntilChanged

@OptIn(ExperimentalMaterialApi::class)
@Composable
internal fun DiscoverPage(
    state: HomeContract.UiState,
    onRetry: (Int?) -> Unit,
    onVideoClick: (Long) -> Unit,
    onRefresh: (Int?) -> Unit,
    onCategorySelected: (Int?) -> Unit,
    onLoadMore: (Int?) -> Unit,
    onContinueWatchingClick: (Long, String, Int) -> Unit,
    onOpenHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val categoryPages = remember(state.visibleCategories) {
        listOf<Category?>(null) + state.visibleCategories
    }
    val selectedPage = categoryPages.indexOfFirst { it?.id == state.selectedCategoryId }
        .takeIf { it >= 0 }
        ?: 0
    val currentSelectedCategoryId by rememberUpdatedState(state.selectedCategoryId)
    val pagerState = rememberPagerState(
        initialPage = selectedPage,
        pageCount = { categoryPages.size }
    )

    LaunchedEffect(selectedPage, categoryPages.size) {
        if (pagerState.currentPage != selectedPage && selectedPage in categoryPages.indices) {
            pagerState.scrollToPage(selectedPage)
        }
    }

    LaunchedEffect(pagerState, categoryPages) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val categoryId = categoryPages.getOrNull(page)?.id
                if (categoryId != currentSelectedCategoryId) {
                    onCategorySelected(categoryId)
                }
            }
    }

    Column(modifier = modifier.fillMaxSize()) {
        CategoryBar(
            categories = state.visibleCategories,
            selectedCategoryId = state.selectedCategoryId,
            onCategorySelected = onCategorySelected
        )

        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f),
            key = { page -> categoryPages[page]?.id ?: ALL_CATEGORY_PAGE_KEY }
        ) { page ->
            val categoryId = categoryPages[page]?.id
            val discoverState = state.discoverStates[categoryId] ?: HomeContract.VideoSectionState()
            val showSaved = discoverState.showingPreviousLatestVideos ||
                (state.isOffline && discoverState.hasLatestResult)
            VideoGrid(
                videos = discoverState.videos,
                isLoading = discoverState.isLoading,
                isBackgroundLoading = discoverState.isBackgroundLoading,
                isRefreshing = discoverState.isRefreshing,
                isLoadingMore = discoverState.isLoadingMore,
                error = discoverState.error,
                hasMorePages = discoverState.hasMorePages,
                onRetry = { onRetry(categoryId) }.takeUnless { state.isOffline },
                onRefresh = { onRefresh(categoryId) },
                onVideoClick = onVideoClick,
                onLoadMore = { onLoadMore(categoryId) },
                emptyContent = {
                    SimpleEmptyState(
                        title = if (state.isOffline && !discoverState.hasLatestResult) "还没有离线内容" else "暂无内容",
                        subtitle = if (state.isOffline) "联网后会自动更新影片" else "试试切换分类或下拉刷新"
                    )
                },
                modifier = Modifier.fillMaxSize(),
                enablePullRefresh = true,
                showErrorInHeader = showSaved,
                isOffline = state.isOffline,
                header = {
                    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        if (categoryId == null && state.continueWatching.isNotEmpty()) {
                            ResumeWatchingSection(
                                items = state.continueWatching,
                                onContinueWatchingClick = onContinueWatchingClick,
                                onOpenHistory = onOpenHistory
                            )
                        }
                        Text(
                            if (categoryId == null) "最近更新" else categoryPages[page]?.name.orEmpty(),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        if (showSaved) {
                            Text(
                                text = if (state.isOffline) "离线 · 显示上次内容" else "显示上次内容 · 暂未更新",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        }
    }
}

private const val ALL_CATEGORY_PAGE_KEY = -1
