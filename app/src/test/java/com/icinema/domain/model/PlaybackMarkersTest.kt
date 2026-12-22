package com.icinema.domain.model

import org.junit.Assert.*
import org.junit.Test

class PlaybackMarkersTest {
    private val markers = PlaybackMarkers(introEndMs = 90_000L, outroStartMs = 2_580_000L)

    @Test fun selectingARangeSavesBothBoundariesTogetherAndSupportsUnmarkedEnds() {
        assertEquals(PlaybackMarkers(120_000L, 2_500_000L), PlaybackMarkers.fromRange(120_000L, 2_500_000L, 2_700_000L))
        assertEquals(PlaybackMarkers(outroStartMs = 2_500_000L), PlaybackMarkers.fromRange(0L, 2_500_000L, 2_700_000L))
        assertEquals(PlaybackMarkers(introEndMs = 120_000L), PlaybackMarkers.fromRange(120_000L, 2_700_000L, 2_700_000L))
        assertEquals(PlaybackMarkers(), PlaybackMarkers.fromRange(0L, 2_700_000L, 2_700_000L))
    }

    @Test fun selectingARangeRejectsCrossedAndOutOfBoundsEndpoints() {
        for ((start, end, duration) in listOf(Triple(100L, 100L, 200L), Triple(150L, 100L, 200L),
            Triple(-1L, 100L, 200L), Triple(1L, 201L, 200L), Triple(0L, 0L, 0L))) {
            assertNull(PlaybackMarkers.fromRange(start, end, duration))
        }
    }

    @Test fun newEpisodesStartAfterIntroWithoutLosingLaterResumeProgress() {
        assertEquals(90_000L, markers.startPosition(0L, 2_700_000L))
        assertEquals(90_000L, markers.startPosition(30_000L, 2_700_000L))
        assertEquals(1_200_000L, markers.startPosition(1_200_000L, 2_700_000L))
    }

    @Test fun disabledOutOfBoundsAndUnknownDurationIntrosDoNotSeek() {
        assertEquals(0L, markers.copy(introEnabled = false).startPosition(0L, 2_700_000L))
        assertEquals(0L, markers.startPosition(0L, 90_000L))
        assertEquals(0L, markers.startPosition(0L, 60_000L))
        assertEquals(0L, markers.startPosition(0L, 0L))
    }

    @Test fun markingRejectsInvalidTimesAndReversedBoundaries() {
        for (position in listOf(-1L, 0L, 2_700_000L, Long.MAX_VALUE)) {
            assertNull(markers.mark(PlaybackMarkerKind.IntroEnd, position, 2_700_000L))
        }
        assertNull(markers.mark(PlaybackMarkerKind.IntroEnd, 2_580_000L, 2_700_000L))
        assertNull(markers.mark(PlaybackMarkerKind.OutroStart, 89_000L, 2_700_000L))
        assertNull(markers.mark(PlaybackMarkerKind.OutroStart, 120_000L, 0L))
    }

    @Test fun markingEnablesOnlyTheChosenBoundaryAndClearingPreservesTheOther() {
        val updated = markers.copy(introEnabled = false, outroEnabled = false)
            .mark(PlaybackMarkerKind.IntroEnd, 100_000L, 2_700_000L)!!
        assertEquals(100_000L, updated.introEndMs)
        assertTrue(updated.introEnabled)
        assertFalse(updated.outroEnabled)
        val cleared = updated.clear(PlaybackMarkerKind.IntroEnd)
        assertNull(cleared.introEndMs)
        assertEquals(2_580_000L, cleared.outroStartMs)
        assertFalse(cleared.outroEnabled)
    }

    @Test fun disablingKeepsTheSavedTimeForReEnabling() {
        val disabled = markers.setEnabled(PlaybackMarkerKind.IntroEnd, false)
        assertEquals(90_000L, disabled.introEndMs)
        assertEquals(0L, disabled.startPosition(0L, 2_700_000L))
        assertEquals(90_000L, disabled.setEnabled(PlaybackMarkerKind.IntroEnd, true).startPosition(0L, 2_700_000L))
    }
}
