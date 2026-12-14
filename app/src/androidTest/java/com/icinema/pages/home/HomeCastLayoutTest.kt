package com.icinema.pages.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.icinema.cast.CastDevice
import com.icinema.cast.CastState
import com.icinema.cast.ui.CastMiniController
import com.icinema.ui.theme.iCinemaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeCastLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun lastLibraryEntryScrollsAboveTheDockedCastController() {
        var editorOpened = 0
        compose.setContent { HomeWithCast(HomeTab.Mine) { editorOpened++ } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("首页分类"))
        val lastEntry = compose.onNodeWithText("首页分类").assertIsDisplayed()
        assertAboveCastController(lastEntry.getUnclippedBoundsInRoot().bottom)
        lastEntry.performClick()
        compose.runOnIdle { assertEquals(1, editorOpened) }
    }

    @Test fun castControllerDoesNotTakeFocusFromTheSearchField() {
        compose.setContent { HomeWithCast(HomeTab.Search) {} }
        val field = compose.onNodeWithContentDescription("搜索关键词")
        field.performClick().assertIsFocused()
        assertAboveCastController(field.getUnclippedBoundsInRoot().bottom)
    }

    private fun assertAboveCastController(bottom: androidx.compose.ui.unit.Dp) {
        val controller = compose.onNodeWithTag("cast-dock").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(bottom <= controller.top)
    }

    @Composable
    private fun HomeWithCast(tab: HomeTab, onOpenCategoryEditor: () -> Unit) {
        iCinemaTheme {
            Box(Modifier.height(480.dp)) {
                HomeShell(
                    state = HomeContract.UiState(), selectedTab = tab,
                    snackbarHostState = remember { SnackbarHostState() },
                    onTabSelected = {}, onRetryDiscover = {}, onRetrySearch = {},
                    onVideoClick = {}, onSearchResultClick = {}, onRefreshDiscover = {}, onRefreshSearch = {},
                    onCategorySelected = {}, onSearch = {}, onSearchInputChange = {}, onQuickSearch = {},
                    onClearSearch = {}, onClearSearchHistory = {}, onClearRecentSearchVideos = {},
                    onOpenCategoryEditor = onOpenCategoryEditor, onOpenHistory = {}, onOpenFavorite = {},
                    onOpenDownloads = {}, onContinueWatchingClick = { _, _, _ -> },
                    onLoadMoreDiscover = {}, onLoadMoreSearch = {},
                    castController = {
                        CastMiniController(
                            state = CastState(isCasting = true, connectedDevice = CastDevice("1", "客厅电视")),
                            onTogglePlayPause = {}, onStopCasting = {}, modifier = Modifier.testTag("cast-dock")
                        )
                    }
                )
            }
        }
    }
}
