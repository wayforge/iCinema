package com.icinema.pages.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.icinema.pages.home.components.DownloadHeaderAction
import com.icinema.pages.home.components.HomeBottomNavigation
import com.icinema.pages.home.components.PageHeader
import com.icinema.pages.home.discover.DiscoverPage
import com.icinema.pages.home.mine.MinePage
import com.icinema.pages.home.search.SearchPage

@Composable
internal fun HomeShell(
    state: HomeContract.UiState,
    selectedTab: HomeTab,
    snackbarHostState: SnackbarHostState,
    onTabSelected: (HomeTab) -> Unit,
    onRetryDiscover: (Int?) -> Unit,
    onRetrySearch: () -> Unit,
    onVideoClick: (Long) -> Unit,
    onRefreshDiscover: (Int?) -> Unit,
    onRefreshSearch: () -> Unit,
    onCategorySelected: (Int?) -> Unit,
    onSearch: (String) -> Unit,
    onSearchInputChange: (String) -> Unit,
    onQuickSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onOpenCategoryEditor: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFavorite: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenAdFilter: () -> Unit,
    onContinueWatchingClick: (Long, String, Int) -> Unit,
    onSortChange: (HomeContract.SortMode) -> Unit,
    onLoadMoreDiscover: (Int?) -> Unit,
    onLoadMoreSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        topBar = {
            PageHeader(
                sectionTitle = selectedTab.label,
                actions = {
                    if (selectedTab == HomeTab.Discover) {
                        IconButton(onClick = onOpenCategoryEditor) {
                            Icon(
                                imageVector = Icons.Outlined.Tune,
                                contentDescription = "调整首页分类"
                            )
                        }
                    } else if (selectedTab == HomeTab.Mine) {
                        DownloadHeaderAction(
                            activeCount = state.downloadActiveCount,
                            running = state.downloadRunning,
                            progress = state.downloadProgress,
                            onClick = onOpenDownloads
                        )
                        IconButton(onClick = onOpenAdFilter) {
                            Icon(
                                imageVector = Icons.Outlined.Block,
                                contentDescription = "广告过滤"
                            )
                        }
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            HomeBottomNavigation(
                selectedTab = selectedTab,
                onTabSelected = onTabSelected
            )
        },
        modifier = modifier
    ) { paddingValues ->
        when (selectedTab) {
            HomeTab.Discover -> {
                DiscoverPage(
                    state = state,
                    snackbarHostState = snackbarHostState,
                    onRetry = onRetryDiscover,
                    onVideoClick = onVideoClick,
                    onRefresh = onRefreshDiscover,
                    onCategorySelected = onCategorySelected,
                    onLoadMore = onLoadMoreDiscover,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }

            HomeTab.Search -> {
                SearchPage(
                    state = state,
                    snackbarHostState = snackbarHostState,
                    onRetry = onRetrySearch,
                    onSearch = onSearch,
                    onSearchInputChange = onSearchInputChange,
                    onQuickSearch = onQuickSearch,
                    onRefresh = onRefreshSearch,
                    onClearSearch = onClearSearch,
                    onClearSearchHistory = onClearSearchHistory,
                    onVideoClick = onVideoClick,
                    onLoadMore = onLoadMoreSearch,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }

            HomeTab.Mine -> {
                MinePage(
                    state = state,
                    onOpenHistory = onOpenHistory,
                    onOpenFavorite = onOpenFavorite,
                    onOpenDownloads = onOpenDownloads,
                    onVideoClick = onVideoClick,
                    onContinueWatchingClick = onContinueWatchingClick,
                    onSortChange = onSortChange,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                )
            }
        }
    }
}
