package com.icinema.data.local

import android.content.SharedPreferences
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import java.io.IOException
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class PlaybackMarkerStore @Inject constructor(
    @Named("player_prefs") private val preferences: SharedPreferences
) {
    private val mutex = Mutex()
    private val mutableEntries = MutableStateFlow(decodePlaybackMarkers(preferences.getString(KEY, null)))
    val entries = mutableEntries.asStateFlow()

    fun get(key: PlaybackMarkerKey): PlaybackMarkers = entries.value[key] ?: PlaybackMarkers()

    /** Publish only after durable persistence; failed writes must not look like a saved mark. */
    suspend fun put(key: PlaybackMarkerKey, markers: PlaybackMarkers) = mutex.withLock {
        require(key.videoId > 0L && key.sourceKey.isNotBlank() && markers.isValid)
        val updated = if (markers.isEmpty) entries.value - key else entries.value + (key to markers)
        withContext(Dispatchers.IO) {
            if (!preferences.edit().putString(KEY, encodePlaybackMarkers(updated)).commit()) {
                throw IOException("标记保存失败，请重试")
            }
            // Keep memory consistent even if the calling screen is cancelled during commit.
            mutableEntries.value = updated
        }
    }

    private companion object { const val KEY = "playback_markers_v1" }
}

internal fun encodePlaybackMarkers(entries: Map<PlaybackMarkerKey, PlaybackMarkers>): String = JsonArray().apply {
    entries.forEach { (key, markers) ->
        add(JsonObject().apply {
            addProperty("videoId", key.videoId)
            addProperty("sourceKey", key.sourceKey)
            markers.introEndMs?.let { addProperty("introEndMs", it) }
            markers.outroStartMs?.let { addProperty("outroStartMs", it) }
            addProperty("introEnabled", markers.introEnabled)
            addProperty("outroEnabled", markers.outroEnabled)
        })
    }
}.toString()

internal fun decodePlaybackMarkers(json: String?): Map<PlaybackMarkerKey, PlaybackMarkers> {
    if (json.isNullOrBlank()) return emptyMap()
    val array = try {
        JsonParser().parse(json).takeIf { it.isJsonArray }?.asJsonArray ?: return emptyMap()
    } catch (_: RuntimeException) {
        return emptyMap()
    }
    return buildMap {
        array.forEach { element ->
            try {
                val item = element.asJsonObject
                val key = PlaybackMarkerKey(item.get("videoId").asLong, item.get("sourceKey").asString)
                val markers = PlaybackMarkers(
                    introEndMs = item.get("introEndMs")?.takeUnless { it.isJsonNull }?.asLong,
                    outroStartMs = item.get("outroStartMs")?.takeUnless { it.isJsonNull }?.asLong,
                    introEnabled = item.get("introEnabled")?.asBoolean ?: true,
                    outroEnabled = item.get("outroEnabled")?.asBoolean ?: true
                )
                if (key.videoId > 0L && key.sourceKey.isNotBlank() && markers.isValid && !markers.isEmpty) put(key, markers)
            } catch (_: RuntimeException) {
                // A damaged entry must not discard other videos or sources.
            }
        }
    }
}
