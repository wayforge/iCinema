package com.icinema.pages.player.core.hls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsAdTimelineMathTest {

    private fun flags(vararg isAd: Boolean) = isAd.toList()

    @Test
    fun `skip ad between content lands after the ad duration`() {
        val target = HlsAdTimelineMath.skipAdRunEndMs(
            durationsSeconds = listOf(4.0, 6.0, 10.0, 5.0),
            isAdFlags = flags(false, true, false, false),
            adIndex = 1
        )

        // 4s content + 6s ad → next content starts at 10000ms on the player timeline.
        assertEquals(10_000L, target)
    }

    @Test
    fun `ad run start and middle share the same end boundary`() {
        val durations = listOf(4.0, 8.0, 8.0, 8.0, 5.0)
        val isAd = flags(false, true, true, true, false)

        val fromRunStart = HlsAdTimelineMath.skipAdRunEndMs(durations, isAd, adIndex = 1)
        val fromRunMiddle = HlsAdTimelineMath.skipAdRunEndMs(durations, isAd, adIndex = 2)
        val fromRunEnd = HlsAdTimelineMath.skipAdRunEndMs(durations, isAd, adIndex = 3)

        assertEquals(28_000L, fromRunStart)
        assertEquals(fromRunStart, fromRunMiddle)
        assertEquals(fromRunStart, fromRunEnd)
    }

    @Test
    fun `leading ad skips to first content`() {
        val target = HlsAdTimelineMath.skipAdRunEndMs(
            durationsSeconds = listOf(6.0, 4.0),
            isAdFlags = flags(true, false),
            adIndex = 0
        )

        assertEquals(6_000L, target)
    }

    @Test
    fun `trailing ads skip to end of player timeline`() {
        val target = HlsAdTimelineMath.skipAdRunEndMs(
            durationsSeconds = listOf(4.0, 5.0, 8.0),
            isAdFlags = flags(false, false, true),
            adIndex = 2
        )

        assertEquals(17_000L, target)
    }

    @Test
    fun `out of bounds index returns null`() {
        val durations = listOf(4.0, 5.0)

        assertNull(HlsAdTimelineMath.skipAdRunEndMs(durations, flags(false, false), -1))
        assertNull(HlsAdTimelineMath.skipAdRunEndMs(durations, flags(false, false), 2))
    }

    @Test
    fun `snap leaves content positions unchanged`() {
        val snapped = HlsAdTimelineMath.snapOutOfAdMs(
            positionMs = 2_000L,
            durationsSeconds = listOf(4.0, 6.0, 10.0),
            isAdFlags = flags(false, true, false)
        )

        assertEquals(2_000L, snapped)
    }

    @Test
    fun `snap from inside ad jumps to run end`() {
        val snapped = HlsAdTimelineMath.snapOutOfAdMs(
            positionMs = 7_000L,
            durationsSeconds = listOf(4.0, 6.0, 10.0),
            isAdFlags = flags(false, true, false)
        )

        assertEquals(10_000L, snapped)
    }

    @Test
    fun `snap from inside ad run uses the full run end`() {
        val snapped = HlsAdTimelineMath.snapOutOfAdMs(
            positionMs = 12_000L,
            durationsSeconds = listOf(4.0, 8.0, 8.0, 5.0),
            isAdFlags = flags(false, true, true, false)
        )

        assertEquals(20_000L, snapped)
    }
}
