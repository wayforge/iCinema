package com.icinema.pages.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.icinema.data.local.RecentSearchVideoStore
import com.icinema.data.network.NetworkStatus
import com.icinema.domain.model.Category
import com.icinema.domain.model.DownloadTask
import com.icinema.pages.category.CategorySelectionStore
import com.icinema.pages.download.EpisodeDownloadManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val bizPort: HomeBizPort,
    private val reducer: HomeReducer,
    private val categorySelectionStore: CategorySelectionStore,
    private val downloadManager: EpisodeDownloadManager,
    private val recentSearchVideoStore: RecentSearchVideoStore,
    private val network: NetworkStatus
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeContract.UiState(isOffline = !network.online.value))
    val uiState: StateFlow<HomeContract.UiState> = _uiState.asStateFlow()

    private val _uiEffect = Channel<HomeContract.UiEffect>()
    val uiEffect: Flow<HomeContract.UiEffect> = _uiEffect.receiveAsFlow()
    private var searchJob: Job? = null

    init {
        loadCategories()
        loadDiscoverVideos()
        handleIntent(HomeContract.UiIntent.LoadContinueWatching)
        handleIntent(HomeContract.UiIntent.LoadSearchSuggestions)
        viewModelScope.launch {
            recentSearchVideoStore.videos.collect { videos ->
                commit(HomeContract.Mutation.RecentSearchVideosChanged(videos))
            }
        }
        observeDownloadStatus()
        viewModelScope.launch {
            network.online.collectLatest { online ->
                val wasOffline = _uiState.value.isOffline
                commit(HomeContract.Mutation.NetworkChanged(!online))
                if (online && wasOffline) {
                    loadCategories()
                    uiState.first { !it.discoverState.isLoadingAnyPage && !it.searchState.results.isLoadingAnyPage }
                    refreshDiscover()
                    refreshSearch()
                }
            }
        }
    }

    private fun observeDownloadStatus() {
        viewModelScope.launch {
            downloadManager.tasks.collect { tasks ->
                val active = tasks.filter {
                    it.status == DownloadTask.STATUS_RUNNING ||
                        it.status == DownloadTask.STATUS_QUEUED
                }
                val running = active.filter { it.status == DownloadTask.STATUS_RUNNING }
                val progress = running.firstOrNull()?.progress
                    ?: active.firstOrNull()?.progress
                    ?: 0
                commit(
                    HomeContract.Mutation.DownloadStatusChanged(
                        activeCount = active.size,
                        running = running.isNotEmpty(),
                        progress = progress
                    )
                )
            }
        }
    }

    private fun loadCategories() {
        viewModelScope.launch {
            bizPort.loadCategories()
                .onSuccess { categories ->
                    commit(HomeContract.Mutation.CategoriesLoaded(categories))
                    applyCategoryVisibility(categories)
                }
        }
    }

    fun reloadCategories() {
        loadCategories()
    }

    fun refreshPlaybackDrivenSections() {
        handleIntent(HomeContract.UiIntent.LoadContinueWatching)
    }

    private fun applyCategoryVisibility(categories: List<Category>) {
        val allCategoryIds = categories.map { it.id }.toSet()
        val persisted = if (categorySelectionStore.hasSavedSelection()) {
            categorySelectionStore.loadSelectedCategoryIds()
        } else {
            allCategoryIds
        }
        val resolved = categorySelectionStore.resolveVisibleCategoryIds(persisted, allCategoryIds)
        if (persisted != resolved || !categorySelectionStore.hasSavedSelection()) {
            categorySelectionStore.saveSelectedCategoryIds(resolved)
        }
        val visible = categories.filter { it.id in resolved }
        val currentSelected = _uiState.value.selectedCategoryId
        commit(HomeContract.Mutation.VisibleCategoriesUpdated(visible, resolved))

        if (currentSelected != null && currentSelected !in resolved) {
            loadDiscoverVideos()
        }
    }

    private fun loadDiscoverVideos(
        page: Int = 1,
        categoryId: Int? = null,
        isRefresh: Boolean = false
    ) {
        viewModelScope.launch {
            val previous = _uiState.value.discoverStates[categoryId]
            if (previous?.isLoadingAnyPage == true) return@launch
            commit(
                HomeContract.Mutation.DiscoverLoadStarted(
                    page = page,
                    isRefresh = isRefresh,
                    categoryId = categoryId
                )
            )

            if (page == 1 && previous?.hasLatestResult != true) {
                bizPort.loadCachedVideos(categoryId)?.let { videos ->
                    commit(HomeContract.Mutation.LatestVideosRestored(videos, categoryId))
                }
            }

            val result = network.requestWhileOnline { bizPort.loadVideos(page, categoryId, keyword = null) }
            if (result == null) {
                commit(HomeContract.Mutation.DiscoverLoadFailed("联网后会自动更新影片", categoryId, page))
                return@launch
            }

            result
                .onSuccess { videos ->
                    commit(
                        HomeContract.Mutation.DiscoverLoadSucceeded(
                            videos = videos,
                            page = page,
                            categoryId = categoryId
                        )
                    )
                }
                .onFailure {
                    commit(
                        HomeContract.Mutation.DiscoverLoadFailed(
                            message = "暂时没有获取到影片",
                            categoryId = categoryId,
                            page = page
                        )
                    )
                }
        }
    }

    private fun searchVideos(
        keyword: String,
        page: Int = 1,
        isRefresh: Boolean = false
    ) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val normalized = keyword.trim()
            val before = _uiState.value.searchState
            commit(
                HomeContract.Mutation.SearchLoadStarted(
                    page = page,
                    query = normalized,
                    isRefresh = isRefresh
                )
            )

            if (page == 1 && !isRefresh) {
                bizPort.saveSearchKeyword(normalized)
                loadSearchSuggestions()
            }

            if (page == 1 && (before.query != normalized || !before.results.hasLatestResult)) {
                bizPort.loadCachedSearch(normalized)?.let { videos ->
                    commit(HomeContract.Mutation.SearchResultsRestored(videos, normalized))
                }
            }
            val result = network.requestWhileOnline { bizPort.searchVideos(normalized, page = page) }
            if (result == null) {
                commit(HomeContract.Mutation.SearchLoadFailed("联网后会自动搜索，也可以查看搜索历史", normalized))
                return@launch
            }

            result
                .onSuccess { videos ->
                    if (!isActive) return@launch
                    commit(
                        HomeContract.Mutation.SearchLoadSucceeded(
                            videos = videos,
                            page = page,
                            query = normalized
                        )
                    )
                    if (page == 1) {
                        loadSearchSuggestions()
                    }
                }
                .onFailure {
                    if (!isActive) return@launch
                    commit(HomeContract.Mutation.SearchLoadFailed("暂时没有获取到搜索结果", normalized))
                }
        }
    }

    fun handleIntent(intent: HomeContract.UiIntent) {
        when (intent) {
            is HomeContract.UiIntent.LoadDiscoverVideos -> loadDiscoverVideos(
                page = intent.page,
                categoryId = intent.categoryId,
                isRefresh = intent.isRefresh
            )
            HomeContract.UiIntent.LoadMoreDiscover -> loadMoreDiscover()
            HomeContract.UiIntent.RefreshDiscover -> refreshDiscover()
            is HomeContract.UiIntent.LoadMoreDiscoverCategory -> loadMoreDiscover(intent.categoryId)
            is HomeContract.UiIntent.RefreshDiscoverCategory -> refreshDiscover(intent.categoryId)
            is HomeContract.UiIntent.SelectCategory -> selectCategory(intent.categoryId)
            is HomeContract.UiIntent.Search -> search(intent.keyword)
            HomeContract.UiIntent.LoadMoreSearch -> loadMoreSearch()
            HomeContract.UiIntent.RefreshSearch -> refreshSearch()
            HomeContract.UiIntent.ClearSearch -> clearSearch()
            HomeContract.UiIntent.LoadContinueWatching -> loadContinueWatching()
            HomeContract.UiIntent.LoadSearchSuggestions -> loadSearchSuggestions()
            is HomeContract.UiIntent.QuickSearch -> search(intent.keyword)
            HomeContract.UiIntent.ClearSearchHistory -> clearSearchHistory()
            HomeContract.UiIntent.ClearRecentSearchVideos -> recentSearchVideoStore.clear()
            is HomeContract.UiIntent.OpenContinueWatching -> openContinueWatching(
                videoId = intent.videoId,
                sourceKey = intent.sourceKey,
                episodeIndex = intent.episodeIndex
            )
        }
    }

    fun updateSearchInput(input: String) {
        commit(HomeContract.Mutation.SearchInputChanged(input))
    }

    private fun loadMoreDiscover(categoryId: Int? = _uiState.value.selectedCategoryId) {
        if (!network.online.value || categoryId != _uiState.value.selectedCategoryId) return
        val currentState = _uiState.value.discoverStates[categoryId]
            ?: HomeContract.VideoSectionState()
        if (!currentState.isLoadingAnyPage && currentState.hasMorePages) {
            handleIntent(
                HomeContract.UiIntent.LoadDiscoverVideos(
                    page = currentState.currentPage + 1,
                    categoryId = categoryId
                )
            )
        }
    }

    private fun refreshDiscover(categoryId: Int? = _uiState.value.selectedCategoryId) {
        val currentState = _uiState.value.discoverStates[categoryId]
            ?: HomeContract.VideoSectionState()
        if (currentState.isLoadingAnyPage) return

        handleIntent(
            HomeContract.UiIntent.LoadDiscoverVideos(
                page = 1,
                categoryId = categoryId,
                isRefresh = true
            )
        )
    }

    private fun selectCategory(categoryId: Int?) {
        if (_uiState.value.selectedCategoryId != categoryId) {
            val targetState = _uiState.value.discoverStates[categoryId]
            if (targetState != null && (targetState.error == null || !network.online.value)) {
                commit(HomeContract.Mutation.CategoryChanged(categoryId))
            } else {
                handleIntent(HomeContract.UiIntent.LoadDiscoverVideos(page = 1, categoryId = categoryId))
            }
        }
    }

    private fun search(keyword: String) {
        if (keyword.isBlank()) {
            clearSearch()
            return
        }
        updateSearchInput(keyword.trim())
        searchVideos(keyword = keyword, page = 1)
    }

    private fun loadMoreSearch() {
        if (!network.online.value) return
        val currentState = _uiState.value.searchState
        val results = currentState.results
        if (currentState.query.isBlank()) return
        if (!results.isLoadingAnyPage && results.hasMorePages) {
            searchVideos(keyword = currentState.query, page = results.currentPage + 1)
        }
    }

    private fun refreshSearch() {
        val currentState = _uiState.value.searchState
        val results = currentState.results
        if (currentState.query.isBlank()) return
        if (results.isLoadingAnyPage) return

        searchVideos(
            keyword = currentState.query,
            page = 1,
            isRefresh = true
        )
    }

    private fun clearSearch() {
        searchJob?.cancel()
        commit(HomeContract.Mutation.SearchCleared)
        loadSearchSuggestions()
    }

    private fun loadContinueWatching() {
        viewModelScope.launch {
            bizPort.loadContinueWatching(limit = 10)
                .onSuccess { items ->
                    commit(HomeContract.Mutation.ContinueWatchingLoaded(items))
                }
                .onFailure {
                    commit(HomeContract.Mutation.ContinueWatchingLoaded(emptyList()))
                }
        }
    }

    private fun loadSearchSuggestions() {
        viewModelScope.launch {
            val history = bizPort.loadSearchHistory(limit = 20).getOrDefault(emptyList())
            commit(HomeContract.Mutation.SearchSuggestionsLoaded(history))
        }
    }

    private fun clearSearchHistory() {
        searchJob?.cancel()
        commit(HomeContract.Mutation.SearchCleared)
        viewModelScope.launch {
            bizPort.clearSearchHistory()
            loadSearchSuggestions()
        }
    }

    fun recordOpenedSearchResult(videoId: Long) {
        val video = _uiState.value.searchState.results.videos.find { it.id == videoId }
        if (video != null) recentSearchVideoStore.record(video)
    }

    private fun openContinueWatching(videoId: Long, sourceKey: String, episodeIndex: Int) {
        emitEffect(
            HomeContract.UiEffect.OpenPlayer(
                videoId = videoId,
                sourceKey = sourceKey,
                episodeIndex = episodeIndex
            )
        )
    }

    private fun commit(mutation: HomeContract.Mutation) {
        _uiState.value = reducer.reduce(_uiState.value, mutation)
    }

    private fun emitEffect(effect: HomeContract.UiEffect) {
        _uiEffect.trySend(effect)
    }
}
