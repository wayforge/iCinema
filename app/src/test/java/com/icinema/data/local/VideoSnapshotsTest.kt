package com.icinema.data.local

import com.icinema.domain.model.Video
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoSnapshotsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun restoresDetailsAndKeepsCategoryAndSearchCardsSeparate() = runBlocking {
        val cache = VideoSnapshots(folder.root)
        cache.saveDetail(video)
        cache.saveCategory(4, listOf(video))
        cache.saveSearch("/影片", listOf(video.copy(id = 7)))

        val reopened = VideoSnapshots(folder.root)
        assertEquals(video, reopened.readDetail(42))
        assertEquals(42L, reopened.readCategory(4)?.single()?.id)
        assertNull(reopened.readCategory(4)?.single()?.playUrl)
        assertEquals(7L, reopened.readSearch("/影片")?.single()?.id)
        assertNull(reopened.readSearch("影片"))
    }

    @Test
    fun emptyResultReplacesOlderCardsAndClearingSearchLeavesOtherSnapshots() = runBlocking {
        val cache = VideoSnapshots(folder.root)
        cache.saveCategory(4, listOf(video))
        cache.saveSearch("影片", listOf(video))
        cache.saveCategory(4, emptyList())
        assertEquals(emptyList<Video>(), cache.readCategory(4))

        cache.clearSearches()
        assertNull(cache.readSearch("影片"))
        assertEquals(emptyList<Video>(), cache.readCategory(4))
    }

    private val video = Video(
        id = 42, name = "影片", pic = "poster.jpg", picThumb = null, actor = null,
        director = null, content = "影片简介", area = null, year = null, typeId = null,
        typeName = null, playFrom = "源", playUrl = "第1集\$https://example.test/1.m3u8", total = 1
    )
}
