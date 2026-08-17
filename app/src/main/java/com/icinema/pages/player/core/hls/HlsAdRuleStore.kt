package com.icinema.pages.player.core.hls

import android.content.Context
import com.google.gson.Gson
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ad rule persistence and matching.
 *
 * Primary: content fingerprint (sha256 + length) — cross playlist / cross URL.
 * Secondary: known URL + exact segment URL (ignore query); optional user regex.
 *
 * Hot path uses in-memory indexes; prefs are only read on cache miss / write.
 */
@Singleton
class HlsAdRuleStore @Inject constructor(
    @ApplicationContext context: Context,
    private val gson: Gson
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private var rulesCache: List<HlsAdRule>? = null
    private var knownCache: List<HlsKnownAdUrl>? = null
    private var strippedCache: List<String>? = null
    /** normalize(url) → enabled */
    private var knownUrlKeys: Set<String> = emptySet()
    /** normalize(rule.segmentUrl) for enabled rules */
    private var ruleExactUrlKeys: Set<String> = emptySet()
    /** URLs already classified and stripped; survive rule-id churn */
    private var strippedUrlKeys: Set<String> = emptySet()
    /** "sha256|length" → rule for enabled fingerprint rules */
    private var fingerprintIndex: Map<String, HlsAdRule> = emptyMap()
    private var enabledRulesCache: List<HlsAdRule> = emptyList()
    private var patternRulesCache: List<HlsAdRule> = emptyList()

    fun loadRules(): List<HlsAdRule> {
        return synchronized(lock) {
            ensureCacheLocked()
            rulesCache.orEmpty()
        }
    }

    fun loadDetectedSegments(): List<HlsDetectedAdSegment> {
        return synchronized(lock) {
            decodeDetectedSegments()
        }
    }

    /**
     * Batch URL-only match (no disk hash). Used when building session ad set from m3u8.
     */
    fun matchingAdUrls(
        playlistUrl: String,
        segmentUrls: List<String>,
        recordHits: Boolean = false
    ): Set<String> {
        val (enabled, knownKeys, exactKeys, strippedKeys, patterns) = synchronized(lock) {
            ensureCacheLocked()
            MatchContext(
                enabledRulesCache,
                knownUrlKeys,
                ruleExactUrlKeys,
                strippedUrlKeys,
                patternRulesCache
            )
        }
        @Suppress("UNUSED_PARAMETER")
        val unused = playlistUrl

        val matchedRuleCounts = mutableMapOf<String, Long>()
        val matchedUrls = linkedSetOf<String>()
        segmentUrls.forEach { segmentUrl ->
            val key = normalizeUrlKey(segmentUrl)
            var hitRuleId: String? = null
            if (key in knownKeys || key in exactKeys || key in strippedKeys) {
                hitRuleId = enabled.firstOrNull {
                    normalizeUrlKey(it.segmentUrl) == key
                }?.id
                matchedUrls.add(segmentUrl)
            } else if (patterns.isNotEmpty()) {
                val rule = patterns.firstOrNull { HlsAdRuleMatcher.matchesUrl(it, segmentUrl) }
                if (rule != null) {
                    hitRuleId = rule.id
                    matchedUrls.add(segmentUrl)
                }
            }
            hitRuleId?.let { id ->
                matchedRuleCounts[id] = (matchedRuleCounts[id] ?: 0L) + 1L
            }
        }
        if (recordHits) {
            recordHits(matchedRuleCounts)
        }
        return matchedUrls
    }

    /**
     * Fast URL-only check for hot paths (no prefs I/O).
     */
    fun isUrlAd(segmentUrl: String): Boolean {
        val key = normalizeUrlKey(segmentUrl)
        val (knownKeys, exactKeys, strippedKeys, patterns) = synchronized(lock) {
            ensureCacheLocked()
            UrlMatchIndex(knownUrlKeys, ruleExactUrlKeys, strippedUrlKeys, patternRulesCache)
        }
        if (key in knownKeys || key in exactKeys || key in strippedKeys) return true
        if (patterns.isEmpty()) return false
        return patterns.any { HlsAdRuleMatcher.matchesUrl(it, segmentUrl) }
    }

    /**
     * Single-segment match.
     * Order: fingerprint (primary) → known URL → exact/user URL (secondary).
     */
    fun matchingAdRules(
        playlistUrl: String,
        segmentUrl: String,
        contentFingerprint: HlsContentFingerprint? = null,
        recordHits: Boolean = false
    ): List<HlsAdRule> {
        val snapshot = synchronized(lock) {
            ensureCacheLocked()
            MatchSnapshot(
                enabled = enabledRulesCache,
                knownKeys = knownUrlKeys,
                exactKeys = ruleExactUrlKeys,
                strippedKeys = strippedUrlKeys,
                patterns = patternRulesCache,
                fingerprints = fingerprintIndex
            )
        }
        @Suppress("UNUSED_PARAMETER")
        val unused = playlistUrl

        val matched = ArrayList<HlsAdRule>(2)

        if (contentFingerprint != null) {
            snapshot.fingerprints[fingerprintKey(contentFingerprint)]?.let { matched.add(it) }
        }

        val urlKey = normalizeUrlKey(segmentUrl)
        if (urlKey in snapshot.knownKeys || urlKey in snapshot.exactKeys || urlKey in snapshot.strippedKeys) {
            snapshot.enabled.firstOrNull { normalizeUrlKey(it.segmentUrl) == urlKey }
                ?.let { matched.add(it) }
        }

        if (matched.isEmpty() && snapshot.patterns.isNotEmpty()) {
            snapshot.patterns.firstOrNull { HlsAdRuleMatcher.matchesUrl(it, segmentUrl) }
                ?.let { matched.add(it) }
        }

        val matchedRules = matched.distinctBy { it.id }
        if (matchedRules.isNotEmpty()) {
            val rule = matchedRules.first()
            rememberKnownAdUrl(
                segmentUrl = segmentUrl,
                rule = rule,
                contentFingerprint = contentFingerprint
                    ?: rule.takeIf { it.hasContentFingerprint }?.let {
                        HlsContentFingerprint(it.contentSha256!!, it.contentLength!!)
                    }
            )
            if (contentFingerprint != null && !rule.hasContentFingerprint) {
                attachFingerprint(rule.id, contentFingerprint)
            }
        }

        if (recordHits) {
            recordHits(matchedRules.associate { it.id to 1L })
        }
        return matchedRules
    }

    fun upsertMarkedSegment(
        playlistUrl: String,
        segmentUrl: String,
        durationSeconds: Double?,
        contentFingerprint: HlsContentFingerprint?,
        videoTitle: String,
        episodeTitle: String
    ): HlsAdRule {
        return synchronized(lock) {
            ensureCacheLocked()
            val now = System.currentTimeMillis()
            val rules = rulesCache.orEmpty().toMutableList()
            val fingerprint = contentFingerprint
            val existingIndex = rules.indexOfFirst {
                normalizeUrlKey(it.segmentUrl) == normalizeUrlKey(segmentUrl)
            }.takeIf { it >= 0 }
                ?: fingerprint?.let { fp ->
                    rules.indexOfFirst {
                        it.contentSha256 == fp.sha256 && it.contentLength == fp.length
                    }.takeIf { it >= 0 }
                }
                ?: -1
            val existing = rules.getOrNull(existingIndex)
            val resolvedFp = fingerprint
                ?: existing?.takeIf { it.hasContentFingerprint }?.let {
                    HlsContentFingerprint(it.contentSha256!!, it.contentLength!!)
                }
            val scope = if (resolvedFp != null) {
                HlsAdMatchScope.GlobalFingerprint
            } else {
                HlsAdMatchScope.Playlist
            }
            val rule = HlsAdRule(
                id = existing?.id ?: UUID.randomUUID().toString(),
                playlistUrl = playlistUrl,
                segmentUrl = segmentUrl,
                urlPattern = existing?.urlPattern,
                matchText = buildMatchText(segmentUrl),
                durationSeconds = durationSeconds ?: existing?.durationSeconds,
                contentSha256 = resolvedFp?.sha256 ?: existing?.contentSha256,
                contentLength = resolvedFp?.length ?: existing?.contentLength,
                videoTitle = videoTitle.ifBlank { existing?.videoTitle.orEmpty() },
                episodeTitle = episodeTitle.ifBlank { existing?.episodeTitle.orEmpty() },
                createdAtMs = existing?.createdAtMs ?: now,
                updatedAtMs = now,
                hitCount = existing?.hitCount ?: 0L,
                lastHitAtMs = existing?.lastHitAtMs,
                enabled = existing?.enabled ?: true,
                matchScope = scope
            )
            if (existingIndex >= 0) {
                rules[existingIndex] = rule
            } else {
                rules.add(0, rule)
            }
            encodeRulesLocked(rules)
            rememberKnownAdUrlLocked(
                segmentUrl = segmentUrl,
                ruleId = rule.id,
                contentFingerprint = resolvedFp
            )
            rule
        }
    }

    fun rememberKnownAdUrl(
        segmentUrl: String,
        rule: HlsAdRule,
        contentFingerprint: HlsContentFingerprint?
    ) {
        synchronized(lock) {
            ensureCacheLocked()
            rememberKnownAdUrlLocked(segmentUrl, rule.id, contentFingerprint)
        }
    }

    fun rememberStrippedAdUrls(urls: Collection<String>) {
        synchronized(lock) {
            ensureCacheLocked()
            rememberStrippedAdUrlsLocked(urls)
        }
    }

    fun deleteRule(ruleId: String) {
        synchronized(lock) {
            ensureCacheLocked()
            encodeRulesLocked(rulesCache.orEmpty().filterNot { it.id == ruleId })
            encodeKnownAdUrlsLocked(knownCache.orEmpty().filterNot { it.ruleId == ruleId })
        }
    }

    fun setRuleEnabled(ruleId: String, enabled: Boolean): Boolean {
        return synchronized(lock) {
            ensureCacheLocked()
            val rules = rulesCache.orEmpty().toMutableList()
            val index = rules.indexOfFirst { it.id == ruleId }
            if (index < 0) return@synchronized false
            val existing = rules[index]
            if (existing.enabled == enabled) return@synchronized true
            rules[index] = existing.copy(
                enabled = enabled,
                updatedAtMs = System.currentTimeMillis()
            )
            encodeRulesLocked(rules)
            true
        }
    }

    fun saveRule(
        ruleId: String?,
        playlistUrl: String,
        segmentUrl: String,
        urlPattern: String?
    ): Result<HlsAdRule> {
        return runCatching {
            val normalizedPlaylistUrl = playlistUrl.trim().also {
                require(it.isNotBlank()) { "请输入播放清单地址" }
            }
            val normalizedSegmentUrl = segmentUrl.trim().also {
                require(it.isNotBlank()) { "请输入广告片段地址" }
            }
            val normalizedPattern = urlPattern?.trim()?.takeIf { it.isNotBlank() }
            normalizedPattern?.let(::Regex)

            synchronized(lock) {
                ensureCacheLocked()
                val now = System.currentTimeMillis()
                val rules = rulesCache.orEmpty().toMutableList()
                val existingIndex = ruleId?.let { id -> rules.indexOfFirst { it.id == id } } ?: -1
                val existing = rules.getOrNull(existingIndex)
                val matcherChanged = existing == null ||
                    existing.playlistUrl != normalizedPlaylistUrl ||
                    existing.segmentUrl != normalizedSegmentUrl ||
                    existing.urlPattern != normalizedPattern
                val rule = HlsAdRule(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    playlistUrl = normalizedPlaylistUrl,
                    segmentUrl = normalizedSegmentUrl,
                    urlPattern = normalizedPattern,
                    matchText = buildMatchText(normalizedSegmentUrl),
                    durationSeconds = existing?.durationSeconds,
                    contentSha256 = existing?.contentSha256,
                    contentLength = existing?.contentLength,
                    videoTitle = existing?.videoTitle.orEmpty().ifBlank { "自定义规则" },
                    episodeTitle = existing?.episodeTitle.orEmpty(),
                    createdAtMs = existing?.createdAtMs ?: now,
                    updatedAtMs = now,
                    hitCount = if (matcherChanged) 0L else existing?.hitCount ?: 0L,
                    lastHitAtMs = if (matcherChanged) null else existing?.lastHitAtMs,
                    enabled = existing?.enabled ?: true,
                    matchScope = if (existing?.hasContentFingerprint == true) {
                        HlsAdMatchScope.GlobalFingerprint
                    } else {
                        HlsAdMatchScope.Playlist
                    }
                )
                if (existingIndex >= 0) {
                    rules[existingIndex] = rule
                } else {
                    rules.add(0, rule)
                }
                encodeRulesLocked(rules)
                rememberKnownAdUrlLocked(
                    segmentUrl = normalizedSegmentUrl,
                    ruleId = rule.id,
                    contentFingerprint = rule.takeIf { it.hasContentFingerprint }?.let {
                        HlsContentFingerprint(it.contentSha256!!, it.contentLength!!)
                    }
                )
                rule
            }
        }
    }

    fun validateRule(
        ruleId: String,
        playlistUrl: String,
        segmentUrl: String
    ): Result<HlsAdRuleValidation> {
        return runCatching {
            val rule = loadRules().firstOrNull { it.id == ruleId }
                ?: throw IllegalArgumentException("广告规则不存在")
            val segment = segmentUrl.trim()
            val urlHit = HlsAdRuleMatcher.matchesUrl(rule, segment)
            val global = rule.hasContentFingerprint
            HlsAdRuleValidation(
                playlistMatches = global ||
                    HlsAdRuleMatcher.appliesToPlaylist(rule, playlistUrl.trim()) ||
                    urlHit,
                segmentMatches = urlHit || global
            )
        }
    }

    fun clearRules() {
        synchronized(lock) {
            prefs.edit()
                .remove(KEY_RULES)
                .remove(KEY_DETECTED_SEGMENTS)
                .remove(KEY_KNOWN_AD_URLS)
                .remove(KEY_STRIPPED_AD_URLS)
                .apply()
            invalidateCacheLocked()
        }
    }

    fun recordDetectedSegment(
        rule: HlsAdRule,
        playlistUrl: String,
        segmentUrl: String,
        segmentStartPositionMs: Long?,
        segmentEndPositionMs: Long?,
        durationSeconds: Double?,
        contentFingerprint: HlsContentFingerprint?,
        videoTitle: String,
        episodeTitle: String,
        detectedBy: String
    ) {
        synchronized(lock) {
            ensureCacheLocked()
            val now = System.currentTimeMillis()
            val segments = decodeDetectedSegments().toMutableList()
            val existingIndex = segments.indexOfFirst {
                it.playlistUrl == playlistUrl && it.segmentUrl == segmentUrl
            }
            val existing = segments.getOrNull(existingIndex)
            val detectedSegment = HlsDetectedAdSegment(
                id = existing?.id ?: UUID.randomUUID().toString(),
                ruleId = rule.id,
                playlistUrl = playlistUrl,
                segmentUrl = segmentUrl,
                segmentStartPositionMs = segmentStartPositionMs ?: existing?.segmentStartPositionMs,
                segmentEndPositionMs = segmentEndPositionMs ?: existing?.segmentEndPositionMs,
                durationSeconds = durationSeconds ?: existing?.durationSeconds,
                contentSha256 = contentFingerprint?.sha256 ?: existing?.contentSha256,
                contentLength = contentFingerprint?.length ?: existing?.contentLength,
                videoTitle = videoTitle.ifBlank { existing?.videoTitle.orEmpty() },
                episodeTitle = episodeTitle.ifBlank { existing?.episodeTitle.orEmpty() },
                detectedBy = detectedBy.ifBlank { existing?.detectedBy.orEmpty() },
                detectedCount = (existing?.detectedCount ?: 0L) + 1L,
                firstDetectedAtMs = existing?.firstDetectedAtMs ?: now,
                lastDetectedAtMs = now
            )
            if (existingIndex >= 0) {
                segments[existingIndex] = detectedSegment
            } else {
                segments.add(0, detectedSegment)
            }
            encodeDetectedSegments(
                segments
                    .sortedByDescending { it.lastDetectedAtMs }
                    .take(MAX_DETECTED_SEGMENTS)
            )
            rememberKnownAdUrlLocked(
                segmentUrl = segmentUrl,
                ruleId = rule.id,
                contentFingerprint = contentFingerprint
                    ?: rule.takeIf { it.hasContentFingerprint }?.let {
                        HlsContentFingerprint(it.contentSha256!!, it.contentLength!!)
                    }
            )
        }
    }

    private fun attachFingerprint(ruleId: String, fingerprint: HlsContentFingerprint) {
        synchronized(lock) {
            ensureCacheLocked()
            val rules = rulesCache.orEmpty().toMutableList()
            val index = rules.indexOfFirst { it.id == ruleId }
            if (index < 0) return
            val existing = rules[index]
            if (existing.hasContentFingerprint) return
            rules[index] = existing.copy(
                contentSha256 = fingerprint.sha256,
                contentLength = fingerprint.length,
                matchScope = HlsAdMatchScope.GlobalFingerprint,
                updatedAtMs = System.currentTimeMillis()
            )
            encodeRulesLocked(rules)
        }
    }

    private fun HlsAdRule.matchesContent(fingerprint: HlsContentFingerprint?): Boolean {
        if (fingerprint == null) return false
        val ruleHash = contentSha256?.takeIf { it.isNotBlank() } ?: return false
        val ruleLength = contentLength ?: return false
        return ruleHash == fingerprint.sha256 && ruleLength == fingerprint.length
    }

    private fun rememberKnownAdUrlLocked(
        segmentUrl: String,
        ruleId: String,
        contentFingerprint: HlsContentFingerprint?
    ) {
        val key = normalizeUrlKey(segmentUrl)
        if (key.isBlank()) return
        val now = System.currentTimeMillis()
        val current = (knownCache ?: decodeKnownAdUrlsFromDisk()).toMutableList()
        val index = current.indexOfFirst { normalizeUrlKey(it.segmentUrl) == key }
        val entry = HlsKnownAdUrl(
            segmentUrl = segmentUrl.substringBefore('?'),
            ruleId = ruleId,
            contentSha256 = contentFingerprint?.sha256,
            contentLength = contentFingerprint?.length,
            updatedAtMs = now
        )
        if (index >= 0) {
            current[index] = entry
        } else {
            current.add(0, entry)
        }
        encodeKnownAdUrlsLocked(
            current
                .sortedByDescending { it.updatedAtMs }
                .take(MAX_KNOWN_AD_URLS)
        )
        rememberStrippedAdUrlsLocked(listOf(key))
    }

    private fun rememberStrippedAdUrlsLocked(urls: Collection<String>) {
        if (urls.isEmpty()) return
        val current = LinkedHashSet(strippedCache.orEmpty())
        var changed = false
        urls.forEach { url ->
            val key = normalizeUrlKey(url)
            if (key.isNotBlank() && current.add(key)) {
                changed = true
            }
        }
        if (!changed) return
        while (current.size > MAX_STRIPPED_AD_URLS) {
            current.remove(current.first())
        }
        encodeStrippedAdUrlsLocked(current.toList())
    }

    private fun recordHits(hitCounts: Map<String, Long>) {
        if (hitCounts.isEmpty()) return
        synchronized(lock) {
            ensureCacheLocked()
            val now = System.currentTimeMillis()
            val rules = rulesCache.orEmpty()
            val updatedRules = rules.map { rule ->
                val count = hitCounts[rule.id] ?: return@map rule
                rule.copy(
                    hitCount = rule.hitCount + count,
                    lastHitAtMs = now
                )
            }
            encodeRulesLocked(updatedRules)
        }
    }

    private fun ensureCacheLocked() {
        if (rulesCache != null && knownCache != null && strippedCache != null) return
        val rules = decodeRulesFromDisk()
        val known = decodeKnownAdUrlsFromDisk()
        val stripped = decodeStrippedAdUrlsFromDisk()
        rulesCache = rules
        knownCache = known
        strippedCache = stripped
        rebuildIndexesLocked(rules, known, stripped)
    }

    private fun invalidateCacheLocked() {
        rulesCache = null
        knownCache = null
        strippedCache = null
        knownUrlKeys = emptySet()
        ruleExactUrlKeys = emptySet()
        strippedUrlKeys = emptySet()
        fingerprintIndex = emptyMap()
        enabledRulesCache = emptyList()
        patternRulesCache = emptyList()
    }

    private fun rebuildIndexesLocked(
        rules: List<HlsAdRule>,
        known: List<HlsKnownAdUrl>,
        stripped: List<String>
    ) {
        val enabled = rules.filter { it.enabled }
        enabledRulesCache = enabled
        patternRulesCache = enabled.filter { !it.urlPattern.isNullOrBlank() }
        ruleExactUrlKeys = enabled.map { normalizeUrlKey(it.segmentUrl) }.filter { it.isNotBlank() }.toSet()
        val enabledIds = enabled.map { it.id }.toSet()
        knownUrlKeys = known
            .filter { it.ruleId in enabledIds }
            .map { normalizeUrlKey(it.segmentUrl) }
            .filter { it.isNotBlank() }
            .toSet()
        strippedUrlKeys = (
            stripped + known.map { normalizeUrlKey(it.segmentUrl) }
        ).filter { it.isNotBlank() }.toSet()
        fingerprintIndex = enabled
            .filter { it.hasContentFingerprint }
            .associateBy { "${it.contentSha256}|${it.contentLength}" }
    }

    private fun encodeRulesLocked(rules: List<HlsAdRule>) {
        prefs.edit().putString(KEY_RULES, gson.toJson(rules)).apply()
        rulesCache = rules
        rebuildIndexesLocked(
            rules,
            knownCache ?: decodeKnownAdUrlsFromDisk(),
            strippedCache ?: decodeStrippedAdUrlsFromDisk()
        )
    }

    private fun encodeKnownAdUrlsLocked(urls: List<HlsKnownAdUrl>) {
        prefs.edit().putString(KEY_KNOWN_AD_URLS, gson.toJson(urls)).apply()
        knownCache = urls
        rebuildIndexesLocked(
            rulesCache ?: decodeRulesFromDisk(),
            urls,
            strippedCache ?: decodeStrippedAdUrlsFromDisk()
        )
    }

    private fun encodeStrippedAdUrlsLocked(urls: List<String>) {
        prefs.edit().putString(KEY_STRIPPED_AD_URLS, gson.toJson(urls)).apply()
        strippedCache = urls
        rebuildIndexesLocked(
            rulesCache ?: decodeRulesFromDisk(),
            knownCache ?: decodeKnownAdUrlsFromDisk(),
            urls
        )
    }

    private fun buildMatchText(segmentUrl: String): String {
        return segmentUrl.substringBefore('?').substringAfterLast('/')
    }

    private fun normalizeUrlKey(url: String): String {
        return url.trim().substringBefore('?')
    }

    private fun fingerprintKey(fp: HlsContentFingerprint): String {
        return "${fp.sha256}|${fp.length}"
    }

    private fun decodeRulesFromDisk(): List<HlsAdRule> {
        val json = prefs.getString(KEY_RULES, null).orEmpty()
        if (json.isBlank()) return emptyList()
        return runCatching {
            @Suppress("DEPRECATION")
            val root = JsonParser().parse(json)
            if (!root.isJsonArray) return@runCatching emptyList()
            root.asJsonArray.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val obj = element.asJsonObject
                val rule = gson.fromJson(obj, HlsAdRule::class.java) ?: return@mapNotNull null
                var normalized = rule
                if (!obj.has("enabled")) {
                    normalized = normalized.copy(enabled = true)
                }
                if (normalized.hasContentFingerprint) {
                    normalized = normalized.copy(matchScope = HlsAdMatchScope.GlobalFingerprint)
                } else if (!obj.has("matchScope")) {
                    normalized = normalized.copy(matchScope = HlsAdMatchScope.Playlist)
                }
                normalized
            }
        }.getOrDefault(emptyList())
    }

    private fun decodeDetectedSegments(): List<HlsDetectedAdSegment> {
        val json = prefs.getString(KEY_DETECTED_SEGMENTS, null).orEmpty()
        if (json.isBlank()) return emptyList()
        return runCatching {
            gson.fromJson(json, Array<HlsDetectedAdSegment>::class.java)
                ?.toList()
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun encodeDetectedSegments(segments: List<HlsDetectedAdSegment>) {
        prefs.edit().putString(KEY_DETECTED_SEGMENTS, gson.toJson(segments)).apply()
    }

    private fun decodeKnownAdUrlsFromDisk(): List<HlsKnownAdUrl> {
        val json = prefs.getString(KEY_KNOWN_AD_URLS, null).orEmpty()
        if (json.isBlank()) return emptyList()
        return runCatching {
            gson.fromJson(json, Array<HlsKnownAdUrl>::class.java)
                ?.toList()
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun decodeStrippedAdUrlsFromDisk(): List<String> {
        val json = prefs.getString(KEY_STRIPPED_AD_URLS, null).orEmpty()
        if (json.isBlank()) return emptyList()
        return runCatching {
            gson.fromJson(json, Array<String>::class.java)
                ?.map { normalizeUrlKey(it) }
                ?.filter { it.isNotBlank() }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    private data class MatchContext(
        val enabled: List<HlsAdRule>,
        val knownKeys: Set<String>,
        val exactKeys: Set<String>,
        val strippedKeys: Set<String>,
        val patterns: List<HlsAdRule>
    )

    private data class UrlMatchIndex(
        val knownKeys: Set<String>,
        val exactKeys: Set<String>,
        val strippedKeys: Set<String>,
        val patterns: List<HlsAdRule>
    )

    private data class MatchSnapshot(
        val enabled: List<HlsAdRule>,
        val knownKeys: Set<String>,
        val exactKeys: Set<String>,
        val patterns: List<HlsAdRule>,
        val strippedKeys: Set<String>,
        val fingerprints: Map<String, HlsAdRule>
    )

    private companion object {
        private const val PREFS_NAME = "hls_ad_rules"
        private const val KEY_RULES = "rules"
        private const val KEY_DETECTED_SEGMENTS = "detected_segments"
        private const val KEY_KNOWN_AD_URLS = "known_ad_urls"
        private const val KEY_STRIPPED_AD_URLS = "stripped_ad_urls"
        private const val MAX_DETECTED_SEGMENTS = 100
        private const val MAX_KNOWN_AD_URLS = 500
        private const val MAX_STRIPPED_AD_URLS = 2000
    }
}
