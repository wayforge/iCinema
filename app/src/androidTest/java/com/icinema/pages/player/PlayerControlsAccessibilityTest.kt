package com.icinema.pages.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icinema.cast.CastDevice
import com.icinema.cast.CastState
import com.icinema.cast.ui.CastDeviceSheetContent
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerControlsAccessibilityTest {
    @get:Rule val compose = createComposeRule()

    @Test fun transportNamesExposeTheExistingPlaybackActions() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent {
            var playing by remember { mutableStateOf(false) }
            iCinemaTheme {
                PlayerSurfaceSection(chrome.copy(isPlaying = playing), progress, null, {}, { intent ->
                    intents += intent
                    if (intent == PlayerContract.UiIntent.TogglePlayPause) playing = !playing
                })
            }
        }
        for (label in listOf("上一集", "后退10秒", "播放", "暂停", "前进10秒", "下一集")) {
            compose.onNodeWithContentDescription(label).performClick()
        }
        compose.runOnIdle {
            assertEquals(listOf(
                PlayerContract.UiIntent.PlayPrevious, PlayerContract.UiIntent.SeekBackward,
                PlayerContract.UiIntent.TogglePlayPause, PlayerContract.UiIntent.TogglePlayPause,
                PlayerContract.UiIntent.SeekForward, PlayerContract.UiIntent.PlayNext
            ), intents)
        }
    }

    @Test fun timelineSupportsAccessibilityAndCommitsOneSeekPerDrag() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent { Player { PlayerSurfaceSection(chrome, progress, null, {}, intents::add) } }
        val timeline = compose.onNodeWithContentDescription("播放进度").assertHeightIsAtLeast(48.dp)
        timeline.performSemanticsAction(SemanticsActions.SetProgress) { assertTrue(it(0.6f)) }
        compose.runOnIdle {
            assertEquals(listOf(PlayerContract.UiIntent.SeekTo(60_000L)), intents)
            intents.clear()
        }
        timeline.performTouchInput { swipe(Offset(width * 0.2f, centerY), Offset(width * 0.7f, centerY)) }
        compose.runOnIdle {
            assertEquals(PlayerContract.UiIntent.ScrubStarted, intents.first())
            assertEquals(PlayerContract.UiIntent.ScrubEnded, intents.last())
            val seek = intents.filterIsInstance<PlayerContract.UiIntent.SeekTo>().single()
            assertTrue(seek.positionMs in 69_500L..70_500L)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun timelineCanSeekWithTheDpadAfterGettingFocus() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent { Player { PlayerSurfaceSection(chrome, progress, null, {}, intents::add) } }
        val timeline = compose.onNodeWithContentDescription("播放进度")
        timeline.performSemanticsAction(SemanticsActions.RequestFocus) { assertTrue(it()) }
        timeline.performKeyInput { pressKey(Key.DirectionRight) }
        compose.runOnIdle { assertEquals(listOf(PlayerContract.UiIntent.SeekForward), intents) }
    }

    @Test fun whiteVideoRetainsDarkControlBandsAndClearCenter() {
        compose.setContent {
            Player {
                PlayerSurfaceSection(chrome, progress, null, {}, {}, Modifier.testTag("player"),
                    videoSurface = { Box(Modifier.fillMaxSize().background(Color.White)) })
            }
        }
        val image = compose.onNodeWithTag("player").captureToImage().toPixelMap()
        assertTrue(image[1, 10].red < 0.32f)
        assertTrue(image[1, image.height - 10].red < 0.32f)
        assertTrue(image[1, image.height / 2].red > 0.95f)
    }

    @Test fun shortPlayerKeepsResumeAboveTimelineAndSettingsReachableAtTwoTimesFont() {
        var openedAdFilter = false
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent {
            val currentDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(currentDensity.density, 2f)) {
                Player {
                    Box(Modifier.height(264.dp)) {
                        PlayerSurfaceSection(chrome.copy(resumePositionMs = 30_000L), progress, null, {}, intents::add,
                            onOpenAdFilter = { openedAdFilter = true })
                    }
                }
            }
        }
        val resume = compose.onNodeWithText("继续播放").performScrollTo().assertIsDisplayed()
        val timeline = compose.onNodeWithContentDescription("播放进度").assertIsDisplayed()
        val resumeBottom = resume.fetchSemanticsNode().boundsInRoot.bottom
        val timelineTop = timeline.fetchSemanticsNode().boundsInRoot.top
        assertTrue("Visible resume action bottom: $resumeBottom, timeline top: $timelineTop", resumeBottom <= timelineTop)
        resume.performClick()
        compose.runOnIdle { assertEquals(listOf(PlayerContract.UiIntent.AcceptResume), intents) }
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("选集").assertDoesNotExist()
        compose.onNodeWithText("选择线路").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("广告过滤").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(openedAdFilter) }
        compose.onNodeWithText("播放速度").assertDoesNotExist()
    }

    @Test fun episodesAreAvailableDirectlyFromPlayerChrome() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent { Player { PlayerSurfaceSection(chrome, progress, null, {}, intents::add) } }
        compose.onNodeWithContentDescription("选集").performClick()
        compose.runOnIdle { assertEquals(listOf(PlayerContract.UiIntent.OpenSheet(PlayerContract.SheetMode.Episodes)), intents) }
    }

    @Test fun shortNarrowPlayerShowsBothHourClocksAndKeepsTheTimelineTarget() {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                Player {
                    Box(Modifier.width(360.dp).height(264.dp)) {
                        PlayerSurfaceSection(chrome, PlayerContract.ProgressUi(3_660_000, 7_320_000), null, {}, {})
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("播放进度").assertWidthIsAtLeast(48.dp)
        for (clock in listOf("1:01:00", "2:02:00")) {
            compose.onNodeWithText(clock).assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                assertTrue(it(layouts))
                val layout = layouts.single()
                assertTrue("$clock: ${layout.size}, width=${layout.getLineRight(0)}, " +
                    "width overflow=${layout.didOverflowWidth}, height overflow=${layout.didOverflowHeight}, lines=${layout.lineCount}",
                    !layout.hasVisualOverflow && layout.lineCount == 1)
            }
        }
    }

    @Test fun settingsExposeCheckedStateForIndependentSwitches() {
        compose.setContent { Player { PlayerSurfaceSection(chrome.copy(autoPlayNextEnabled = true, gestureSeekEnabled = true), progress, null, {}, {}) } }
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("自动连播").assertIsOn()
        compose.onNodeWithText("手势跳转").assertIsOn()
    }

    @Test fun castDevicePanelShowsActualSelectionAndRoutesDeviceIdentity() {
        val livingRoom = CastDevice("1", "客厅电视")
        val bedroom = CastDevice("2", "卧室电视")
        var selectedDevice: String? = null
        compose.setContent {
            Player {
                CastDeviceSheetContent(
                    state = CastState(devices = listOf(livingRoom, bedroom), connectedDevice = livingRoom, isCasting = true),
                    onRefresh = {}, onSelectDevice = { selectedDevice = it }, onStopCasting = {}
                )
            }
        }
        compose.onNodeWithText("选择投屏设备").assertIsDisplayed()
        compose.onNodeWithText("客厅电视").assertIsSelected()
        compose.onNodeWithText("卧室电视").performClick()
        compose.runOnIdle { assertEquals("2", selectedDevice) }
    }

    @Composable
    private fun Player(content: @Composable () -> Unit) = iCinemaTheme(darkTheme = false, content = content)

    private val chrome = PlayerPreviewData.state().toChromeUi().copy(controlsVisible = true, resumePositionMs = null)
    private val progress = PlayerContract.ProgressUi(20_000L, 100_000L, 40_000L)
}
