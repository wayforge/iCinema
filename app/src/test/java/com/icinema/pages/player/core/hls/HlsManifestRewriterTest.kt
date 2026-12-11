package com.icinema.pages.player.core.hls

import com.icinema.data.network.ResourceUrlResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsManifestRewriterTest {
    private val rewriter = HlsManifestRewriter()

    @Test
    fun `keeps original relative variant identity while transport migrates the host`() {
        val playlist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\n3000k/hls/mixed.m3u8"
        val children = rewriter.extractChildManifestUrls(
            "https://vip.dytt-tvs.com/20260825/34250/index.m3u8",
            playlist
        )

        assertEquals(listOf("https://vip.dytt-tvs.com/20260825/34250/3000k/hls/mixed.m3u8"), children)
        assertEquals(
            "https://svip.dyttplay1.com/20260825/34250/3000k/hls/mixed.m3u8",
            ResourceUrlResolver().resolve(children.single())
        )
    }

    @Test
    fun `keeps old key map and segment identities for existing HLS caches`() {
        val playlist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="keys/file.key?sig=a%2Fb"
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            segment.ts?hash=a%2Bb
            #EXTINF:6.0,
            https://play.phimgood.com/other/segment.ts?hash=c%2Fd
        """.trimIndent()
        val result = rewriter.rewrite(
            playlistUrl = "https://vip.dytt-tvs.com/path/index.m3u8",
            playlist = playlist
        ) { url, _ -> url }

        assertEquals(
            listOf(
                "https://vip.dytt-tvs.com/path/keys/file.key?sig=a%2Fb",
                "https://vip.dytt-tvs.com/path/init.mp4",
                "https://vip.dytt-tvs.com/path/segment.ts?hash=a%2Bb",
                "https://play.phimgood.com/other/segment.ts?hash=c%2Fd"
            ),
            result.prefetchUrls
        )
        assertEquals(
            listOf(
                "https://svip.dyttplay1.com/path/keys/file.key?sig=a%2Fb",
                "https://svip.dyttplay1.com/path/init.mp4",
                "https://svip.dyttplay1.com/path/segment.ts?hash=a%2Bb",
                "https://play.dyttzyv.com/other/segment.ts?hash=c%2Fd"
            ),
            result.prefetchUrls.map(ResourceUrlResolver()::resolve)
        )
    }

    @Test
    fun `rewrites master playlist variant urls as manifests`() {
        val playlist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1280000
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2560000
            https://cdn.example.com/high/index.m3u8
        """.trimIndent()

        val result = rewriter.rewrite(
            playlistUrl = "https://origin.example.com/live/master.m3u8",
            playlist = playlist
        ) { url, type -> "$type:$url" }

        assertTrue(result.playlist.contains("Manifest:https://origin.example.com/live/low/index.m3u8"))
        assertTrue(result.playlist.contains("Manifest:https://cdn.example.com/high/index.m3u8"))
        assertEquals(emptyList<String>(), result.prefetchUrls)
    }

    @Test
    fun `rewrites media playlist resources and collects prefetch urls`() {
        val playlist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="keys/file.key"
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            seg-1.ts
            #EXTINF:6.0,
            https://media.example.com/seg-2.ts
        """.trimIndent()

        val result = rewriter.rewrite(
            playlistUrl = "https://origin.example.com/path/index.m3u8",
            playlist = playlist
        ) { url, type -> "$type:$url" }

        assertTrue(result.playlist.contains("URI=\"Resource:https://origin.example.com/path/keys/file.key\""))
        assertTrue(result.playlist.contains("URI=\"Resource:https://origin.example.com/path/init.mp4\""))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/path/seg-1.ts"))
        assertTrue(result.playlist.contains("Resource:https://media.example.com/seg-2.ts"))
        assertEquals(
            listOf(
                "https://origin.example.com/path/keys/file.key",
                "https://origin.example.com/path/init.mp4",
                "https://origin.example.com/path/seg-1.ts",
                "https://media.example.com/seg-2.ts"
            ),
            result.prefetchUrls
        )
    }

    @Test
    fun `keeps cue out ad segments when no known ad urls`() {
        val playlist = """
            #EXTM3U
            #EXTINF:6.0,
            content-1.ts
            #EXT-X-CUE-OUT:12
            #EXTINF:6.0,
            ad-1.ts
            #EXTINF:6.0,
            ad-2.ts
            #EXT-X-CUE-IN
            #EXTINF:6.0,
            content-2.ts
        """.trimIndent()

        val result = rewriter.rewrite(
            playlistUrl = "https://origin.example.com/vod/index.m3u8",
            playlist = playlist
        ) { url, type -> "$type:$url" }

        assertTrue(result.playlist.contains("Resource:https://origin.example.com/vod/content-1.ts"))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/vod/content-2.ts"))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/vod/ad-1.ts"))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/vod/ad-2.ts"))
    }

    @Test
    fun `drops known ad urls from media playlist while keeping content`() {
        val playlist = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="keys/file.key",IV=0x00000000000000000000000000000001
            #EXTINF:6.0,
            content_000.ts
            #EXTINF:6.0,
            ad_break_001.ts
            #EXTINF:6.0,
            content_001.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val result = rewriter.rewrite(
            playlistUrl = "https://origin.example.com/live/index.m3u8",
            playlist = playlist,
            knownAdResourceUrls = setOf("https://origin.example.com/live/ad_break_001.ts")
        ) { url, type -> "$type:$url" }

        assertTrue(!result.playlist.contains("ad_break_001.ts"))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/live/content_000.ts"))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/live/content_001.ts"))
        assertTrue(result.playlist.contains("#EXT-X-DISCONTINUITY"))
        assertTrue(result.playlist.contains("URI=\"Resource:https://origin.example.com/live/keys/file.key\""))
        assertEquals(
            listOf(
                "https://origin.example.com/live/keys/file.key",
                "https://origin.example.com/live/content_000.ts",
                "https://origin.example.com/live/content_001.ts"
            ),
            result.prefetchUrls
        )
    }

    @Test
    fun `does not cut segments when sequence numbers or implicit byte offsets are required`() {
        val root = "https://origin.example.com/vod/index.m3u8"
        val ad = "https://origin.example.com/vod/ad.ts"
        val headers = listOf(
            "#EXT-X-MEDIA-SEQUENCE:100\n#EXT-X-KEY:METHOD=AES-128,URI=\"key\"",
            "#EXT-X-BYTERANGE:188@0"
        )
        headers.forEach { header ->
            val playlist = "#EXTM3U\n$header\n#EXTINF:4,\nad.ts\n#EXTINF:4,\ncontent.ts\n#EXT-X-ENDLIST"
            val result = rewriter.rewrite(root, playlist, setOf(ad)) { url, _ -> url }
            assertTrue(result.playlist.contains(ad))
        }
    }

    @Test
    fun `drops all known ad urls after download classification`() {
        val playlist = """
            #EXTM3U
            #EXTINF:6.0,
            content-1.ts
            #EXTINF:6.0,
            ad-1.ts
            #EXTINF:6.0,
            ad-2.ts
            #EXTINF:6.0,
            ad-3.ts
            #EXTINF:6.0,
            ad-4.ts
            #EXTINF:6.0,
            ad-5.ts
            #EXTINF:6.0,
            content-2.ts
            #EXT-X-ENDLIST
        """.trimIndent()
        val ads = (1..5).map { "https://origin.example.com/vod/ad-$it.ts" }.toSet()

        val result = rewriter.rewrite(
            playlistUrl = "https://origin.example.com/vod/index.m3u8",
            playlist = playlist,
            knownAdResourceUrls = ads
        ) { url, type -> "$type:$url" }

        assertTrue(result.playlist.contains("Resource:https://origin.example.com/vod/content-1.ts"))
        assertTrue(result.playlist.contains("Resource:https://origin.example.com/vod/content-2.ts"))
        repeat(5) { index ->
            assertTrue(!result.playlist.contains("ad-${index + 1}.ts"))
        }
        assertTrue(result.playlist.contains("#EXT-X-DISCONTINUITY"))
    }

    @Test
    fun `does not drop master playlist variants`() {
        val playlist = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=1280000
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2560000
            high/index.m3u8
        """.trimIndent()

        val result = rewriter.rewrite(
            playlistUrl = "https://origin.example.com/live/master.m3u8",
            playlist = playlist,
            knownAdResourceUrls = setOf("https://origin.example.com/live/low/index.m3u8")
        ) { url, type -> "$type:$url" }

        assertTrue(result.playlist.contains("Manifest:https://origin.example.com/live/low/index.m3u8"))
        assertTrue(result.playlist.contains("Manifest:https://origin.example.com/live/high/index.m3u8"))
    }
}
