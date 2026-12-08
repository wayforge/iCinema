package com.icinema.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTest {
    @Test
    fun `only http hls paths survive while original episode identities remain`() {
        val urls = listOf(
            "https://cdn.test/one.m3u8?token=abc",
            "https://web.test/play?url=two.m3u8",
            "https://cdn.test/THREE.M3U8?token=xyz",
            "file:///four.m3u8", "javascript:five.m3u8", "https:///six.m3u8",
            "https://cdn.test/video.mp4", "https://cdn.test/seven.m3u8.html"
        )
        val sources = video("hls", urls.mapIndexed { i, url -> "集$i\$$url" }.joinToString("#")).playSources
        assertEquals(listOf(0, 2), sources.single().episodes.map { it.index })
        assertEquals(listOf("集0", "集2"), sources.single().episodes.map { it.title })
        assertTrue(sources.single().episodes.all { it.isHls })
    }

    @Test
    fun `unsupported lines disappear without renaming supported source keys`() {
        val sources = video("web\$\$\$真实线路", "正片\$https://web.test/play.html\$\$\$正片\$https://cdn.test/a.m3u8").playSources
        assertEquals(listOf("真实线路"), sources.map { it.key })
        assertEquals("https://cdn.test/a.m3u8", sources.single().episodes.single().url)
    }

    @Test
    fun `empty source name does not shift url groups`() {
        val sources = video("\$\$\$hls", "正片\$https://cdn.test/wrong.m3u8\$\$\$正片\$https://cdn.test/right.m3u8").playSources
        assertEquals("https://cdn.test/right.m3u8", sources.single().episodes.single().url)
    }

    @Test
    fun `unsupported only video has no playable groups`() {
        assertTrue(video("网页", "正片\$https://web.test/play.html").playGroups.isEmpty())
    }

    private fun video(from: String, urls: String) = Video(1, "测试", "", null, null, null,
        null, null, null, null, null, from, urls, null)
}
