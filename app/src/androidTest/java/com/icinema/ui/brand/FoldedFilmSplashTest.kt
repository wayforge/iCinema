package com.icinema.ui.brand

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class FoldedFilmSplashTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun splashHandsOffAfterTheFoldWithoutWaitingForAFade() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            var finished by remember { mutableStateOf(false) }
            if (finished) {
                Text("Home")
            } else {
                FoldedFilmSplash { finished = true }
            }
        }

        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithTag("folded-film-splash").assertIsDisplayed()
        compose.onNodeWithText("Home").assertDoesNotExist()

        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithTag("folded-film-splash").assertDoesNotExist()
        compose.onNodeWithText("Home").assertIsDisplayed()
    }
}
