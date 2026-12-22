package com.icinema.pages.player.core.hls

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.icinema.data.network.NetworkStatus
import com.icinema.pages.player.core.PlaybackCacheManager
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real ingest/cache/proxy, with deterministic upstream data and isolated app storage. */
@RunWith(AndroidJUnit4::class)
class HlsPipelineTest {
    private lateinit var context: TestContext
    private lateinit var cache: HlsPersistentCache
    private lateinit var ingest: HlsIngestEngine
    private lateinit var proxy: HlsDeliveryProxy
    private lateinit var rules: HlsAdRuleStore
    private lateinit var fixture: Fixture
    private lateinit var client: OkHttpClient
    private val online = MutableStateFlow(true)
    private val local = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).callTimeout(5, TimeUnit.SECONDS).build()

    @Before fun setUp() {
        context = TestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        fixture = Fixture()
        client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor(fixture)
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) { fixture.canceled.countDown() }
            }).build()
        cache = HlsPersistentCache(PlaybackCacheManager(context))
        val rewriter = HlsManifestRewriter()
        rules = HlsAdRuleStore(context, Gson())
        ingest = HlsIngestEngine(client, cache, rewriter, rules, NetworkStatus(online),
            com.icinema.pages.player.core.ad.AdRecognitionService(rules, cache))
        proxy = HlsDeliveryProxy(client, rewriter, cache, rules, ingest, NetworkStatus(online))
    }

    @After fun tearDown() = runBlocking {
        ingest.cancelSession()
        fixture.release.countDown()
        withTimeout(5_000) { while (fixture.reading.get() > 0) delay(10) }
        client.dispatcher.cancelAll()
        local.dispatcher.cancelAll()
        context.clean()
    }

    @Test fun longVodDoesNotDownloadTheWholeEpisodeWhileIdle() = runBlocking {
        assertTrue(ingest.awaitReady(ROOT, 5_000))
        val reachedSeventh = fixture.seventh.await(800, TimeUnit.MILLISECONDS)
        println("HLS_CONTROL idleMediaRequests=${fixture.resources.get()} playlistSegments=100")
        assertFalse("Watching must stop speculative IO after its small prefix", reachedSeventh)
        assertTrue(fixture.resources.get() in 1..6)
    }

    @Test fun offlineProxyUsesTheSavedPlaylistAndSegmentsWithoutFetchingHoles() = runBlocking {
        cache.writeText(ROOT, "application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n${segment(1)}\n#EXTINF:4,\n${segment(2)}\n#EXT-X-ENDLIST\n")
        cache.writeText(segment(1), "video/mp2t", "saved segment")
        online.value = false

        assertTrue(ingest.tryReadyFromDiskCache(ROOT, allowNetwork = false))
        assertTrue(get(proxy.proxyUrl(ROOT, HlsProxyResourceType.Manifest, HlsProxyTarget.Loopback)).contains("#EXT-X-ENDLIST"))
        assertEquals("saved segment", get(proxy.resourceUrl(segment(1), HlsProxyTarget.Loopback)))
        withContext(Dispatchers.IO) {
            val missing = proxy.resourceUrl(segment(2), HlsProxyTarget.Loopback)
            local.newCall(Request.Builder().url(missing).build()).execute().use { assertEquals(503, it.code) }
        }
        assertEquals(0, fixture.resources.get())
    }

    @Test fun offlineMasterAdvertisesOnlyTheLocallyAvailableVariant() = runBlocking {
        val saved = ROOT.substringBeforeLast('/') + "/saved.m3u8"
        cache.writeText(ROOT, "application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nmissing.m3u8\n#EXT-X-STREAM-INF:BANDWIDTH=200\nsaved.m3u8\n")
        cache.writeText(saved, "application/vnd.apple.mpegurl", "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n${segment(1)}\n#EXT-X-ENDLIST\n")
        cache.writeText(segment(1), "video/mp2t", "saved segment")
        online.value = false

        assertTrue(ingest.tryReadyFromDiskCache(ROOT, allowNetwork = false))
        val manifest = get(proxy.proxyUrl(ROOT, HlsProxyResourceType.Manifest, HlsProxyTarget.Loopback))
        assertFalse(manifest.contains("missing.m3u8"))
        assertFalse(manifest.contains("BANDWIDTH=100"))
        assertTrue(manifest.contains("BANDWIDTH=200"))
    }

    @Test fun classifyingACachedAdDoesNotFillDownloadHoles() = runBlocking {
        cache.writeText(ROOT, "application/vnd.apple.mpegurl",
            "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n1.ts\n#EXTINF:4,\n2.ts\n#EXT-X-ENDLIST\n")
        cache.writeText(segment(2), "video/mp2t", "saved ad")
        rules.upsertMarkedSegment(ROOT, segment(2), 4.0, null, "Fixture", "Episode")
        fixture.holdFirst = true

        val gateway = HlsPlaybackGateway(proxy, ingest, rules)
        assertTrue(gateway.prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false, downloadOnly = true).isFailure)
        assertFalse("Ad classification may not fetch the missing segment", fixture.started.await(800, TimeUnit.MILLISECONDS))
    }

    @Test fun completedLegacyDownloadUsesItsSavedVideoVariant() = runBlocking {
        val saved = ROOT.substringBeforeLast('/') + "/legacy.m3u8"
        cache.writeText(ROOT, "application/vnd.apple.mpegurl",
            "#EXTM3U\n#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"sub\",NAME=\"English\",URI=\"subtitles.m3u8\"\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=100,SUBTITLES=\"sub\"\nlegacy.m3u8\n" +
                "#EXT-X-STREAM-INF:BANDWIDTH=200,SUBTITLES=\"sub\"\nmissing.m3u8\n")
        cache.writeText(saved, "application/vnd.apple.mpegurl",
            "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST\n")
        cache.writeText(segment(1), "video/mp2t", "saved segment")

        val gateway = HlsPlaybackGateway(proxy, ingest, rules)
        val result = gateway.prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false, downloadOnly = true).getOrThrow()
        val manifest = get(result.playbackUrl)
        assertTrue(manifest.contains("BANDWIDTH=100"))
        assertFalse(manifest.contains("BANDWIDTH=200"))
        assertEquals(0, fixture.resources.get())
    }

    @Test fun lateAdMarkDoesNotInvalidatePublishedUrlsAndCanBeDisabled() = runBlocking {
        cache.writeText(ROOT, "application/vnd.apple.mpegurl",
            "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n1.ts\n#EXTINF:4,\n2.ts\n#EXTINF:4,\n3.ts\n#EXT-X-ENDLIST\n")
        cache.writeText(segment(1), "video/mp2t", "first")
        cache.writeText(segment(2), "video/mp2t", "advertisement")
        cache.writeText(segment(3), "video/mp2t", "last")
        online.value = false
        val gateway = HlsPlaybackGateway(proxy, ingest, rules)
        val first = gateway.prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false).getOrThrow()
        val url = first.playbackUrl
        val advertised = get(url).lineSequence().first { it.startsWith("http") && it.contains("2.ts") }

        val marked = proxy.markCurrentSegmentAsAd(ROOT, 5_000, "fixture", "episode").getOrThrow()
        assertEquals("advertisement", get(advertised))
        assertEquals(8_000L, ingest.snapOutOfAd(ROOT, 5_000))
        assertEquals("advertisement", get(proxy.prepareSegmentPreview(ROOT, segment(2))))
        val clean = gateway.prepare(ROOT, HlsProxyTarget.Loopback,
            allowNetwork = false, originalPositionMs = 9_000).getOrThrow()
        assertEquals(5_000L, clean.timeline!!.toPlaybackMs(9_000L))
        assertEquals(9_000L, clean.timeline.toOriginalMs(5_000L))
        assertFalse(get(clean.playbackUrl).contains("2.ts"))
        assertTrue(get(url).contains("2.ts"))
        assertTrue(rules.setRuleEnabled(marked.rule.id, false))
        val restored = gateway.prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false).getOrThrow()
        assertTrue(get(restored.playbackUrl).contains("2.ts"))
        assertFalse(get(clean.playbackUrl).contains("2.ts"))
        assertEquals(0, fixture.resources.get())
    }

    @Test fun refreshReplacesExpiredAddressesForOnlinePlaybackWhileKeepingProtectedOfflineManifest() = runBlocking {
        val old = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n1.ts\n#EXTINF:4,\n2.ts\n#EXT-X-ENDLIST\n"
        cache.protect(listOf(ROOT, segment(1)))
        cache.writeText(ROOT, "application/vnd.apple.mpegurl", old)
        cache.writeText(segment(1), "video/mp2t", "offline first")
        fixture.expiredSegment = 2
        fixture.sequence.set(50)
        val gateway = HlsPlaybackGateway(proxy, ingest, rules)
        val stale = gateway.prepare(ROOT, HlsProxyTarget.Loopback).getOrThrow()
        val missing = get(stale.playbackUrl).lineSequence().first { it.startsWith("http") && it.contains("2.ts") }
        withContext(Dispatchers.IO) {
            local.newCall(Request.Builder().url(missing).build()).execute().use {
                assertEquals(403, it.code)
                assertEquals(HlsProxyFailure.EXPIRED, it.header(HlsProxyFailure.HEADER))
            }
        }

        val fresh = gateway.prepare(ROOT, HlsProxyTarget.Loopback, refreshPlaylists = true).getOrThrow()
        val refreshed = get(fresh.playbackUrl)
        assertEquals(1, fixture.refreshes.get())
        assertFalse(refreshed.contains("%2F2.ts"))
        assertEquals(1024, get(refreshed.lineSequence().first { it.startsWith("http") && it.contains("51.ts") }).length)
        assertEquals(old, cache.cachedText(ROOT))
        assertTrue(get(gateway.prepare(ROOT, HlsProxyTarget.Loopback).getOrThrow().playbackUrl).contains("51.ts"))

        online.value = false
        val offline = gateway.prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false).getOrThrow()
        assertTrue(get(offline.playbackUrl).contains("%2F1.ts"))
        assertFalse(get(offline.playbackUrl).contains("51.ts"))
    }

    @Test fun mediaWithIndependentAudioKeepsBothRenditionsOnTheSameClock() = runBlocking {
        val master = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"audio\",NAME=\"default\",DEFAULT=YES,URI=\"audio.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=200,AUDIO=\"audio\"\nvideo.m3u8\n"
        val video = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n1.ts\n#EXTINF:4,\n2.ts\n#EXTINF:4,\n3.ts\n#EXT-X-ENDLIST\n"
        val audio = video.replace(".ts", ".aac")
        cache.writeText(ROOT, "application/vnd.apple.mpegurl", master)
        val base = ROOT.substringBeforeLast('/')
        cache.writeText("$base/video.m3u8", "application/vnd.apple.mpegurl", video)
        cache.writeText("$base/audio.m3u8", "application/vnd.apple.mpegurl", audio)
        cache.writeText(segment(1), "video/mp2t", "first")
        rules.upsertMarkedSegment("$base/video.m3u8", segment(2), 4.0, null, "fixture", "episode")
        online.value = false
        val gateway = HlsPlaybackGateway(proxy, ingest, rules)
        assertTrue(gateway.prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false).isFailure)
        cache.writeText("$base/1.aac", "audio/aac", "audio first")
        val prepared = gateway
            .prepare(ROOT, HlsProxyTarget.Loopback, allowNetwork = false).getOrThrow()
        val masterBody = get(prepared.playbackUrl)
        assertTrue(masterBody.contains("audio.m3u8"))
        assertTrue(get(masterBody.lineSequence().first { it.startsWith("http") }).contains("2.ts"))
        assertEquals(8_000L, ingest.snapOutOfAd(ROOT, 5_000, prepared.timeline))
    }

    @Test fun anExpiredFirstSegmentTriggersRefreshBeforeThePlayerIsInstalled() = runBlocking {
        cache.writeText(ROOT, "application/vnd.apple.mpegurl",
            "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST\n")
        fixture.expiredSegment = 1
        fixture.sequence.set(50)
        val gateway = HlsPlaybackGateway(proxy, ingest, rules)
        val prepared = withTimeout(5_000) { gateway.prepare(ROOT, HlsProxyTarget.Loopback).getOrThrow() }
        assertEquals(1, fixture.refreshes.get())
        assertTrue(get(prepared.playbackUrl).contains("51.ts"))
    }

    @Test fun learnedFingerprintUrlsFollowTheirRuleAndUrlOnlyRulesStayInTheirPlaylist() {
        val playlist = ROOT.replace("episode", "other")
        val exact = rules.upsertMarkedSegment(ROOT, segment(1), 4.0, null, "fixture", "episode")
        assertTrue(rules.isUrlAd(ROOT, segment(1)))
        assertFalse(rules.isUrlAd(playlist, segment(1)))
        assertTrue(rules.setRuleEnabled(exact.id, false))
        assertFalse(rules.isUrlAd(ROOT, segment(1)))

        val fingerprint = HlsContentFingerprint("fixture-fingerprint", 1024)
        val global = rules.upsertMarkedSegment(ROOT, segment(2), 4.0, fingerprint, "fixture", "episode")
        assertEquals(global.id, rules.matchingAdRules(playlist, segment(3), fingerprint).single().id)
        assertTrue(rules.isUrlAd(playlist, segment(3)))
        assertFalse(rules.isUrlAd(playlist, segment(3) + "?variant=content"))
        assertTrue(rules.matchingAdRules(playlist, segment(3), fingerprint.copy(sha256 = "different")).isEmpty())
        assertTrue(rules.setRuleEnabled(global.id, false))
        assertFalse(rules.isUrlAd(playlist, segment(3)))
        assertTrue(rules.matchingAdUrls(playlist, listOf(segment(3))).isEmpty())
    }

    @Test fun cancellationStopsTheActualNetworkCall() = runBlocking {
        fixture.holdFirst = true
        ingest.startSession(ROOT)
        assertTrue(fixture.started.await(5, TimeUnit.SECONDS))
        ingest.cancelSession()
        assertTrue("Session cancellation must cancel its OkHttp call", fixture.canceled.await(1, TimeUnit.SECONDS))
        fixture.release.countDown()
        withTimeout(5_000) { while (fixture.reading.get() > 0) delay(10) }
        assertNull(ingest.activeRoot())
        assertFalse("A canceled request must not commit late bytes", cache.isCached(segment(1)))
    }

    @Test fun aCanceledPrepareWaitingForDiskCannotRestartItsSupersededSession() = runBlocking {
        val locked = CountDownLatch(1)
        val unlock = CountDownLatch(1)
        val owner = thread {
            cache.withResourceLock(ROOT) {
                locked.countDown()
                unlock.await(10, TimeUnit.SECONDS)
            }
        }
        assertTrue(locked.await(5, TimeUnit.SECONDS))
        val old = async(Dispatchers.IO) { ingest.awaitReady(ROOT, 5_000) }
        try {
            withTimeout(5_000) { while (ingest.activeRoot() != ROOT) delay(10) }
            val newRoot = ROOT.replace("/episode/", "/new-episode/")
            ingest.startSession(newRoot)
            old.cancel()
            unlock.countDown()
            withTimeout(5_000) { old.join() }
            assertEquals("Canceled preparation must leave the newer session in control", newRoot, ingest.activeRoot())
        } finally {
            old.cancel()
            unlock.countDown()
            owner.join(5_000)
        }
    }

    @Test fun unrelatedPlaylistNeverResolvesAnotherVideosSnapshot() = runBlocking {
        assertTrue(ingest.awaitReady(ROOT, 5_000))
        assertNull(ingest.resolveSegment("https://pipeline.invalid/unknown/index.m3u8", 1_000))
        assertEquals(1_000L, ingest.contentBufferedUntilMs("https://pipeline.invalid/unknown/index.m3u8", 1_000))
    }

    @Test fun liveManifestReloadFetchesTheNewWindow() = runBlocking {
        fixture.live = true
        val url = proxy.proxyUrl(ROOT, HlsProxyResourceType.Manifest, HlsProxyTarget.Loopback)
        val first = get(url)
        fixture.sequence.set(20)
        val second = get(url)
        assertTrue(first.contains("#EXT-X-MEDIA-SEQUENCE:0"))
        assertTrue("A live reload must not freeze the disk playlist forever", second.contains("#EXT-X-MEDIA-SEQUENCE:20"))
    }

    @Test fun simultaneousProxyAndIngestUseOneFullResourceFetch() = runBlocking {
        fixture.holdFirst = true
        ingest.startSession(ROOT)
        assertTrue(fixture.started.await(5, TimeUnit.SECONDS))
        val url = proxy.resourceUrl(segment(1), HlsProxyTarget.Loopback)
        val response = async(Dispatchers.IO) { get(url) }
        // Give the second reader an opportunity to join the in-flight resource.
        val duplicate = fixture.duplicateFirst.await(400, TimeUnit.MILLISECONDS)
        fixture.release.countDown()
        assertEquals(1024, response.await().length)
        assertFalse("The proxy must join an existing resource fetch", duplicate)
        assertEquals(1, fixture.firstRequests.get())
    }

    @Test fun demandedResourceAdvancesTheBoundedWindow() = runBlocking {
        assertTrue(ingest.awaitReady(ROOT, 5_000))
        val url = proxy.proxyUrl(segment(40), HlsProxyResourceType.Resource, HlsProxyTarget.Loopback, ROOT)
        assertEquals(1024, get(url).length)
        withTimeout(5_000) { while (!cache.isCached(segment(41))) delay(20) }
        assertFalse("Seeking must stop after its small forward window", fixture.nineteenth.await(800, TimeUnit.MILLISECONDS))
        println("HLS_CONTROL seekMediaRequests=${fixture.resources.get()} playlistSegments=100")
        assertFalse("Seeking must not resume an entire-episode downloader", fixture.resources.get() > 18)
    }

    @Test fun aPartialUpstreamResponseIsNeverPublishedAsACompleteCachedResource() = runBlocking {
        fixture.partialResponse = true
        val url = proxy.resourceUrl(segment(1), HlsProxyTarget.Loopback)
        withContext(Dispatchers.IO) {
            local.newCall(Request.Builder().url(url).build()).execute().use {
                assertEquals(206, it.code)
                assertEquals("bytes 0-1023/2048", it.header("Content-Range"))
                assertEquals(1024, it.body!!.bytes().size)
            }
        }
        assertFalse("Partial bytes must not satisfy a later full-resource cache lookup", cache.isCached(segment(1)))
    }

    @Test fun aPartialAdPreviewResponseIsNeverPublishedAsACompleteCachedResource() {
        fixture.partialResponse = true
        proxy.prepareSegmentPreview(ROOT, segment(1))
        assertFalse("Ad preview must reject partial bytes before committing a full resource", cache.isCached(segment(1)))
    }

    @Test fun clearingDuringManifestFetchRejectsTheLatePlaylistCommit() = runBlocking {
        fixture.holdManifest = true
        ingest.prefetchManifest(ROOT, includeInitialResources = false)
        assertTrue(fixture.started.await(5, TimeUnit.SECONDS))
        cache.clearAll()
        fixture.release.countDown()
        withContext(Dispatchers.IO) {
            cache.withResourceLock(ROOT) {
                assertFalse("A pre-clear manifest response must not create a post-clear writer", cache.isCached(ROOT))
            }
        }
    }

    @Test fun clearingDuringManifestPrefetchPreventsItsOldQueueFromRefillingTheCache() = runBlocking {
        fixture.holdFirst = true
        ingest.prefetchManifest(ROOT, includeInitialResources = true)
        assertTrue(fixture.started.await(5, TimeUnit.SECONDS))
        cache.clearAll()
        fixture.release.countDown()
        withTimeout(5_000) { while (fixture.reading.get() > 0) delay(10) }
        assertFalse("Cleared manifest prefetch must not start its next queued resource", fixture.second.await(600, TimeUnit.MILLISECONDS))
        assertFalse(cache.isCached(segment(1)))
        assertFalse(cache.isCached(segment(2)))
    }

    @Test fun clearingDuringIngestPreventsItsOldQueueFromRefillingTheCache() = runBlocking {
        fixture.holdFirst = true
        ingest.startSession(ROOT)
        assertTrue(fixture.started.await(5, TimeUnit.SECONDS))
        cache.clearAll()
        fixture.release.countDown()
        withTimeout(5_000) { while (fixture.reading.get() > 0) delay(10) }
        assertFalse("Cleared prefetch must not proceed to its next queued resource", fixture.second.await(600, TimeUnit.MILLISECONDS))
        assertFalse(cache.isCached(segment(1)))
        assertFalse(cache.isCached(segment(2)))
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        local.newCall(Request.Builder().url(url).build()).execute().use {
            assertEquals(200, it.code)
            it.body!!.string()
        }
    }

    private class Fixture : Interceptor {
        @Volatile var holdFirst = false
        @Volatile var holdManifest = false
        @Volatile var live = false
        @Volatile var partialResponse = false
        @Volatile var expiredSegment: Int? = null
        val refreshes = AtomicInteger()
        val sequence = AtomicInteger()
        val resources = AtomicInteger()
        val firstRequests = AtomicInteger()
        val reading = AtomicInteger()
        val started = CountDownLatch(1)
        val canceled = CountDownLatch(1)
        val release = CountDownLatch(1)
        val seventh = CountDownLatch(1)
        val nineteenth = CountDownLatch(1)
        val second = CountDownLatch(1)
        val duplicateFirst = CountDownLatch(1)

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            check(request.url.host == "pipeline.invalid")
            val index = request.url.encodedPath.substringAfterLast('/').removeSuffix(".ts").toIntOrNull()
            val body: ResponseBody = if (index == null) {
                if (request.header("Cache-Control") == "no-cache") refreshes.incrementAndGet()
                if (holdManifest) {
                    started.countDown()
                    while (!release.await(10, TimeUnit.MILLISECONDS)) {
                        if (chain.call().isCanceled()) throw IOException("Canceled")
                    }
                }
                val start = sequence.get()
                buildString {
                    append("#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:$start\n")
                    for (i in (start + 1)..(start + if (live) 3 else 100)) append("#EXTINF:4.0,\n$i.ts\n")
                    if (!live) append("#EXT-X-ENDLIST\n")
                }.toResponseBody("application/vnd.apple.mpegurl".toMediaType())
            } else {
                if (resources.incrementAndGet() >= 7) seventh.countDown()
                if (resources.get() >= 19) nineteenth.countDown()
                if (index == 2) second.countDown()
                if (index == 1 && firstRequests.incrementAndGet() > 1) duplicateFirst.countDown()
                object : ResponseBody() {
                    override fun contentType() = "video/mp2t".toMediaType()
                    override fun contentLength() = 1024L
                    private val content = object : Source {
                        var sent = false
                        override fun timeout() = Timeout.NONE
                        override fun close() = Unit
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            if (sent) return -1
                            reading.incrementAndGet()
                            try {
                                if (index == 1 && holdFirst) {
                                    started.countDown()
                                    while (!release.await(10, TimeUnit.MILLISECONDS)) {
                                        if (chain.call().isCanceled()) throw IOException("Canceled")
                                    }
                                }
                                if (chain.call().isCanceled()) throw IOException("Canceled")
                                sent = true
                                sink.write(ByteArray(1024) { 'a'.code.toByte() })
                                return 1024
                            } finally { reading.decrementAndGet() }
                        }
                    }.buffer()
                    override fun source(): BufferedSource = content
                }
            }
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(when {
                    index != null && index == expiredSegment -> 403
                    partialResponse && index != null -> 206
                    else -> 200
                }).message("OK")
                .apply { if (partialResponse && index != null) header("Content-Range", "bytes 0-1023/2048") }
                .body(body).build()
        }
    }

    private class TestContext(base: Context) : ContextWrapper(base) {
        private val root = File(base.cacheDir, "pipeline-${UUID.randomUUID()}").also { check(it.mkdirs()) }
        private val prefs = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getNoBackupFilesDir() = File(root, "no-backup").also { it.mkdirs() }
        override fun getFilesDir() = File(root, "files").also { it.mkdirs() }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolated = "${root.name}_$name"
            prefs += isolated
            return baseContext.getSharedPreferences(isolated, mode)
        }
        fun clean() { prefs.forEach { baseContext.deleteSharedPreferences(it) }; root.deleteRecursively() }
    }

    companion object {
        private const val ROOT = "https://pipeline.invalid/episode/index.m3u8"
        private fun segment(index: Int) = "https://pipeline.invalid/episode/$index.ts"
    }
}
