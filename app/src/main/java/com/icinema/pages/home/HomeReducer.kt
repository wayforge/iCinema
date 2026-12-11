package com.icinema.pages.home

import javax.inject.Inject

class HomeReducer @Inject constructor() {
    fun reduce(
        current: HomeContract.UiState,
        mutation: HomeContract.Mutation
    ): HomeContract.UiState {
        return when (mutation) {
            is HomeContract.Mutation.CategoriesLoaded -> {
                current.copy(categories = mutation.categories)
            }

            is HomeContract.Mutation.NetworkChanged -> current.copy(isOffline = mutation.isOffline)

            is HomeContract.Mutation.DiscoverLoadStarted -> {
                val currentSection = current.discoverStates[mutation.categoryId]
                    ?: HomeContract.VideoSectionState()
                val hasContent = currentSection.hasLatestResult || currentSection.videos.isNotEmpty()
                val nextSection = currentSection.copy(
                    isLoading = mutation.page == 1 && !mutation.isRefresh && !hasContent,
                    isBackgroundLoading = mutation.page == 1 && !mutation.isRefresh && hasContent,
                    isRefreshing = mutation.isRefresh,
                    isLoadingMore = mutation.page > 1,
                    error = null,
                    showingPreviousLatestVideos = false,
                    currentPage = currentSection.currentPage
                )
                current.copy(
                    discoverStates = current.discoverStates + (mutation.categoryId to nextSection),
                    selectedCategoryId = mutation.categoryId
                )
            }

            is HomeContract.Mutation.LatestVideosRestored -> {
                val currentSection = current.discoverStates[mutation.categoryId] ?: HomeContract.VideoSectionState()
                val nextSection = currentSection.copy(
                    videos = mutation.videos,
                    isLoading = false,
                    isBackgroundLoading = !currentSection.isRefreshing,
                    hasLatestResult = true,
                    hasMorePages = mutation.videos.isNotEmpty()
                )
                current.copy(discoverStates = current.discoverStates + (mutation.categoryId to nextSection))
            }

            is HomeContract.Mutation.DiscoverLoadSucceeded -> {
                val currentSection = current.discoverStates[mutation.categoryId]
                    ?: HomeContract.VideoSectionState()
                val mergedVideos = if (mutation.page > 1) {
                    val existingIds = currentSection.videos.map { it.id }.toSet()
                    currentSection.videos + mutation.videos.filter { it.id !in existingIds }
                } else {
                    mutation.videos
                }
                val nextSection = currentSection.copy(
                    isLoading = false,
                    isBackgroundLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    videos = mergedVideos,
                    error = null,
                    hasLatestResult = true,
                    showingPreviousLatestVideos = false,
                    currentPage = mutation.page,
                    hasMorePages = mutation.videos.isNotEmpty()
                )
                current.copy(
                    discoverStates = current.discoverStates + (mutation.categoryId to nextSection)
                )
            }

            is HomeContract.Mutation.DiscoverLoadFailed -> {
                val currentSection = current.discoverStates[mutation.categoryId]
                    ?: HomeContract.VideoSectionState()
                val nextSection = currentSection.copy(
                    isLoading = false,
                    isBackgroundLoading = false,
                    isRefreshing = false,
                    isLoadingMore = false,
                    error = mutation.message,
                    showingPreviousLatestVideos = mutation.page == 1 && currentSection.hasLatestResult
                )
                current.copy(
                    discoverStates = current.discoverStates + (mutation.categoryId to nextSection)
                )
            }

            is HomeContract.Mutation.SearchInputChanged -> {
                current.copy(
                    searchState = current.searchState.copy(input = mutation.input)
                )
            }

            is HomeContract.Mutation.SearchLoadStarted -> {
                val sameQuery = mutation.query == current.searchState.query
                val previous = if (sameQuery) current.searchState.results else HomeContract.VideoSectionState()
                val showBackgroundProgress = mutation.page == 1 && !mutation.isRefresh && previous.hasLatestResult
                current.copy(
                    searchState = current.searchState.copy(
                        query = mutation.query,
                        isSearching = true,
                        hasSearched = mutation.query.isNotBlank(),
                        results = previous.copy(
                            isLoading = mutation.page == 1 && !mutation.isRefresh && !showBackgroundProgress,
                            isBackgroundLoading = showBackgroundProgress,
                            isRefreshing = mutation.isRefresh,
                            isLoadingMore = mutation.page > 1,
                            error = null,
                            showingPreviousLatestVideos = false
                        )
                    )
                )
            }

            is HomeContract.Mutation.SearchResultsRestored -> {
                if (mutation.query != current.searchState.query) return current
                val search = current.searchState
                current.copy(searchState = search.copy(results = search.results.copy(
                    videos = mutation.videos,
                    isLoading = false,
                    isBackgroundLoading = !search.results.isRefreshing,
                    hasLatestResult = true,
                    hasMorePages = mutation.videos.isNotEmpty()
                )))
            }

            is HomeContract.Mutation.SearchLoadSucceeded -> {
                if (mutation.query != current.searchState.query) return current
                val mergedVideos = if (mutation.page > 1) {
                    val existingIds = current.searchState.results.videos.map { it.id }.toSet()
                    current.searchState.results.videos + mutation.videos.filter { it.id !in existingIds }
                } else {
                    mutation.videos
                }
                current.copy(
                    searchState = current.searchState.copy(
                        query = mutation.query,
                        isSearching = false,
                        hasSearched = mutation.query.isNotBlank(),
                        results = current.searchState.results.copy(
                            isLoading = false,
                            isBackgroundLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            videos = mergedVideos,
                            error = null,
                            hasLatestResult = true,
                            currentPage = mutation.page,
                            hasMorePages = mutation.videos.isNotEmpty()
                        )
                    )
                )
            }

            is HomeContract.Mutation.SearchLoadFailed -> {
                if (mutation.query != current.searchState.query) return current
                current.copy(
                    searchState = current.searchState.copy(
                        isSearching = false,
                        results = current.searchState.results.copy(
                            isLoading = false,
                            isBackgroundLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            error = mutation.message,
                            showingPreviousLatestVideos = current.searchState.results.hasLatestResult
                        )
                    )
                )
            }

            HomeContract.Mutation.SearchCleared -> {
                current.copy(searchState = HomeContract.SearchSectionState())
            }

            is HomeContract.Mutation.CategoryChanged -> {
                current.copy(selectedCategoryId = mutation.categoryId)
            }

            is HomeContract.Mutation.VisibleCategoriesUpdated -> {
                val visibleIds = mutation.visibleCategories.map { it.id }.toSet()
                val currentSelected = current.selectedCategoryId
                val nextSelected = if (currentSelected != null && currentSelected !in visibleIds) {
                    null
                } else {
                    currentSelected
                }
                val nextDiscoverStates = buildMap<Int?, HomeContract.VideoSectionState> {
                    current.discoverStates.forEach { (categoryId, section) ->
                        if (categoryId == null || categoryId in visibleIds) {
                            put(categoryId, section)
                        }
                    }
                }
                val resolvedDiscoverStates = if (nextDiscoverStates.isEmpty()) {
                    mapOf<Int?, HomeContract.VideoSectionState>(
                        null to HomeContract.VideoSectionState()
                    )
                } else {
                    nextDiscoverStates
                }
                current.copy(
                    discoverStates = resolvedDiscoverStates,
                    visibleCategories = mutation.visibleCategories,
                    selectedCategoryIds = mutation.selectedCategoryIds,
                    selectedCategoryId = nextSelected
                )
            }

            is HomeContract.Mutation.ContinueWatchingLoaded -> {
                current.copy(
                    continueWatching = mutation.items
                )
            }

            is HomeContract.Mutation.SearchSuggestionsLoaded -> {
                current.copy(
                    searchHistory = mutation.history
                )
            }

            is HomeContract.Mutation.RecentSearchVideosChanged -> {
                current.copy(recentSearchVideos = mutation.videos)
            }

            is HomeContract.Mutation.DownloadStatusChanged -> {
                current.copy(
                    downloadActiveCount = mutation.activeCount.coerceAtLeast(0),
                    downloadRunning = mutation.running,
                    downloadProgress = mutation.progress.coerceIn(0, 100)
                )
            }
        }
    }
}
