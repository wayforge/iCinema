package com.icinema.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class ICinemaMotionTest {
    @Test
    fun enabledMotionUsesShortProductDurations() {
        val motion = ICinemaMotion().withReducedMotion(false)
        assertEquals(120, motion.feedbackMillis)
        assertEquals(180, motion.enterMillis)
        assertEquals(120, motion.exitMillis)
        assertEquals(220, motion.expandMillis)
    }

    @Test
    fun reducedMotionPresentsAllFinalStatesImmediately() {
        val motion = ICinemaMotion().withReducedMotion(true)
        assertEquals(0, motion.feedbackMillis)
        assertEquals(0, motion.enterMillis)
        assertEquals(0, motion.exitMillis)
        assertEquals(0, motion.expandMillis)
    }
}
