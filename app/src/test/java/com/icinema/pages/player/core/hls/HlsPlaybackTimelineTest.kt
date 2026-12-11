package com.icinema.pages.player.core.hls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HlsPlaybackTimelineTest {
    private val original = timeline()

    @Test fun `skip leaves content intact and crosses consecutive ads`() {
        val ads = setOf("first-ad.ts", "second-ad.ts")
        assertEquals(3_999L, original.snapOutOfAd(3_999, ads::contains))
        assertEquals(13_000L, original.snapOutOfAd(4_000, ads::contains))
        assertEquals(13_000L, original.snapOutOfAd(10_000, ads::contains))
        assertEquals(13_001L, original.snapOutOfAd(13_001, ads::contains))
    }

    @Test fun `leading and trailing ads can be skipped without treating an entire episode as an ad`() {
        assertEquals(4_000L, original.snapOutOfAd(0) { it == "first.ts" })
        assertEquals(18_000L, original.snapOutOfAd(17_999) { it == "last.ts" })
        assertEquals(17_999L, original.snapOutOfAd(17_999) { true })
        assertNull(original.segmentAt(18_000))
    }

    @Test fun `a position on the visible timeline survives cuts or restoring those ads`() {
        val cut = timeline(setOf("first-ad.ts", "second-ad.ts"))
        assertEquals(5_250L, cut.toPlaybackMs(14_250))
        assertEquals(14_250L, cut.toOriginalMs(5_250))
        assertEquals(4_000L, cut.toPlaybackMs(8_000))
        assertEquals(13_000L, cut.toOriginalMs(4_000))
        assertEquals("last.ts", cut.segmentAt(4_000)?.url)
        assertEquals(14_250L, original.toPlaybackMs(cut.toOriginalMs(5_250)))
    }

    private fun timeline(cuts: Set<String> = emptySet()) = HlsPlaybackTimeline(
        "index.m3u8",
        listOf(
            HlsMediaSegment("first.ts", 4.0, 0.0),
            HlsMediaSegment("first-ad.ts", 6.0, 4.0),
            HlsMediaSegment("second-ad.ts", 3.0, 10.0),
            HlsMediaSegment("last.ts", 5.0, 13.0)
        ),
        cuts,
        canIdentifySegments = true
    )
}
