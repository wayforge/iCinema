package com.icinema.data.local

import android.content.Context
import androidx.core.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.icinema.domain.model.Video
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class VideoSnapshots internal constructor(private val directory: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        File(context.noBackupFilesDir, "dyttcj_video_snapshots_v1")
    )

    private val gson = Gson()
    private val lock = Mutex()

    suspend fun readDetail(id: Long): Video? = read("detail-$id")?.singleOrNull()?.takeIf { it.id == id }
    suspend fun saveDetail(video: Video) = save("detail", video.id.toString(), listOf(video), limit = 150)
    suspend fun readCategory(id: Int): List<Video>? = read("category-$id")
    suspend fun saveCategory(id: Int, videos: List<Video>) = save("category", id.toString(), videos.cards(), limit = 32)
    suspend fun readSearch(query: String): List<Video>? = read("search-${searchKey(query)}")
    suspend fun saveSearch(query: String, videos: List<Video>) = save("search", searchKey(query), videos.cards(), limit = 12)

    suspend fun clearSearches() = withContext(Dispatchers.IO) {
        lock.withLock { entries("search").forEach { AtomicFile(it).delete() } }
    }

    private suspend fun read(key: String): List<Video>? = withContext(Dispatchers.IO) {
        lock.withLock {
            val base = File(directory, "$key.json")
            try {
                AtomicFile(base).openRead().use { stream ->
                    if (stream.channel.size() > MAX_ENTRY_BYTES) return@use null
                    val videos = gson.fromJson(stream.reader(Charsets.UTF_8), Array<Video?>::class.java)
                        ?: return@use null
                    videos.map { video ->
                        val poster: String? = video?.pic
                        if (video == null || video.id <= 0 || video.name.isNullOrBlank() || poster == null) {
                            return@use null
                        }
                        video
                    }
                }
            } catch (_: IOException) {
                null
            } catch (_: JsonParseException) {
                null
            }
        }
    }

    private suspend fun save(group: String, key: String, videos: List<Video>, limit: Int) = withContext(Dispatchers.IO) {
        lock.withLock {
            val bytes = gson.toJson(videos).toByteArray(Charsets.UTF_8)
            if (bytes.size > MAX_ENTRY_BYTES) return@withLock
            val base = File(directory, "$group-$key.json")
            val file = AtomicFile(base)
            try {
                val stream = file.startWrite()
                try {
                    stream.write(bytes)
                    file.finishWrite(stream)
                } catch (error: IOException) {
                    file.failWrite(stream)
                    throw error
                }
                entries(group).filterNot { it == base }.sortedByDescending { it.lastModified() }
                    .drop(limit - 1).forEach { AtomicFile(it).delete() }
            } catch (_: IOException) {
                // A writable cache is optional; the network result is still valid.
            }
        }
    }

    private fun entries(group: String): List<File> = directory.listFiles().orEmpty()
        .filter { it.isFile && it.name.startsWith("$group-") }
        .map { File(directory, it.name.removeSuffix(".new").removeSuffix(".bak")) }
        .filter { it.extension == "json" }.distinct()

    private fun List<Video>.cards(): List<Video> = map {
        it.copy(actor = null, director = null, content = null, area = null, playFrom = null, playUrl = null, total = null, structuredPlaySources = null)
    }

    private fun searchKey(query: String): String = MessageDigest.getInstance("SHA-256")
        .digest(query.trim().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_ENTRY_BYTES = 512 * 1024
    }
}
