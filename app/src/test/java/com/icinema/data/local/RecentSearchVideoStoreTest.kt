package com.icinema.data.local

import com.icinema.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentSearchVideoStoreTest {
    @Test
    fun repeatedOpensMoveToFrontAndNewOpensKeepOnlyTheLatestSix() {
        val history = (1L..7L).fold(emptyList<Video>()) { recent, id ->
            recentSearchVideosAfterOpen(recent, video.copy(id = id))
        }

        assertEquals(listOf(7L, 6L, 5L, 4L, 3L, 2L), history.map { it.id })

        val reopened = recentSearchVideosAfterOpen(history, video.copy(id = 4, name = "新版片名"))
        assertEquals(listOf(4L, 7L, 6L, 5L, 3L, 2L), reopened.map { it.id })
        assertEquals("新版片名", reopened.first().name)
    }

    @Test
    fun recordingAResultKeepsCardMetadataWithoutPlaybackLinks() {
        val saved = recentSearchVideosAfterOpen(emptyList(), video).single()

        assertEquals(video.id, saved.id)
        assertEquals(video.name, saved.name)
        assertEquals(video.pic, saved.pic)
        assertEquals(video.picThumb, saved.picThumb)
        assertEquals(video.year, saved.year)
        assertEquals(video.typeName, saved.typeName)
        assertNull(saved.content)
        assertNull(saved.playFrom)
        assertNull(saved.playUrl)
    }

    private val video = Video(
        id = 7,
        name = "测试影片",
        pic = "https://example.test/poster.jpg",
        picThumb = "https://example.test/thumb.jpg",
        actor = "演员",
        director = "导演",
        content = "简介",
        area = "内地",
        year = "2025",
        typeId = 1,
        typeName = "电影",
        playFrom = "source",
        playUrl = "正片\$https://example.test/movie.m3u8",
        total = 1
    )
}
