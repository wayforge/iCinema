package com.icinema.cast.dlna

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.icinema.cast.CastMedia
import com.icinema.data.local.AppDatabase
import com.icinema.data.network.NetworkStatus
import com.icinema.pages.detail.DetailReducer
import com.icinema.pages.detail.DetailViewModel
import com.icinema.pages.detail.FakeDetailBizPort
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.core.PlaybackCacheManager
import com.icinema.pages.player.core.PlaybackSessionCoordinator
import com.icinema.pages.player.core.hls.HlsAdRuleStore
import com.icinema.pages.player.core.hls.HlsDeliveryProxy
import com.icinema.pages.player.core.hls.HlsIngestEngine
import com.icinema.pages.player.core.hls.HlsManifestRewriter
import com.icinema.pages.player.core.hls.HlsPersistentCache
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DlnaCastHandoffTest {

    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @get:Rule
    val temp = TemporaryFolder(context.cacheDir)

    @Test
    fun cancellingCallerDuringUriWriteStillReconcilesConfirmedReplacement() = runBlocking {
        val (controller, transport) = fixture()
        val sessions = PlaybackSessionCoordinator(HlsFixture(context, temp).gateway, controller)
        val incumbent = media("incumbent")
        val replacement = media("replacement")
        sessions.cast(incumbent.url, DEVICE_ID, incumbent).getOrThrow()

        transport.holdUriFor = replacement.url
        val casting = launch { sessions.cast(replacement.url, DEVICE_ID, replacement) }
        try {
            withTimeout(5_000) { transport.uriSent.await() }
            assertEquals(incumbent.title, controller.state.value.currentMediaTitle)
            assertEquals(incumbent.url, sessions.activeCastSession()?.origin)
            casting.cancel()
        } finally {
            transport.releaseUri.countDown()
        }
        casting.join()

        assertTrue(controller.state.value.isCasting)
        assertTrue(controller.state.value.isPlaying)
        assertEquals(replacement.title, controller.state.value.currentMediaTitle)
        assertEquals(replacement.url, sessions.activeCastSession()?.origin)
        assertEquals(listOf("SetAVTransportURI", "Play", "SetAVTransportURI", "Play"), transport.commands)
    }

    @Test
    fun failedUriWriteRetainsIncumbent() = runBlocking {
        val (controller, transport) = fixture()
        val incumbent = media("incumbent")
        controller.cast(DEVICE_ID, incumbent).getOrThrow()

        transport.rejectUriFor = media("rejected").url
        assertTrue(controller.cast(DEVICE_ID, media("rejected")).isFailure)

        assertTrue(controller.state.value.isCasting)
        assertTrue(controller.state.value.isPlaying)
        assertFalse(controller.state.value.isConnecting)
        assertEquals(incumbent.title, controller.state.value.currentMediaTitle)
        assertEquals(listOf("SetAVTransportURI", "Play", "SetAVTransportURI"), transport.commands)
    }

    @Test
    fun canRestoreTheRendererToAPausedPosition() = runBlocking {
        val (controller, transport) = fixture()
        controller.cast(DEVICE_ID, media("paused").copy(positionMs = 31_000L, playWhenReady = false)).getOrThrow()
        assertEquals(listOf("SetAVTransportURI", "Play", "Seek", "Pause"), transport.commands)
        assertTrue(controller.state.value.isCasting)
        assertFalse(controller.state.value.isPlaying)
        assertEquals(31_000L, controller.state.value.currentPositionMs)
    }

    @Test
    fun acceptedUriOwnsSameRendererWhenPlayFails() = runBlocking {
        val (controller, transport) = fixture()
        val sessions = PlaybackSessionCoordinator(HlsFixture(context, temp).gateway, controller)
        val incumbent = media("incumbent")
        val replacement = media("replacement")
        sessions.cast(incumbent.url, DEVICE_ID, incumbent).getOrThrow()

        transport.rejectPlay = true
        assertTrue(sessions.cast(replacement.url, DEVICE_ID, replacement).isFailure)

        assertTrue(controller.state.value.isCasting)
        assertFalse(controller.state.value.isPlaying)
        assertEquals(replacement.title, controller.state.value.currentMediaTitle)
        assertEquals(replacement.url, sessions.activeCastSession()?.origin)
    }

    @Test
    fun laterConfirmationWaitsForPreviousCommit() = runBlocking {
        val (controller, transport) = fixture()
        val first = media("first")
        val latest = media("latest")
        transport.holdUriFor = first.url
        val committing = launch { controller.cast(DEVICE_ID, first).getOrThrow() }
        val queued = try {
            withTimeout(5_000) { transport.uriSent.await() }
            launch(start = CoroutineStart.UNDISPATCHED) {
                controller.cast(DEVICE_ID, latest).getOrThrow()
            }.also { queued ->
                assertNull(withTimeoutOrNull(300) { queued.join() })
                assertEquals(listOf("SetAVTransportURI"), transport.commands)
            }
        } finally {
            transport.releaseUri.countDown()
        }
        committing.join()
        queued.join()

        assertEquals(latest.title, controller.state.value.currentMediaTitle)
        assertEquals(listOf("SetAVTransportURI", "Play", "SetAVTransportURI", "Play"), transport.commands)
    }

    @Test
    fun cancelledQueuedConfirmationNeverWritesItsUri() = runBlocking {
        val (controller, transport) = fixture()
        val first = media("first")
        transport.holdUriFor = first.url
        val committing = launch { controller.cast(DEVICE_ID, first).getOrThrow() }
        try {
            withTimeout(5_000) { transport.uriSent.await() }
            val stale = launch(start = CoroutineStart.UNDISPATCHED) {
                controller.cast(DEVICE_ID, media("stale")).getOrThrow()
            }
            stale.cancel()
            stale.join()
        } finally {
            transport.releaseUri.countDown()
        }
        committing.join()

        assertEquals(first.title, controller.state.value.currentMediaTitle)
        assertEquals(listOf("SetAVTransportURI", "Play"), transport.commands)
    }

    @Test
    fun controlsFromIncumbentCannotReachReplacementWithSameTitle() = runBlocking {
        val (controller, transport) = fixture()
        val incumbent = media("same title")
        val replacement = media("replacement").copy(title = incumbent.title)
        controller.cast(DEVICE_ID, incumbent).getOrThrow()
        val incumbentSession = requireNotNull(controller.state.value.mediaSessionId)

        transport.holdUriFor = replacement.url
        val committing = launch { controller.cast(DEVICE_ID, replacement).getOrThrow() }
        val staleSeek = CompletableDeferred<Result<Unit>>()
        val stalePause = CompletableDeferred<Result<Unit>>()
        try {
            withTimeout(5_000) { transport.uriSent.await() }
            launch(start = CoroutineStart.UNDISPATCHED) {
                staleSeek.complete(controller.seekTo(4_000L, incumbentSession))
            }
            launch(start = CoroutineStart.UNDISPATCHED) {
                stalePause.complete(controller.setPlaying(false, incumbentSession))
            }
        } finally {
            transport.releaseUri.countDown()
        }
        committing.join()

        assertTrue(withTimeout(5_000) { staleSeek.await() }.isFailure)
        assertTrue(withTimeout(5_000) { stalePause.await() }.isFailure)
        assertEquals(0L, controller.state.value.currentPositionMs)
        assertTrue(controller.state.value.isPlaying)
        assertEquals(listOf("SetAVTransportURI", "Play", "SetAVTransportURI", "Play"), transport.commands)

        controller.seekTo(5_000L, controller.state.value.mediaSessionId).getOrThrow()
        assertEquals(5_000L, controller.state.value.currentPositionMs)
        assertEquals("Seek", transport.commands.last())
    }

    @Test
    fun freshDetailPollsCastEvenWithoutAnIdentifiedOrigin() = runBlocking {
        val (controller, transport) = fixture()
        val hls = HlsFixture(context, temp)
        val sessions = PlaybackSessionCoordinator(hls.gateway, controller)
        // A transport session established outside this Detail instance needs no origin for telemetry.
        controller.cast(DEVICE_ID, media("other screen")).getOrThrow()
        assertNull(sessions.activeCastSession())

        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val store = ViewModelStore()
        val downloads = EpisodeDownloadManager(
            hls.http, hls.cache, PlaybackCacheManager(context), hls.rewriter,
            database.downloadTaskDao(), hls.network, com.icinema.pages.player.core.ad.AdRecognitionService(hls.rules, hls.cache)
        )
        try {
            // Drain the manager's asynchronous DAO initialization before closing the test database.
            withTimeout(5_000) { downloads.tasks.first() }
            val detail = withContext(Dispatchers.Main) {
                DetailViewModel(
                    FakeDetailBizPort(), DetailReducer(), controller, hls.gateway,
                    downloads, sessions, hls.network,
                    com.icinema.data.local.PlaybackMarkerStore(context.getSharedPreferences("player_settings", Context.MODE_PRIVATE))
                ).also { store.put("detail", it) }
            }
            val displayed = withTimeout(5_000) {
                detail.uiState.first { it.castState.currentPositionMs == 6_000L }
            }
            assertEquals(60_000L, displayed.castState.durationMs)
            assertTrue("GetPositionInfo" in transport.commands)
            assertFalse("Seek" in transport.commands)
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
            database.close()
        }
    }

    private fun fixture(): Pair<DlnaCastController, Transport> {
        val transport = Transport()
        val client = OkHttpClient.Builder().addInterceptor(transport).build()
        val controller = DlnaCastController(context, client)
        val device = DlnaDevice(
            id = DEVICE_ID,
            locationUrl = "https://fixture.invalid/device",
            friendlyName = "TV",
            manufacturer = "",
            modelName = "",
            avTransportControlUrl = "https://fixture.invalid/control"
        )
        // Seed the discovered device to exercise real SOAP handling without SSDP or network traffic.
        val devicesField = DlnaCastController::class.java.getDeclaredField("devices")
        devicesField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val devices = devicesField.get(controller) as MutableMap<String, DlnaDevice>
        devices[DEVICE_ID] = device
        return controller to transport
    }

    private class HlsFixture(context: Context, temp: TemporaryFolder) {
        val network = NetworkStatus(MutableStateFlow(false))
        val http = OkHttpClient.Builder().addInterceptor { error("Unexpected upstream request: ${it.request()}") }.build()
        val cache = HlsPersistentCache(temp.newFolder(), maxBytes = 1_000_000L)
        val rewriter = HlsManifestRewriter()
        val rules = HlsAdRuleStore(context, Gson())
        private val ingest = HlsIngestEngine(http, cache, rewriter, rules, network,
            com.icinema.pages.player.core.ad.AdRecognitionService(rules, cache))
        private val delivery = HlsDeliveryProxy(http, rewriter, cache, rules, ingest, network)
        val gateway = HlsPlaybackGateway(delivery, ingest, rules)
    }

    private fun media(title: String) = CastMedia("https://fixture.invalid/$title.m3u8", title)

    private class Transport : Interceptor {
        val commands = CopyOnWriteArrayList<String>()
        val uriSent = CompletableDeferred<Unit>()
        val releaseUri = CountDownLatch(1)
        var holdUriFor: String? = null
        var rejectUriFor: String? = null
        var rejectPlay = false

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val action = request.header("SOAPACTION").orEmpty().substringAfterLast('#').trimEnd('"')
            commands += action
            val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
            val holdUri = holdUriFor
            if (action == "SetAVTransportURI" && holdUri != null && holdUri in body) {
                uriSent.complete(Unit)
                check(releaseUri.await(5, TimeUnit.SECONDS))
            }
            val rejectUri = rejectUriFor
            val rejected = (action == "SetAVTransportURI" && rejectUri != null && rejectUri in body) ||
                (action == "Play" && rejectPlay)
            val responseBody = if (action == "GetPositionInfo") {
                "<RelTime>00:00:06</RelTime><TrackDuration>00:01:00</TrackDuration>"
            } else {
                ""
            }
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(if (rejected) 500 else 200)
                .message(if (rejected) "rejected" else "OK")
                .body(responseBody.toResponseBody())
                .build()
        }
    }

    private companion object {
        const val DEVICE_ID = "fixture-device"
    }
}
