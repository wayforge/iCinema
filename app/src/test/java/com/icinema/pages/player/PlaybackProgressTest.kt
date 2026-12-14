package com.icinema.pages.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackProgressTest {
    @Test
    fun keepsPositiveIncompleteProgressRegardlessOfPercentageOrMissingDuration() {
        for ((position, duration) in listOf(7_000L to 100_000L, 98_000L to 100_000L, 12_000L to 0L)) {
            val progress = PlaybackProgress(position, duration)
            assertEquals(progress, progress.resumePoint())
        }
    }

    @Test
    fun clampsLegacyOutOfRangeProgressWithoutClampingTheIndependentOriginalTimeline() {
        val progress = PlaybackProgress(positionMs = 130_000L, durationMs = 100_000L, originalPositionMs = 143_000L)
        assertEquals(progress.copy(positionMs = 99_999L), progress.resumePoint())
        assertNull(PlaybackProgress(0L, 100_000L).resumePoint())
        assertNull(PlaybackProgress(-1L, 100_000L).resumePoint())
    }
}
