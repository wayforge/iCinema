package com.icinema.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icinema.pages.widgets.LibraryMediaRow
import com.icinema.pages.widgets.LibraryTopBar
import com.icinema.ui.components.*
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ICinemaComponentsTest {
    @get:Rule val compose = createComposeRule()

    private fun content(fontScale: Float = 1f, dark: Boolean = false, body: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                iCinemaTheme(darkTheme = dark) {
                    Box(Modifier.width(360.dp).testTag("viewport")) { body() }
                }
            }
        }
    }

    private fun assertUnclipped(text: String) {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
        ) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        // Compose may reuse a wider paragraph for wrap-content Text (e.g. paragraph=816px,
        // layout=804px, glyphs=804px), so didOverflowWidth alone is not glyph clipping.
        assertFalse("Text exceeded its line limit: $text", layout.multiParagraph.didExceedMaxLines)
        assertEquals(text.length, layout.getLineEnd(layout.lineCount - 1))
        repeat(layout.lineCount) { line ->
            assertTrue("Left edge clipped: $text", layout.getLineLeft(line) >= -1f)
            assertTrue("Right edge clipped: $text", layout.getLineRight(line) <= layout.size.width + 1f)
            assertTrue("Bottom edge clipped: $text", layout.getLineBottom(line) <= layout.size.height + 1f)
        }
        val bounds = compose.onNodeWithText(text, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("viewport").getUnclippedBoundsInRoot()
        assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right)
    }

    @Test fun largeTextTitleAndPrimaryButtonWrapWithoutClipping() {
        val title = "这是一个需要完整显示的很长很长的页面标题"
        val label = "继续播放这个名称很长的电影并查看完整内容"
        content(fontScale = 2f) {
            Column {
                ICinemaTopBar(title, onBack = {}, actions = {
                    ICinemaIconAction("收藏", Icons.Default.Favorite, {})
                    ICinemaIconAction("更多", Icons.Default.MoreVert, {})
                })
                ICinemaPrimaryButton(label, {}, Modifier.fillMaxWidth())
            }
        }
        assertUnclipped(title)
        assertUnclipped(label)
        val titleBounds = compose.onNodeWithText(title).getUnclippedBoundsInRoot()
        val viewport = compose.onNodeWithTag("viewport").getUnclippedBoundsInRoot()
        assertEquals((viewport.left.value + viewport.right.value) / 2, (titleBounds.left.value + titleBounds.right.value) / 2, 0.6f)
        val actions = compose.onNodeWithContentDescription("收藏").getUnclippedBoundsInRoot()
        assertTrue("Large text actions need a separate row", actions.top >= titleBounds.bottom)
    }

    @Test fun legacyTopBarCentersTitleAndAlignsBackVisualWithPageGutter() {
        content {
            LibraryTopBar("收藏", {}, actions = {
                ICinemaIconAction("更多", Icons.Default.MoreVert, {})
            })
        }
        val viewport = compose.onNodeWithTag("viewport").getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("收藏").getUnclippedBoundsInRoot()
        assertEquals((viewport.left.value + viewport.right.value) / 2, (title.left.value + title.right.value) / 2, 0.6f)
        val visual = compose.onNodeWithContentDescription("返回", useUnmergedTree = true)
        visual.assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
        assertEquals(viewport.left.value + 20f, visual.getUnclippedBoundsInRoot().left.value, 0.6f)
        compose.onNodeWithContentDescription("返回").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("更多").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test fun legacyTopBarKeepsTheStatusBarInsetOwnedByTheOldEntry() {
        var topInset = 0f
        content {
            val density = LocalDensity.current
            topInset = with(density) { WindowInsets.statusBars.getTop(this).toDp().value }
            LibraryTopBar("旧入口", {})
        }
        val viewport = compose.onNodeWithTag("viewport").getUnclippedBoundsInRoot()
        val back = compose.onNodeWithContentDescription("返回").getUnclippedBoundsInRoot()
        assertEquals(viewport.top.value + topInset + 8f, back.top.value, 0.6f)
    }

    @Test fun legacyMediaRowTrailingActionDoesNotClickRow() {
        var rowClicks = 0
        var actionClicks = 0
        content {
            LibraryMediaRow(null, "电影", "昨天观看", { rowClicks++ }, trailing = {
                ICinemaIconAction("更多", Icons.Default.MoreVert, { actionClicks++ })
            })
        }
        compose.onNodeWithContentDescription("更多").performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, rowClicks); assertEquals(1, actionClicks) }
        compose.onNodeWithText("电影").performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, rowClicks) }
    }

    @Test fun disabledActionsAndCardsNeverInvokeCallbacks() {
        var clicks = 0
        content {
            Column {
                ICinemaPrimaryButton("播放", { clicks++ }, enabled = false)
                ICinemaIconAction("收藏", Icons.Default.Favorite, { clicks++ }, enabled = false)
                ICinemaPosterCard("海报", null, null, { clicks++ }, Modifier.width(104.dp), enabled = false)
                ICinemaMediaRow("电影", null, null, { clicks++ }, enabled = false)
                ICinemaSelectionChip("选项", false, { clicks++ }, enabled = false)
            }
        }
        listOf("播放", "海报", "电影", "选项").forEach {
            compose.onNodeWithText(it).assertIsNotEnabled().performTouchInput { click() }
        }
        compose.onNodeWithContentDescription("收藏").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(0, clicks) }
    }

    @Test fun selectedChipAndIconExposeStateAndAccessibleNames() {
        content(dark = true) {
            Column {
                ICinemaSelectionChip("完整的分类名称", true, {})
                ICinemaIconAction("取消收藏", Icons.Default.Favorite, {}, selected = true)
            }
        }
        compose.onNodeWithText("完整的分类名称").assertIsSelected().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("取消收藏").assertIsSelected().assertHasClickAction()
    }

    @Test fun compactPlayReservesTimeSlotAndWrapsAtLargeText() {
        val time = mutableStateOf<String?>(null)
        val label = "继续播放名称非常长的电影并且回到上次离开的地方"
        content(fontScale = 2f) {
            ICinemaPrimaryButton(label, {}, Modifier.fillMaxWidth().testTag("play"),
                supportingLabel = time.value, variant = ICinemaButtonVariant.Compact)
        }
        assertUnclipped(label)
        val before = compose.onNodeWithTag("play").getUnclippedBoundsInRoot()
        compose.runOnIdle { time.value = "12:34" }
        assertUnclipped("12:34")
        val after = compose.onNodeWithTag("play").getUnclippedBoundsInRoot()
        assertEquals(before, after)
        assertFalse(compose.onNodeWithTag("play").fetchSemanticsNode().config.contains(SemanticsProperties.ProgressBarRangeInfo))
    }

    @Test fun loadingButtonKeepsBoundsAndDisablesClick() {
        val loading = mutableStateOf(false)
        var clicks = 0
        content { ICinemaPrimaryButton("播放电影", { clicks++ }, Modifier.testTag("button"), loading = loading.value) }
        val before = compose.onNodeWithTag("button").getUnclippedBoundsInRoot()
        compose.runOnIdle { loading.value = true }
        compose.onNodeWithTag("button").assertIsNotEnabled().performTouchInput { click() }
        assertEquals(before, compose.onNodeWithTag("button").getUnclippedBoundsInRoot())
        compose.runOnIdle { assertEquals(0, clicks) }
    }

    @Test fun compactPlayKeepsTimeInlineAtNormalScale() {
        content {
            ICinemaPrimaryButton("继续播放", {}, supportingLabel = "12:34", variant = ICinemaButtonVariant.Compact)
        }
        val label = compose.onNodeWithText("继续播放", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val time = compose.onNodeWithText("12:34", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals((label.top.value + label.bottom.value) / 2, (time.top.value + time.bottom.value) / 2, 0.6f)
        assertTrue(time.left >= label.right)
    }

    @Test fun longSelectionLabelWrapsWithoutLosingItsFullAccessibleName() {
        val label = "需要完整显示并且仍然可以选择的非常长的分类名称"
        content(fontScale = 2f) { ICinemaSelectionChip(label, true, {}, Modifier.fillMaxWidth()) }
        assertUnclipped(label)
        compose.onNodeWithText(label).assertIsSelected().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
    }

    @Test fun unknownProgressDoesNotPretendToBeZero() {
        content { ICinemaProgress(null, "进度未知", Modifier.testTag("progress")) }
        compose.onNodeWithText("进度未知").assertExists()
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test fun knownProgressIsClampedAndExposedToAccessibility() {
        content { ICinemaProgress(1.5f, "已看完") }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo,
            ProgressBarRangeInfo(1f, 0f..1f))).assertExists()
    }

    @Test fun timelineExposesAdjustableProgressAndDisabledState() {
        var changed = -1f
        content {
            ICinemaTimeline(0.5f, { changed = it }, label = "播放位置", enabled = false)
        }
        compose.onNodeWithContentDescription("播放位置").assertIsNotEnabled()
        compose.runOnIdle { assertEquals(-1f, changed) }
    }

    @Test fun enabledTimelineCanBeAdjustedThroughAccessibility() {
        var changed = -1f
        content { ICinemaTimeline(.25f, { changed = it }, "播放位置") }
        compose.onNodeWithContentDescription("播放位置").performSemanticsAction(SemanticsActions.SetProgress) {
            assertTrue(it(.75f))
        }
        compose.runOnIdle { assertEquals(.75f, changed) }
    }

    @Test fun nonFiniteProgressAndUnknownTimelineDoNotPublishFakeRanges() {
        content {
            Column {
                ICinemaProgress(Float.NaN, "等待进度")
                ICinemaTimeline(null, {}, "播放位置未知")
            }
        }
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
        compose.onNodeWithText("播放位置未知").assertHasNoClickAction()
    }

    @Test fun missingPosterKeepsTitleAndTwoToThreeArtwork() {
        content {
            Column {
                ICinemaPoster(null, "无图片电影", Modifier.width(120.dp).testTag("art"))
                ICinemaPosterCard(title = "片名仍然可见", imageUrl = null, metadata = "2026",
                    onClick = {}, modifier = Modifier.width(120.dp))
            }
        }
        compose.onNodeWithTag("art").assertWidthIsEqualTo(120.dp).assertHeightIsEqualTo(180.dp)
        compose.onNodeWithText("无图片电影").assertExists()
        compose.onNodeWithText("片名仍然可见").assertHasClickAction()
        compose.onNodeWithText("2026").assertExists()
    }

    @Test fun statusRecoveryAndSectionActionsHaveIndependentTargets() {
        var recovered = 0
        var section = 0
        content {
            Column {
                ICinemaStatusMessage(ICinemaStatusKind.Offline, "当前离线", "重试", { recovered++ })
                ICinemaSectionHeader("继续观看", "全部", { section++ })
            }
        }
        compose.onNodeWithText("重试").assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("全部").assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals(1, recovered); assertEquals(1, section) }
    }

    @Test fun emptyStateActionRemainsReachableInShortLargeTextViewport() {
        content(fontScale = 2f) {
            ICinemaEmptyState(Icons.Default.Favorite, "这里还没有收藏", "可以从详情页收藏喜欢的电影，之后就能在这里找到它们。",
                Modifier.height(180.dp), "去发现", {})
        }
        compose.onNodeWithText("去发现").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test fun scaffoldAppliesSafeInsetsOnceThroughContentPadding() {
        content {
            ICinemaScaffold(contentWindowInsets = WindowInsets(left = 0.dp, top = 24.dp, right = 0.dp, bottom = 16.dp)) { padding ->
                Box(Modifier.padding(padding).fillMaxWidth().height(48.dp)) {
                    Box(Modifier.testTag("body").height(1.dp).fillMaxWidth())
                }
            }
        }
        assertEquals(24f, compose.onNodeWithTag("body").getUnclippedBoundsInRoot().top.value, 0.6f)
    }
}
