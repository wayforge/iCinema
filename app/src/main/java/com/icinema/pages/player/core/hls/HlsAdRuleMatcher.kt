package com.icinema.pages.player.core.hls

import java.net.URI

/**
 * URL-side helpers for ad rules (secondary path).
 * Primary cross-playlist path is content fingerprint in [HlsAdRuleStore].
 */
internal object HlsAdRuleMatcher {
    /** Exact segment URL, ignoring query string. */
    fun matchesExactUrl(ruleSegmentUrl: String, candidateSegmentUrl: String): Boolean {
        if (sameUrl(ruleSegmentUrl, candidateSegmentUrl)) return true
        return sameUrlIgnoringQuery(ruleSegmentUrl, candidateSegmentUrl)
    }

    /**
     * Secondary URL match only:
     * - exact / ignore-query URL
     * - optional user-supplied full-URL regex (never auto filename match)
     */
    fun matchesUrl(rule: HlsAdRule, candidateSegmentUrl: String): Boolean {
        if (matchesExactUrl(rule.segmentUrl, candidateSegmentUrl)) return true
        val pattern = rule.urlPattern?.takeIf { it.isNotBlank() } ?: return false
        return runCatching { Regex(pattern).matches(candidateSegmentUrl) }.getOrDefault(false)
    }

    fun appliesToPlaylist(rule: HlsAdRule, candidatePlaylistUrl: String): Boolean {
        return sameUrl(rule.playlistUrl, candidatePlaylistUrl) ||
            sameUrlIgnoringQuery(rule.playlistUrl, candidatePlaylistUrl)
    }

    private fun sameUrl(first: String, second: String): Boolean {
        return first.trim() == second.trim()
    }

    private fun sameUrlIgnoringQuery(first: String, second: String): Boolean {
        val firstParts = first.uriPartsWithoutQuery()
        val secondParts = second.uriPartsWithoutQuery()
        if (firstParts != null && secondParts != null) {
            return firstParts == secondParts
        }
        return first.substringBefore('?') == second.substringBefore('?')
    }

    private fun String.uriPartsWithoutQuery(): UrlParts? {
        return runCatching {
            val uri = URI(this)
            val scheme = uri.scheme?.lowercase().orEmpty()
            val host = uri.host?.lowercase().orEmpty()
            val port = uri.port
            val path = uri.path.orEmpty()
            if (scheme.isBlank() || host.isBlank() || path.isBlank()) {
                null
            } else {
                UrlParts(scheme, host, port, path)
            }
        }.getOrNull()
    }

    private data class UrlParts(
        val scheme: String,
        val host: String,
        val port: Int,
        val path: String
    )
}
