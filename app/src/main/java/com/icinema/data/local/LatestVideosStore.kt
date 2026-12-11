package com.icinema.data.local

import android.content.Context
import androidx.core.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.icinema.domain.model.Video
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class LatestVideosStore internal constructor(file: File) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        File(context.noBackupFilesDir, "dyttcj_latest_videos_v1.json")
    )

    private val file = AtomicFile(file)
    private val gson = Gson()
    private val mutex = Mutex()

    internal data class Snapshot(val videos: List<Video>, val updatedAt: Long)

    internal suspend fun read(): Snapshot? = mutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val stored = gson.fromJson(file.readFully().toString(Charsets.UTF_8), StoredSnapshot::class.java)
                    ?: return@withContext null
                if (stored.updatedAt <= 0) return@withContext null
                val cards = stored.videos ?: return@withContext null
                val videos = cards.map { it?.toVideo() ?: return@withContext null }
                Snapshot(videos, stored.updatedAt)
            } catch (_: IOException) {
                null
            } catch (_: JsonParseException) {
                null
            }
        }
    }

    internal suspend fun save(videos: List<Video>, updatedAt: Long = System.currentTimeMillis()) {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val snapshot = StoredSnapshot(updatedAt, videos.map { video ->
                    StoredCard(video.id, video.name, video.pic, video.picThumb, video.year, video.typeName)
                })
                try {
                    val bytes = gson.toJson(snapshot).toByteArray(Charsets.UTF_8)
                    val stream = file.startWrite()
                    try {
                        stream.write(bytes)
                        file.finishWrite(stream)
                    } catch (error: IOException) {
                        file.failWrite(stream)
                        throw error
                    }
                } catch (_: IOException) {
                    // The network result remains usable if storage is unavailable.
                }
            }
        }
    }

    private data class StoredSnapshot(val updatedAt: Long, val videos: List<StoredCard?>?)

    private data class StoredCard(
        val id: Long,
        val name: String?,
        val pic: String?,
        val picThumb: String?,
        val year: String?,
        val typeName: String?
    ) {
        fun toVideo(): Video? {
            val title = name?.takeIf { it.isNotBlank() } ?: return null
            return Video(
                id = id, name = title, pic = pic.orEmpty(), picThumb = picThumb,
                actor = null, director = null, content = null, area = null, year = year,
                typeId = null, typeName = typeName, playFrom = null, playUrl = null, total = null
            )
        }
    }
}
