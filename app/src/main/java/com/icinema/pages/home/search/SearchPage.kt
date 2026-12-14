package com.icinema.pages.home.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.icinema.pages.home.HomeContract
import com.icinema.pages.home.components.SimpleEmptyState
import com.icinema.pages.home.components.VideoGrid
import com.icinema.ui.components.ICinemaSectionHeader
import com.icinema.ui.components.ICinemaStatusMessage
import com.icinema.ui.components.ICinemaStatusKind

@Composable
internal fun SearchPage(
    state: HomeContract.UiState,
    searchInputModifier: Modifier,
    onRetry: () -> Unit,
    onSearch: (String) -> Unit,
    onSearchInputChange: (String) -> Unit,
    onQuickSearch: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearSearch: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onClearRecentSearchVideos: () -> Unit,
    onVideoClick: (Long) -> Unit,
    onSearchResultClick: (Long) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    val searchState = state.searchState
    val searchResults = searchState.results
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val showSearchResults = searchState.hasSearched || searchState.isSearching ||
        (searchResults.error != null && searchState.query.isNotBlank())
    val showSaved = searchResults.showingPreviousLatestVideos || (state.isOffline && searchResults.hasLatestResult)

    Column(modifier = modifier.fillMaxSize()) {
        SearchInput(
            query = searchState.input,
            showSubmit = searchState.input.isNotBlank() && searchState.input.trim() != searchState.query,
            onQueryChange = onSearchInputChange,
            onSearch = { onSearch(searchState.input) },
            onClearQuery = onClearSearch,
            fieldModifier = searchInputModifier
        )

        if (showSearchResults) {
            key(searchState.query) {
                VideoGrid(
                    videos = searchResults.videos,
                    isLoading = searchResults.isLoading,
                    isBackgroundLoading = searchResults.isBackgroundLoading,
                    isRefreshing = searchResults.isRefreshing,
                    isLoadingMore = searchResults.isLoadingMore,
                    error = searchResults.error,
                    hasMorePages = searchResults.hasMorePages,
                    onRetry = onRetry.takeUnless { state.isOffline },
                    onRefresh = onRefresh,
                    onVideoClick = onSearchResultClick,
                    onLoadMore = onLoadMore,
                    emptyContent = {
                        SimpleEmptyState(
                            title = if (state.isOffline && !searchResults.hasLatestResult) "联网后可搜索影片" else "没有找到相关内容",
                            subtitle = if (state.isOffline && !searchResults.hasLatestResult) {
                                "还没有保存的搜索结果，连接网络后再试。"
                            } else if (searchState.query.isBlank()) {
                                "换个关键词试试"
                            } else {
                                "试试缩短关键词，或检查片名是否正确"
                            }
                        )
                    },
                    modifier = Modifier.weight(1f),
                    enablePullRefresh = true,
                    isOffline = state.isOffline,
                    showErrorInHeader = showSaved,
                    header = {
                        Column {
                            ICinemaSectionHeader("搜索结果", "返回历史", {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onClearSearch()
                            })
                            if (showSaved) ICinemaStatusMessage(
                                if (state.isOffline) ICinemaStatusKind.Offline else ICinemaStatusKind.Cached,
                                if (state.isOffline) "离线 · 显示上次结果" else "显示上次结果 · 暂未更新")
                        }
                    }
                )
            }
        } else {
            SearchSuggestionSection(
                recentVideos = state.recentSearchVideos,
                searchHistory = state.searchHistory.take(8),
                onVideoClick = onVideoClick,
                onQuickSearch = {
                    focusManager.clearFocus()
                    keyboard?.hide()
                    onQuickSearch(it)
                },
                onClearRecentVideos = onClearRecentSearchVideos,
                onClearSearchHistory = onClearSearchHistory,
                modifier = Modifier.weight(1f)
            )
        }
    }
}
