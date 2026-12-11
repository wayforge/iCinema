package com.icinema.data.local

import com.icinema.domain.model.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LatestVideosStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun reopensTheLastSnapshotWithOnlyCardData() = runBlocking {
        val file = folder.root.resolve("latest.json")
        LatestVideosStore(file).save(listOf(video), updatedAt = 123L)

        val snapshot = requireNotNull(LatestVideosStore(file).read())
        assertEquals(123L, snapshot.updatedAt)
        assertEquals(listOf(video.copy(content = null, playFrom = null, playUrl = null)), snapshot.videos)
        assertFalse(file.readText().contains("playlist.m3u8"))
    }

    @Test
    fun explicitEmptyPageReplacesThePreviousList() = runBlocking {
        val file = folder.root.resolve("latest.json")
        val store = LatestVideosStore(file)
        store.save(listOf(video), updatedAt = 123L)
        store.save(emptyList(), updatedAt = 456L)

        val snapshot = requireNotNull(LatestVideosStore(file).read())
        assertEquals(emptyList<Video>(), snapshot.videos)
        assertEquals(456L, snapshot.updatedAt)
    }

    @Test
    fun invalidSnapshotIsTreatedAsMissing() = runBlocking {
        val file = folder.newFile().apply { writeText("""{"updatedAt":123,"videos":[null]}""") }
        assertNull(LatestVideosStore(file).read())
    }

    private val video = Video(
        id = 42, name = "影片", pic = "poster.jpg", picThumb = "thumb.jpg",
        actor = null, director = null, content = "Description", area = null, year = "2026",
        typeId = null, typeName = "电影", playFrom = "hls", playUrl = "playlist.m3u8", total = null
    )
}
