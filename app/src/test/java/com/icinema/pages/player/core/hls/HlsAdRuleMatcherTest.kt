package com.icinema.pages.player.core.hls

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsAdRuleMatcherTest {
    @Test
    fun `exact url matches ignoring query`() {
        val rule = rule(
            playlistUrl = "https://cdn.example.com/show/episode/index.m3u8",
            segmentUrl = "https://cdn.example.com/show/episode/ad.ts?hash=old"
        )

        assertTrue(
            HlsAdRuleMatcher.matchesUrl(
                rule,
                "https://cdn.example.com/show/episode/ad.ts?hash=new"
            )
        )
    }

    @Test
    fun `different path does not match by filename alone`() {
        val rule = rule(
            playlistUrl = "https://cdn.example.com/show/episode-1/index.m3u8",
            segmentUrl = "https://cdn.example.com/show/episode-1/ad.ts"
        )

        assertFalse(
            HlsAdRuleMatcher.matchesUrl(
                rule,
                "https://cdn.example.com/show/episode-2/ad.ts"
            )
        )
    }

    @Test
    fun `optional user regex still matches when configured`() {
        val rule = rule(
            playlistUrl = "https://cdn.example.com/show/episode/index.m3u8",
            segmentUrl = "https://cdn.example.com/show/episode/ad_001.ts",
            urlPattern = "https://cdn\\.example\\.com/show/episode/ad_\\d+\\.ts"
        )

        assertTrue(HlsAdRuleMatcher.matchesUrl(rule, "https://cdn.example.com/show/episode/ad_002.ts"))
        assertFalse(HlsAdRuleMatcher.matchesUrl(rule, "https://cdn.example.com/show/episode/content_002.ts"))
    }

    @Test
    fun `applies to same playlist ignoring query`() {
        val rule = rule(
            playlistUrl = "https://cdn.example.com/show/episode/index.m3u8?token=old",
            segmentUrl = "https://cdn.example.com/show/episode/ad.ts"
        )

        assertTrue(
            HlsAdRuleMatcher.appliesToPlaylist(
                rule,
                "https://cdn.example.com/show/episode/index.m3u8?token=new"
            )
        )
    }

    private fun rule(
        playlistUrl: String,
        segmentUrl: String,
        urlPattern: String? = null
    ): HlsAdRule {
        return HlsAdRule(
            id = "rule",
            playlistUrl = playlistUrl,
            segmentUrl = segmentUrl,
            urlPattern = urlPattern,
            matchText = segmentUrl.substringBefore('?').substringAfterLast('/'),
            durationSeconds = 3.0,
            videoTitle = "video",
            episodeTitle = "episode",
            createdAtMs = 1L,
            updatedAtMs = 1L
        )
    }
}
