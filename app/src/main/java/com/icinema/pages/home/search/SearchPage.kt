package com.icinema.pages.home.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.icinema.pages.home.HomeContract
import com.icinema.pages.home.components.SimpleEmptyState
import com.icinema.pages.home.components.VideoGrid

@Composable
internal fun SearchPage(
    state: HomeContract.UiState,
    onRetry: () -> Unit,
    onSearch: (String) -> Unit,
    onSearchInputChange: (String) -> Unit,
    onQuickSearch: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearSearch: () -> Unit,
    onClearSearchHistory: () -> Unit,
    onVideoClick: (Long) -> Unit,
    onLoadMore: () -> Unit,
    modifier: Modifier = Modifier
) {
    val searchState = state.searchState
    val searchResults = searchState.results
    val focusManager = LocalFocusManager.current
    val showSearchResults = searchState.hasSearched || searchState.isSearching ||
        (searchResults.error != null && searchState.query.isNotBlank())

    Column(modifier = modifier.fillMaxSize()) {
        SearchInput(
            query = searchState.input,
            onQueryChange = onSearchInputChange,
            onSearch = { onSearch(searchState.input) },
            onClearQuery = onClearSearch,
            requestInitialFocus = !showSearchResults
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
                    onRetry = onRetry,
                    onRefresh = onRefresh,
                    onVideoClick = onVideoClick,
                    onLoadMore = onLoadMore,
                    emptyContent = {
                        SimpleEmptyState(
                            title = "没有找到相关内容",
                            subtitle = if (searchState.query.isBlank()) {
                                "换个关键词试试"
                            } else {
                                "试试缩短关键词，或检查片名是否正确"
                            }
                        )
                    },
                    modifier = Modifier.weight(1f),
                    enablePullRefresh = true
                )
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                SearchSuggestionSection(
                    searchHistory = state.searchHistory.take(8),
                    onQuickSearch = {
                        onQuickSearch(it)
                        focusManager.clearFocus()
                    },
                    onClearSearchHistory = onClearSearchHistory
                )
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 48.dp),
                    contentAlignment = Alignment.Center
                ) {
                    SimpleEmptyState(
                        title = "输入片名，开始观看",
                        subtitle = "使用完整片名或更短的关键词"
                    )
                }
            }
        }
    }
}
