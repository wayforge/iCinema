package com.icinema.pages.player.adfilter

import android.content.Context
import android.view.View
import androidx.media3.ui.R as PlayerUiR
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.icinema.ui.theme.ICinemaPlayerOverlayTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AdClipPlayerViewTest {
    @Test fun clipControllerHidesPreviousAndNextWithoutDisablingPlaybackControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context: Context = instrumentation.targetContext
            val view = createAdClipPlayerView(context, ICinemaPlayerOverlayTokens)
            assertTrue(view.useController)
            assertEquals(View.GONE, view.findViewById<View>(PlayerUiR.id.exo_prev).visibility)
            assertEquals(View.GONE, view.findViewById<View>(PlayerUiR.id.exo_next).visibility)
            assertEquals(View.VISIBLE, view.findViewById<View>(PlayerUiR.id.exo_play_pause).visibility)
        }
    }
}
