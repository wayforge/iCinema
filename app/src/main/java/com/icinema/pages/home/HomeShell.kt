package com.icinema.pages.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.icinema.pages.home.components.HomeBottomNavigation
import com.icinema.pages.home.components.PageHeader
import com.icinema.pages.home.components.DownloadHeaderAction
import com.icinema.ui.components.ICinemaScaffold
import com.icinema.ui.components.ICinemaIconAction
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
    onSearchResultClick: (Long) -> Unit,
    onRefreshDiscover: (Int?) -> Unit,
    onRefreshSearch: () -> Unit,
    onCategorySelected: (Int?) -> Unit,
    onSearch: (String) -> Unit,
    onSearchInputChange: (String) -> Unit,
    onQuickSearch: (String) -> Unit,
    onClearSearch: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearRecentSearchVideos: () -> Unit,
    onOpenCategoryEditor: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFavorite: () -> Unit,
    onOpenDownloads: () -> Unit,
    onContinueWatchingClick: (Long, String, Int) -> Unit,
    onLoadMoreDiscover: (Int?) -> Unit,
    onLoadMoreSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAdFilter: () -> Unit = {},
    castController: @Composable () -> Unit = {}
) {
    val tabStateHolder = rememberSaveableStateHolder()
    val searchFocusRequester = remember { FocusRequester() }
    val searchHeaderFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var focusSearchOnEntry by remember { mutableStateOf(false) }

    ICinemaScaffold(
        topBar = {
            PageHeader(
                sectionTitle = if (selectedTab == HomeTab.Discover) "iCinema" else selectedTab.label,
                modifier = if (selectedTab == HomeTab.Search) Modifier.focusRequester(searchHeaderFocus).focusable()
                    else Modifier,
                actions = {
                    if (selectedTab == HomeTab.Discover) {
                        ICinemaIconAction("搜索影片", Icons.Outlined.Search, onClick = {
                            focusSearchOnEntry = true
                            onTabSelected(HomeTab.Search)
                        })
                        DownloadHeaderAction(state.downloadActiveCount, state.downloadRunning,
                            state.downloadProgress, onOpenDownloads)
                    }
                }
            )
        },
        snackbar = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            castController()
            HomeBottomNavigation(
                selectedTab = selectedTab,
                onTabSelected = { tab ->
                    focusSearchOnEntry = false
                    onTabSelected(tab)
                }
            )
        },
        modifier = modifier.imePadding()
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
                        modifier = Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(paddingValues)
                    )
                }

                HomeTab.Search -> {
                    SearchPage(
                        state = state,
                        searchInputModifier = Modifier.focusRequester(searchFocusRequester),
                        onRetry = onRetrySearch,
                        onSearch = { query ->
                            searchHeaderFocus.requestFocus()
                            onSearch(query)
                        },
                        onSearchInputChange = onSearchInputChange,
                        onQuickSearch = onQuickSearch,
                        onRefresh = onRefreshSearch,
                        onClearSearch = onClearSearch,
                        onClearSearchHistory = onClearSearchHistory,
                        onClearRecentSearchVideos = onClearRecentSearchVideos,
                        onVideoClick = onVideoClick,
                        onSearchResultClick = onSearchResultClick,
                        onLoadMore = onLoadMoreSearch,
                        modifier = Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(paddingValues)
                    )
                    LaunchedEffect(focusSearchOnEntry) {
                        if (focusSearchOnEntry) {
                            focusSearchOnEntry = false
                            searchFocusRequester.requestFocus()
                            keyboard?.show()
                        }
                    }
                }

                HomeTab.Mine -> {
                    MinePage(
                        state = state,
                        onOpenHistory = onOpenHistory,
                        onOpenFavorite = onOpenFavorite,
                        onOpenDownloads = onOpenDownloads,
                        onOpenCategoryEditor = onOpenCategoryEditor,
                        onOpenAdFilter = onOpenAdFilter,
                        modifier = Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(paddingValues)
                    )
                }
            }
        }
    }
}
