package com.icinema.ui.brand

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.icinema.pages.home.HomeActivity
import org.junit.Rule
import org.junit.Test

class HomeLaunchTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun returningDuringColdLaunchSkipsTheRemainingLogoAnimation() {
        val motionEnabled = areSystemAnimationsEnabled(ApplicationProvider.getApplicationContext())
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(HomeActivity::class.java).use { scenario ->
            if (motionEnabled) {
                compose.onNodeWithTag("folded-film-splash").assertIsDisplayed()
                compose.onNodeWithText("iCinema").assertDoesNotExist()
            } else {
                assertHomeWithoutSplash()
            }

            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            compose.mainClock.advanceTimeByFrame()
            assertHomeWithoutSplash()

            scenario.recreate()
            assertHomeWithoutSplash()
        }
    }

    private fun assertHomeWithoutSplash() {
        compose.onNodeWithText("iCinema").assertIsDisplayed()
        compose.onNodeWithTag("folded-film-splash").assertDoesNotExist()
    }
}
