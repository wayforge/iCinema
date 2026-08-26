package com.icinema.pages.player.core.hls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsAdTimelineMathTest {

    private fun flags(vararg isAd: Boolean) = isAd.toList()

    @Test
    fun `single ad between content returns boundary after prior content`() {
        val target = HlsAdTimelineMath.cleanSeekTargetMs(
            durationsSeconds = listOf(4.0, 6.0, 10.0, 5.0),
            isAdFlags = flags(false, true, false, false),
            adIndex = 1
        )

        // 4s content before the ad → first post-ad content starts at 4000ms on clean timeline.
        assertEquals(4_000L, target)
    }

    @Test
    fun `ad run start yields same boundary as later ads in the run`() {
        val durations = listOf(4.0, 8.0, 8.0, 8.0, 5.0)
        val isAd = flags(false, true, true, true, false)

        val fromRunStart = HlsAdTimelineMath.cleanSeekTargetMs(durations, isAd, adIndex = 1)
        val fromRunMiddle = HlsAdTimelineMath.cleanSeekTargetMs(durations, isAd, adIndex = 2)
        val fromRunEnd = HlsAdTimelineMath.cleanSeekTargetMs(durations, isAd, adIndex = 3)

        assertEquals(4_000L, fromRunStart)
        assertEquals(fromRunStart, fromRunMiddle)
        assertEquals(fromRunStart, fromRunEnd)
    }

    @Test
    fun `leading ad maps to zero`() {
        val target = HlsAdTimelineMath.cleanSeekTargetMs(
            durationsSeconds = listOf(6.0, 4.0),
            isAdFlags = flags(true, false),
            adIndex = 0
        )

        assertEquals(0L, target)
    }

    @Test
    fun `trailing ads map to end of clean timeline`() {
        val target = HlsAdTimelineMath.cleanSeekTargetMs(
            durationsSeconds = listOf(4.0, 5.0, 8.0),
            isAdFlags = flags(false, false, true),
            adIndex = 2
        )

        assertEquals(9_000L, target)
    }

    @Test
    fun `missing segment duration counts as zero`() {
        val target = HlsAdTimelineMath.cleanSeekTargetMs(
            durationsSeconds = listOf(null, 7.0, 3.0),
            isAdFlags = flags(false, true, false),
            adIndex = 1
        )

        assertEquals(0L, target)
    }

    @Test
    fun `out of bounds index returns null`() {
        val durations = listOf(4.0, 5.0)

        assertNull(HlsAdTimelineMath.cleanSeekTargetMs(durations, flags(false, false), -1))
        assertNull(HlsAdTimelineMath.cleanSeekTargetMs(durations, flags(false, false), 2))
    }
}
