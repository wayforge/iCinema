package com.icinema.data.local

import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import org.junit.Assert.*
import org.junit.Test

class PlaybackMarkerStoreTest {
    @Test fun serializationSeparatesVideosAndSourcesIncludingUnicodeAndDelimiters() {
        val entries = mapOf(
            PlaybackMarkerKey(1L, "线路:a/中文") to PlaybackMarkers(90_000L, 2_580_000L),
            PlaybackMarkerKey(1L, "线路:b") to PlaybackMarkers(introEndMs = 60_000L, introEnabled = false),
            PlaybackMarkerKey(2L, "线路:a/中文") to PlaybackMarkers(outroStartMs = 900_000L)
        )
        val restored = decodePlaybackMarkers(encodePlaybackMarkers(entries))
        assertEquals(entries, restored)
        assertNull(restored[PlaybackMarkerKey(2L, "线路:b")])
    }

    @Test fun malformedStorageIsIgnored() {
        for (input in listOf(null, "", "null", "{}", "[", "true")) {
            assertTrue("input=$input", decodePlaybackMarkers(input).isEmpty())
        }
    }

    @Test fun corruptEntryDoesNotDiscardOtherSourcesAndMissingFlagsDefaultToEnabled() {
        val restored = decodePlaybackMarkers("""[
            {"videoId":1,"sourceKey":"a","introEndMs":90000,"outroStartMs":2580000},
            {"videoId":1,"sourceKey":"b","introEndMs":-1},
            {"videoId":1,"sourceKey":"c","introEndMs":120000,"outroStartMs":100000},
            {"videoId":0,"sourceKey":"d","introEndMs":90000},
            {"videoId":2,"sourceKey":"","introEndMs":90000},
            {"videoId":"oops","sourceKey":"e","introEndMs":90000},
            {"videoId":2,"sourceKey":"f","outroStartMs":900000,"outroEnabled":false}
        ]""")
        assertEquals(2, restored.size)
        assertEquals(PlaybackMarkers(90_000L, 2_580_000L), restored[PlaybackMarkerKey(1L, "a")])
        assertEquals(PlaybackMarkers(outroStartMs = 900_000L, outroEnabled = false), restored[PlaybackMarkerKey(2L, "f")])
    }
}
