package com.icinema.pages.home

import com.icinema.domain.model.Category
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem

object HomeContract {
    data class VideoSectionState(
        val isLoading: Boolean = false,
        val isBackgroundLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val videos: List<Video> = emptyList(),
        val error: String? = null,
        val currentPage: Int = 1,
        val hasMorePages: Boolean = true,
        val hasLatestResult: Boolean = false,
        val showingPreviousLatestVideos: Boolean = false
    ) {
        internal val isLoadingAnyPage: Boolean
            get() = isLoading || isBackgroundLoading || isRefreshing || isLoadingMore
    }

    data class SearchSectionState(
        val input: String = "",
        val query: String = "",
        val isSearching: Boolean = false,
        val hasSearched: Boolean = false,
        val results: VideoSectionState = VideoSectionState()
    )

    data class UiState(
        val discoverStates: Map<Int?, VideoSectionState> = mapOf(null to VideoSectionState()),
        val searchState: SearchSectionState = SearchSectionState(),
        val categories: List<Category> = emptyList(),
        val visibleCategories: List<Category> = emptyList(),
        val selectedCategoryId: Int? = null,
        val selectedCategoryIds: Set<Int> = emptySet(),
        val continueWatching: List<WatchHistoryItem> = emptyList(),
        val searchHistory: List<String> = emptyList(),
        val recentSearchVideos: List<Video> = emptyList(),
        /** running + queued download tasks */
        val downloadActiveCount: Int = 0,
        val downloadRunning: Boolean = false,
        /** 0–100 for the primary running task (or 0 if only queued) */
        val downloadProgress: Int = 0,
        val isOffline: Boolean = false
    ) {
        val discoverState: VideoSectionState
            get() = discoverStates[selectedCategoryId] ?: VideoSectionState()
    }

    sealed interface UiIntent {
        data class LoadDiscoverVideos(
            val page: Int = 1,
            val categoryId: Int? = null,
            val isRefresh: Boolean = false
        ) : UiIntent

        data object LoadMoreDiscover : UiIntent
        data object RefreshDiscover : UiIntent
        data class LoadMoreDiscoverCategory(val categoryId: Int?) : UiIntent
        data class RefreshDiscoverCategory(val categoryId: Int?) : UiIntent
        data class SelectCategory(val categoryId: Int?) : UiIntent
        data class Search(val keyword: String) : UiIntent
        data object LoadMoreSearch : UiIntent
        data object RefreshSearch : UiIntent
        data object ClearSearch : UiIntent
        data object LoadContinueWatching : UiIntent
        data object LoadSearchSuggestions : UiIntent
        data class QuickSearch(val keyword: String) : UiIntent
        data object ClearSearchHistory : UiIntent
        data object ClearRecentSearchVideos : UiIntent
        data class OpenContinueWatching(
            val videoId: Long,
            val sourceKey: String,
            val episodeIndex: Int
        ) : UiIntent
    }

    sealed interface UiEffect {
        data class ShowError(val message: String) : UiEffect
        data class ShowToast(val message: String) : UiEffect
        data class OpenPlayer(
            val videoId: Long,
            val sourceKey: String,
            val episodeIndex: Int
        ) : UiEffect
    }

    sealed interface Mutation {
        data class CategoriesLoaded(val categories: List<Category>) : Mutation
        data class NetworkChanged(val isOffline: Boolean) : Mutation
        data class DiscoverLoadStarted(
            val page: Int,
            val isRefresh: Boolean,
            val categoryId: Int?
        ) : Mutation

        data class LatestVideosRestored(val videos: List<Video>, val categoryId: Int? = null) : Mutation
        data class SearchResultsRestored(val videos: List<Video>, val query: String) : Mutation

        data class DiscoverLoadSucceeded(
            val videos: List<Video>,
            val page: Int,
            val categoryId: Int?
        ) : Mutation

        data class DiscoverLoadFailed(
            val message: String,
            val categoryId: Int?,
            val page: Int
        ) : Mutation
        data class SearchInputChanged(val input: String) : Mutation
        data class SearchLoadStarted(
            val page: Int,
            val query: String,
            val isRefresh: Boolean = false
        ) : Mutation

        data class SearchLoadSucceeded(
            val videos: List<Video>,
            val page: Int,
            val query: String
        ) : Mutation

        data class SearchLoadFailed(val message: String, val query: String) : Mutation
        data object SearchCleared : Mutation
        data class CategoryChanged(val categoryId: Int?) : Mutation
        data class VisibleCategoriesUpdated(
            val visibleCategories: List<Category>,
            val selectedCategoryIds: Set<Int>
        ) : Mutation

        data class ContinueWatchingLoaded(
            val items: List<WatchHistoryItem>
        ) : Mutation

        data class SearchSuggestionsLoaded(
            val history: List<String>
        ) : Mutation
        data class RecentSearchVideosChanged(val videos: List<Video>) : Mutation

        data class DownloadStatusChanged(
            val activeCount: Int,
            val running: Boolean,
            val progress: Int
        ) : Mutation
    }
}
