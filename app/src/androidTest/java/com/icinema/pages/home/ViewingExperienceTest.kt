package com.icinema.pages.home

import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.detail.DetailContract
import com.icinema.pages.detail.ui.DetailContent
import com.icinema.pages.home.components.VideoGrid
import com.icinema.pages.player.PlayerChromeUi
import com.icinema.pages.player.PlayerContract
import com.icinema.pages.player.PlayerSurfaceSection
import com.icinema.pages.widgets.EpisodePicker
import com.icinema.pages.widgets.EpisodePickerItem
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewingExperienceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun switchingTabsRestoresTheBrowsingPosition() {
        val videos = (0..59).map { video.copy(id = 100L + it, name = "影片$it") }
        showHome(HomeContract.UiState(discoverStates = mapOf(null to HomeContract.VideoSectionState(videos = videos))))
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToIndex(40)
        compose.onNodeWithText("影片39").assertIsDisplayed()
        compose.onNodeWithText("片库").performClick()
        compose.onNodeWithText("首页").performClick()
        compose.onNodeWithText("影片39").assertIsDisplayed()
    }

    @Test
    fun returningToSearchResultsDoesNotReopenInputEditing() {
        showHome(HomeContract.UiState(searchState = HomeContract.SearchSectionState(
            input = "测试", query = "测试", hasSearched = true,
            results = HomeContract.VideoSectionState(videos = listOf(video))
        )), initialTab = HomeTab.Search)
        compose.onNodeWithContentDescription("搜索关键词").assertIsNotFocused()
        compose.onNodeWithText("片库").performClick()
        compose.onNodeWithText("搜索", useUnmergedTree = true).performClick()
        compose.onNodeWithContentDescription("搜索关键词").assertIsNotFocused()
    }

    @Test
    fun detailHidesWebOnlySourcesAndCannotOpenThem() {
        compose.setContent {
            iCinemaTheme {
                DetailContent(
                    state = DetailContract.UiState(video = video.copy(playFrom = "网页", playUrl = "正片\$https://example.test/play.html")),
                    onBackClick = {}, onIntent = {}, onOpenPlayer = { _, _ -> error("Unsupported source opened") }
                )
            }
        }
        compose.onNodeWithText("暂无可用片源").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun detailPreservesEpisodeIdentityAfterRemovingUnsupportedEpisodes() {
        var opened: Pair<String?, Int>? = null
        compose.setContent {
            iCinemaTheme {
                DetailContent(
                    state = DetailContract.UiState(video = video.copy(playUrl = "网页\$https://example.test/play.html#可播放正片\$https://example.test/2.m3u8"),
                        selectedPlaySource = "source-a", selectedEpisode = 1),
                    onBackClick = {}, onIntent = {}, onOpenPlayer = { source, episode -> opened = source to episode }
                )
            }
        }
        compose.onAllNodesWithText("可播放正片").onLast().performScrollTo().performClick()
        compose.runOnIdle { assertEquals("source-a" to 1, opened) }
        compose.onNodeWithText("网页").assertDoesNotExist()
    }

    @Test
    fun playerShowsAnExplicitPreparationMessage() {
        compose.setContent {
            iCinemaTheme(darkTheme = true) {
                PlayerSurfaceSection(
                    chrome = PlayerChromeUi(isPreparing = true), progress = PlayerContract.ProgressUi(),
                    player = null, onBackClick = {}, onIntent = {}
                )
            }
        }
        compose.onNodeWithText("正在准备播放").assertIsDisplayed()
    }

    @Test
    fun episodeActionsMeetTheMinimumTouchSizeOnCompactScreens() {
        val datedVideo = video.copy(playUrl = "20241231\$https://example.test/1.m3u8#20250101\$https://example.test/2.m3u8")
        compose.setContent {
            CompactDarkTheme {
                DetailContent(
                    state = DetailContract.UiState(video = datedVideo, selectedPlaySource = "source-a"),
                    onBackClick = {}, onIntent = {}, onOpenPlayer = { _, _ -> }
                )
            }
        }
        compose.onNodeWithContentDescription("投屏 20241231").performScrollTo()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("下载 20241231")
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun denseEpisodeCellsKeepMinimumTouchWidthOnCompactScreens() {
        compose.setContent {
            CompactDarkTheme {
                EpisodePicker(
                    episodes = (0..5).map { EpisodePickerItem(it, "第${it + 1}集") },
                    selectedEpisode = 0, selectedRange = 0, onSelectRange = {}, onSelectEpisode = {},
                    modifier = Modifier.padding(horizontal = 20.dp)
                )
            }
        }
        compose.onNodeWithText("1").assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun compactDarkHomeKeepsSearchAndLibraryAccessibleWithLargeText() {
        showHome(compactDark = true)
        compose.onNodeWithContentDescription("搜索影片").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("搜索关键词").assertIsDisplayed()
        compose.onNodeWithText("片库").performClick()
        compose.onNodeWithText("我的收藏").assertIsDisplayed()
    }

    @Test
    fun compactDetailKeepsPlaybackAndExpandedDescriptionReachableWithLargeText() {
        compose.setContent {
            CompactDarkTheme {
                DetailContent(
                    state = DetailContract.UiState(video = video, selectedPlaySource = "source-a"),
                    onBackClick = {}, onIntent = {}, onOpenPlayer = { _, _ -> }
                )
            }
        }
        compose.onNodeWithText("立即播放").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("展开简介").performScrollTo().performClick()
        compose.onNodeWithText("收起简介").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun offlineHomeKeepsSavedCardsWithoutARetryButton() {
        showHome(HomeContract.UiState(
            isOffline = true,
            discoverStates = mapOf(null to HomeContract.VideoSectionState(videos = listOf(video), hasLatestResult = true))
        ))
        compose.onNodeWithText("离线 · 显示上次内容").assertIsDisplayed()
        compose.onNodeWithText("测试影片").assertIsDisplayed()
        compose.onNodeWithText("重试").assertDoesNotExist()
    }

    @Test
    fun offlineDetailShowsLastDetailsOrExplainsMissingContentWithoutRetry() {
        var state by mutableStateOf(DetailContract.UiState(isOffline = true))
        compose.setContent {
            iCinemaTheme {
                DetailContent(state, onBackClick = {}, onIntent = {}, onOpenPlayer = { _, _ -> })
            }
        }
        compose.onNodeWithText("还没有保存这部影片的详情").assertIsDisplayed()
        compose.onNodeWithText("重试").assertDoesNotExist()
        compose.runOnIdle { state = state.copy(video = video, selectedPlaySource = "source-a") }
        compose.onNodeWithText("测试影片").assertIsDisplayed()
        compose.onNodeWithText("离线 · 显示上次详情，已缓存的剧集仍可播放").assertIsDisplayed()
        compose.onNodeWithText("重试").assertDoesNotExist()
    }

    @Test
    fun networkFailureKeepsHomeSearchAvailable() {
        showHome(HomeContract.UiState(discoverStates = mapOf(
            null to HomeContract.VideoSectionState(error = "网络连接失败")
        )))
        compose.onNodeWithContentDescription("搜索影片").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("搜索关键词").assertIsDisplayed()
    }

    @Test
    fun failedPaginationWaitsForExplicitRetry() {
        var automaticLoads = 0
        var retries = 0
        compose.setContent {
            iCinemaTheme {
                VideoGrid(
                    videos = listOf(video), isLoading = false, error = "分页请求失败",
                    isBackgroundLoading = false, isRefreshing = false, isLoadingMore = false,
                    hasMorePages = true, onRetry = { retries++ }, onRefresh = {},
                    onVideoClick = {}, onLoadMore = { automaticLoads++ }, emptyContent = {}
                )
            }
        }
        compose.runOnIdle { assertEquals(0, automaticLoads) }
        compose.onNodeWithText("重试").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun homeResumesTheOriginalSourceAndEpisodeDirectly() {
        var opened: Triple<Long, String, Int>? = null
        showHome(HomeContract.UiState(continueWatching = listOf(history)),
            onContinue = { id, source, episode -> opened = Triple(id, source, episode) })
        compose.onNodeWithText("测试续播影片").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(Triple(42L, "source-a", 3), opened) }
    }

    @Test
    fun homeSearchIconFocusesInputAndBottomTabDoesNotReopenIt() {
        var submitted = ""
        showHome(onSearch = { submitted = it })
        compose.onNodeWithText("搜索影片").assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索影片").performClick()
        compose.onNodeWithText("输入片名或关键词，找一部想看的影片。").assertIsDisplayed()
        compose.onNodeWithContentDescription("搜索关键词").assertIsFocused().performTextInput("三体")
        compose.onNodeWithContentDescription("提交搜索").performClick()
        compose.onNodeWithContentDescription("搜索关键词").assertIsNotFocused()
        compose.runOnIdle { assertEquals("三体", submitted) }

        compose.onNodeWithText("首页").performClick()
        compose.onNodeWithText("搜索").performClick()
        compose.onNodeWithContentDescription("搜索关键词").assertIsNotFocused()
    }

    @Test
    fun recentFilmsOpenDirectlyAndCanBeClearedWithoutClearingKeywords() {
        var opened: Long? = null
        showHome(
            state = HomeContract.UiState(searchHistory = listOf("科幻"), recentSearchVideos = listOf(video)),
            initialTab = HomeTab.Search,
            onVideo = { opened = it }
        )

        compose.onNodeWithText("最近打开").assertIsDisplayed()
        compose.onNodeWithText("测试影片").performClick()
        compose.runOnIdle { assertEquals(video.id, opened) }
        compose.onNodeWithContentDescription("清空最近打开的影片").performClick()
        compose.onNodeWithText("确认清空").performClick()

        compose.onNodeWithText("最近打开").assertDoesNotExist()
        compose.onNodeWithText("科幻").assertIsDisplayed()
    }

    @Test
    fun searchResultClickUsesTheRecordingEntryPoint() {
        var opened: Long? = null
        showHome(
            state = HomeContract.UiState(searchState = HomeContract.SearchSectionState(
                input = "测试", query = "测试", hasSearched = true,
                results = HomeContract.VideoSectionState(videos = listOf(video))
            )),
            initialTab = HomeTab.Search,
            onSearchResult = { opened = it }
        )

        compose.onNodeWithText("测试影片").performClick()
        compose.runOnIdle { assertEquals(video.id, opened) }
    }

    @Test
    fun libraryMakesFavoritesHistoryAndDownloadsDirectlyAccessible() {
        var action = ""
        showHome(onFavorite = { action = "favorite" }, onHistory = { action = "history" },
            onDownloads = { action = "downloads" })
        compose.onNodeWithText("片库").performClick()
        compose.onNodeWithText("我的收藏").performClick()
        compose.runOnIdle { assertEquals("favorite", action) }
        compose.onNodeWithText("观看历史").performClick()
        compose.runOnIdle { assertEquals("history", action) }
        compose.onNodeWithText("离线下载").performClick()
        compose.runOnIdle { assertEquals("downloads", action) }
        compose.onNodeWithText("猜你喜欢").assertDoesNotExist()
        compose.onNodeWithContentDescription("广告过滤").assertDoesNotExist()
    }

    @Test
    fun searchShowsRealHistoryWithoutFabricatedTrendingKeywords() {
        var selected = ""
        showHome(HomeContract.UiState(searchHistory = listOf("真实历史")),
            initialTab = HomeTab.Search, onSearch = { selected = it })
        compose.onNodeWithText("真实历史").performClick()
        compose.runOnIdle { assertEquals("真实历史", selected) }
        compose.onNodeWithText("热门搜索").assertDoesNotExist()
    }

    @Test
    fun clearSearchHistoryRequiresConfirmation() {
        var clears = 0
        showHome(HomeContract.UiState(searchHistory = listOf("真实历史")),
            initialTab = HomeTab.Search, onClearHistory = { clears++ })
        compose.onNodeWithContentDescription("清空搜索历史").performClick()
        compose.runOnIdle { assertEquals(0, clears) }
        compose.onNodeWithText("取消").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("清空搜索历史？").fetchSemanticsNodes().isEmpty()
        }
        compose.runOnIdle { assertEquals(0, clears) }
        compose.onNodeWithContentDescription("清空搜索历史").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("确认清空").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("确认清空").performClick()
        compose.runOnIdle { assertEquals(1, clears) }
    }

    @Test
    fun homeWithNoHistoryDoesNotShowEmptyContinueWatchingPanel() {
        showHome()
        compose.onNodeWithText("继续观看").assertDoesNotExist()
        compose.onNodeWithContentDescription("搜索影片").assertIsDisplayed()
    }

    @Test
    fun detailPrimaryActionPlaysTheSelectedEpisode() {
        var opened: Pair<String?, Int>? = null
        compose.setContent {
            iCinemaTheme {
                DetailContent(
                    state = DetailContract.UiState(video = video, selectedPlaySource = "source-a", selectedEpisode = 1),
                    onBackClick = {}, onIntent = {},
                    onOpenPlayer = { source, episode -> opened = source to episode }
                )
            }
        }
        compose.onNodeWithText("立即播放").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("source-a" to 1, opened) }
    }

    @Test
    fun detailWithHistoryOffersContinuePlayback() {
        compose.setContent {
            iCinemaTheme {
                DetailContent(
                    state = DetailContract.UiState(video = video, selectedPlaySource = "source-a", hasPlaybackHistory = true),
                    onBackClick = {}, onIntent = {}, onOpenPlayer = { _, _ -> }
                )
            }
        }
        compose.onNodeWithText("继续播放").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun detailWithoutPlayableSourceDisablesPlayback() {
        compose.setContent {
            iCinemaTheme {
                DetailContent(
                    state = DetailContract.UiState(video = video.copy(playFrom = null, playUrl = null)),
                    onBackClick = {}, onIntent = {}, onOpenPlayer = { _, _ -> }
                )
            }
        }
        compose.onNodeWithText("暂无可用片源").performScrollTo().assertIsNotEnabled()
    }

    private fun showHome(
        state: HomeContract.UiState = HomeContract.UiState(),
        initialTab: HomeTab = HomeTab.Discover,
        onContinue: (Long, String, Int) -> Unit = { _, _, _ -> },
        onSearch: (String) -> Unit = {},
        onFavorite: () -> Unit = {},
        onHistory: () -> Unit = {},
        onDownloads: () -> Unit = {},
        onClearHistory: () -> Unit = {},
        onVideo: (Long) -> Unit = {},
        onSearchResult: (Long) -> Unit = {},
        compactDark: Boolean = false
    ) {
        compose.setContent {
            var tab by remember { mutableStateOf(initialTab) }
            var ui by remember { mutableStateOf(state) }
            val content: @Composable () -> Unit = {
                HomeShell(
                    state = ui, selectedTab = tab,
                    snackbarHostState = remember { SnackbarHostState() },
                    onTabSelected = { tab = it }, onRetryDiscover = {}, onRetrySearch = {},
                    onVideoClick = onVideo, onSearchResultClick = onSearchResult,
                    onRefreshDiscover = {}, onRefreshSearch = {},
                    onCategorySelected = {}, onSearch = onSearch,
                    onSearchInputChange = { ui = ui.copy(searchState = ui.searchState.copy(input = it)) },
                    onQuickSearch = onSearch, onClearSearch = {}, onClearSearchHistory = onClearHistory,
                    onClearRecentSearchVideos = { ui = ui.copy(recentSearchVideos = emptyList()) },
                    onOpenCategoryEditor = {}, onOpenHistory = onHistory, onOpenFavorite = onFavorite,
                    onOpenDownloads = onDownloads,
                    onContinueWatchingClick = onContinue,
                    onLoadMoreDiscover = {}, onLoadMoreSearch = {}
                )
            }
            if (compactDark) CompactDarkTheme(content) else iCinemaTheme(content = content)
        }
    }

    @Composable
    private fun CompactDarkTheme(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.6f)) {
            iCinemaTheme(darkTheme = true) {
                Box(Modifier.width(320.dp)) { content() }
            }
        }
    }

    private val history = WatchHistoryItem(1, 42, "测试续播影片", "", "source-a", 3, "第4集", 60_000, 120_000, 0, false)
    private val video = Video(42, "测试影片", "", null, null, null,
        "测试简介。".repeat(30), "内地", "2026", null, "剧集", "source-a", "第1集\$https://example.test/1.m3u8#第2集\$https://example.test/2.m3u8", null)
}
