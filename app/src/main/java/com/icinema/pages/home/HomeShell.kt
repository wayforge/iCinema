package com.icinema.pages.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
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
    onContinueWatchingClick: (Long, String, Int) -> Unit,
    onLoadMoreDiscover: (Int?) -> Unit,
    onLoadMoreSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tabStateHolder = rememberSaveableStateHolder()
    Scaffold(
        topBar = {
            PageHeader(
                sectionTitle = if (selectedTab == HomeTab.Discover) "iCinema" else selectedTab.label,
                actions = {
                    if (selectedTab == HomeTab.Discover) {
                        TextButton(onClick = { onTabSelected(HomeTab.Search) }) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null
                            )
                            Text("搜索影片")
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
        tabStateHolder.SaveableStateProvider(selectedTab.name) {
            when (selectedTab) {
                HomeTab.Discover -> {
                    DiscoverPage(
                        state = state,
                        onRetry = onRetryDiscover,
                        onVideoClick = onVideoClick,
                        onRefresh = onRefreshDiscover,
                        onCategorySelected = onCategorySelected,
                        onLoadMore = onLoadMoreDiscover,
                        onContinueWatchingClick = onContinueWatchingClick,
                        onOpenHistory = onOpenHistory,
                        modifier = Modifier.fillMaxSize().padding(paddingValues)
                    )
                }

                HomeTab.Search -> {
                    SearchPage(
                        state = state,
                        onRetry = onRetrySearch,
                        onSearch = onSearch,
                        onSearchInputChange = onSearchInputChange,
                        onQuickSearch = onQuickSearch,
                        onRefresh = onRefreshSearch,
                        onClearSearch = onClearSearch,
                        onClearSearchHistory = onClearSearchHistory,
                        onVideoClick = onVideoClick,
                        onLoadMore = onLoadMoreSearch,
                        modifier = Modifier.fillMaxSize().padding(paddingValues)
                    )
                }

                HomeTab.Mine -> {
                    MinePage(
                        state = state,
                        onOpenHistory = onOpenHistory,
                        onOpenFavorite = onOpenFavorite,
                        onOpenDownloads = onOpenDownloads,
                        onOpenCategoryEditor = onOpenCategoryEditor,
                        modifier = Modifier.fillMaxSize().padding(paddingValues)
                    )
                }
            }
        }
    }
}
