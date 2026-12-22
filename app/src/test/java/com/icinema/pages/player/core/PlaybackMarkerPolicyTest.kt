package com.icinema.pages.player.core

import com.icinema.domain.model.PlaybackMarkers
import org.junit.Assert.*
import org.junit.Test

class PlaybackMarkerPolicyTest {
    private val markers = PlaybackMarkers(introEndMs = 90_000L, outroStartMs = 2_580_000L)

    @Test fun reachingOutroAdvancesOnlyOnce() {
        val policy = PlaybackMarkerPolicy()
        assertFalse(policy.shouldAdvance(markers, 2_579_999L, 2_700_000L, true, true))
        assertTrue(policy.shouldAdvance(markers, 2_580_000L, 2_700_000L, true, true))
        assertFalse(policy.shouldAdvance(markers, 2_580_500L, 2_700_000L, true, true))
    }

    @Test fun lastEpisodeAndDisabledAutoPlayKeepPlayingWithoutConsumingTheTrigger() {
        val policy = PlaybackMarkerPolicy()
        assertFalse(policy.shouldAdvance(markers, 2_600_000L, 2_700_000L, false, true))
        assertFalse(policy.shouldAdvance(markers, 2_600_000L, 2_700_000L, true, false))
        assertTrue(policy.shouldAdvance(markers, 2_600_000L, 2_700_000L, true, true))
    }

    @Test fun disabledOrOutOfRangeOutroDoesNotAdvance() {
        val policy = PlaybackMarkerPolicy()
        assertFalse(policy.shouldAdvance(markers.copy(outroEnabled = false), 2_600_000L, 2_700_000L, true, true))
        assertFalse(policy.shouldAdvance(markers, 2_600_000L, 0L, true, true))
        assertFalse(policy.shouldAdvance(markers, 2_600_000L, 2_580_000L, true, true))
        assertFalse(policy.shouldAdvance(markers.copy(outroStartMs = -1L), 2_600_000L, 2_700_000L, true, true))
    }

    @Test fun seekingIntoOutroLetsTheUserWatchItButSeekingBeforeItReArmsSkipping() {
        val policy = PlaybackMarkerPolicy()
        policy.onSeek(markers, 2_600_000L)
        assertFalse(policy.shouldAdvance(markers, 2_600_500L, 2_700_000L, true, true))
        policy.onSeek(markers, 2_570_000L)
        assertTrue(policy.shouldAdvance(markers, 2_580_000L, 2_700_000L, true, true))
    }

    @Test fun editingMarkersDoesNotImmediatelySkipThisPlaybackEvenAfterSeeking() {
        val policy = PlaybackMarkerPolicy()
        policy.onMarkersEdited()
        policy.onSeek(markers, 2_570_000L)
        assertFalse(policy.shouldAdvance(markers, 2_580_000L, 2_700_000L, true, true))
        assertTrue(PlaybackMarkerPolicy().shouldAdvance(markers, 2_580_000L, 2_700_000L, true, true))
    }
}
