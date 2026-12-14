package com.icinema.pages.player.core.hls

import com.icinema.pages.player.core.ad.AdRecognitionService
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

data class HlsAdRange(val startMs: Long, val endMs: Long) {
    operator fun contains(positionMs: Long): Boolean = positionMs >= startMs && positionMs < endMs
}

/** Available local bytes, not an ad decision or permission to play. May contain gaps. */
data class HlsCachedRange(val startMs: Long, val endMs: Long)

data class HlsVideoLoadProgress(
    val cachedSegments: Int = 0,
    val totalSegments: Int = 0,
    val cachedDurationMs: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val temporary: Boolean = false,
    val cachedRanges: List<HlsCachedRange> = emptyList()
)

/** Receives independently of target waits; decisions never operate a player. */
@Singleton
class HlsPlaybackInspection @Inject constructor(
    private val ingest: HlsIngestEngine,
    private val recognition: AdRecognitionService,
    private val cache: HlsPersistentCache
) {
    class Session internal constructor(
        internal val rootUrl: String,
        internal val timeline: HlsPlaybackTimeline,
        internal val allowNetwork: Boolean
    ) {
        internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        internal val target = AtomicInteger()
        internal val retryVersion = AtomicLong()
        internal val lock = Any()
        internal val decisions = mutableMapOf<Int, Decision>()
        internal val failures = mutableMapOf<Int, Exception>()
        internal val traffic = ArrayDeque<Pair<Long, Int>>()
        internal val dependencies = timeline.manifests.keys + rootUrl + timeline.segments.flatMap { it.requiredResources }
        internal val resourceUrls = timeline.segments.map { it.url } + dependencies
        internal val startedAt = android.os.SystemClock.elapsedRealtime()
        @Volatile internal var publishedRevision = -1L
        val durationMs: Long get() = timeline.durationMs
    }

    internal data class Decision(val revision: Long, val fingerprint: HlsContentFingerprint?,
                                 val value: AdRecognitionService.Decision)

    data class Window(
        val startMs: Long,
        val playableUntilMs: Long,
        val checkedUntilMs: Long,
        val ads: List<HlsAdRange>,
        val revision: Long,
        val resumeReady: Boolean = true
    )

    fun session(rootUrl: String, timeline: HlsPlaybackTimeline, allowNetwork: Boolean): Session? =
        timeline.takeIf { it.inspectionEnabled }?.let {
            ingest.claimInspection()
            Session(rootUrl, it, allowNetwork).also { session ->
                ingest.startInspectionReception(session.scope, rootUrl, timeline, allowNetwork,
                    target = { session.target.get() }, retryVersion = { session.retryVersion.get() },
                    onReady = { index ->
                        val revision = recognition.revision
                        val decision = decision(session, index, revision)
                        synchronized(session.lock) {
                            if (revision == recognition.revision) session.decisions[index] = decision
                            session.failures.remove(index)
                        }
                    },
                    onFailure = { index, error -> synchronized(session.lock) { session.failures[index] = error } },
                    onBytes = { count -> synchronized(session.lock) {
                        session.traffic.addLast(android.os.SystemClock.elapsedRealtime() to count)
                        trimTraffic(session)
                    } })
            }
        }

    fun close(session: Session) {
        session.scope.cancel()
        cache.endTemporaryPlayback()
    }

    fun retry(session: Session) {
        synchronized(session.lock) { session.failures.clear() }
        session.retryVersion.incrementAndGet()
    }

    fun rulesChanged(session: Session): Boolean = session.publishedRevision != recognition.revision

    /** Called on IO. Keep the near playhead safe while disk pressure can reclaim old data. */
    fun updatePosition(session: Session, positionMs: Long, checkCancelled: () -> Unit = {}) {
        checkCancelled()
        session.scope.coroutineContext.ensureActive()
        val segments = session.timeline.segments
        session.target.set(segments.indexOfFirst { it.endMs > positionMs }.takeIf { it >= 0 } ?: segments.lastIndex)
        val nearby = segments.filter {
            checkCancelled()
            it.endMs > positionMs - 10_000L && it.startMs < positionMs + 30_000L
        }
        cache.retainPlaybackResources(session.resourceUrls, nearby.map { it.url } + session.dependencies, checkCancelled)
    }

    /** Waiting for a target never cancels the session receiver. */
    suspend fun inspect(session: Session, positionMs: Long,
                        onProgress: suspend (Int) -> Unit = {}): Window = withContext(Dispatchers.IO) {
        withTimeout(90_000L) {
            val context = currentCoroutineContext()
            updatePosition(session, positionMs) { context.ensureActive() }
            while (true) {
                context.ensureActive()
                val ready = snapshot(session, positionMs, aheadMs = 10_000L) { context.ensureActive() }
                onProgress(synchronized(session.lock) { session.decisions.size })
                if (ready.resumeReady) return@withTimeout ready
                val blocked = session.timeline.segments.indexOfFirst { it.endMs > ready.checkedUntilMs }
                synchronized(session.lock) { session.failures[blocked] }?.let { throw it }
                delay(100L)
            }
            @Suppress("UNREACHABLE_CODE") error("unreachable")
        }
    }

    /** Extend only across continuously available, identified bytes; publish every segment. */
    fun snapshot(session: Session, positionMs: Long, aheadMs: Long = 60_000L,
                 checkCancelled: () -> Unit = {}): Window {
        checkCancelled()
        session.scope.coroutineContext.ensureActive()
        val revision = recognition.revision
        val segments = session.timeline.segments
        val first = segments.indexOfFirst { it.endMs > positionMs }
        var start: Long? = null
        var gate: Long? = null
        var checkedUntil = positionMs
        var contentRun = 0L
        if (first >= 0) for (index in first until segments.size) {
            checkCancelled()
            session.scope.coroutineContext.ensureActive()
            val segment = segments[index]
            val known = synchronized(session.lock) { session.decisions[index]?.takeIf { it.revision == revision } }
            var decision = known?.value
            // Already received ads may leave a rolling temporary cache. They stay marked;
            // skipping them must not require retaining an arbitrarily long ad break in RAM.
            val available = cache.isCached(segment.url) && segment.requiredResources.all(cache::isCached)
            if (available && (known?.fingerprint == null ||
                    known.fingerprint != cache.committedFingerprint(segment.url))) decision = null
            if (!available && decision != AdRecognitionService.Decision.Ad) {
                if (start == null || gate != null && contentRun < 10_000L) {
                    session.target.set(index)
                    val nearby = segments.drop(index).takeWhile {
                        checkCancelled()
                        it.startMs < segment.startMs + 30_000L
                    }
                    val initialContent = if (start == null) emptyList() else segments.filter {
                        checkCancelled()
                        it.endMs > start && it.startMs < (gate ?: checkedUntil)
                    }
                    cache.retainPlaybackResources(session.resourceUrls,
                        nearby.map { it.url } + initialContent.map { it.url } + session.dependencies, checkCancelled)
                }
                break
            }
            if (decision == null) {
                val identified = decision(session, index, revision, checkCancelled)
                decision = identified.value
                if (revision != recognition.revision) return Window(positionMs, positionMs, positionMs,
                    ranges(session, recognition.revision, checkCancelled), recognition.revision, false)
                synchronized(session.lock) { session.decisions[index] = identified }
            }
            if (decision == AdRecognitionService.Decision.Unavailable) break
            checkedUntil = segment.endMs
            if (decision == AdRecognitionService.Decision.Ad) {
                if (start != null && gate == null) gate = segment.startMs
                contentRun = 0L
            } else {
                if (start == null) start = maxOf(positionMs, segment.startMs)
                contentRun += segment.endMs - maxOf(positionMs, segment.startMs)
            }
            // A following ad does not invalidate a ready run before it.
            if (contentRun >= 10_000L && (gate != null || checkedUntil - (start ?: positionMs) >= aheadMs)) break
        }
        session.publishedRevision = revision
        val eof = first < 0 || checkedUntil >= session.durationMs
        return Window(start ?: if (eof) session.durationMs else positionMs,
            gate ?: checkedUntil, checkedUntil, ranges(session, revision, checkCancelled), revision,
            eof || start != null && ((gate ?: checkedUntil) - start >= 10_000L || contentRun >= 10_000L))
    }

    fun progress(session: Session): HlsVideoLoadProgress {
        var count = 0
        var duration = 0L
        val ranges = mutableListOf<HlsCachedRange>()
        session.timeline.segments.forEach {
            if (cache.isCached(it.url) && it.requiredResources.all(cache::isCached)) {
                count++; duration += it.endMs - it.startMs
                val previous = ranges.lastOrNull()
                if (previous != null && it.startMs <= previous.endMs + 1L) {
                    ranges[ranges.lastIndex] = previous.copy(endMs = maxOf(previous.endMs, it.endMs))
                } else ranges.add(HlsCachedRange(it.startMs, it.endMs))
            }
        }
        val now = android.os.SystemClock.elapsedRealtime()
        val speed = synchronized(session.lock) {
            trimTraffic(session)
            val elapsed = (now - maxOf(session.startedAt, now - 3_000L)).coerceAtLeast(1_000L)
            session.traffic.sumOf { it.second.toLong() } * 1000L / elapsed
        }
        return HlsVideoLoadProgress(count, session.timeline.segments.size, duration, speed,
            cache.temporaryPlayback, ranges.toList())
    }

    private fun trimTraffic(session: Session) {
        val cutoff = android.os.SystemClock.elapsedRealtime() - 3_000L
        while (session.traffic.peekFirst()?.first?.let { it < cutoff } == true) session.traffic.removeFirst()
    }

    private fun decision(session: Session, index: Int, revision: Long,
                         checkCancelled: () -> Unit = {}): Decision {
        val url = session.timeline.segments[index].url
        return cache.withResourceLock(url, checkCancelled = {
            session.scope.coroutineContext.ensureActive()
            checkCancelled()
        }) {
            Decision(revision, cache.contentFingerprint(url),
                if (url in session.timeline.markerAds) AdRecognitionService.Decision.Ad
                else recognition.inspect(session.timeline.playlistUrl, url))
        }
    }

    private fun ranges(session: Session, revision: Long, checkCancelled: () -> Unit = {}): List<HlsAdRange> {
        val decisions = synchronized(session.lock) { session.decisions.toMap() }
        return buildList {
            session.timeline.segments.forEachIndexed { index, segment ->
                checkCancelled()
                if (segment.url !in session.timeline.markerAds &&
                    decisions[index]?.let { it.revision == revision && it.value == AdRecognitionService.Decision.Ad } != true)
                    return@forEachIndexed
                val previous = lastOrNull()
                if (previous != null && segment.startMs <= previous.endMs + 1L) {
                    removeAt(lastIndex); add(HlsAdRange(previous.startMs, segment.endMs))
                } else add(HlsAdRange(segment.startMs, segment.endMs))
            }
        }
    }
}

private val HlsMediaSegment.startMs: Long get() = ((startSeconds ?: 0.0) * 1000).roundToLong()
private val HlsMediaSegment.endMs: Long get() = (((startSeconds ?: 0.0) + (durationSeconds ?: 0.0)) * 1000).roundToLong()
