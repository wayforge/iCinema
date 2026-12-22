package com.icinema.data.local

import android.content.Context
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.reflect.TypeToken
import com.icinema.domain.model.Video
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

@Singleton
class RecentSearchVideoStore @Inject constructor(@ApplicationContext context: Context) {
    private val preferences = context.getSharedPreferences("recent_search_videos", Context.MODE_PRIVATE)
    private val gson = Gson()
    private val history = MutableStateFlow(load())
    val videos = history.asStateFlow()

    @Synchronized
    fun record(video: Video) {
        val updated = recentSearchVideosAfterOpen(history.value, video)
        preferences.edit { putString(KEY_VIDEOS, gson.toJson(updated)) }
        history.value = updated
    }

    @Synchronized
    fun clear() {
        preferences.edit { remove(KEY_VIDEOS) }
        history.value = emptyList()
    }

    private fun load(): List<Video> {
        val saved = preferences.getString(KEY_VIDEOS, null) ?: return emptyList()
        return try {
            gson.fromJson<List<Video?>>(saved, VIDEO_LIST_TYPE).orEmpty()
                .filterNotNull()
                .filter { !it.name.isNullOrBlank() }
                .distinctBy { it.id }
                .take(MAX_RECENT_VIDEOS)
        } catch (_: JsonParseException) {
            emptyList()
        }
    }

    private companion object {
        const val KEY_VIDEOS = "videos"
        val VIDEO_LIST_TYPE = object : TypeToken<List<Video?>>() {}.type
    }
}

private const val MAX_RECENT_VIDEOS = 6

internal fun recentSearchVideosAfterOpen(recent: List<Video>, video: Video): List<Video> {
    val card = video.copy(
        actor = null,
        director = null,
        content = null,
        area = null,
        typeId = null,
        playFrom = null,
        playUrl = null,
        structuredPlaySources = null,
        total = null
    )
    return (listOf(card) + recent.filterNot { it.id == card.id }).take(MAX_RECENT_VIDEOS)
}
