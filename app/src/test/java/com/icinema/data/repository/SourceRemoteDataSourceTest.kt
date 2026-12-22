package com.icinema.data.repository

import com.icinema.source.api.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SourceRemoteDataSourceTest {
    private val card = ContentCard(ContentRef("legacy-cms", "42"), "标题", "https://img.test/a.jpg",
        year = "2026", category = CategoryRef("legacy-cms", "4"), kind = "电影")
    private val detail = ContentDetail(card, "简介", listOf("甲", "乙"), listOf("导演"), "地区",
        listOf(PlaybackOption("opaque:line", "hls", listOf(
            Episode("opaque:first", "第1集", 0, PlaybackResource("https://media.test/a.m3u8")),
            Episode("opaque:web", "网页", 1),
            Episode("opaque:third", "第3集", 2, PlaybackResource("https://media.test/b.m3u8"))
        ))))

    @Test fun `remote adapter consumes unified models and preserves playback indexes`() = runBlocking {
        val api = FixtureGateway(card, detail)
        val remote = SourceRemoteDataSource(api)
        val video = remote.detail(42)
        assertEquals("42", api.lastRef!!.id)
        assertEquals(42L, video.id)
        assertEquals("甲,乙", video.actor)
        assertEquals(4, video.typeId)
        assertNull(video.playFrom); assertNull(video.playUrl)
        assertEquals("hls", video.playSources.single().key)
        assertEquals(listOf(0, 2), video.playSources.single().episodes.map { it.index })
        assertEquals("https://media.test/b.m3u8", video.playSources.single().episodes.last().url)
        assertEquals("标题", remote.videos(2, 4, "中文").single().name)
        assertEquals("中文", api.keyword)
        assertEquals(PageToken.Number(2), api.page)
        val category = remote.categories().single()
        assertEquals(4, category.id)
    }

    @Test fun `opaque foreign or out of range ids never truncate into legacy database`() = runBlocking {
        for (ref in listOf(ContentRef("other", "42"), ContentRef("legacy-cms", "a/b"),
            ContentRef("legacy-cms", "9223372036854775808"))) {
            val invalid = detail.copy(card = card.copy(ref = ref))
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { SourceRemoteDataSource(FixtureGateway(invalid.card, invalid)).detail(42) }
            }
        }
    }

    private class FixtureGateway(val card: ContentCard, val value: ContentDetail) : ContentGateway {
        override val provider = ProviderInfo("legacy-cms", "fixture", SourceCapability.entries.toSet())
        var lastRef: ContentRef? = null
        var keyword: String? = null
        var page: PageToken? = null
        override suspend fun categories() = SourceResult.Success(listOf(ContentCategory(CategoryRef("legacy-cms", "4"), "电影")))
        override suspend fun browse(category: CategoryRef?, page: PageToken?): SourceResult<ContentPage<ContentCard>> {
            this.page = page
            return SourceResult.Success(ContentPage(listOf(card), null))
        }
        override suspend fun search(keyword: String, page: PageToken?): SourceResult<ContentPage<ContentCard>> {
            this.keyword = keyword; return browse(null, page)
        }
        override suspend fun detail(ref: ContentRef): SourceResult<ContentDetail> {
            lastRef = ref; return SourceResult.Success(value)
        }
        override suspend fun resolve(request: PlaybackRequest): SourceResult<PlaybackResource> = error("not used")
    }
}
