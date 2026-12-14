package com.icinema.pages.detail

import android.view.ViewGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.descendants
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.platform.app.InstrumentationRegistry
import com.icinema.pages.widgets.*
import com.icinema.ui.theme.iCinemaTheme
import com.icinema.pages.detail.ui.DetailContent
import com.icinema.pages.detail.ui.DetailPlaybackSection
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class DetailUiTest {
    @get:Rule val compose = createComposeRule()

    private fun items(count: Int) = List(count) {
        EpisodeItemUi(EpisodeTarget(42, "source-a", it), "第${it + 1}集")
    }

    private fun playableEpisodes(count: Int) = List(count) {
        PlayableEpisode(it, "第${it + 1}集", "https://example.test/$it.m3u8", isHls = true)
    }

    private fun enterKeyboardMode() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        compose.waitForIdle()
    }

    @Test fun sparseEpisodeBodyAndMoreAreIndependentFortyEightDpTargets() {
        val entries = listOf(0, 3, 8).map { EpisodeItemUi(EpisodeTarget(42, "a", it), "第${it + 1}集") }
        val played = mutableListOf<EpisodeTarget>()
        val more = mutableListOf<EpisodeTarget>()
        compose.setContent { iCinemaTheme {
            Box(Modifier.width(360.dp)) { EpisodePreview(entries, entries[0].id, played::add, more::add) }
        } }
        compose.onNodeWithContentDescription("第9集更多").assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf(entries[2].target), more); assertTrue(played.isEmpty()) }
        compose.onNodeWithContentDescription("播放第9集").assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(listOf(entries[2].target), played) }
    }

    @Test fun fullPickerActuallyShowsResumeAndRetainsLastAnchorAcrossReopen() {
        val entries = items(100)
        var open by mutableStateOf(true)
        var browse by mutableStateOf(EpisodeBrowseState())
        compose.setContent { iCinemaTheme {
            if (open) Box(Modifier.width(360.dp).height(480.dp)) {
                EpisodePickerContent(entries, "42/source-a", entries[49].id, browse,
                    { browse = it }, {}, {}, statusLabel = "上次观看 · 第50集")
            }
        } }
        compose.onNodeWithContentDescription("播放第50集").assertIsDisplayed()
        compose.onNodeWithText("上次观看 · 第50集").assertIsDisplayed()
        compose.onNodeWithText("首集").assertIsDisplayed()
        compose.onNodeWithText("回到续看").assertIsDisplayed()
        compose.onNodeWithText("末集").performClick()
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
        compose.onNodeWithText("第81集–第100集").assertIsSelected()
        val end = compose.runOnIdle { browse }
        compose.runOnIdle { open = false }
        compose.runOnIdle { open = true }
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
        compose.runOnIdle { assertEquals(end, browse) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun explicitRangeSurvivesTheFirstRowSharedWithAnotherRange() {
        val entries = items(100)
        var browse by mutableStateOf(EpisodeBrowseState())
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp).height(480.dp)) {
            EpisodePickerContent(entries, "42/source-a", entries.first().id, browse, { browse = it }, {}, {})
        } } }
        compose.waitUntilExactlyOneExists(hasTestTag("episode-list"), timeoutMillis = 5_000)
        compose.onNodeWithTag("episode-list").performScrollToIndex(0)
        compose.onNodeWithText("第21集–第40集").performClick().assertIsSelected()
        compose.onNodeWithContentDescription("播放第21集").assertIsDisplayed()
        compose.runOnIdle { assertEquals(entries[18].id, browse.firstVisibleItemId) }
    }

    @Test fun shortPickerReopensAtTheSamePartialNavigationOffset() {
        val entries = items(100)
        var open by mutableStateOf(true)
        var browse by mutableStateOf(EpisodeBrowseState())
        compose.setContent { iCinemaTheme {
            if (open) Box(Modifier.width(360.dp).height(240.dp)) {
                EpisodePickerContent(entries, "42/source-a", entries[49].id, browse, { browse = it }, {}, {})
            }
        } }
        val list = compose.onNodeWithTag("episode-list")
        compose.onNodeWithContentDescription("播放第50集").assertIsDisplayed()
        compose.onNodeWithText("选集导航").assertIsDisplayed().performClick()
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 24f) }
        val navigation = compose.runOnIdle { browse }
        assertTrue(navigation.offset > 0)
        assertNull(navigation.firstVisibleItemId)
        compose.runOnIdle { open = false }
        compose.runOnIdle { open = true }
        compose.onNodeWithText("末集").assertIsDisplayed()
        compose.runOnIdle { assertEquals(navigation, browse) }
    }

    @Test fun removedBrowseAnchorShowsNoticeBesideTheFallbackEpisode() {
        var entries by mutableStateOf(items(100))
        val target = entries[49].id
        var open by mutableStateOf(true)
        var browse by mutableStateOf(EpisodeBrowseState())
        compose.setContent { iCinemaTheme {
            if (open) Box(Modifier.width(360.dp).height(480.dp)) {
                EpisodePickerContent(entries, "42/source-a", target, browse, { browse = it }, {}, {})
            }
        } }
        compose.onNodeWithTag("episode-list").performScrollToIndex(0)
        compose.onNodeWithText("末集").performClick()
        val removed = compose.runOnIdle { checkNotNull(browse.firstVisibleItemId) }
        compose.runOnIdle { open = false }
        compose.runOnIdle { entries = entries.filterNot { it.id == removed }; open = true }
        compose.onNodeWithText("剧集已更新，已回到有效剧集").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放第50集").assertIsDisplayed()
    }

    @Test fun longTitleRemainsCompleteAtDoubleFontAndShortHeight() {
        val title = "2026年12月特别篇：穿越漫长旅途之后仍然完整显示的故事标题"
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                iCinemaTheme { Box(Modifier.width(360.dp).height(280.dp)) {
                    EpisodePickerContent(listOf(EpisodeItemUi(EpisodeTarget(42, "a", 8), title)),
                        "42/a", "42/a/8", EpisodeBrowseState(), {}, {}, {})
                } }
            }
        }
        compose.onNodeWithContentDescription("播放$title").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("${title}更多").assertWidthIsAtLeast(48.dp)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        compose.onNodeWithText(title, useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue(layouts.all { !it.didOverflowHeight && (0 until it.lineCount).none(it::isLineEllipsized) })
    }

    @Test fun previewUsesOnlyThreeRowsAroundTheActualResumeTarget() {
        val entries = items(100)
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp)) {
            EpisodePreview(entries, entries[49].id, {}, {})
        } } }
        compose.onNodeWithContentDescription("播放第47集").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放第50集").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放第55集").assertIsDisplayed()
        compose.onNodeWithContentDescription("播放第46集").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放第56集").assertDoesNotExist()
    }

    @Test fun committedPlaybackTargetRepositionsButPendingSelectionDoesNot() {
        val entries = items(100)
        var selected by mutableStateOf(entries[49].id)
        var committed by mutableStateOf(entries[49].id)
        var browse by mutableStateOf(EpisodeBrowseState())
        var open by mutableStateOf(true)
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp).height(480.dp)) {
            if (open) {
                EpisodePickerContent(entries, "42/source-a", selected, browse, { browse = it }, {}, {},
                    relocationId = committed)
            }
        } } }
        compose.onNodeWithText("末集").performClick()
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
        compose.runOnIdle { selected = entries[9].id; open = false }
        compose.runOnIdle { open = true }
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
        compose.runOnIdle { committed = selected }
        compose.onNodeWithContentDescription("播放第10集").assertIsDisplayed()
        compose.runOnIdle { assertEquals(committed, browse.targetId); open = false }
        compose.runOnIdle { open = true }
        compose.onNodeWithContentDescription("播放第10集").assertIsDisplayed()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun fullPickerRestoresFocusToTheTriggerOrItsOwnCloseButton() {
        var entries by mutableStateOf(playableEpisodes(100))
        var browse by mutableStateOf(EpisodeBrowseState())
        var downloads = 0
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp).height(480.dp)) {
            DetailPlaybackSection(42, "source-a", entries, 49, null, browse, { browse = it },
                {}, { _, _ -> }, {}, { downloads++ })
        } } }
        enterKeyboardMode()
        compose.onNodeWithText("全部100集").performClick()
        val triggerMatcher = hasContentDescription("第50集更多") and hasAnyAncestor(hasTestTag("episode-list"))
        val trigger = compose.onNode(triggerMatcher)
        trigger.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        trigger.assertIsFocused().performClick()
        compose.onNodeWithText("关闭").performClick()
        compose.waitUntilExactlyOneExists(triggerMatcher and isFocused(), timeoutMillis = 5_000)
        trigger.assertIsFocused().performClick()
        compose.runOnIdle { entries = entries.filterNot { it.index == 49 } }
        compose.onNodeWithText("下载").assertDoesNotExist()
        compose.onNodeWithContentDescription("关闭选集").assertIsFocused()
        compose.runOnIdle { entries = entries.take(3) }
        compose.onNodeWithContentDescription("关闭选集").assertIsFocused().performClick()
        compose.onNode(isFocused() and hasAnyDescendant(hasText("选集"))).assertIsFocused()
        compose.runOnIdle { assertEquals(0, downloads) }
    }

    @Test fun removedPreviewTriggerFallsBackToSectionWhenFullPickerIsNoLongerOffered() {
        var entries by mutableStateOf(playableEpisodes(10))
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp)) {
            DetailPlaybackSection(42, "source-a", entries, 0, null, EpisodeBrowseState(), {},
                {}, { _, _ -> }, {}, {})
        } } }
        compose.onNodeWithText("全部10集").assertExists()
        compose.onNodeWithContentDescription("第1集更多").performClick()
        compose.runOnIdle { entries = entries.drop(1).take(3) }
        compose.onNodeWithText("关闭").assertDoesNotExist()
        compose.onNode(isFocused() and hasAnyDescendant(hasText("选集"))).assertIsFocused()
    }

    @Test fun heroKeepsSynopsisPositionStableWithAndWithoutRealHistory() {
        val video = Video(42, "测试影片", "", null, null, null, "简介", "内地", "2026", null,
            "剧集", "source-a", "第50集\$https://example.test/50.m3u8", 100)
        var state by mutableStateOf(DetailContract.UiState(video = video, selectedPlaySource = "source-a"))
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp)) {
            DetailContent(state, {}, {}, { _, _ -> })
        } } }
        compose.onNodeWithText("剧情简介").performScrollTo()
        val before = compose.onNodeWithText("剧情简介").fetchSemanticsNode().boundsInRoot.top
        compose.runOnIdle { state = state.copy(hasPlaybackHistory = true,
            playbackHistory = WatchHistoryItem(1, 42, video.name, "", "source-a", 0, "第50集", 925_000, 1800_000, 0, false)) }
        compose.onNodeWithText("15:25").assertExists()
        val after = compose.onNodeWithText("剧情简介").fetchSemanticsNode().boundsInRoot.top
        assertEquals(before, after, 1f)
    }

    @Test fun legacyPlayerEntryKeepsLastRangeReachableUntilTaskSixMigration() {
        compose.setContent { iCinemaTheme {
            var range by remember { mutableStateOf(0) }
            EpisodePicker(List(100) { EpisodePickerItem(it, "第${it + 1}集") }, 49,
                range, { range = it }, {})
        } }
        compose.onNodeWithTag("legacy-episode-ranges").performScrollToIndex(4)
        compose.onNodeWithText("第81集–第100集").performClick()
        compose.onNodeWithContentDescription("播放第100集").assertExists()
    }

    @Test fun detailSparseMenuCapturesOriginalSourceAndBodyPlaysOnlyOnce() {
        val urls = (0..8).joinToString("#") {
            if (it in listOf(0, 3, 8)) "第${it + 1}集\$https://example.test/$it.m3u8"
            else "网页\$https://example.test/$it.html"
        }
        val video = Video(42, "测试影片", "", null, null, null, "简介", null, null, null,
            null, "source-a\$\$\$source-b", "$urls\$\$\$$urls", null)
        val intents = mutableListOf<DetailContract.UiIntent>()
        val plays = mutableListOf<Pair<String?, Int>>()
        compose.setContent { iCinemaTheme { DetailContent(
            DetailContract.UiState(video = video, selectedPlaySource = "source-b"), {}, intents::add,
            { source, index -> plays += source to index }) } }
        compose.onNodeWithContentDescription("第9集更多").performScrollTo().performClick()
        compose.onNodeWithText("投屏").performClick()
        compose.runOnIdle {
            assertEquals(listOf(DetailContract.UiIntent.OpenCastFlow("source-b", 8, 42)), intents)
            assertTrue(plays.isEmpty())
        }
        compose.onNodeWithContentDescription("播放第9集").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf("source-b" to 8), plays)
            assertEquals(DetailContract.UiIntent.SelectEpisode(8), intents.last())
        }
        compose.onNodeWithText("source-a").assertDoesNotExist()
        compose.onNodeWithText("source-b").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun detailFullSheetOpensAtResumeAndKeepsAnchorAfterDismiss() {
        val video = Video(42, "测试影片", "", null, null, null, "简介", null, null, null,
            null, "source-a", (0 until 100).joinToString("#") { "第${it + 1}集\$https://example.test/$it.m3u8" }, 100)
        compose.setContent { iCinemaTheme { DetailContent(
            DetailContract.UiState(video = video, selectedPlaySource = "source-a", selectedEpisode = 49), {}, {}, { _, _ -> }) } }
        enterKeyboardMode()
        compose.onNodeWithText("全部100集").performScrollTo().performClick()
        compose.onNode(hasContentDescription("播放第50集") and hasAnyAncestor(hasTestTag("episode-list"))).assertIsDisplayed()
        compose.onNodeWithText("末集").performClick()
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
        compose.onNodeWithContentDescription("关闭选集").performClick()
        compose.waitUntilExactlyOneExists(hasText("全部100集") and isFocused(), timeoutMillis = 5_000)
        compose.onNodeWithText("全部100集").assertIsFocused().performClick()
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
    }

    @Test fun sixEpisodesNeedNoFullPickerButAllBodiesAndMoreStayReachable() {
        val video = Video(42, "测试影片", "", null, null, null, "简介", null, null, null,
            null, "source-a", (0 until 6).joinToString("#") { "第${it + 1}集\$https://example.test/$it.m3u8" }, 6)
        compose.setContent { iCinemaTheme { Box(Modifier.width(360.dp)) { DetailContent(
            DetailContract.UiState(video = video, selectedPlaySource = "source-a"), {}, {}, { _, _ -> }) } } }
        compose.onNodeWithText("全部6集").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放第6集").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("第6集更多").assertIsDisplayed()
    }

    @Test fun sidePanelKeepsCloseAndLastEpisodeReachableAtDoubleFont() {
        val entries = items(100)
        var closed = false
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                iCinemaTheme {
                    var browse by remember { mutableStateOf(EpisodeBrowseState()) }
                    EpisodePickerModal({ closed = true }, sidePanel = true) {
                        Box(Modifier.width(360.dp).height(260.dp)) {
                            EpisodePickerContent(entries, "42/source-a", entries.last().id, browse, { browse = it }, {}, {})
                        }
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("播放第100集").assertIsDisplayed()
        compose.onNodeWithContentDescription("第100集更多").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("关闭选集").assertIsDisplayed().performClick()
        compose.waitUntil(timeoutMillis = 5_000) { closed }
        compose.runOnIdle { assertTrue(closed) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun nestedActionsAndCloseRemainReachableInAShortNativeWindowAtDoubleFont() {
        val item = EpisodeItemUi(EpisodeTarget(42, "source-a", 8),
            "2026年12月特别篇：穿越漫长旅途之后仍然完整显示的故事标题".repeat(8))
        val actions = mutableListOf<String>()
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                iCinemaTheme {
                    var open by remember { mutableStateOf(false) }
                    EpisodePickerModal({}, sidePanel = true) {
                        TextButton(onClick = { open = true }) { Text("剧集更多") }
                        if (open) EpisodeActionsDialog(item, { open = false },
                            onDownload = { actions += "下载"; open = false },
                            onCast = { actions += "投屏"; open = false },
                            onCopy = { actions += "复制链接"; open = false })
                    }
                }
            }
        }
        val actionLabels = listOf("下载", "投屏", "复制链接")
        for (label in actionLabels + "关闭") {
            compose.waitUntilExactlyOneExists(hasText("剧集更多"), timeoutMillis = 5_000)
            compose.onNodeWithText("剧集更多").performClick()
            onView(isRoot()).inRoot(isDialog()).check { root, _ ->
                val provider = (root as ViewGroup).descendants.filterIsInstance<DialogWindowProvider>().single()
                val window = provider.window
                window.setLayout(window.attributes.width, (260 * root.resources.displayMetrics.density).toInt())
                assertTrue(window.decorView.hasWindowFocus())
            }
            onView(isRoot()).inRoot(isDialog()).check { root, _ ->
                assertEquals((260 * root.resources.displayMetrics.density).toInt(), root.height)
            }
            compose.onNodeWithText("关闭").assertIsDisplayed()
            val button = compose.onNodeWithText(label)
            if (label != "关闭") button.performScrollTo()
            button.assertIsDisplayed().performClick()
            compose.waitUntilDoesNotExist(hasText("关闭"), timeoutMillis = 5_000)
        }
        compose.runOnIdle { assertEquals(actionLabels, actions) }
    }
}
