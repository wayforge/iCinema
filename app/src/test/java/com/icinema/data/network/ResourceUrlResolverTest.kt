package com.icinema.data.network

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ResourceUrlResolverTest {
    private val resolver = ResourceUrlResolver()

    @Test
    fun `migrates only the three announced resource hosts`() {
        val cases = listOf(
            "https://vod.dyttimage.com/upload/poster.webp" to
                "https://img.dytt-tupian.com/upload/poster.webp",
            "https://vip.dytt-tvs.com/20260825/index.m3u8" to
                "https://svip.dyttplay1.com/20260825/index.m3u8",
            "https://play.phimgood.com/20261110/segment.ts" to
                "https://play.dyttzyv.com/20261110/segment.ts"
        )

        cases.forEach { (input, expected) ->
            assertEquals(expected, resolver.resolve(input.toHttpUrl()).toString())
        }
    }

    @Test
    fun `preserves scheme port encoded path query and fragment`() {
        val input = "http://VIP.DYTT-TVS.COM:8080/a%2Fb/%E4%B8%AD.ts?token=a%2Bb%2Fc&x=1&x=2#p%20q"

        assertEquals(
            "http://svip.dyttplay1.com:8080/a%2Fb/%E4%B8%AD.ts?token=a%2Bb%2Fc&x=1&x=2#p%20q",
            resolver.resolve(input.toHttpUrl()).toString()
        )
    }

    @Test
    fun `does not change unknown hosts or embedded old domain strings`() {
        val urls = listOf(
            "https://vip.dytt-tvs.com.evil.example/index.m3u8",
            "https://sub.vip.dytt-tvs.com/index.m3u8",
            "https://vip.dytt-play.com/index.m3u8",
            "https://example.com/vip.dytt-tvs.com?next=https://play.phimgood.com/a.ts",
            "http://127.0.0.1:1234/hls?u=https%3A%2F%2Fvip.dytt-tvs.com%2Findex.m3u8",
            "http://192.168.1.2:1234/resource?u=play.phimgood.com"
        )

        urls.forEach { raw ->
            val url = raw.toHttpUrl()
            assertSame(url, resolver.resolve(url))
        }
    }

    @Test
    fun `resolving migrated hosts again is a no op`() {
        val migrated = resolver.resolve("https://vip.dytt-tvs.com/index.m3u8".toHttpUrl())

        assertEquals("svip.dyttplay1.com", migrated.host)
        assertSame(migrated, resolver.resolve(migrated))
    }

    @Test
    fun `string resolution leaves local malformed and unchanged URLs untouched`() {
        listOf(
            "", "not a url", "file:///storage/video.mp4", "content://downloads/42",
            "data:image/png;base64,AAAA", "https://example.com/path?u=vod.dyttimage.com"
        ).forEach { raw -> assertEquals(raw, resolver.resolve(raw)) }

        assertEquals(
            "https://img.dytt-tupian.com/poster.jpg?sig=a%2Fb",
            resolver.resolve("https://vod.dyttimage.com/poster.jpg?sig=a%2Fb")
        )
    }
}
