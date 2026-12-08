package com.icinema.pages.player.core.hls

import android.util.Log
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * L1: take over HLS tree, download in order (including ad TS for CDN chains),
 * classify each segment on completion, maintain ad set / clean readiness.
 */
@Singleton
class HlsIngestEngine @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val cache: HlsPersistentCache,
    private val manifestRewriter: HlsManifestRewriter,
    private val adRuleStore: HlsAdRuleStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private val manifestPolicyLock = Any()
    private val manifestResourcePrefetch = mutableMapOf<String, Boolean>()
    private val queueLock = Any()
    private val pendingResources = ArrayDeque<QueuedResource>()
    private val queuedResources = mutableSetOf<String>()
    private var resourceWorkerRunning = false
    private val snapshotLock = Any()
    private val playlistSnapshots = LinkedHashMap<String, HlsPlaylistSnapshot>()
    private val adUrlsByPlaylist = mutableMapOf<String, MutableSet<String>>()

    private val episodeLock = Any()
    private var activeEpisodeRootUrl: String? = null
    private val episodeGeneration = AtomicLong(0L)

    private val freezeLock = Any()
    private var frozenRootUrl: String? = null
    private var frozenAdOriginUrls: Set<String>? = null
    private var frozenAdKeys: Set<String> = emptySet()

    private val _progress = MutableStateFlow(HlsIngestProgress())
    val progress: StateFlow<HlsIngestProgress> = _progress.asStateFlow()

    /** Mid-playback ad detections the player may need to skip via clean reload. */
    private val _adDetectedEvents = MutableSharedFlow<HlsAdDetectedEvent>(extraBufferCapacity = 64)
    val adDetectedEvents: SharedFlow<HlsAdDetectedEvent> = _adDetectedEvents.asSharedFlow()

    fun prefetchManifest(manifestUrl: String, includeInitialResources: Boolean) {
        val shouldStart = synchronized(manifestPolicyLock) {
            manifestResourcePrefetch[manifestUrl] =
                (manifestResourcePrefetch[manifestUrl] == true) || includeInitialResources
            inFlight.add(manifestUrl)
        }
        if (!shouldStart) return
        scope.launch {
            try {
                runCatching {
                    val body = downloadPlaylistText(manifestUrl) ?: return@runCatching
                    runCatching { cache.writeText(manifestUrl, HLS_CONTENT_TYPE, body) }
                    recordManifestSnapshot(manifestUrl, body)
                    val includeResources = synchronized(manifestPolicyLock) {
                        manifestResourcePrefetch[manifestUrl] == true
                    }
                    if (includeResources) {
                        val resourceUrls = collectAllResourceUrls(manifestUrl, body)
                        enqueueResources(
                            urls = resourceUrls.take(INITIAL_RESOURCE_PREFETCH_LIMIT),
                            generation = 0L,
                            playlistUrl = manifestUrl,
                            prioritizeContent = true
                        )
                    }
                }.onFailure { error ->
                    Log.d(TAG, "prefetch manifest failed url=$manifestUrl error=${error.message}")
                }
            } finally {
                synchronized(manifestPolicyLock) {
                    manifestResourcePrefetch.remove(manifestUrl)
                    inFlight.remove(manifestUrl)
                }
            }
        }
    }

    /**
     * Start full sequential episode ingest (including ad TS).
     * Idempotent for the same root URL while a session is healthy.
     */
    fun startSession(rootUrl: String, forceRestart: Boolean = false) {
        val generation: Long
        synchronized(episodeLock) {
            if (!forceRestart && activeEpisodeRootUrl == rootUrl) {
                val phase = _progress.value.phase
                if (phase == HlsIngestPhase.Ingesting || phase == HlsIngestPhase.Ready) {
                    Log.i(TAG, "session reuse phase=$phase root=${rootUrl.shortUrl()}")
                    return
                }
                Log.i(TAG, "session restart phase=$phase root=${rootUrl.shortUrl()}")
            }
            activeEpisodeRootUrl = rootUrl
            generation = episodeGeneration.incrementAndGet()
        }
        clearPendingQueue()
        clearInFlight()
        clearAdMarks()
        clearFrozenAdIndex()
        publishProgress(phase = HlsIngestPhase.Ingesting, ready = false)
        Log.i(TAG, "session start gen=$generation root=${rootUrl.shortUrl()}")
        scope.launch {
            runCatching {
                val ok = precachePlaylistTree(rootUrl, generation, depth = 0)
                if (!ok && isGenerationActive(generation)) {
                    Log.e(TAG, "session tree failed root=${rootUrl.shortUrl()}")
                    publishProgress(
                        phase = HlsIngestPhase.Failed,
                        ready = false,
                        error = "无法拉取播放清单"
                    )
                }
            }.onFailure { error ->
                Log.e(TAG, "session ingest exception root=${rootUrl.shortUrl()}", error)
                publishProgress(phase = HlsIngestPhase.Failed, ready = false, error = error.message)
            }
        }
    }

    fun continueSession(playlistUrl: String, playlist: String) {
        val generation = synchronized(episodeLock) {
            if (activeEpisodeRootUrl == null) {
                // Bind session to this tree so proxy can keep filling while playing cached prefix.
                activeEpisodeRootUrl = playlistUrl
                episodeGeneration.incrementAndGet()
            }
            episodeGeneration.get()
        }
        recordManifestSnapshot(playlistUrl, playlist)
        if (manifestRewriter.extractMediaSegments(playlistUrl, playlist).isEmpty()) {
            val children = manifestRewriter.extractChildManifestUrls(playlistUrl, playlist)
            if (children.isNotEmpty()) {
                val child = selectMediaVariant(children)
                Log.i(TAG, "continue master→media child=${child.shortUrl()}")
                scope.launch {
                    precachePlaylistTree(child, generation, depth = 1)
                }
            }
            return
        }
        val resourceUrls = collectAllResourceUrls(playlistUrl, playlist).let { urls ->
            if (playlist.contains(ENDLIST_TAG, ignoreCase = true)) urls
            else urls.take(LIVE_WINDOW_RESOURCE_LIMIT)
        }
        // Only enqueue missing — already-cached (download 50%) are skipped inside enqueue.
        Log.i(TAG, "continue media playlist=${playlistUrl.shortUrl()} resources=${resourceUrls.size}")
        enqueueResources(
            urls = resourceUrls,
            generation = generation,
            playlistUrl = playlistUrl,
            prioritizeContent = true
        )
    }

    /** Load master/media m3u8 from disk only (download manager / prior runs). */
    private fun hydratePlaylistTreeFromCache(playlistUrl: String, depth: Int): Boolean {
        if (depth > MAX_PLAYLIST_DEPTH) return false
        val body = cache.cachedText(playlistUrl)?.takeIf { it.isNotBlank() } ?: return false
        recordManifestSnapshot(playlistUrl, body)
        val children = manifestRewriter.extractChildManifestUrls(playlistUrl, body)
        val media = manifestRewriter.extractMediaSegments(playlistUrl, body)
        if (media.isEmpty() && children.isNotEmpty()) {
            return hydratePlaylistTreeFromCache(selectMediaVariant(children), depth + 1)
        }
        // Reuse stored fingerprints before readiness/freeze. Playback no longer starts
        // an offline downloader to classify media cached under older ad rules.
        media.forEach { segment ->
            if (cache.isCached(segment.url)) classifyCachedSegment(playlistUrl, segment.url)
        }
        return media.isNotEmpty()
    }

    fun cancelSession() {
        val prev = activeRoot()
        synchronized(episodeLock) {
            activeEpisodeRootUrl = null
            episodeGeneration.incrementAndGet()
        }
        clearPendingQueue()
        clearInFlight()
        clearAdMarks()
        clearFrozenAdIndex()
        publishProgress(phase = HlsIngestPhase.Idle, ready = false)
        Log.i(TAG, "session cancel prev=${prev?.shortUrl()}")
    }

    /**
     * Prefer disk cache produced by download manager / prior ingest.
     * If first content TS is already on disk, mark Ready immediately (no network wait).
     */
    fun tryReadyFromDiskCache(rootUrl: String): Boolean {
        val generation: Long
        synchronized(episodeLock) {
            if (activeEpisodeRootUrl != rootUrl) {
                activeEpisodeRootUrl = rootUrl
                generation = episodeGeneration.incrementAndGet()
                clearPendingQueue()
                clearInFlight()
                clearAdMarks()
                clearFrozenAdIndex()
            } else {
                generation = episodeGeneration.get()
            }
        }
        val hydrated = hydratePlaylistTreeFromCache(rootUrl, depth = 0)
        if (!hydrated) {
            Log.i(TAG, "disk hydrate miss root=${rootUrl.shortUrl()}")
            return false
        }
        if (!isReady(rootUrl)) {
            Log.i(TAG, "disk hydrate ok but first content not cached root=${rootUrl.shortUrl()}")
            // Mark Ingesting so awaitReady/startSession reuses this generation (don't clear queue).
            publishProgress(phase = HlsIngestPhase.Ingesting, ready = false)
            scope.launch {
                if (isGenerationActive(generation)) {
                    precachePlaylistTree(rootUrl, generation, depth = 0)
                }
            }
            return false
        }
        publishProgress(phase = HlsIngestPhase.Ready, ready = true)
        Log.i(
            TAG,
            "disk hydrate READY content=${_progress.value.contentSegmentsCached}/" +
                "${_progress.value.contentSegmentsTotal} root=${rootUrl.shortUrl()}"
        )
        // Keep filling remainder so playback can continue beyond cached prefix.
        scope.launch {
            if (isGenerationActive(generation)) {
                precachePlaylistTree(rootUrl, generation, depth = 0)
            }
        }
        return true
    }

    /**
     * Block until first non-ad media segment is cached (or timeout).
     * Starts session if needed. Uses download/disk cache first.
     */
    suspend fun awaitReady(rootUrl: String, timeoutMs: Long = READY_TIMEOUT_MS): Boolean {
        Log.i(TAG, "awaitReady begin timeoutMs=$timeoutMs root=${rootUrl.shortUrl()}")
        if (tryReadyFromDiskCache(rootUrl)) {
            return true
        }
        startSession(rootUrl, forceRestart = false)
        if (isReady(rootUrl)) {
            publishProgress(phase = HlsIngestPhase.Ready, ready = true)
            Log.i(TAG, "awaitReady already ready root=${rootUrl.shortUrl()}")
            return true
        }
        val startedAt = System.currentTimeMillis()
        var lastLogAt = 0L
        val ok = withTimeoutOrNull(timeoutMs) {
            while (true) {
                if (isReady(rootUrl)) return@withTimeoutOrNull true
                val failed = _progress.value.phase == HlsIngestPhase.Failed &&
                    activeRoot() == rootUrl
                if (failed) return@withTimeoutOrNull false
                val now = System.currentTimeMillis()
                if (now - lastLogAt >= READY_LOG_INTERVAL_MS) {
                    lastLogAt = now
                    val p = _progress.value
                    val pending = synchronized(queueLock) { pendingResources.size }
                    Log.i(
                        TAG,
                        "awaitReady wait ${now - startedAt}ms " +
                            "phase=${p.phase} content=${p.contentSegmentsCached}/${p.contentSegmentsTotal} " +
                            "ads=${p.adSegmentsDropped} pending=$pending root=${rootUrl.shortUrl()}"
                    )
                }
                delay(READY_POLL_MS)
            }
        } == true
        if (ok) {
            publishProgress(phase = HlsIngestPhase.Ready, ready = true)
            Log.i(
                TAG,
                "awaitReady OK ${System.currentTimeMillis() - startedAt}ms " +
                    "progress=${_progress.value} root=${rootUrl.shortUrl()}"
            )
        } else {
            val err = _progress.value.errorMessage ?: "片源准备超时"
            publishProgress(phase = HlsIngestPhase.Failed, ready = false, error = err)
            Log.e(
                TAG,
                "awaitReady FAIL ${System.currentTimeMillis() - startedAt}ms " +
                    "err=$err progress=${_progress.value} root=${rootUrl.shortUrl()}"
            )
        }
        return ok
    }

    fun isReady(rootUrl: String): Boolean {
        val snapshot = findSnapshot(rootUrl) ?: return false
        if (snapshot.segments.isEmpty()) return false
        val mediaKey = snapshot.playlistUrl
        var sawContent = false
        for (segment in snapshot.segments) {
            if (isSegmentAd(mediaKey, segment.url)) continue
            sawContent = true
            return cache.isCached(segment.url)
        }
        // All segments classified as ads → not playable as clean content.
        if (!sawContent) {
            Log.w(TAG, "isReady: no content segments left (all ads?) playlist=${mediaKey.shortUrl()}")
        }
        return false
    }

    /**
     * Snapshot ads known at prepare time. Later detections update the index only;
     * VOD rewrite keeps this frozen set so the player timeline does not shrink.
     */
    fun freezeAdIndex(rootUrl: String) {
        synchronized(freezeLock) {
            if (frozenAdOriginUrls != null && frozenRootUrl == rootUrl) {
                Log.i(TAG, "freeze reuse ads=${frozenAdOriginUrls?.size} root=${rootUrl.shortUrl()}")
                return
            }
            val urls = knownAdResourceUrls(rootUrl)
            frozenRootUrl = rootUrl
            frozenAdOriginUrls = urls
            frozenAdKeys = urls.map(::normalizeUrl).toSet()
            Log.i(TAG, "freeze ads=${urls.size} root=${rootUrl.shortUrl()}")
        }
    }

    /** Ads stripped into the frozen VOD playlist; live index if not yet frozen. */
    fun adUrlsForRewrite(playlistUrl: String): Set<String> {
        synchronized(freezeLock) {
            frozenAdOriginUrls?.let { return it }
        }
        return knownAdResourceUrls(playlistUrl)
    }

    fun snapOutOfAd(playlistUrl: String, positionMs: Long): Long {
        val snapshot = findSnapshot(playlistUrl) ?: return positionMs
        val visible = playerVisibleSegments(snapshot)
        if (visible.isEmpty()) return positionMs
        val mediaKey = snapshot.playlistUrl
        return HlsAdTimelineMath.snapOutOfAdMs(
            positionMs = positionMs,
            durationsSeconds = visible.map { it.durationSeconds },
            isAdFlags = visible.map { isSegmentAd(mediaKey, it.url) }
        )
    }

    /** Ad origin URLs for L2 clean rewrite (no rule engine on serve path). */
    fun knownAdResourceUrls(playlistUrl: String): Set<String> {
        val snapshot = findSnapshot(playlistUrl)
        val mediaKey = snapshot?.playlistUrl ?: playlistUrl
        val keys = listOfNotNull(
            mediaKey,
            playlistUrl,
            activeRoot()
        ).distinct()
        val normalized = synchronized(snapshotLock) {
            keys.flatMap { key -> adUrlsByPlaylist[key].orEmpty() }.toSet()
        }
        val originUrls = linkedSetOf<String>()
        snapshot?.segments?.forEach { segment ->
            if (normalizeUrl(segment.url) in normalized || adRuleStore.isUrlAd(segment.url)) {
                originUrls.add(segment.url)
            }
        }
        originUrls.addAll(normalized)
        return originUrls
    }

    fun recordManifestSnapshot(manifestUrl: String, playlist: String) {
        val segments = manifestRewriter.extractMediaSegments(manifestUrl, playlist)
        val markerAds = manifestRewriter.extractAdResourceUrls(manifestUrl, playlist)
        val children = manifestRewriter.extractChildManifestUrls(manifestUrl, playlist)
        val snapshot = HlsPlaylistSnapshot(
            playlistUrl = manifestUrl,
            segments = segments,
            childManifestUrls = children,
            updatedAtMs = System.currentTimeMillis()
        )
        synchronized(snapshotLock) {
            playlistSnapshots.remove(manifestUrl)
            playlistSnapshots[manifestUrl] = snapshot
            while (playlistSnapshots.size > SNAPSHOT_LIMIT) {
                val eldestKey = playlistSnapshots.entries.firstOrNull()?.key ?: break
                playlistSnapshots.remove(eldestKey)
            }
            if (markerAds.isNotEmpty()) {
                val set = adUrlsByPlaylist.getOrPut(manifestUrl) { mutableSetOf() }
                markerAds.forEach { set.add(normalizeUrl(it)) }
            }
        }
        rebuildAdMarksFromRules(manifestUrl)
        Log.i(
            TAG,
            "snapshot playlist=${manifestUrl.shortUrl()} segs=${segments.size} " +
                "children=${children.size} markerAds=${markerAds.size}"
        )
        refreshProgress()
    }

    fun resolveSegment(playlistUrl: String, playbackPositionMs: Long): HlsResolvedMediaSegment? {
        val snapshot = findSnapshot(playlistUrl) ?: return null
        val visible = playerVisibleSegments(snapshot)
        if (visible.isEmpty()) return null
        var elapsed = 0.0
        val positionSeconds = playbackPositionMs.coerceAtLeast(0L) / 1000.0
        visible.forEach { segment ->
            val duration = segment.durationSeconds ?: 0.0
            val start = elapsed
            val end = start + duration
            if (positionSeconds >= start && positionSeconds < end) {
                return HlsResolvedMediaSegment(snapshot.playlistUrl, segment)
            }
            elapsed = end
        }
        val last = visible.last()
        return HlsResolvedMediaSegment(snapshot.playlistUrl, last)
    }

    /**
     * Continuous cached **content** media from [playbackPositionMs] forward (UI buffer bar).
     */
    fun contentBufferedUntilMs(playlistUrl: String, playbackPositionMs: Long): Long {
        val snapshot = findSnapshot(playlistUrl) ?: return playbackPositionMs
        val content = snapshot.segments.filterNot { isSegmentAd(snapshot.playlistUrl, it.url) }
        if (content.isEmpty()) return playbackPositionMs
        val positionSeconds = playbackPositionMs.coerceAtLeast(0L) / 1000.0
        var timeline = 0.0
        var cursor = positionSeconds
        for (segment in content) {
            val duration = segment.durationSeconds ?: 0.0
            val start = timeline
            val end = start + duration
            timeline = end
            if (end <= positionSeconds) continue
            if (start > cursor + 0.05) break
            if (!cache.isCached(segment.url)) {
                return (cursor * 1000.0).roundToLong()
            }
            cursor = maxOf(cursor, end)
        }
        return (cursor * 1000.0).roundToLong().coerceAtLeast(playbackPositionMs)
    }

    fun markSegmentAsAd(playlistUrl: String, segmentUrl: String) {
        synchronized(snapshotLock) {
            adUrlsByPlaylist.getOrPut(playlistUrl) { mutableSetOf() }.add(normalizeUrl(segmentUrl))
            activeRoot()?.let { root ->
                if (root != playlistUrl) {
                    adUrlsByPlaylist.getOrPut(root) { mutableSetOf() }.add(normalizeUrl(segmentUrl))
                }
            }
        }
        refreshProgress()
    }

    private fun playerVisibleSegments(snapshot: HlsPlaylistSnapshot): List<HlsMediaSegment> {
        val frozen = synchronized(freezeLock) { frozenAdOriginUrls }
        if (frozen == null) return snapshot.segments
        val keys = synchronized(freezeLock) { frozenAdKeys }
        return snapshot.segments.filter { normalizeUrl(it.url) !in keys }
    }

    private fun clearFrozenAdIndex() {
        synchronized(freezeLock) {
            frozenRootUrl = null
            frozenAdOriginUrls = null
            frozenAdKeys = emptySet()
        }
    }

    fun classifyCachedSegment(playlistUrl: String?, segmentUrl: String) {
        val mediaPlaylist = playlistUrl
            ?: synchronized(episodeLock) { activeEpisodeRootUrl }
            ?: return
        classifyDownloadedSegment(mediaPlaylist, segmentUrl)
    }

    fun activeRoot(): String? = synchronized(episodeLock) { activeEpisodeRootUrl }

    private fun rebuildAdMarksFromRules(playlistUrl: String) {
        val snapshot = findSnapshot(playlistUrl) ?: return
        val mediaKey = snapshot.playlistUrl
        val urls = snapshot.segments.map { it.url }
        if (urls.isEmpty()) return

        val started = System.currentTimeMillis()
        val matchedUrls = adRuleStore.matchingAdUrls(mediaKey, urls, recordHits = false)
        synchronized(snapshotLock) {
            val set = adUrlsByPlaylist.getOrPut(mediaKey) { mutableSetOf() }
            matchedUrls.forEach { set.add(normalizeUrl(it)) }
            if (playlistUrl != mediaKey) {
                val rootSet = adUrlsByPlaylist.getOrPut(playlistUrl) { mutableSetOf() }
                matchedUrls.forEach { rootSet.add(normalizeUrl(it)) }
            }
            activeRoot()?.let { root ->
                if (root != mediaKey && root != playlistUrl) {
                    val rootSet = adUrlsByPlaylist.getOrPut(root) { mutableSetOf() }
                    matchedUrls.forEach { rootSet.add(normalizeUrl(it)) }
                }
            }
        }
        Log.i(
            TAG,
            "rebuildAdMarks segs=${urls.size} ads=${matchedUrls.size} " +
                "ms=${System.currentTimeMillis() - started} playlist=${mediaKey.shortUrl()}"
        )
        refreshProgress()
    }

    private fun findSnapshot(playlistUrl: String): HlsPlaylistSnapshot? {
        val snapshots = synchronized(snapshotLock) { playlistSnapshots.toMap() }
        snapshots[playlistUrl]?.let { direct ->
            if (direct.segments.isNotEmpty()) return direct
            direct.childManifestUrls.forEach { child ->
                snapshots[child]?.takeIf { it.segments.isNotEmpty() }?.let { return it }
            }
        }
        snapshots.values.forEach { parent ->
            if (playlistUrl == parent.playlistUrl) return@forEach
            if (parent.childManifestUrls.any { it == playlistUrl || normalizeUrl(it) == normalizeUrl(playlistUrl) }) {
                snapshots[playlistUrl]?.takeIf { it.segments.isNotEmpty() }?.let { return it }
            }
        }
        return snapshots.values
            .filter { it.segments.isNotEmpty() }
            .maxByOrNull { it.updatedAtMs }
    }

    /** @return false if this branch failed to obtain a usable media playlist */
    private fun precachePlaylistTree(playlistUrl: String, generation: Long, depth: Int): Boolean {
        if (!isGenerationActive(generation) || depth > MAX_PLAYLIST_DEPTH) return false
        Log.i(TAG, "fetch playlist depth=$depth url=${playlistUrl.shortUrl()}")
        val body = downloadPlaylistText(playlistUrl)
        if (body == null) {
            Log.e(TAG, "playlist download failed depth=$depth url=${playlistUrl.shortUrl()}")
            return false
        }
        if (!isGenerationActive(generation)) return false
        runCatching { cache.writeText(playlistUrl, HLS_CONTENT_TYPE, body) }
        recordManifestSnapshot(playlistUrl, body)

        val childManifests = manifestRewriter.extractChildManifestUrls(playlistUrl, body)
        val mediaSegments = manifestRewriter.extractMediaSegments(playlistUrl, body)
        if (mediaSegments.isEmpty() && childManifests.isNotEmpty()) {
            val child = selectMediaVariant(childManifests)
            Log.i(
                TAG,
                "master playlist variants=${childManifests.size} pick=${child.shortUrl()}"
            )
            return precachePlaylistTree(child, generation, depth + 1)
        }
        if (mediaSegments.isEmpty()) {
            Log.e(TAG, "playlist has no media segments url=${playlistUrl.shortUrl()}")
            return false
        }

        val resourceUrls = collectAllResourceUrls(playlistUrl, body).let { urls ->
            if (body.contains(ENDLIST_TAG, ignoreCase = true)) urls
            else urls.take(LIVE_WINDOW_RESOURCE_LIMIT)
        }
        Log.i(
            TAG,
            "enqueue media playlist=${playlistUrl.shortUrl()} " +
                "segs=${mediaSegments.size} resources=${resourceUrls.size}"
        )
        enqueueResources(
            urls = resourceUrls,
            generation = generation,
            playlistUrl = playlistUrl,
            prioritizeContent = true
        )
        return true
    }

    private fun collectAllResourceUrls(playlistUrl: String, playlist: String): List<String> {
        val rewritten = manifestRewriter.rewrite(
            playlistUrl = playlistUrl,
            playlist = playlist,
            knownAdResourceUrls = emptySet()
        ) { url, _ -> url }
        return rewritten.prefetchUrls
    }

    private fun selectMediaVariant(childManifestUrls: List<String>): String {
        if (childManifestUrls.isEmpty()) error("empty variants")
        if (childManifestUrls.size == 1) return childManifestUrls.first()
        return childManifestUrls[childManifestUrls.size / 2]
    }

    private fun downloadPlaylistText(url: String): String? {
        cache.cachedText(url)?.takeIf { it.isNotBlank() }?.let {
            Log.i(TAG, "playlist cache hit url=${url.shortUrl()} bytes=${it.length}")
            return it
        }
        return runCatching {
            val request = Request.Builder().url(url).get().build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "playlist http ${response.code} url=${url.shortUrl()}")
                    return@use null
                }
                val text = response.body?.string()?.takeIf { it.isNotBlank() }
                if (text == null) {
                    Log.e(TAG, "playlist empty body url=${url.shortUrl()}")
                } else {
                    Log.i(TAG, "playlist downloaded url=${url.shortUrl()} bytes=${text.length}")
                }
                text
            }
        }.onFailure { error ->
            Log.e(TAG, "playlist network error url=${url.shortUrl()} err=${error.message}")
        }.getOrNull()
    }

    private fun enqueueResources(
        urls: List<String>,
        generation: Long,
        playlistUrl: String? = null,
        prioritizeContent: Boolean = false
    ) {
        if (urls.isEmpty() || !isGenerationActive(generation)) return
        var contentCount = 0
        var adCount = 0
        val ordered = if (prioritizeContent && playlistUrl != null) {
            // One batch mark — never call per-URL rule matching here (1623 segs × prefs = multi-second stall).
            val batchAds = adRuleStore.matchingAdUrls(playlistUrl, urls.filter(::isMediaSegmentUrl), false)
                .mapTo(hashSetOf()) { normalizeUrl(it) }
            synchronized(snapshotLock) {
                val set = adUrlsByPlaylist.getOrPut(playlistUrl) { mutableSetOf() }
                set.addAll(batchAds)
            }
            val content = mutableListOf<String>()
            val ads = mutableListOf<String>()
            urls.forEach { url ->
                if (isMediaSegmentUrl(url) && (
                    normalizeUrl(url) in batchAds || adRuleStore.isUrlAd(url)
                )) {
                    markSegmentAsAd(playlistUrl, url)
                    ads.add(url)
                    adCount += 1
                } else {
                    content.add(url)
                    if (isMediaSegmentUrl(url)) contentCount += 1
                }
            }
            content + ads
        } else {
            urls
        }
        var added = 0
        var alreadyCached = 0
        val cachedForLightMark = mutableListOf<String>()
        synchronized(queueLock) {
            ordered.forEach { url ->
                if (cache.isCached(url)) {
                    alreadyCached += 1
                    // Do NOT SHA-256 classify here — blocks proxy IO when 50%+ already on disk.
                    if (playlistUrl != null && isMediaSegmentUrl(url)) {
                        cachedForLightMark.add(url)
                    }
                    return@forEach
                }
                if (queuedResources.contains(url) || inFlight.contains(url)) return@forEach
                if (pendingResources.size >= FULL_EPISODE_QUEUE_LIMIT) return@forEach
                pendingResources.addLast(
                    QueuedResource(url = url, generation = generation, playlistUrl = playlistUrl)
                )
                queuedResources.add(url)
                added += 1
            }
            if (!resourceWorkerRunning && pendingResources.isNotEmpty()) {
                resourceWorkerRunning = true
                scope.launch { drainResourceQueue() }
            }
        }
        // URL-only ad marks for already-cached media (cheap); fingerprint later on demand.
        if (playlistUrl != null && cachedForLightMark.isNotEmpty()) {
            val urlAds = adRuleStore.matchingAdUrls(playlistUrl, cachedForLightMark, false)
            urlAds.forEach { markSegmentAsAd(playlistUrl, it) }
        }
        Log.i(
            TAG,
            "queue +$added cached=$alreadyCached pending=${synchronized(queueLock) { pendingResources.size }} " +
                "content≈$contentCount ad≈$adCount gen=$generation"
        )
        refreshProgress()
    }

    private fun clearPendingQueue() {
        synchronized(queueLock) {
            pendingResources.clear()
            queuedResources.clear()
        }
    }

    private fun clearInFlight() {
        inFlight.clear()
    }

    private fun clearAdMarks() {
        synchronized(snapshotLock) {
            adUrlsByPlaylist.clear()
        }
    }

    private fun isGenerationActive(generation: Long): Boolean {
        return generation == 0L || generation == episodeGeneration.get()
    }

    private suspend fun drainResourceQueue() {
        while (true) {
            val item = synchronized(queueLock) {
                while (pendingResources.isNotEmpty()) {
                    val next = pendingResources.removeFirst()
                    queuedResources.remove(next.url)
                    if (isGenerationActive(next.generation)) {
                        return@synchronized next
                    }
                }
                null
            } ?: break

            if (cache.isCached(item.url)) {
                // Already on disk (e.g. download page). Skip heavy re-hash on every enqueue.
                refreshProgress()
                continue
            }
            if (!inFlight.add(item.url)) continue
            val started = System.currentTimeMillis()
            Log.i(TAG, "dl start ${item.url.shortUrl()}")
            var ok = false
            var httpCode: Int? = null
            var bytes = 0L
            runCatching {
                val request = Request.Builder().url(item.url).get().build()
                okHttpClient.newCall(request).execute().use { response ->
                    httpCode = response.code
                    if (!response.isSuccessful) return@use
                    val body = response.body ?: return@use
                    val cached = cache.writeFromStream(
                        url = item.url,
                        contentType = body.contentType()?.toString(),
                        input = body.byteStream()
                    )
                    bytes = cached.length
                    ok = true
                }
                if (ok) {
                    item.playlistUrl?.let { classifyDownloadedSegment(it, item.url) }
                }
            }.onFailure { error ->
                Log.e(TAG, "dl error ${item.url.shortUrl()} err=${error.message}")
            }
            inFlight.remove(item.url)
            Log.i(
                TAG,
                "dl done ok=$ok code=$httpCode bytes=$bytes " +
                    "ms=${System.currentTimeMillis() - started} ${item.url.shortUrl()}"
            )
            refreshProgress()
            delay(PRECACHE_ITEM_YIELD_MS)
        }
        synchronized(queueLock) {
            resourceWorkerRunning = false
            if (pendingResources.isNotEmpty()) {
                resourceWorkerRunning = true
                scope.launch { drainResourceQueue() }
            }
        }
        refreshProgress()
    }

    private fun classifyDownloadedSegment(playlistUrl: String, segmentUrl: String) {
        if (!isMediaSegmentUrl(segmentUrl)) return
        // Primary path: hash bytes then match global fingerprints (+ URL secondary inside store).
        val fingerprint = cache.contentFingerprint(segmentUrl)
        val matched = adRuleStore.matchingAdRules(
            playlistUrl = playlistUrl,
            segmentUrl = segmentUrl,
            contentFingerprint = fingerprint,
            recordHits = false
        )
        if (matched.isEmpty()) {
            refreshProgress()
            return
        }
        Log.i(
            TAG,
            "classify AD rule=${matched.first().id.take(8)} " +
                "fp=${fingerprint?.sha256?.take(8)} ${segmentUrl.shortUrl()}"
        )
        adRuleStore.rememberStrippedAdUrls(listOf(segmentUrl))
        markSegmentAsAd(playlistUrl, segmentUrl)
        cache.removeData(segmentUrl)
        _adDetectedEvents.tryEmit(
            HlsAdDetectedEvent(
                rootUrl = activeRoot() ?: playlistUrl,
                playlistUrl = playlistUrl,
                segmentUrl = segmentUrl,
                detectedAtMs = System.currentTimeMillis()
            )
        )
        refreshProgress()
    }

    private fun isSegmentAd(playlistUrl: String, segmentUrl: String): Boolean {
        val key = normalizeUrl(segmentUrl)
        synchronized(snapshotLock) {
            val keys = listOfNotNull(playlistUrl, activeRoot()).distinct()
            if (keys.any { adUrlsByPlaylist[it]?.contains(key) == true }) return true
        }
        // Memory-index URL check only — never decode prefs on the hot path.
        return adRuleStore.isUrlAd(segmentUrl)
    }

    private fun isMediaSegmentUrl(url: String): Boolean {
        val lower = url.substringBefore('?').lowercase()
        return lower.endsWith(".ts") ||
            lower.endsWith(".m4s") ||
            lower.endsWith(".mp4") ||
            lower.endsWith(".aac")
    }

    private fun refreshProgress() {
        val root = activeRoot()
        val snapshot = root?.let { findSnapshot(it) }
        val segments = snapshot?.segments.orEmpty()
        val mediaKey = snapshot?.playlistUrl ?: root.orEmpty()
        val adKeys = synchronized(snapshotLock) {
            listOfNotNull(mediaKey, root)
                .flatMap { adUrlsByPlaylist[it].orEmpty() }
                .toSet()
        }
        var contentTotal = 0
        var contentCached = 0
        var adTotal = 0
        segments.forEach { segment ->
            val key = normalizeUrl(segment.url)
            if (key in adKeys || adRuleStore.isUrlAd(segment.url)) {
                adTotal += 1
            } else {
                contentTotal += 1
                if (cache.isCached(segment.url)) contentCached += 1
            }
        }
        val ready = root != null && isReady(root)
        val phase = when {
            root == null -> HlsIngestPhase.Idle
            ready -> HlsIngestPhase.Ready
            _progress.value.phase == HlsIngestPhase.Failed -> HlsIngestPhase.Failed
            else -> HlsIngestPhase.Ingesting
        }
        _progress.value = HlsIngestProgress(
            rootUrl = root,
            phase = phase,
            ready = ready,
            contentSegmentsTotal = contentTotal,
            contentSegmentsCached = contentCached,
            adSegmentsDropped = adTotal,
            errorMessage = _progress.value.errorMessage.takeIf { phase == HlsIngestPhase.Failed }
        )
    }

    private fun publishProgress(
        phase: HlsIngestPhase,
        ready: Boolean,
        error: String? = null
    ) {
        val current = _progress.value
        _progress.value = current.copy(
            rootUrl = activeRoot(),
            phase = phase,
            ready = ready,
            errorMessage = error
        )
        if (phase != HlsIngestPhase.Failed) {
            refreshProgress()
        }
    }

    private fun normalizeUrl(url: String): String = url.trim().substringBefore('?')

    private fun String.shortUrl(): String {
        val noQuery = substringBefore('?')
        return if (noQuery.length <= 96) noQuery else "…${noQuery.takeLast(96)}"
    }

    private data class QueuedResource(
        val url: String,
        val generation: Long,
        val playlistUrl: String?
    )

    private data class HlsPlaylistSnapshot(
        val playlistUrl: String,
        val segments: List<HlsMediaSegment>,
        val childManifestUrls: List<String>,
        val updatedAtMs: Long
    )

    private companion object {
        private const val TAG = "iCinemaHlsIngest"
        private const val HLS_CONTENT_TYPE = "application/vnd.apple.mpegurl"
        private const val ENDLIST_TAG = "#EXT-X-ENDLIST"
        private const val INITIAL_RESOURCE_PREFETCH_LIMIT = 6
        private const val FULL_EPISODE_QUEUE_LIMIT = 2048
        private const val LIVE_WINDOW_RESOURCE_LIMIT = 40
        private const val MAX_PLAYLIST_DEPTH = 2
        private const val SNAPSHOT_LIMIT = 32
        private const val PRECACHE_ITEM_YIELD_MS = 20L
        private const val READY_TIMEOUT_MS = 45_000L
        private const val READY_POLL_MS = 50L
        private const val READY_LOG_INTERVAL_MS = 2_000L
    }
}
