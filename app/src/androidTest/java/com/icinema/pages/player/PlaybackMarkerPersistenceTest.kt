package com.icinema.pages.player

import android.content.Context
import android.content.SharedPreferences
import androidx.test.platform.app.InstrumentationRegistry
import com.icinema.data.local.PlaybackMarkerStore
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PlaybackMarkerPersistenceTest {
    @Test fun recreatingStoreRetainsVideoAndSourceIsolationAndSingleBoundaryRemoval() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "marker-test-${UUID.randomUUID()}"
        try {
            val preferences = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val store = PlaybackMarkerStore(preferences)
            val a = PlaybackMarkerKey(1L, "a")
            val b = PlaybackMarkerKey(1L, "b")
            val c = PlaybackMarkerKey(2L, "a")
            store.put(a, PlaybackMarkers(90_000L, 2_580_000L))
            store.put(b, PlaybackMarkers(introEndMs = 60_000L, introEnabled = false))
            store.put(c, PlaybackMarkers(outroStartMs = 900_000L))
            store.put(a, store.get(a).copy(introEndMs = null))
            val restored = PlaybackMarkerStore(preferences)
            assertEquals(PlaybackMarkers(outroStartMs = 2_580_000L), restored.get(a))
            assertEquals(60_000L, restored.get(b).introEndMs)
            assertFalse(restored.get(b).introEnabled)
            assertEquals(900_000L, restored.get(c).outroStartMs)
            restored.put(a, PlaybackMarkers())
            assertFalse(PlaybackMarkerStore(preferences).entries.value.containsKey(a))
            assertEquals(2, restored.entries.value.size)
        } finally {
            context.deleteSharedPreferences(name)
        }
    }

    @Test fun failedDurableWriteDoesNotPublishASavedMarker() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "marker-failure-${UUID.randomUUID()}"
        try {
            val actual = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val failing = object : SharedPreferences by actual {
                override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor by actual.edit() {
                    override fun putString(key: String?, value: String?): SharedPreferences.Editor = this
                    override fun commit(): Boolean = false
                }
            }
            val store = PlaybackMarkerStore(failing)
            try {
                store.put(PlaybackMarkerKey(1L, "a"), PlaybackMarkers(introEndMs = 90_000L))
                fail("The write must report failure")
            } catch (_: IOException) {
                assertTrue(store.entries.value.isEmpty())
            }
        } finally {
            context.deleteSharedPreferences(name)
        }
    }
}
