package com.icinema.pages.player.core.ad

import com.icinema.pages.player.core.hls.HlsAdRuleStore
import com.icinema.pages.player.core.hls.HlsPersistentCache
import javax.inject.Inject
import javax.inject.Singleton

/** Shared by streaming and downloads. No networking or player dependency. */
@Singleton
class AdRecognitionService @Inject constructor(
    private val rules: HlsAdRuleStore,
    private val cache: HlsPersistentCache
) {
    enum class Decision { Ad, NoMatch, Unavailable }

    private data class Key(val playlist: String, val resource: String, val fingerprint: String,
                           val generation: Long, val revision: Long)
    private val results = LinkedHashMap<Key, Decision>(128, 0.75f, true)
    val revision: Long get() = rules.revision

    /** Call on IO. Resource locks coalesce hashing with any concurrent download/inspection. */
    fun inspect(playlistUrl: String, resourceUrl: String): Decision = cache.withResourceLock(resourceUrl) {
        if (!cache.isCached(resourceUrl)) return@withResourceLock Decision.Unavailable
        val fingerprint = cache.contentFingerprint(resourceUrl) ?: return@withResourceLock Decision.Unavailable
        val key = Key(playlistUrl, resourceUrl, "${fingerprint.sha256}|${fingerprint.length}", cache.generation, rules.revision)
        synchronized(results) { results[key] }?.let { return@withResourceLock it }
        val matched = rules.matchingAdRules(playlistUrl, resourceUrl, fingerprint, enrichFingerprint = false)
        val decision = if (matched.isEmpty()) Decision.NoMatch else Decision.Ad
        // Matching may enrich a URL rule with its fingerprint, changing the revision.
        if (rules.revision == key.revision) synchronized(results) {
            results[key] = decision
            while (results.size > 2048) results.remove(results.keys.first())
        }
        decision
    }
}
