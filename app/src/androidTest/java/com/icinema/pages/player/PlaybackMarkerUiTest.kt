package com.icinema.pages.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.Video
import com.icinema.pages.detail.DetailContract
import com.icinema.pages.detail.ui.DetailContent
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PlaybackMarkerUiTest {
    @get:Rule val compose = createComposeRule()
    private val chrome = PlayerChromeUi(currentEpisode = PlayableEpisode(0, "第1集", "https://example.test/1.m3u8", true),
        playbackMarkers = PlaybackMarkers(90_000L, 2_580_000L), markerDurationMs = 2_700_000L)
    private val progress = PlayerContract.ProgressUi(positionMs = 60_000L, durationMs = 2_700_000L)

    @Test fun rangeEditorIsTemporaryAndOpensFromMore() {
        compose.setContent {
            var editing by remember { mutableStateOf(false) }
            iCinemaTheme {
                PlayerSurfaceSection(chrome.copy(markerEditing = editing), progress, null, {}, {
                    if (it == PlayerContract.UiIntent.BeginMarkerEditing) editing = true
                }, sourceKeys = listOf("线路A"), selectedSourceKey = "线路A")
            }
        }
        compose.onNodeWithContentDescription("片头结束时间").assertDoesNotExist()
        compose.onNodeWithContentDescription("播放设置").performClick()
        compose.onNodeWithText("片头片尾").performScrollTo().performClick()
        compose.onNodeWithContentDescription("片头结束时间").assertIsDisplayed()
        compose.onNodeWithText("播放速度").assertDoesNotExist()
    }

    @Test fun draggingPreviewsAndOnlySaveCommitsTheRange() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent { iCinemaTheme {
            Box(Modifier.width(640.dp).height(360.dp)) {
                PlayerSurfaceSection(chrome.copy(markerEditing = true), progress, null, {}, intents::add, selectedSourceKey = "线路A")
            }
        } }
        compose.onNodeWithContentDescription("片头结束时间").performSemanticsAction(SemanticsActions.SetProgress) { it(120f) }
        compose.runOnIdle {
            assertTrue(intents.contains(PlayerContract.UiIntent.PreviewPlaybackMarker(120_000L)))
            assertFalse(intents.any { it is PlayerContract.UiIntent.SavePlaybackMarkerRange })
        }
        compose.onNodeWithText("保存", useUnmergedTree = true).performClick()
        compose.runOnIdle { assertEquals(PlayerContract.UiIntent.SavePlaybackMarkerRange(120_000L, 2_580_000L), intents.last()) }
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithContentDescription("标记片头结束").assertDoesNotExist()
        compose.onNodeWithContentDescription("前进1秒").assertDoesNotExist()
    }

    @Test fun clearingIsADraftAndClosingDoesNotSave() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent { iCinemaTheme {
            PlayerSurfaceSection(chrome.copy(markerEditing = true), progress, null, {}, intents::add)
        } }
        compose.onNodeWithText("清除设定").performClick()
        compose.runOnIdle { assertFalse(intents.any { it is PlayerContract.UiIntent.SavePlaybackMarkerRange }) }
        compose.onNodeWithContentDescription("取消片头片尾设置").performClick()
        compose.runOnIdle { assertEquals(listOf(PlayerContract.UiIntent.EndMarkerEditing), intents) }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun keyboardArrowsAdjustBothBoundariesWithoutSaving() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent { iCinemaTheme {
            PlayerSurfaceSection(chrome.copy(markerEditing = true), progress, null, {}, intents::add)
        } }
        compose.onNodeWithContentDescription("片头结束时间").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithContentDescription("片头结束时间").performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithContentDescription("片尾开始时间").performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithContentDescription("片尾开始时间").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.runOnIdle {
            assertEquals(listOf(PlayerContract.UiIntent.PreviewPlaybackMarker(91_000L),
                PlayerContract.UiIntent.PreviewPlaybackMarker(2_579_000L)), intents)
        }
    }

    @Test fun previewErrorAndRecoveryPreserveTheUnsavedRange() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        var error by mutableStateOf<String?>(null)
        compose.setContent { iCinemaTheme {
            PlayerSurfaceSection(chrome.copy(markerEditing = true, error = error), progress, null, {}, intents::add)
        } }
        compose.onNodeWithContentDescription("片头结束时间").performSemanticsAction(SemanticsActions.SetProgress) { it(120f) }
        compose.runOnIdle { error = "预览失败" }
        compose.waitForIdle()
        compose.runOnIdle { error = null }
        compose.onNodeWithText("保存").performClick()
        compose.runOnIdle { assertEquals(PlayerContract.UiIntent.SavePlaybackMarkerRange(120_000L, 2_580_000L), intents.last()) }
    }

    @Test fun bufferingDisablesSaveButKeepsTheRangeAvailable() {
        compose.setContent { iCinemaTheme {
            PlayerSurfaceSection(chrome.copy(markerEditing = true, isBuffering = true), progress, null, {}, {})
        } }
        compose.onNodeWithText("保存").assertIsNotEnabled()
        compose.onNodeWithContentDescription("片头结束时间").assertIsEnabled()
    }

    @Test fun detailSwitchRoutesTheDisplayedVideoAndSourceWithoutOpeningAManager() {
        val intents = mutableListOf<DetailContract.UiIntent>()
        val video = Video(42L, "测试剧", "", null, null, null, null, null, null, null, null,
            "线路A", "第1集\$https://example.test/1.m3u8", 1)
        compose.setContent { iCinemaTheme {
            DetailContent(DetailContract.UiState(currentVideoId = 42L, video = video, selectedPlaySource = "线路A",
                playbackMarkers = PlaybackMarkers(90_000L, 2_580_000L)), {}, intents::add, { _, _ -> })
        } }
        compose.onNodeWithContentDescription("启用片头片尾").performScrollTo().assertIsOn().assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText("清除设定").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(DetailContract.UiIntent.SetPlaybackMarkersEnabled(PlaybackMarkerKey(42L, "线路A"), false)), intents) }
    }
}
