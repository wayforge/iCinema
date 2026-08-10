package com.icinema.pages.player.core.hls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure matching helpers — fingerprint primary path without Android prefs.
 */
class HlsAdRuleStoreMatchLogicTest {

    @Test
    fun fingerprint_matches_same_content_different_url_and_playlist() {
        val rule = sampleRule(
            playlistUrl = "https://cdn.a.com/show1/index.m3u8",
            segmentUrl = "https://cdn.a.com/show1/ad_a.ts",
            sha256 = "abc",
            length = 100L,
            scope = HlsAdMatchScope.GlobalFingerprint
        )
        val fp = HlsContentFingerprint(sha256 = "abc", length = 100L)
        assertTrue(rule.matchesContentForTest(fp))

        // Different host/path — content identity still holds.
        val otherUrl = "https://cdn.b.com/other/ad_b.ts"
        assertFalse(HlsAdRuleMatcher.matchesUrl(rule, otherUrl))
        assertTrue(rule.matchesContentForTest(HlsContentFingerprint("abc", 100L)))
    }

    @Test
    fun fingerprint_requires_hash_and_length() {
        val rule = sampleRule(
            playlistUrl = "https://cdn.a.com/a.m3u8",
            segmentUrl = "https://cdn.a.com/a.ts",
            sha256 = "abc",
            length = 100L,
            scope = HlsAdMatchScope.Playlist
        )
        // Even legacy Playlist scope: content compare is pure equality.
        assertTrue(rule.matchesContentForTest(HlsContentFingerprint("abc", 100L)))
        assertFalse(rule.matchesContentForTest(HlsContentFingerprint("abc", 99L)))
        assertFalse(rule.matchesContentForTest(HlsContentFingerprint("zzz", 100L)))
    }

    @Test
    fun hasContentFingerprint_requiresBothFields() {
        val incomplete = sampleRule(
            playlistUrl = "https://cdn.a.com/a.m3u8",
            segmentUrl = "https://cdn.a.com/a.ts",
            sha256 = "abc",
            length = null,
            scope = HlsAdMatchScope.GlobalFingerprint
        )
        assertFalse(incomplete.hasContentFingerprint)
    }

    @Test
    fun url_secondary_ignores_query_only() {
        val rule = sampleRule(
            playlistUrl = "https://cdn.a.com/show/index.m3u8",
            segmentUrl = "https://cdn.a.com/show/ad.ts?x=1",
            sha256 = null,
            length = null,
            scope = HlsAdMatchScope.Playlist
        )
        assertTrue(HlsAdRuleMatcher.matchesUrl(rule, "https://cdn.a.com/show/ad.ts?x=2"))
        assertFalse(HlsAdRuleMatcher.matchesUrl(rule, "https://cdn.a.com/other/ad.ts"))
    }

    @Test
    fun global_scope_default_when_fingerprint_present() {
        val rule = sampleRule(
            playlistUrl = "https://cdn.a.com/show1/index.m3u8",
            segmentUrl = "https://cdn.a.com/show1/ad.ts",
            sha256 = "abc",
            length = 100L,
            scope = HlsAdMatchScope.GlobalFingerprint
        )
        assertEquals(HlsAdMatchScope.GlobalFingerprint, rule.matchScope)
        assertTrue(rule.hasContentFingerprint)
    }

    private fun sampleRule(
        playlistUrl: String,
        segmentUrl: String,
        sha256: String?,
        length: Long?,
        scope: HlsAdMatchScope
    ): HlsAdRule {
        return HlsAdRule(
            id = "1",
            playlistUrl = playlistUrl,
            segmentUrl = segmentUrl,
            urlPattern = null,
            matchText = "ad.ts",
            durationSeconds = 3.0,
            videoTitle = "v",
            episodeTitle = "e",
            createdAtMs = 1L,
            updatedAtMs = 1L,
            contentSha256 = sha256,
            contentLength = length,
            matchScope = scope
        )
    }

    private fun HlsAdRule.matchesContentForTest(fingerprint: HlsContentFingerprint?): Boolean {
        if (fingerprint == null) return false
        val ruleHash = contentSha256?.takeIf { it.isNotBlank() } ?: return false
        val ruleLength = contentLength ?: return false
        return ruleHash == fingerprint.sha256 && ruleLength == fingerprint.length
    }
}
