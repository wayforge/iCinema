package com.icinema.pages.player.core.hls

import com.icinema.data.network.NetworkStatus
import com.icinema.pages.player.core.ad.AdRecognitionService

import android.util.Log
import java.util.ArrayDeque
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import java.io.IOException
import java.io.FilterInputStream
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Call

/**
 * L1: take over HLS tree, download in order (including ad TS for CDN chains),
 * classify each segment on completion, maintain ad set / clean readiness.
 */
@Singleton
class HlsIngestEngine @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val cache: HlsPersistentCache,
    private val manifestRewriter: HlsManifestRewriter,
    private val adRuleStore: HlsAdRuleStore,
    private val network: NetworkStatus,
    private val recognition: AdRecognitionService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = Collections.synchronizedSet(mutableSetOf<String>())
    private val calls = ConcurrentHashMap<Call, Long>()
    private val manifestPolicyLock = Any()
    private val manifestResourcePrefetch = mutableMapOf<String, Boolean>()
    private val queueLock = Any()
    private val pendingResources = ArrayDeque<QueuedResource>()
    private val queuedResources = mutableSetOf<String>()
    private var resourceWorkerRunning = false
    private val snapshotLock = Any()
    private val playlistSnapshots = LinkedHashMap<String, HlsPlaylistSnapshot>()

    private val episodeLock = Any()
    private var activeEpisodeRootUrl: String? = null
    @Volatile private var activeCacheGeneration: Long = cache.generation
    private val episodeGeneration = AtomicLong(0L)
    @Volatile private var offlineGeneration = -1L
    @Volatile private var expiredGeneration = -1L
    @Volatile private var inspectionGeneration = -1L

    private val freezeLock = Any()
    private var frozenRootUrl: String? = null
    private var frozenTimeline: HlsPlaybackTimeline? = null

    private val _progress = MutableStateFlow(HlsIngestProgress())
    val progress: StateFlow<HlsIngestProgress> = _progress.asStateFlow()

    /** Mid-playback ad detections the player may need to skip via clean reload. */
    private val _adDetectedEvents = MutableSharedFlow<HlsAdDetectedEvent>(extraBufferCapacity = 64)
    val adDetectedEvents: SharedFlow<HlsAdDetectedEvent> = _adDetectedEvents.asSharedFlow()

    fun prefetchManifest(manifestUrl: String, includeInitialResources: Boolean) {
        val cacheGeneration = cache.generation
        val shouldStart = synchronized(manifestPolicyLock) {
            manifestResourcePrefetch[manifestUrl] =
                (manifestResourcePrefetch[manifestUrl] == true) || includeInitialResources
            inFlight.add(manifestUrl)
        }
        if (!shouldStart) return
        scope.launch {
            try {
                runCatching {
                    val body = downloadPlaylistText(manifestUrl, cacheGeneration = cacheGeneration) ?: return@runCatching
                    if (cacheGeneration != cache.generation) return@runCatching
                    recordManifestSnapshot(manifestUrl, body)
                    val includeResources = synchronized(manifestPolicyLock) {
                        manifestResourcePrefetch[manifestUrl] == true
                    }
                    if (includeResources) {
                        val resourceUrls = collectAllResourceUrls(manifestUrl, body)
                        enqueueResources(
                            urls = resourceUrls.take(INITIAL_RESOURCE_PREFETCH_LIMIT),
                            generation = 0L,
                            cacheGeneration = cacheGeneration,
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
     * Warm a bounded prefix; subsequent delivery requests advance the window.
     * Idempotent for the same root URL while a session is healthy.
     */
    fun startSession(rootUrl: String, forceRestart: Boolean = false, expectedGeneration: Long? = null) {
        startSession(rootUrl, forceRestart, expectedGeneration, refreshedTree = null)
    }

    private fun startSession(rootUrl: String, forceRestart: Boolean, expectedGeneration: Long?,
                             refreshedTree: CompletableDeferred<Boolean>?): Long? {
        val generation: Long
        synchronized(episodeLock) {
            if (expectedGeneration != null && expectedGeneration != episodeGeneration.get()) return null
            if (!forceRestart && activeEpisodeRootUrl == rootUrl && activeCacheGeneration == cache.generation &&
                episodeGeneration.get() != offlineGeneration
            ) {
                val phase = _progress.value.phase
                if (phase == HlsIngestPhase.Ingesting || phase == HlsIngestPhase.Ready) {
                    Log.i(TAG, "session reuse phase=$phase root=${rootUrl.shortUrl()}")
                    return episodeGeneration.get()
                }
                Log.i(TAG, "session restart phase=$phase root=${rootUrl.shortUrl()}")
            }
            activeEpisodeRootUrl = rootUrl
            activeCacheGeneration = cache.generation
            generation = episodeGeneration.incrementAndGet()
        }
        cancelCallsExcept(generation)
        clearPendingQueue()
        clearInFlight()
        clearFrozenAdIndex()
        publishProgress(phase = HlsIngestPhase.Ingesting, ready = false)
        Log.i(TAG, "session start gen=$generation root=${rootUrl.shortUrl()}")
        scope.launch {
            runCatching {
                val ok = precachePlaylistTree(rootUrl, generation, depth = 0, refresh = refreshedTree != null)
                if (!ok && isGenerationActive(generation)) {
                    Log.e(TAG, "session tree failed root=${rootUrl.shortUrl()}")
                    publishProgress(
                        phase = HlsIngestPhase.Failed,
                        ready = false,
                        error = "无法拉取播放清单"
                    )
                }
                refreshedTree?.complete(ok)
            }.onFailure { error ->
                refreshedTree?.complete(false)
                Log.e(TAG, "session ingest exception root=${rootUrl.shortUrl()}", error)
                if (isGenerationActive(generation)) {
                    publishProgress(phase = HlsIngestPhase.Failed, ready = false, error = error.message)
                }
            }
        }
        return generation
    }

    fun continueSession(playlistUrl: String, playlist: String, expectedGeneration: Long = currentGeneration()) {
        if (inspectionGeneration == currentGeneration()) return
        if (!network.online.value) return
        val generation = synchronized(episodeLock) {
            if (activeEpisodeRootUrl == null) return
            episodeGeneration.get()
        }
        if (generation != expectedGeneration || generation == offlineGeneration || !belongsToActiveTree(playlistUrl)) return
        if (manifestRewriter.extractMediaSegments(playlistUrl, playlist).isEmpty()) {
            val children = manifestRewriter.extractChildManifestUrls(playlistUrl, playlist)
            if (children.isNotEmpty()) {
                val child = preferredVariant(playlistUrl, playlist) ?: selectMediaVariant(children)
                Log.i(TAG, "continue master→media child=${child.shortUrl()}")
                scope.launch {
                    precachePlaylistTree(child, generation, depth = 1)
                }
            }
            return
        }
        val resourceUrls = collectAllResourceUrls(playlistUrl, playlist)
        // Only enqueue missing — already-cached (download 50%) are skipped inside enqueue.
        Log.i(TAG, "continue media playlist=${playlistUrl.shortUrl()} resources=${resourceUrls.size}")
        enqueueResources(
            urls = resourceUrls,
            generation = generation,
            playlistUrl = playlistUrl,
            prioritizeContent = true
        )
    }

    /** A seek replaces pending speculative work with a small window at the requested resource. */
    fun onResourceRequested(playlistUrl: String, resourceUrl: String) {
        if (inspectionGeneration == currentGeneration()) return
        if (!belongsToActiveTree(playlistUrl)) return
        if (synchronized(snapshotLock) { playlistSnapshots[playlistUrl]?.segmentUrls?.contains(resourceUrl) } != true) return
        val generation = episodeGeneration.get()
        if (generation == offlineGeneration) return
        val playlist = synchronized(snapshotLock) { playlistSnapshots[playlistUrl]?.body } ?: return
        val urls = collectAllResourceUrls(playlistUrl, playlist)
        val index = urls.indexOf(resourceUrl)
        if (index < 0) return
        clearPendingQueue()
        enqueueResources(urls.drop(index + 1), generation, playlistUrl, prioritizeContent = true)
    }

    /** Load master/media m3u8 from disk only (download manager / prior runs). */
    private fun hydratePlaylistTreeFromCache(playlistUrl: String, depth: Int, generation: Long, offline: Boolean,
                                             downloadOnly: Boolean): Boolean {
        if (!isGenerationActive(generation) || depth > MAX_PLAYLIST_DEPTH) return false
        val body = cache.withResourceLock(playlistUrl, checkCancelled = {
            if (!isGenerationActive(generation)) throw CancellationException("Playback request superseded")
        }) { cache.cachedPlaybackManifest(playlistUrl, offline) }?.takeIf(::isReusableHlsPlaylist) ?: return false
        if (!isGenerationActive(generation)) return false
        val children = manifestRewriter.extractChildManifestUrls(playlistUrl, body)
        val media = manifestRewriter.extractMediaSegments(playlistUrl, body)
        if (media.isEmpty() && children.isNotEmpty()) {
            val variants = manifestRewriter.variants(playlistUrl, body)
            val child = when {
                variants.isEmpty() -> selectMediaVariant(children)
                downloadOnly -> variants[variants.size / 2].url.takeIf(cache::isCached)
                    ?: cachedVariant(playlistUrl, body)?.url ?: return false
                offline -> cachedVariant(playlistUrl, body)?.url ?: return false
                else -> variants[variants.size / 2].url
            }
            recordManifestSnapshot(playlistUrl, body, preferredChild = child, expectedGeneration = generation)
            return hydratePlaylistTreeFromCache(child, depth + 1, generation, offline, downloadOnly)
        }
        recordManifestSnapshot(playlistUrl, body, expectedGeneration = generation)
        // Reuse stored fingerprints before readiness/freeze. Playback no longer starts
        // an offline downloader to classify media cached under older ad rules.
        media.forEach { segment ->
            if (!isGenerationActive(generation)) return false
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
        cancelCallsExcept(null)
        clearPendingQueue()
        clearInFlight()
        clearFrozenAdIndex()
        publishProgress(phase = HlsIngestPhase.Idle, ready = false)
        Log.i(TAG, "session cancel prev=${prev?.shortUrl()}")
    }

    /**
     * Prefer disk cache produced by download manager / prior ingest.
     * If first content TS is already on disk, mark Ready immediately (no network wait).
     */
    fun tryReadyFromDiskCache(rootUrl: String, allowNetwork: Boolean = true, positionMs: Long = 0L,
                            originalPositionMs: Long? = null, downloadOnly: Boolean = false): Boolean =
        tryReadyFromDiskCache(rootUrl, allowNetwork, positionMs, originalPositionMs, downloadOnly) {}

    private fun tryReadyFromDiskCache(
        rootUrl: String,
        allowNetwork: Boolean,
        positionMs: Long = 0L,
        originalPositionMs: Long? = null,
        downloadOnly: Boolean = false,
        onGeneration: (Long) -> Unit
    ): Boolean {
        val generation: Long
        val changed: Boolean
        synchronized(episodeLock) {
            val wasOffline = episodeGeneration.get() == offlineGeneration
            changed = downloadOnly || wasOffline == allowNetwork || activeEpisodeRootUrl != rootUrl ||
                activeCacheGeneration != cache.generation
            if (changed) {
                activeEpisodeRootUrl = rootUrl
                activeCacheGeneration = cache.generation
                generation = episodeGeneration.incrementAndGet()
                if (!allowNetwork) offlineGeneration = generation
            } else {
                generation = episodeGeneration.get()
            }
        }
        onGeneration(generation)
        if (changed) {
            cancelCallsExcept(generation)
            clearPendingQueue()
            clearInFlight()
            clearFrozenAdIndex()
            _progress.value = HlsIngestProgress(rootUrl = rootUrl)
        }
        val hydrated = hydratePlaylistTreeFromCache(rootUrl, depth = 0, generation = generation,
            offline = !allowNetwork, downloadOnly = downloadOnly)
        if (!isGenerationActive(generation)) return false
        if (!hydrated) {
            Log.i(TAG, "disk hydrate miss root=${rootUrl.shortUrl()}")
            return false
        }
        val ready = if (!allowNetwork) {
            val timeline = freezeAdIndex(rootUrl, offline = true, preserveOriginal = true)
            val position = originalPositionMs?.let { timeline?.toPlaybackMs(it) ?: it } ?: positionMs
            isOfflinePositionCached(rootUrl, timeline, position)
        } else {
            isReady(rootUrl)
        }
        if (!ready) {
            Log.i(TAG, "disk hydrate ok but requested content not cached root=${rootUrl.shortUrl()}")
            if (allowNetwork) {
                // Reuse this generation: the cached manifest can make progress in the background.
                publishProgress(phase = HlsIngestPhase.Ingesting, ready = false)
                scope.launch {
                    if (isGenerationActive(generation)) {
                        precachePlaylistTree(rootUrl, generation, depth = 0)
                    }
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
        // Warm only the prefix; delivery requests advance the window when playback moves.
        if (allowNetwork) {
            scope.launch {
                if (isGenerationActive(generation)) {
                    precachePlaylistTree(rootUrl, generation, depth = 0)
                }
            }
        }
        return true
    }

    private fun isOfflinePositionCached(rootUrl: String, timeline: HlsPlaybackTimeline?, positionMs: Long): Boolean {
        val segment = timeline?.segmentAt(positionMs) ?: return false
        if (!isCachedWithDependencies(segment)) return false
        val path = findSnapshotPath(rootUrl) ?: return false
        return path.zipWithNext().all { (master, child) ->
            val variant = manifestRewriter.variants(master.playlistUrl, master.body).firstOrNull { it.url == child.playlistUrl }
            val audio = manifestRewriter.audioRendition(master.playlistUrl, master.body, variant?.audioGroup)
                ?: return@all true
            val body = cache.cachedText(audio)?.takeIf(::isReusableHlsPlaylist) ?: return@all false
            val media = manifestRewriter.extractMediaSegments(audio, body)
            val audioTimeline = HlsPlaybackTimeline(audio, media, emptySet(), canIdentifySegments = false)
            audioTimeline.segmentAt(positionMs)?.let(::isCachedWithDependencies) == true
        }
    }

    private fun isCachedWithDependencies(segment: HlsMediaSegment): Boolean =
        cache.isCached(segment.url) && segment.requiredResources.all(cache::isCached)

    /**
     * Block until first non-ad media segment is cached (or timeout).
     * Starts session if needed. Uses download/disk cache first.
     */
    suspend fun awaitReady(rootUrl: String, timeoutMs: Long = READY_TIMEOUT_MS, refresh: Boolean = false,
                           manifestOnly: Boolean = false): Boolean {
        if (refresh) return awaitRefreshedTree(rootUrl, timeoutMs, manifestOnly)
        currentCoroutineContext().ensureActive()
        Log.i(TAG, "awaitReady begin timeoutMs=$timeoutMs root=${rootUrl.shortUrl()}")
        var generation = 0L
        val fromDisk = tryReadyFromDiskCache(rootUrl, allowNetwork = true) { generation = it }
        currentCoroutineContext().ensureActive()
        if (!isGenerationActive(generation) || activeRoot() != rootUrl) return false
        if (fromDisk) {
            return true
        }
        if (manifestOnly && findSnapshot(rootUrl) != null) return true
        startSession(rootUrl, forceRestart = false, expectedGeneration = generation)
        if (isReady(rootUrl)) {
            publishProgress(phase = HlsIngestPhase.Ready, ready = true)
            Log.i(TAG, "awaitReady already ready root=${rootUrl.shortUrl()}")
            return true
        }
        val startedAt = System.currentTimeMillis()
        var lastLogAt = 0L
        val ok = withTimeoutOrNull(timeoutMs) {
            while (true) {
                if (activeRoot() != rootUrl || activeCacheGeneration != cache.generation) return@withTimeoutOrNull false
                if (hasExpiredAddress(rootUrl)) return@withTimeoutOrNull false
                if (isReady(rootUrl) || manifestOnly && findSnapshot(rootUrl) != null) return@withTimeoutOrNull true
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
        if (activeRoot() != rootUrl) return false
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

    private suspend fun awaitRefreshedTree(rootUrl: String, timeoutMs: Long, manifestOnly: Boolean): Boolean {
        currentCoroutineContext().ensureActive()
        val refreshedTree = CompletableDeferred<Boolean>()
        val generation = startSession(rootUrl, forceRestart = true, expectedGeneration = null, refreshedTree = refreshedTree)
            ?: return false
        var ready = false
        try {
            ready = withTimeoutOrNull(timeoutMs) {
                if (!refreshedTree.await()) return@withTimeoutOrNull false
                while (isGenerationActive(generation) && !hasExpiredAddress(rootUrl) &&
                    !(manifestOnly && findSnapshot(rootUrl) != null) && !isReady(rootUrl)) delay(READY_POLL_MS)
                isGenerationActive(generation) && !hasExpiredAddress(rootUrl)
            } == true
            return ready
        } finally {
            if (ready && isGenerationActive(generation)) publishProgress(phase = HlsIngestPhase.Ready, ready = true)
            if (!ready) calls.forEach { (call, owner) -> if (owner == generation) call.cancel() }
        }
    }

    fun isReady(rootUrl: String): Boolean = firstPlayableSegment(rootUrl)?.let { cache.isCached(it.url) } == true

    internal fun hasExpiredAddress(rootUrl: String): Boolean =
        activeRoot() == rootUrl && expiredGeneration == currentGeneration()

    private fun firstPlayableSegment(rootUrl: String): HlsMediaSegment? {
        val path = findSnapshotPath(rootUrl) ?: return null
        val media = path.last()
        val first = media.segments.firstOrNull() ?: return null
        return if (mayCut(path, offline = false)) {
            media.segments.firstOrNull { !isSegmentAd(media.playlistUrl, it.url) } ?: first
        } else first
    }

    /**
     * Snapshot ads known at prepare time. Later detections update the index only;
     * VOD rewrite keeps this frozen set so the player timeline does not shrink.
     */
    fun freezeAdIndex(rootUrl: String, offline: Boolean = false, preserveOriginal: Boolean = false): HlsPlaybackTimeline? {
        val timeline = createTimeline(rootUrl, offline, preserveOriginal)
        synchronized(freezeLock) {
            frozenRootUrl = rootUrl
            frozenTimeline = timeline
        }
        return timeline
    }

    /** Ads stripped into the frozen VOD playlist; live index if not yet frozen. */
    fun adUrlsForRewrite(playlistUrl: String): Set<String> {
        return synchronized(freezeLock) {
            frozenTimeline?.takeIf { it.playlistUrl == playlistUrl }?.cutUrls.orEmpty()
        }
    }

    fun snapOutOfAd(playlistUrl: String, positionMs: Long, timeline: HlsPlaybackTimeline? = frozenTimeline(playlistUrl)): Long =
        timeline?.snapOutOfAd(positionMs) { it in timeline.markerAds || adRuleStore.isUrlAd(timeline.playlistUrl, it) }
            ?: positionMs

    private fun createTimeline(rootUrl: String, offline: Boolean, preserveOriginal: Boolean): HlsPlaybackTimeline? {
        val path = findSnapshotPath(rootUrl) ?: return null
        val media = path.last()
        val masters = path.dropLast(1)
        val oneVideoClock = preserveOriginal || offline || masters.none { it.variantCount > 1 }
        val canIdentify = oneVideoClock && media.isVod && media.independentSegmentUrls && media.validDurations
        val selectedChildren = path.zipWithNext().associate { (master, child) -> master.playlistUrl to child.playlistUrl }
        val manifests = path.filter { it.isVod || it.segments.isEmpty() }.associate { it.playlistUrl to it.body }
        return HlsPlaybackTimeline(media.playlistUrl, media.segments,
            if (preserveOriginal) emptySet() else cutUrls(path, offline), canIdentify,
            selectedChildren, manifests, media.markerAds,
            inspectionEnabled = preserveOriginal && canIdentify && masters.none { it.hasSeparateRenditions })
    }

    private fun cutUrls(path: List<HlsPlaylistSnapshot>, offline: Boolean): Set<String> {
        if (!mayCut(path, offline)) return emptySet()
        val media = path.last()
        val urls = media.segments.map { it.url }
        val ads = media.markerAds + adRuleStore.matchingAdUrls(media.playlistUrl, urls)
        return ads.takeIf { urls.any { it !in ads } }.orEmpty()
    }

    private fun mayCut(path: List<HlsPlaylistSnapshot>, offline: Boolean): Boolean {
        val media = path.last()
        return media.canCut && media.independentSegmentUrls && media.validDurations && path.dropLast(1).none {
            it.hasSeparateRenditions || (!offline && it.variantCount > 1)
        }
    }

    internal fun frozenTimeline(rootUrl: String): HlsPlaybackTimeline? = synchronized(freezeLock) {
        frozenTimeline.takeIf { rootUrl == frozenRootUrl }
    }

    fun recordManifestSnapshot(manifestUrl: String, playlist: String, preferredChild: String? = null,
                               expectedGeneration: Long = currentGeneration()) {
        val segments = manifestRewriter.extractMediaSegments(manifestUrl, playlist)
        val markerAds = manifestRewriter.extractAdResourceUrls(manifestUrl, playlist)
        val preferred = preferredChild ?: preferredVariant(manifestUrl, playlist)
        val children = (listOfNotNull(preferred) + manifestRewriter.extractChildManifestUrls(manifestUrl, playlist)).distinct()
        val snapshot = HlsPlaylistSnapshot(
            playlistUrl = manifestUrl,
            body = playlist,
            segments = segments,
            childManifestUrls = children,
            markerAds = markerAds,
            isVod = playlist.lineSequence().any { it.trim().equals("#EXT-X-ENDLIST", ignoreCase = true) },
            canCut = segments.isNotEmpty() && manifestRewriter.canCutAds(playlist),
            independentSegmentUrls = segments.distinctBy { it.url.substringBefore('?') }.size == segments.size,
            validDurations = segments.all {
                val duration = it.durationSeconds
                duration != null && duration.isFinite() && duration > 0
            },
            variantCount = manifestRewriter.variants(manifestUrl, playlist).size,
            hasSeparateRenditions = segments.isEmpty() && manifestRewriter.hasSeparateRenditions(playlist)
        )
        synchronized(snapshotLock) {
            if (currentGeneration() != expectedGeneration) return
            playlistSnapshots.remove(manifestUrl)
            playlistSnapshots[manifestUrl] = snapshot
            while (playlistSnapshots.size > SNAPSHOT_LIMIT) {
                val eldestKey = playlistSnapshots.entries.firstOrNull()?.key ?: break
                playlistSnapshots.remove(eldestKey)
            }
        }
        Log.i(
            TAG,
            "snapshot playlist=${manifestUrl.shortUrl()} segs=${segments.size} " +
                "children=${children.size} markerAds=${markerAds.size}"
        )
        refreshProgress()
    }

    fun resolveSegment(playlistUrl: String, playbackPositionMs: Long,
                       timeline: HlsPlaybackTimeline? = frozenTimeline(playlistUrl)): HlsResolvedMediaSegment? =
        timeline?.takeIf { it.canIdentifySegments }?.segmentAt(playbackPositionMs)
            ?.let { HlsResolvedMediaSegment(timeline.playlistUrl, it) }

    /**
     * Continuous cached **content** media from [playbackPositionMs] forward (UI buffer bar).
     */
    fun contentBufferedUntilMs(playlistUrl: String, playbackPositionMs: Long): Long {
        val snapshot = findSnapshot(playlistUrl) ?: return playbackPositionMs
        val cuts = adUrlsForRewrite(snapshot.playlistUrl)
        val content = snapshot.segments.filterNot { it.url in cuts }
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

    private fun clearFrozenAdIndex() {
        synchronized(freezeLock) {
            frozenRootUrl = null
            frozenTimeline = null
        }
    }

    fun classifyCachedSegment(playlistUrl: String?, segmentUrl: String) {
        val mediaPlaylist = playlistUrl
            ?: synchronized(episodeLock) { activeEpisodeRootUrl }
            ?: return
        if (!belongsToActiveTree(mediaPlaylist)) return
        classifyDownloadedSegment(mediaPlaylist, segmentUrl)
    }

    fun activeRoot(): String? = synchronized(episodeLock) { activeEpisodeRootUrl }

    internal fun currentGeneration(): Long = episodeGeneration.get()

    /** Replace the legacy prefix worker with session-owned eager acquisition. */
    internal fun claimInspection() {
        inspectionGeneration = currentGeneration()
        clearPendingQueue()
        cancelCallsExcept(null)
    }

    /** IO-only resource acquisition shared with the existing ingest/cache locks. */
    internal fun receiveForInspection(rootUrl: String, resourceUrl: String, allowNetwork: Boolean,
                                      generation: Long, job: Job, inMemory: Boolean = false,
                                      onBytes: (Int) -> Unit = {}, checkCancelled: () -> Unit): Long {
        val cacheGeneration = activeCacheGeneration
        return cache.withResourceLock(resourceUrl, checkCancelled) {
            checkCancelled()
            if (activeRoot() != rootUrl || !isResourceActive(generation, cacheGeneration)) {
                throw CancellationException("Playback inspection superseded")
            }
            cache.cachedResource(resourceUrl)?.let { return@withResourceLock it.length }
            if (!allowNetwork || !network.online.value) throw HlsInspectionCacheMiss()
            if (inMemory && !cache.canReceiveTemporary()) throw HlsTemporaryCache.Full()
            val call = okHttpClient.newCall(Request.Builder().url(resourceUrl).build())
            call.timeout().timeout(30L, java.util.concurrent.TimeUnit.SECONDS)
            calls[call] = generation
            // Cancellation reaches a blocked socket immediately, rather than after its next read.
            val cancellation = CoroutineScope(job + Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try { call.execute().use { response ->
                checkCancelled()
                if (response.code in HlsProxyFailure.expiredStatusCodes) expiredGeneration = generation
                check(response.code == 200) { "片段接收失败（${response.code}），请重试或切换线路" }
                val body = response.body ?: error("片段内容为空")
                cache.receivePlayback(resourceUrl, body.contentType()?.toString(),
                    object : FilterInputStream(generationInput(body.byteStream(), generation, cacheGeneration)) {
                        override fun read(bytes: ByteArray, offset: Int, count: Int): Int {
                            checkCancelled()
                            return super.read(bytes, offset, count).also { if (it > 0) onBytes(it) }
                        }
                    }, expectedLength = body.contentLength().takeIf { it >= 0 },
                    expectedGeneration = cacheGeneration, inMemory = inMemory, checkActive = checkCancelled).length
            } } finally {
                calls.remove(call)
                cancellation.cancel()
            }
        }
    }

    /** One receiver per playback session; target waits never own/cancel these workers. */
    internal fun startInspectionReception(owner: CoroutineScope, rootUrl: String, timeline: HlsPlaybackTimeline,
                                         allowNetwork: Boolean, target: () -> Int, retryVersion: () -> Long,
                                         onReady: (Int) -> Unit, onFailure: (Int, Exception) -> Unit,
                                         onBytes: (Int) -> Unit): Job = owner.launch {
        val generation = currentGeneration()
        val segments = timeline.segments
        val scheduling = Any()
        val claimed = BooleanArray(segments.size)
        val completed = BooleanArray(segments.size)
        val failed = BooleanArray(segments.size)
        val blockedUntilRelease = LongArray(segments.size) { -1L }
        var retries = retryVersion()
        val serial = Mutex()
        val fallbackLock = Mutex()
        val serialMode = java.util.concurrent.atomic.AtomicBoolean(false)
        val permits = kotlinx.coroutines.sync.Semaphore(4)
        Log.i(TAG, "eager start generation=$generation segments=${segments.size} parallel=4 network=$allowNetwork")
        coroutineScope {
            repeat(4) {
                launch {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val index = synchronized(scheduling) {
                            if (retries != retryVersion()) { failed.fill(false); retries = retryVersion() }
                            val requested = target().coerceIn(0, (segments.size - 1).coerceAtLeast(0))
                            fun eligible(i: Int): Boolean = !claimed[i] && !failed[i] &&
                                (blockedUntilRelease[i] < 0 || cache.temporaryReleaseVersion() != blockedUntilRelease[i]) &&
                                (!cache.temporaryPlayback || i >= requested &&
                                    (segments[i].startSeconds ?: 0.0) < (segments[requested].startSeconds ?: 0.0) + 30)
                            // A seek can need previously consumed temporary data. Only its near
                            // target is refetched; evicted past/far data is not downloaded in a loop.
                            val urgent = (requested until minOf(segments.size, requested + 4)).firstOrNull { i ->
                                eligible(i) && (!cache.isCached(segments[i].url) ||
                                    segments[i].requiredResources.any { !cache.isCached(it) })
                            }
                            val next = urgent ?: segments.indices.firstOrNull { eligible(it) && !completed[it] }
                            next?.also { claimed[it] = true }
                        }
                        if (index == null) {
                            delay(250L)
                            continue
                        }
                        try {
                            suspend fun receive() {
                                val context = currentCoroutineContext()
                                for (url in segments[index].requiredResources + segments[index].url) {
                                    try {
                                        receiveForInspection(rootUrl, url, allowNetwork, generation, context[Job]!!,
                                            inMemory = cache.temporaryPlayback, onBytes = onBytes) { context.ensureActive() }
                                    } catch (error: HlsCacheWriteException) {
                                        receiveForInspection(rootUrl, url, allowNetwork, generation, context[Job]!!,
                                            inMemory = true, onBytes = onBytes) { context.ensureActive() }
                                    }
                                }
                            }
                            try {
                                permits.acquire()
                                try {
                                    if (serialMode.get() || cache.temporaryPlayback) serial.withLock { receive() } else receive()
                                } finally { permits.release() }
                            } catch (error: Exception) {
                                    if (error is CancellationException || error is HlsTemporaryCache.Full ||
                                        !allowNetwork) throw error
                                    // Drain concurrent work before testing this failed segment alone.
                                    fallbackLock.withLock {
                                        serialMode.set(true)
                                        var acquired = 0
                                        try {
                                            repeat(4) { permits.acquire(); acquired++ }
                                            receive()
                                        } finally { repeat(acquired) { permits.release() } }
                                    }
                            }
                            synchronized(scheduling) { completed[index] = true }
                            Log.i(TAG, "eager ready generation=$generation segment=$index total=${segments.size} " +
                                "temporary=${cache.temporaryPlayback} serial=${serialMode.get()}")
                            onReady(index)
                        } catch (error: HlsTemporaryCache.Full) {
                            synchronized(scheduling) { blockedUntilRelease[index] = cache.temporaryReleaseVersion() }
                        } catch (error: Exception) {
                            if (error is CancellationException) throw error
                            synchronized(scheduling) { failed[index] = true }
                            Log.w(TAG, "eager failed generation=$generation segment=$index reason=${error.javaClass.simpleName}")
                            onFailure(index, error)
                        } finally {
                            synchronized(scheduling) { claimed[index] = false }
                        }
                    }
                }
            }
        }
    }

    private fun findSnapshot(playlistUrl: String): HlsPlaylistSnapshot? = findSnapshotPath(playlistUrl)?.last()

    private fun findSnapshotPath(playlistUrl: String): List<HlsPlaylistSnapshot>? {
        val snapshots = synchronized(snapshotLock) { playlistSnapshots.toMap() }
        // Follow only this manifest tree. A missing URL must never borrow another video's timeline.
        fun media(key: String, depth: Int): List<HlsPlaylistSnapshot>? {
            if (depth > MAX_PLAYLIST_DEPTH) return null
            val entry = snapshots[key] ?: return null
            if (entry.segments.isNotEmpty()) return listOf(entry)
            return entry.childManifestUrls.firstNotNullOfOrNull { media(it, depth + 1) }?.let { listOf(entry) + it }
        }
        return media(playlistUrl, 0)
    }

    /** @return false if this branch failed to obtain a usable media playlist */
    private fun precachePlaylistTree(playlistUrl: String, generation: Long, depth: Int, refresh: Boolean = false): Boolean {
        if (!isGenerationActive(generation) || depth > MAX_PLAYLIST_DEPTH) return false
        Log.i(TAG, "fetch playlist depth=$depth url=${playlistUrl.shortUrl()}")
        val body = downloadPlaylistText(playlistUrl, generation, refresh = refresh)
        if (body == null) {
            Log.e(TAG, "playlist download failed depth=$depth url=${playlistUrl.shortUrl()}")
            return false
        }
        if (!isGenerationActive(generation)) return false
        recordManifestSnapshot(playlistUrl, body, expectedGeneration = generation)

        val childManifests = manifestRewriter.extractChildManifestUrls(playlistUrl, body)
        val mediaSegments = manifestRewriter.extractMediaSegments(playlistUrl, body)
        if (mediaSegments.isEmpty() && childManifests.isNotEmpty()) {
            val child = preferredVariant(playlistUrl, body) ?: selectMediaVariant(childManifests)
            Log.i(
                TAG,
                "master playlist variants=${childManifests.size} pick=${child.shortUrl()}"
            )
            return precachePlaylistTree(child, generation, depth + 1, refresh)
        }
        if (mediaSegments.isEmpty()) {
            Log.e(TAG, "playlist has no media segments url=${playlistUrl.shortUrl()}")
            return false
        }

        val resourceUrls = collectAllResourceUrls(playlistUrl, body)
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

    private fun preferredVariant(playlistUrl: String, playlist: String): String? {
        val variants = manifestRewriter.variants(playlistUrl, playlist)
        return variants.getOrNull(variants.size / 2)?.url
    }

    internal fun cachedVariant(playlistUrl: String, playlist: String): HlsManifestRewriter.Variant? {
        val variants = manifestRewriter.variants(playlistUrl, playlist)
        val preferred = variants.getOrNull(variants.size / 2)
        return (listOfNotNull(preferred) + variants.filterNot { it == preferred }).firstOrNull { variant ->
            cache.isCached(variant.url) &&
                manifestRewriter.audioRendition(playlistUrl, playlist, variant.audioGroup)?.let(cache::isCached) != false
        }
    }

    private fun downloadPlaylistText(
        url: String,
        generation: Long = 0L,
        cacheGeneration: Long = if (generation == 0L) cache.generation else activeCacheGeneration,
        refresh: Boolean = false
    ): String? = cache.withResourceLock(url, checkCancelled = {
        if (!isResourceActive(generation, cacheGeneration)) throw IOException("Playback request superseded")
    }) {
        if (!isResourceActive(generation, cacheGeneration)) return@withResourceLock null
        cache.cachedPlaybackManifest(url, offline = false)?.takeIf { !refresh && isReusableHlsPlaylist(it) }?.let {
            Log.i(TAG, "playlist cache hit url=${url.shortUrl()} bytes=${it.length}")
            return@withResourceLock it
        }
        runCatching {
            val request = Request.Builder().url(url).apply {
                if (refresh) header("Cache-Control", "no-cache")
            }.build()
            executeForGeneration(request, generation, cacheGeneration) { response ->
                if (response.code != 200) {
                    if (generation != 0L && response.code in HlsProxyFailure.expiredStatusCodes) {
                        expiredGeneration = generation
                    }
                    Log.e(TAG, "playlist http ${response.code} url=${url.shortUrl()}")
                    return@executeForGeneration null
                }
                val text = response.body?.string()?.takeIf(::isHlsPlaylist)
                if (text == null) {
                    Log.e(TAG, "playlist empty body url=${url.shortUrl()}")
                } else {
                    if (!isResourceActive(generation, cacheGeneration)) throw IOException("Playback request superseded")
                    runCatching { cache.writePlaybackManifest(url, HLS_CONTENT_TYPE, text, refresh, cacheGeneration) }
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
        prioritizeContent: Boolean = false,
        cacheGeneration: Long = activeCacheGeneration
    ) {
        if (urls.isEmpty() || generation == offlineGeneration || !isResourceActive(generation, cacheGeneration)) return
        if (generation != 0L && generation == inspectionGeneration) return
        var added = 0
        var alreadyCached = 0
        synchronized(queueLock) {
            // Receive original resources, including ads: some upstreams gate subsequent content.
            urls.asSequence().filterNot(cache::isCached).take(INITIAL_RESOURCE_PREFETCH_LIMIT).forEach { url ->
                if (cache.isCached(url)) {
                    alreadyCached += 1
                    return@forEach
                }
                if (queuedResources.contains(url) || inFlight.contains(url)) return@forEach
                if (pendingResources.size >= INITIAL_RESOURCE_PREFETCH_LIMIT) return@forEach
                pendingResources.addLast(
                    QueuedResource(url = url, generation = generation, playlistUrl = playlistUrl, cacheGeneration = cacheGeneration)
                )
                queuedResources.add(url)
                added += 1
            }
            if (!resourceWorkerRunning && pendingResources.isNotEmpty()) {
                resourceWorkerRunning = true
                scope.launch { drainResourceQueue() }
            }
        }
        Log.i(
            TAG,
            "queue +$added cached=$alreadyCached pending=${synchronized(queueLock) { pendingResources.size }} " +
                "gen=$generation"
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

    private fun isGenerationActive(generation: Long): Boolean {
        return generation == 0L ||
            (generation == episodeGeneration.get() && activeCacheGeneration == cache.generation)
    }

    private fun isResourceActive(generation: Long, cacheGeneration: Long): Boolean =
        isGenerationActive(generation) && cacheGeneration == cache.generation

    private suspend fun drainResourceQueue() {
        while (true) {
            val item = synchronized(queueLock) {
                while (pendingResources.isNotEmpty()) {
                    val next = pendingResources.removeFirst()
                    queuedResources.remove(next.url)
                    if (isResourceActive(next.generation, next.cacheGeneration)) {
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
                cache.withResourceLock(item.url, checkCancelled = {
                    if (!isResourceActive(item.generation, item.cacheGeneration)) throw IOException("Playback request superseded")
                }) {
                    if (!isResourceActive(item.generation, item.cacheGeneration)) return@withResourceLock
                    if (cache.isCached(item.url)) { ok = true; return@withResourceLock }
                    val request = Request.Builder().url(item.url).get().build()
                    executeForGeneration(request, item.generation, item.cacheGeneration) { response ->
                        httpCode = response.code
                        if (response.code != 200) {
                            if (response.code in HlsProxyFailure.expiredStatusCodes &&
                                activeRoot()?.let(::firstPlayableSegment)?.url == item.url) {
                                expiredGeneration = item.generation
                            }
                            return@executeForGeneration
                        }
                        val body = response.body ?: return@executeForGeneration
                        val cached = cache.writeFromStream(
                            url = item.url,
                            contentType = body.contentType()?.toString(),
                            input = generationInput(body.byteStream(), item.generation, item.cacheGeneration),
                            expectedLength = body.contentLength().takeIf { it >= 0 },
                            expectedGeneration = item.cacheGeneration
                        )
                        bytes = cached.length
                        ok = true
                    }
                }
                if (ok && isResourceActive(item.generation, item.cacheGeneration)) {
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
        if (synchronized(snapshotLock) { playlistSnapshots[playlistUrl]?.segmentUrls?.contains(segmentUrl) } != true) return
        // Primary path: hash bytes then match global fingerprints (+ URL secondary inside store).
        if (recognition.inspect(playlistUrl, segmentUrl) != AdRecognitionService.Decision.Ad) return
        // A run of fingerprint-matched ads must not strand preparation at the end of its prefix.
        if (!isReady(activeRoot() ?: playlistUrl)) {
            synchronized(snapshotLock) { playlistSnapshots[playlistUrl]?.body }?.let { continueSession(playlistUrl, it) }
        }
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
        return synchronized(snapshotLock) { playlistSnapshots[playlistUrl]?.markerAds?.contains(segmentUrl) == true } ||
            adRuleStore.isUrlAd(playlistUrl, segmentUrl)
    }

    private fun refreshProgress() {
        val root = activeRoot()
        val generation = currentGeneration()
        val snapshot = root?.let { findSnapshot(it) }
        val segments = snapshot?.segments.orEmpty()
        val mediaKey = snapshot?.playlistUrl ?: root.orEmpty()
        val ads = snapshot?.markerAds.orEmpty() + adRuleStore.matchingAdUrls(mediaKey, segments.map { it.url })
        var contentTotal = 0
        var contentCached = 0
        var adTotal = 0
        segments.forEach { segment ->
            if (segment.url in ads) {
                adTotal += 1
            } else {
                contentTotal += 1
                if (cache.isCached(segment.url)) contentCached += 1
            }
        }
        val ready = root != null && isReady(root)
        synchronized(episodeLock) {
            if (generation != currentGeneration() || root != activeEpisodeRootUrl) return
            val phase = when {
                root == null -> HlsIngestPhase.Idle
                ready -> HlsIngestPhase.Ready
                else -> _progress.value.phase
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

    private fun belongsToActiveTree(playlistUrl: String): Boolean {
        val root = activeRoot() ?: return false
        return belongsToTree(root, playlistUrl)
    }

    private fun belongsToTree(root: String, playlistUrl: String): Boolean {
        if (root == playlistUrl) return true
        val snapshots = synchronized(snapshotLock) { playlistSnapshots.toMap() }
        fun contains(url: String, depth: Int): Boolean = depth <= MAX_PLAYLIST_DEPTH &&
            (url == playlistUrl || snapshots[url]?.childManifestUrls.orEmpty().any { contains(it, depth + 1) })
        return contains(root, 0)
    }

    private fun cancelCallsExcept(generation: Long?) {
        calls.forEach { (call, owner) ->
            if (generation == null || (owner != 0L && owner != generation)) call.cancel()
        }
    }

    private fun <T> executeForGeneration(request: Request, generation: Long, cacheGeneration: Long, block: (okhttp3.Response) -> T): T {
        if (!network.online.value) throw IOException("Offline resource not cached")
        val call = okHttpClient.newCall(request)
        synchronized(episodeLock) {
            if (generation == offlineGeneration) throw IOException("Offline resource not cached")
            if (!isResourceActive(generation, cacheGeneration)) throw IOException("Playback request superseded")
            calls[call] = generation
        }
        try {
            return call.execute().use { response ->
                if (!isResourceActive(generation, cacheGeneration)) throw IOException("Playback request superseded")
                block(response)
            }
        } finally { calls.remove(call) }
    }

    private fun generationInput(input: InputStream, generation: Long, cacheGeneration: Long): InputStream = object : FilterInputStream(input) {
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (!isResourceActive(generation, cacheGeneration)) throw IOException("Playback request superseded")
            return super.read(buffer, offset, length)
        }
    }

    private fun String.shortUrl(): String {
        val noQuery = substringBefore('?')
        return if (noQuery.length <= 96) noQuery else "…${noQuery.takeLast(96)}"
    }

    private data class QueuedResource(
        val url: String,
        val generation: Long,
        val playlistUrl: String?,
        val cacheGeneration: Long
    )

    private data class HlsPlaylistSnapshot(
        val playlistUrl: String,
        val body: String,
        val segments: List<HlsMediaSegment>,
        val childManifestUrls: List<String>,
        val markerAds: Set<String>,
        val isVod: Boolean,
        val canCut: Boolean,
        val independentSegmentUrls: Boolean,
        val validDurations: Boolean,
        val variantCount: Int,
        val hasSeparateRenditions: Boolean
    ) {
        val segmentUrls = segments.mapTo(hashSetOf()) { it.url }
    }

    private companion object {
        private const val TAG = "iCinemaHlsIngest"
        private const val HLS_CONTENT_TYPE = "application/vnd.apple.mpegurl"
        private const val INITIAL_RESOURCE_PREFETCH_LIMIT = 6
        private const val MAX_PLAYLIST_DEPTH = 2
        private const val SNAPSHOT_LIMIT = 32
        private const val PRECACHE_ITEM_YIELD_MS = 20L
        private const val READY_TIMEOUT_MS = 45_000L
        private const val READY_POLL_MS = 50L
        private const val READY_LOG_INTERVAL_MS = 2_000L
    }
}
