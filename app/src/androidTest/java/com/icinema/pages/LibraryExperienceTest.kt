package com.icinema.pages

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.FavoriteItem
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.download.DownloadContent
import com.icinema.pages.download.DownloadContract
import com.icinema.pages.download.DownloadTaskCard
import com.icinema.pages.favorite.FavoriteContent
import com.icinema.pages.favorite.FavoriteContract
import com.icinema.pages.history.HistoryContent
import com.icinema.pages.history.HistoryContract
import com.icinema.pages.player.PlayerChromeUi
import com.icinema.pages.player.PlayerContract
import com.icinema.pages.player.PlayerSurfaceSection
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LibraryExperienceTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun favoriteRemainsReadableAndOpensDetailDuringRefresh() {
        var opened: Long? = null
        compose.setContent {
            iCinemaTheme {
                FavoriteContent(
                    state = FavoriteContract.UiState(isLoading = true, items = listOf(FavoriteItem(1, 42, "收藏影片", "", 0))),
                    onBack = {}, onRetry = {}, onOpenDetail = { opened = it }
                )
            }
        }
        compose.onNodeWithText("收藏影片").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(42L, opened) }
    }

    @Test
    fun favoriteLoadFailureHasAnActionableRetry() {
        var retries = 0
        compose.setContent {
            iCinemaTheme {
                FavoriteContent(FavoriteContract.UiState(error = "连接失败"), {}, { retries++ }, {})
            }
        }
        compose.onNodeWithText("收藏加载失败").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
    }

    @Test
    fun historyRemovalRequiresConfirmationAndUsesTheRecordId() {
        var removed: Long? = null
        var opened: Long? = null
        compose.setContent {
            iCinemaTheme {
                HistoryContent(
                    state = HistoryContract.UiState(items = listOf(history, history.copy(id = 8, episodeIndex = 4, episodeTitle = "第五集"))),
                    onBack = {}, onRetry = {}, onOpenDetail = { opened = it }, onDelete = { removed = it }, onClear = {}
                )
            }
        }
        compose.onNodeWithContentDescription("移除历史影片 第五集的观看记录").performClick()
        compose.runOnIdle { assertEquals(null, removed) }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(null, removed) }
        compose.onNodeWithContentDescription("移除历史影片 第五集的观看记录").performClick()
        compose.onNodeWithText("移除").performClick()
        compose.runOnIdle { assertEquals(8L, removed) }
        compose.onNodeWithText("第四集 · 已观看 50% · 查看详情").performClick()
        compose.runOnIdle { assertEquals(42L, opened) }
        compose.onNodeWithText("继续观看").assertDoesNotExist()
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun historyKeepsRowsAfterRefreshFailureAndConfirmsClearAll() {
        var cleared = 0
        var retries = 0
        compose.setContent {
            iCinemaTheme {
                HistoryContent(HistoryContract.UiState(items = listOf(history), error = "刷新失败"), {}, { retries++ }, {}, {}, { cleared++ })
            }
        }
        compose.onNodeWithText("历史影片").assertIsDisplayed()
        compose.onNodeWithText("重试").performClick()
        compose.runOnIdle { assertEquals(1, retries) }
        compose.onNodeWithText("清空").performClick()
        compose.runOnIdle { assertEquals(0, cleared) }
        compose.onNodeWithText("取消").performClick()
        compose.waitUntilDoesNotExist(hasText("清空观看历史？"), timeoutMillis = 5_000)
        compose.onNodeWithText("清空").performClick()
        compose.onAllNodesWithText("清空").onLast().performClick()
        compose.runOnIdle { assertEquals(1, cleared) }
    }

    @Test
    fun removingDownloadExplainsRetainedCacheAndRequiresConfirmation() {
        val intents = mutableListOf<DownloadContract.UiIntent>()
        compose.setContent {
            iCinemaTheme {
                DownloadContent(DownloadContract.UiState(isLoading = false, tasks = listOf(task)), {}, intents::add)
            }
        }
        compose.onNodeWithText("移除任务").performScrollTo().performClick()
        compose.onNodeWithText("将停止下载并移除此任务，已下载的缓存会保留。要释放空间，请使用「清空下载与缓存」。").assertIsDisplayed()
        compose.runOnIdle { assertEquals(emptyList<DownloadContract.UiIntent>(), intents) }
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("移除任务").performClick()
        compose.onNodeWithText("移除").performClick()
        compose.runOnIdle { assertEquals(listOf(DownloadContract.UiIntent.Delete(11)), intents) }
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun clearingDownloadAndCacheHasExplicitMenuAndConfirmation() {
        val intents = mutableListOf<DownloadContract.UiIntent>()
        compose.setContent {
            iCinemaTheme {
                var state by remember { mutableStateOf(DownloadContract.UiState(isLoading = false, cacheBytes = 1024)) }
                DownloadContent(state, {}, { intent ->
                    intents += intent
                    state = state.copy(confirmClear = intent == DownloadContract.UiIntent.RequestClearAll)
                })
            }
        }
        compose.onNodeWithText("已用空间 1.0 KB").assertIsDisplayed()
        compose.onNodeWithContentDescription("更多操作").performClick()
        compose.onNodeWithText("清空下载与缓存").performClick()
        compose.runOnIdle { assertEquals(listOf(DownloadContract.UiIntent.RequestClearAll), intents) }
        // The closing menu still owns the window while the confirmation dialog appears.
        compose.waitUntilDoesNotExist(hasText("清空下载与缓存"), timeoutMillis = 5_000)
        compose.onNodeWithText("清空下载与缓存？").assertIsDisplayed()
        compose.onNodeWithText("清空").performClick()
        compose.runOnIdle { assertEquals(DownloadContract.UiIntent.ConfirmClearAll, intents.last()) }
    }

    @Test
    fun compactDownloadActionsWrapAndRetainCapabilitiesWithLargeText() {
        var action = ""
        compose.setContent {
            CompactTheme {
                DownloadTaskCard(task, { action = "pause" }, { action = "resume" }, { action = "play" }, { action = "delete" })
            }
        }
        compose.onNodeWithText("播放").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("play", action) }
        compose.onNodeWithText("继续").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("resume", action) }
        compose.onNodeWithText("移除任务").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals("delete", action) }
        compose.onNodeWithText("暂停").assertDoesNotExist()
    }

    @Test
    fun queuedDownloadOnlyOffersPauseAndRemove() {
        var paused = false
        compose.setContent {
            iCinemaTheme {
                DownloadTaskCard(task.copy(status = DownloadTask.STATUS_QUEUED, progress = 0), { paused = true }, {}, {}, {})
            }
        }
        compose.onNodeWithText("播放").assertDoesNotExist()
        compose.onNodeWithText("继续").assertDoesNotExist()
        compose.onNodeWithText("暂停").performClick()
        compose.runOnIdle { assertEquals(true, paused) }
    }

    @Test
    fun partialOfflineDownloadStaysWithUnfinishedTasksAndKeepsItsActions() {
        val intents = mutableListOf<DownloadContract.UiIntent>()
        compose.setContent {
            iCinemaTheme {
                DownloadContent(
                    DownloadContract.UiState(isLoading = false, isOffline = true, tasks = listOf(
                        task.copy(id = 12, videoName = "完整影片", status = DownloadTask.STATUS_COMPLETED, progress = 100),
                        task.copy(videoName = "部分影片", status = DownloadTask.STATUS_COMPLETED)
                    )), {}, intents::add
                )
            }
        }
        compose.onNodeWithText("未完成").assertIsDisplayed()
        compose.onNodeWithText("下载未完成 · 50%").assertIsDisplayed()
        compose.onNodeWithText("播放已缓存片段").performScrollTo().performClick()
        compose.onNodeWithText("联网后继续").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(listOf(DownloadContract.UiIntent.Play(11), DownloadContract.UiIntent.Resume(11)), intents)
        }
    }

    @Test
    fun unknownHistoryDurationDoesNotInventZeroPercent() {
        compose.setContent {
            iCinemaTheme {
                HistoryContent(HistoryContract.UiState(items = listOf(history.copy(durationMs = 0))), {}, {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("第四集 · 已有观看记录 · 查看详情").assertIsDisplayed()
    }

    @Test
    fun playerOffersToRestoreTheDownloadAndAcknowledgesOfflineQueueing() {
        val intents = mutableListOf<PlayerContract.UiIntent>()
        compose.setContent {
            iCinemaTheme(darkTheme = true) {
                var repair by remember { mutableStateOf(PlayerContract.DownloadRepair.Needed) }
                PlayerSurfaceSection(
                    chrome = PlayerChromeUi(isOffline = true, downloadRepair = repair),
                    progress = PlayerContract.ProgressUi(),
                    player = null,
                    onBackClick = {},
                    onIntent = { intent ->
                        intents += intent
                        if (intent == PlayerContract.UiIntent.RepairDownload) {
                            repair = PlayerContract.DownloadRepair.Queued
                        }
                    }
                )
            }
        }
        compose.onNodeWithText("联网后恢复").assertIsDisplayed().performClick()
        compose.onNodeWithText("已排队，联网后会恢复下载。你可以先返回。").assertIsDisplayed()
        compose.onNodeWithText("返回下载管理").assertIsDisplayed()
        compose.onNodeWithText("联网后恢复").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf(PlayerContract.UiIntent.RepairDownload), intents) }
    }

    @Composable
    private fun CompactTheme(content: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.6f)) {
            iCinemaTheme(darkTheme = true) { Box(Modifier.width(320.dp)) { content() } }
        }
    }

    private val history = WatchHistoryItem(7, 42, "历史影片", "", "source-a", 3, "第四集", 50, 100, 0, false)
    private val task = DownloadTask(
        id = 11, videoId = 42, videoName = "下载影片", episodeTitle = "第一集", episodeIndex = 0,
        sourceKey = "source-a", sourceUrl = "https://example.test/1.m3u8", progress = 50,
        status = DownloadTask.STATUS_PAUSED, totalSegments = 10, cachedSegments = 5,
        adSegmentsDetected = 0, adSegmentsRemoved = 0, errorMessage = null, createdAt = 0, updatedAt = 0
    )
}
