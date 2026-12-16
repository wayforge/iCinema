package com.icinema.pages.home

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalFocusManager
import com.icinema.cast.ui.CastMiniControllerHost

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    snackbarHostState: SnackbarHostState,
    onVideoClick: (Long) -> Unit,
    onContinueWatchingClick: (Long, String, Int) -> Unit,
    onOpenCategoryEditor: () -> Unit,
    onOpenAdFilter: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFavorite: () -> Unit,
    onOpenDownloads: () -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTabName by rememberSaveable { mutableStateOf(HomeTab.Discover.name) }
    val selectedTab = remember(selectedTabName) { HomeTab.valueOf(selectedTabName) }
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.refreshPlaybackDrivenSections()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = selectedTab != HomeTab.Discover) {
        focusManager.clearFocus()
        selectedTabName = HomeTab.Discover.name
    }

    HomeShell(
        state = state,
        selectedTab = selectedTab,
        snackbarHostState = snackbarHostState,
        onTabSelected = { tab ->
            if (tab != selectedTab) {
                focusManager.clearFocus()
                selectedTabName = tab.name
            }
        },
        onRetryDiscover = { categoryId ->
            viewModel.handleIntent(
                HomeContract.UiIntent.LoadDiscoverVideos(
                    page = 1,
                    categoryId = categoryId
                )
            )
        },
        onRetrySearch = {
            val query = state.searchState.query
            if (query.isNotBlank()) {
                viewModel.handleIntent(HomeContract.UiIntent.RefreshSearch)
            }
        },
        onVideoClick = onVideoClick,
        onSearchResultClick = { videoId ->
            onVideoClick(videoId)
            viewModel.recordOpenedSearchResult(videoId)
        },
        onRefreshDiscover = { categoryId ->
            viewModel.handleIntent(HomeContract.UiIntent.RefreshDiscoverCategory(categoryId))
        },
        onRefreshSearch = { viewModel.handleIntent(HomeContract.UiIntent.RefreshSearch) },
        onCategorySelected = { categoryId ->
            viewModel.handleIntent(HomeContract.UiIntent.SelectCategory(categoryId))
        },
        onSearch = { keyword ->
            viewModel.handleIntent(HomeContract.UiIntent.Search(keyword))
        },
        onSearchInputChange = { input ->
            viewModel.updateSearchInput(input)
        },
        onQuickSearch = { keyword ->
            viewModel.handleIntent(HomeContract.UiIntent.QuickSearch(keyword))
        },
        onClearSearch = {
            viewModel.handleIntent(HomeContract.UiIntent.ClearSearch)
        },
        onClearSearchHistory = {
            viewModel.handleIntent(HomeContract.UiIntent.ClearSearchHistory)
        },
        onClearRecentSearchVideos = {
            viewModel.handleIntent(HomeContract.UiIntent.ClearRecentSearchVideos)
        },
        onOpenCategoryEditor = onOpenCategoryEditor,
        onOpenAdFilter = onOpenAdFilter,
        onOpenHistory = onOpenHistory,
        onOpenFavorite = onOpenFavorite,
        onOpenDownloads = onOpenDownloads,
        onContinueWatchingClick = onContinueWatchingClick,
        onLoadMoreDiscover = { categoryId ->
            viewModel.handleIntent(HomeContract.UiIntent.LoadMoreDiscoverCategory(categoryId))
        },
        onLoadMoreSearch = { viewModel.handleIntent(HomeContract.UiIntent.LoadMoreSearch) },
        castController = { CastMiniControllerHost() }
    )
}
