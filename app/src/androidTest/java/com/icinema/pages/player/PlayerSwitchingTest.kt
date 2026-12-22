package com.icinema.pages.player

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.util.Base64
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.icinema.cast.CastController
import com.icinema.cast.CastDevice
import com.icinema.cast.CastMedia
import com.icinema.cast.CastSessionId
import com.icinema.cast.CastState
import com.icinema.data.local.AppDatabase
import com.icinema.data.local.PlaybackMarkerStore
import com.icinema.domain.model.PlaybackMarkerKey
import com.icinema.domain.model.PlaybackMarkers
import com.icinema.pages.player.core.ad.AdRecognitionService
import com.icinema.pages.player.core.hls.HlsPlaybackInspection
import com.icinema.data.local.dao.DownloadTaskDao
import com.icinema.data.local.dao.PlaybackHistoryDao
import com.icinema.data.local.entity.PlaybackHistoryEntity
import com.icinema.data.network.NetworkStatus
import com.icinema.data.network.ResourceUrlResolver
import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.Video
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.core.PlaybackCacheManager
import com.icinema.pages.player.core.PlaybackMediaSourceFactory
import com.icinema.pages.player.core.PlaybackSessionCoordinator
import com.icinema.pages.player.core.PlayerPreloadCoordinator
import com.icinema.pages.player.core.ResourceDataSpecResolver
import com.icinema.pages.player.core.hls.HlsAdRuleStore
import com.icinema.pages.player.core.hls.HlsDeliveryProxy
import com.icinema.pages.player.core.hls.HlsIngestEngine
import com.icinema.pages.player.core.hls.HlsManifestRewriter
import com.icinema.pages.player.core.hls.HlsPersistentCache
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real VM, player, HLS pipeline and Room; gates control only external metadata/persistence timing. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlayerSwitchingTest {
    private lateinit var context: IsolatedContext
    private lateinit var database: AppDatabase
    private lateinit var history: PlaybackHistoryDao
    private lateinit var downloadTasks: DownloadTaskDao
    private lateinit var cache: HlsPersistentCache
    private lateinit var downloads: EpisodeDownloadManager
    private lateinit var ingest: HlsIngestEngine
    private lateinit var gateway: HlsPlaybackGateway
    private lateinit var upstream: OkHttpClient
    private lateinit var biz: GatedBizPort
    private lateinit var vm: PlayerViewModel
    private lateinit var store: ViewModelStore
    private lateinit var markerStore: PlaybackMarkerStore
    private val cast = FixtureCastController()
    private val activeRequests = AtomicInteger()
    private val renewedPlaylists = AtomicInteger()
    private val resourceRequests = ConcurrentHashMap<String, AtomicInteger>()
    private val online = MutableStateFlow(true)
    private val network = NetworkStatus(online)
    @Volatile private var missingSegmentStatus: Int? = null
    @Volatile private var repairSegmentGate: Gate? = null
    // These tests exercise clocks/session ownership, without a rendered video surface.
    private var audioRenditionFixture = true

    @Before
    fun setUp() = runBlocking {
        context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        markerStore = PlaybackMarkerStore(context.getSharedPreferences("player_settings", Context.MODE_PRIVATE))
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        history = database.playbackHistoryDao()
        downloadTasks = database.downloadTaskDao()
        biz = GatedBizPort(history) { id -> downloads.tasks.first().firstOrNull { it.id == id } }
        upstream = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .addInterceptor(Interceptor { chain ->
                activeRequests.incrementAndGet()
                try {
                    val request = chain.request()
                    val url = request.url
                    resourceRequests.computeIfAbsent(url.encodedPath) { AtomicInteger() }.incrementAndGet()
                    if (url.host != "switching.invalid") throw IOException("Unexpected fixture host")
                    val manifest = url.encodedPath.endsWith(".m3u8")
                    if (!manifest && !url.encodedPath.endsWith(".aac")) {
                        throw IOException("Unexpected fixture resource")
                    }
                    val missingSegment = url.encodedPath.endsWith("/77.aac")
                    val errorStatus = missingSegmentStatus.takeIf { missingSegment }
                    if (url.encodedPath.endsWith("/119.aac")) repairSegmentGate?.let { runBlocking { it.hold() } }
                    val renewed = manifest && request.header("Cache-Control") == "no-cache"
                    // Count refresh attempts once per source, excluding its rendition playlists.
                    if (renewed && url.encodedPath.endsWith("/index.m3u8")) renewedPlaylists.incrementAndGet()
                    val body = when {
                        errorStatus != null -> ByteArray(0)
                        renewed && audioRenditionFixture && url.encodedPath.endsWith("/index.m3u8") -> AUDIO_MASTER.toByteArray()
                        renewed -> PLAYLIST.replace(Regex("(?m)^(\\d+\\.aac)$"), "renewed-$1").toByteArray()
                        manifest && audioRenditionFixture && url.encodedPath.endsWith("/index.m3u8") -> AUDIO_MASTER.toByteArray()
                        manifest -> PLAYLIST.toByteArray()
                        else -> SILENT_AAC
                    }
                    val contentType = if (manifest) "application/vnd.apple.mpegurl" else "audio/aac"
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                        .code(errorStatus ?: 200).message(if (errorStatus != null) "Unavailable" else "OK")
                        .body(body.toResponseBody(contentType.toMediaType())).build()
                } finally {
                    activeRequests.decrementAndGet()
                }
            }).build()
        val cacheManager = PlaybackCacheManager(context)
        cache = HlsPersistentCache(cacheManager)
        val rules = HlsAdRuleStore(context, Gson())
        val rewriter = HlsManifestRewriter()
        val recognition = AdRecognitionService(rules, cache)
        ingest = HlsIngestEngine(upstream, cache, rewriter, rules, network, recognition)
        gateway = HlsPlaybackGateway(HlsDeliveryProxy(upstream, rewriter, cache, rules, ingest, network), ingest, rules)
        val sessions = PlaybackSessionCoordinator(gateway, cast)
        downloads = EpisodeDownloadManager(upstream, cache, cacheManager, rewriter, downloadTasks, network, recognition)
        onMain {
            store = ViewModelStore()
            vm = PlayerViewModel(
                context, biz, PlayerReducer(),
                PlaybackMediaSourceFactory(context, ResourceDataSpecResolver(ResourceUrlResolver())),
                PlayerPreloadCoordinator(gateway), sessions, gateway, cast, network, downloads,
                HlsPlaybackInspection(ingest, recognition, cache), markerStore
            )
            store.put("player", vm)
        }
    }

    @Test
    fun markersSkipIntroRespectLaterResumeAndDoNotLeakAcrossSources() = runBlocking {
        audioRenditionFixture = true
        markerStore.put(PlaybackMarkerKey(1L, "a"), PlaybackMarkers(introEndMs = 10_000L))
        load()
        onMain { assertTrue(vm.player.currentPosition in 10_000L..12_000L) }
        intent(PlayerContract.UiIntent.SelectSource("b"))
        awaitPrepared(1L, "b", 0)
        onMain { assertTrue(vm.player.currentPosition < 2_000L) }
        history.insert(PlaybackHistoryEntity(videoId = 1L, videoName = "Video 1", videoPic = "", sourceKey = "a",
            episodeIndex = 1, episodeTitle = "Episode 1", positionMs = 20_000L, durationMs = 122_880L,
            updatedAt = System.currentTimeMillis()))
        intent(PlayerContract.UiIntent.SelectEpisode(1, "a"))
        awaitPrepared(1L, "a", 1)
        onMain { assertTrue(vm.player.currentPosition in 20_000L..22_000L) }
    }

    @Test
    fun markerEditorPreviewsWithoutWritingAndSavesBothBoundariesOnce() = runBlocking {
        audioRenditionFixture = true
        load()
        seekMarkerPaused(10_000L)
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        assertTrue(vm.uiState.value.markerEditing)
        intent(PlayerContract.UiIntent.PreviewPlaybackMarker(12_000L))
        await { onMain { vm.player.playbackState == Player.STATE_READY && vm.player.currentPosition >= 11_900L } }
        assertTrue(markerStore.get(PlaybackMarkerKey(1L, "a")).isEmpty)
        intent(PlayerContract.UiIntent.EndMarkerEditing)
        onMain { assertFalse(vm.player.playWhenReady) }
        assertTrue(markerStore.get(PlaybackMarkerKey(1L, "a")).isEmpty)
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        intent(PlayerContract.UiIntent.SavePlaybackMarkerRange(10_000L, 100_000L))
        await { !vm.uiState.value.markerEditing && !vm.uiState.value.markerSaving }
        assertEquals(PlaybackMarkers(10_000L, 100_000L), markerStore.get(PlaybackMarkerKey(1L, "a")))
        intent(PlayerContract.UiIntent.TogglePlayPause)
        await { onMain { vm.player.isPlaying } }
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        onMain { assertFalse(vm.player.playWhenReady) }
        intent(PlayerContract.UiIntent.EndMarkerEditing)
        await { onMain { vm.player.isPlaying } }
    }

    @Test
    fun markerPreviewRecoveryKeepsEditingPausedAndAllowsSaving() = runBlocking {
        audioRenditionFixture = true
        missingSegmentStatus = 403
        load()
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        val oldMedia = onMain { vm.player.currentMediaItem!!.mediaId }
        intent(PlayerContract.UiIntent.PreviewPlaybackMarker(79_000L))
        await { onMain { vm.player.currentMediaItem?.mediaId != oldMedia && vm.player.playbackState == Player.STATE_READY } }
        assertTrue("Recovery must keep the unsaved editor open", vm.uiState.value.markerEditing)
        onMain { assertFalse("Preview recovery must remain paused", vm.player.playWhenReady) }
        intent(PlayerContract.UiIntent.SavePlaybackMarkerRange(10_000L, 100_000L))
        await { !vm.uiState.value.markerEditing && !vm.uiState.value.markerSaving }
        assertEquals(PlaybackMarkers(10_000L, 100_000L), markerStore.get(PlaybackMarkerKey(1L, "a")))
    }

    @Test
    fun previewingTheSourceEndStillAllowsSavingTheRange() = runBlocking {
        audioRenditionFixture = true
        load()
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        val duration = vm.uiState.value.markerDurationMs
        intent(PlayerContract.UiIntent.PreviewPlaybackMarker(duration))
        await { onMain { vm.player.playbackState == Player.STATE_READY || vm.player.playbackState == Player.STATE_ENDED } }
        intent(PlayerContract.UiIntent.SavePlaybackMarkerRange(10_000L, duration))
        await { !vm.uiState.value.markerEditing && !vm.uiState.value.markerSaving }
        assertEquals(PlaybackMarkers(introEndMs = 10_000L), markerStore.get(PlaybackMarkerKey(1L, "a")))
        assertEquals(0, vm.uiState.value.selectedEpisodeIndex)
    }

    @Test
    fun markerOutroCompletesCurrentEpisodeAndNextStartsAfterIntro() = runBlocking {
        audioRenditionFixture = true
        markerStore.put(PlaybackMarkerKey(1L, "a"), PlaybackMarkers(introEndMs = 2_000L, outroStartMs = 10_000L))
        load()
        intent(PlayerContract.UiIntent.ToggleAutoPlayNext)
        // Directly position the real player just before the boundary, then let its clock cross it.
        seekPaused(9_500L)
        intent(PlayerContract.UiIntent.TogglePlayPause)
        awaitPrepared(1L, "a", 1)
        onMain { assertTrue(vm.player.currentPosition in 2_000L..4_000L) }
        await { history.getPlaybackHistory(1L, "a", 0)?.completed == true }
    }

    @Test
    fun markerEditorBackgroundExitDoesNotResumePlayback() = runBlocking {
        audioRenditionFixture = true
        load()
        intent(PlayerContract.UiIntent.TogglePlayPause)
        await { onMain { vm.player.isPlaying } }
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        intent(PlayerContract.UiIntent.OnLifecycleStop)
        intent(PlayerContract.UiIntent.OnLifecycleStart)
        assertFalse(vm.uiState.value.markerEditing)
        onMain { assertFalse(vm.player.playWhenReady) }
    }

    @Test
    fun manuallySeekingIntoOutroKeepsPlayingUntilSeekingBeforeIt() = runBlocking {
        audioRenditionFixture = true
        markerStore.put(PlaybackMarkerKey(1L, "a"), PlaybackMarkers(outroStartMs = 10_000L))
        load()
        intent(PlayerContract.UiIntent.ToggleAutoPlayNext)
        intent(PlayerContract.UiIntent.SeekTo(11_000L))
        intent(PlayerContract.UiIntent.TogglePlayPause)
        await { onMain { vm.player.currentPosition >= 13_000L } }
        assertEquals(0, vm.uiState.value.selectedEpisodeIndex)
        intent(PlayerContract.UiIntent.SeekTo(9_500L))
        awaitPrepared(1L, "a", 1)
    }

    @Test
    fun savingOutroDoesNotImmediatelyAdvanceTheEditingPlayback() = runBlocking {
        audioRenditionFixture = true
        load()
        intent(PlayerContract.UiIntent.ToggleAutoPlayNext)
        seekMarkerPaused(10_000L)
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        intent(PlayerContract.UiIntent.SavePlaybackMarkerRange(0L, 10_000L))
        await { markerStore.get(PlaybackMarkerKey(1L, "a")).outroStartMs == 10_000L && !vm.uiState.value.markerSaving }
        intent(PlayerContract.UiIntent.EndMarkerEditing)
        intent(PlayerContract.UiIntent.TogglePlayPause)
        await { onMain { vm.player.currentPosition >= 12_000L } }
        assertEquals(0, vm.uiState.value.selectedEpisodeIndex)
    }

    @Test
    fun explicitRestartDoesNotForceAnotherIntroSkip() = runBlocking {
        audioRenditionFixture = true
        markerStore.put(PlaybackMarkerKey(1L, "a"), PlaybackMarkers(introEndMs = 10_000L))
        load()
        intent(PlayerContract.UiIntent.RestartFromBeginning)
        await { onMain { vm.player.currentPosition < 2_000L && vm.player.playbackState == Player.STATE_READY } }
        assertEquals(0, vm.uiState.value.selectedEpisodeIndex)
        assertEquals(10_000L, markerStore.get(PlaybackMarkerKey(1L, "a")).introEndMs)
    }

    @Test
    fun failedNewEpisodePreparationDoesNotCarryThePreviousMarkerExemptionIntoRetry() = runBlocking {
        audioRenditionFixture = true
        load()
        seekMarkerPaused(10_000L)
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        intent(PlayerContract.UiIntent.SavePlaybackMarkerRange(0L, 10_000L))
        await { !vm.uiState.value.markerSaving && markerStore.get(PlaybackMarkerKey(1L, "a")).outroStartMs != null }
        intent(PlayerContract.UiIntent.EndMarkerEditing)
        intent(PlayerContract.UiIntent.ToggleAutoPlayNext)
        onMain { online.value = false }
        intent(PlayerContract.UiIntent.SelectEpisode(1))
        await { vm.uiState.value.selectedEpisodeIndex == 1 && vm.uiState.value.error != null }
        onMain { online.value = true }
        awaitPrepared(1L, "a", 1)
        seekPaused(9_500L)
        intent(PlayerContract.UiIntent.TogglePlayPause)
        awaitPrepared(1L, "a", 2)
    }

    @Test
    fun markerCannotBeSavedWhileSeekIsBuffering() = runBlocking {
        audioRenditionFixture = true
        load()
        intent(PlayerContract.UiIntent.BeginMarkerEditing)
        onMain {
            vm.player.seekTo(90_000L)
            assertEquals(Player.STATE_BUFFERING, vm.player.playbackState)
            vm.handleIntent(PlayerContract.UiIntent.SavePlaybackMarkerRange(10_000L, 100_000L))
        }
        await { !vm.uiState.value.markerSaving }
        assertTrue("A requested clock without a ready frame must not be saved", markerStore.get(PlaybackMarkerKey(1L, "a")).isEmpty)
    }

    @Test
    fun offlineRepairCanBeRetriedAfterFailureAndResumesAtTheSavedPosition() = runBlocking {
        val source = origin(1L, "a", 0)
        val taskId = downloads.enqueue(1L, "Video 1", "Episode 0", 0, "a", source).getOrThrow()
        await { downloadTasks.getById(taskId)?.status == DownloadTask.STATUS_COMPLETED }
        val missing = "${source.substringBeforeLast('/')}/77.aac"
        cache.removeData(missing)
        resourceRequests.clear()
        onMain { online.value = false }
        history.insert(PlaybackHistoryEntity(
            videoId = 1L, videoName = "Video 1", videoPic = "", sourceKey = "a", episodeIndex = 0,
            episodeTitle = "Episode 0", positionMs = 79_000L, durationMs = 122_880L,
            updatedAt = System.currentTimeMillis(), completed = false
        ))

        intent(PlayerContract.UiIntent.Load(1L, "a", 0, taskId))
        await { vm.uiState.value.downloadRepair == PlayerContract.DownloadRepair.Needed }
        intent(PlayerContract.UiIntent.RepairDownload)
        await {
            vm.uiState.value.downloadRepair == PlayerContract.DownloadRepair.Queued &&
                downloadTasks.getById(taskId)?.status == DownloadTask.STATUS_QUEUED
        }
        assertTrue(resourceRequests.isEmpty())

        missingSegmentStatus = 503
        online.value = true
        await { vm.uiState.value.downloadRepair == PlayerContract.DownloadRepair.Failed }
        assertEquals(DownloadTask.STATUS_FAILED, downloadTasks.getById(taskId)?.status)
        assertTrue(cache.isCached("${source.substringBeforeLast('/')}/76.aac"))
        assertEquals(setOf("/1/a/0/77.aac"), resourceRequests.keys)

        missingSegmentStatus = null
        resourceRequests.clear()
        intent(PlayerContract.UiIntent.RepairDownload)
        awaitPrepared(1L, "a", 0)
        onMain { assertTrue(vm.player.currentPosition in 78_900L..82_000L) }
        assertNull(vm.uiState.value.downloadRepair)
        assertEquals(DownloadTask.STATUS_COMPLETED, downloadTasks.getById(taskId)?.status)
        assertEquals(mapOf("/1/a/0/77.aac" to 1), resourceRequests.mapValues { it.value.get() })
    }

    @Test
    fun repairedPlaybackStartsOnReturnWhenPreparationFinishedInBackground() = runBlocking {
        val source = origin(1L, "a", 0)
        val taskId = downloads.enqueue(1L, "Video 1", "Episode 0", 0, "a", source).getOrThrow()
        await { downloadTasks.getById(taskId)?.status == DownloadTask.STATUS_COMPLETED }
        cache.removeData("${source.substringBeforeLast('/')}/119.aac")

        // Gate the final repair request so the download needs no more locks before playback prepares.
        val segment = Gate()
        val manifest = Gate()
        repairSegmentGate = segment
        intent(PlayerContract.UiIntent.Load(1L, "a", 0, taskId))
        awaitPrepared(1L, "a", 0)
        seekPaused(121_900L)
        await { vm.uiState.value.downloadRepair == PlayerContract.DownloadRepair.Needed }
        intent(PlayerContract.UiIntent.RepairDownload)
        try {
            segment.awaitEntered()
            await { vm.uiState.value.downloadRepair == PlayerContract.DownloadRepair.Downloading }
            intent(PlayerContract.UiIntent.SelectEpisode(0, "a", 1L))
            intent(PlayerContract.UiIntent.SelectSource("a"))
            assertEquals(PlayerContract.DownloadRepair.Downloading, vm.uiState.value.downloadRepair)
            val lock = async(Dispatchers.IO) { cache.withResourceLock(source) { runBlocking { manifest.hold() } } }
            manifest.awaitEntered()
            segment.release()
            await { vm.uiState.value.isPreparing }
            intent(PlayerContract.UiIntent.OnLifecycleStop)
            manifest.release()
            lock.await()
            await { onMain { vm.player.playbackState == Player.STATE_READY } }
            onMain { assertFalse(vm.player.playWhenReady) }
            intent(PlayerContract.UiIntent.OnLifecycleStart)
            await { onMain { vm.player.isPlaying } }
        } finally {
            segment.release()
            manifest.release()
        }
    }

    @Test
    fun expiredMediaAddressRenewsThePlaylistOnceAndResumesAtThePlayhead() = runBlocking {
        missingSegmentStatus = 403
        load()
        val oldMedia = onMain { vm.player.currentMediaItem!!.mediaId }
        seekPaused(79_000L)

        await {
            onMain {
                vm.player.currentMediaItem?.mediaId != oldMedia && vm.player.playbackState == Player.STATE_READY
            }
        }
        assertEquals(1, renewedPlaylists.get())
        onMain {
            assertTrue(vm.player.currentPosition in 78_900L..82_000L)
            assertNull(vm.uiState.value.error)
        }
    }

    @After
    fun tearDown() = runBlocking {
        if (::biz.isInitialized) biz.releaseGates()
        if (::store.isInitialized) onMain { store.clear() }
        if (::ingest.isInitialized) ingest.cancelSession()
        // Let cancellation handlers and the final checkpoint finish before closing their Room DB.
        if (::biz.isInitialized) {
            settle()
            await { biz.activeWrites.get() == 0 && activeRequests.get() == 0 }
        }
        if (::upstream.isInitialized) {
            upstream.dispatcher.cancelAll()
            upstream.connectionPool.evictAll()
        }
        if (::database.isInitialized) database.close()
        if (::context.isInitialized) context.cleanUp()
    }

    @Test
    fun incompleteEarlyAndLateRecordsBothRestore() = runBlocking {
        for ((episodeIndex, positionMs) in listOf(0 to 10_000L, 1 to 119_000L)) {
            history.insert(PlaybackHistoryEntity(
                videoId = 1L, videoName = "Video 1", videoPic = "", sourceKey = "a",
                episodeIndex = episodeIndex, episodeTitle = "Episode $episodeIndex",
                positionMs = positionMs, durationMs = 122_880L,
                updatedAt = System.currentTimeMillis(), completed = false
            ))
            load(episode = episodeIndex)
            assertEquals(positionMs, vm.uiState.value.resumePositionMs)
        }
    }

    @Test
    fun selectingThePlayingEpisodeKeepsThePlayerItemAndClock() = runBlocking {
        load()
        seekPaused(24_000L)
        val mediaId = onMain { vm.player.currentMediaItem!!.mediaId }
        intent(PlayerContract.UiIntent.SelectEpisode(0))
        settle()
        onMain {
            assertEquals(mediaId, vm.player.currentMediaItem!!.mediaId)
            assertEquals(24_000L, vm.player.currentPosition)
        }
    }

    @Test
    fun lateVideoLoadCannotReplaceTheNewVideoOrItsPlayerItem() = runBlocking {
        val oldLoad = biz.gateLoad(1L)
        intent(PlayerContract.UiIntent.Load(1L, "a", 0))
        oldLoad.awaitEntered()
        load(2L)
        oldLoad.release()
        oldLoad.awaitReturned()
        settle()
        assertPlayingIdentity(2L, "a", 0)
    }

    @Test
    fun lateEpisodeResumeCannotReplaceTheNewEpisode() = runBlocking {
        load()
        val oldResume = biz.gateResume(1L, "a", 1)
        intent(PlayerContract.UiIntent.SelectEpisode(1))
        oldResume.awaitEntered()
        intent(PlayerContract.UiIntent.SelectEpisode(2))
        awaitPrepared(1L, "a", 2)
        oldResume.release()
        oldResume.awaitReturned()
        settle()
        assertPlayingIdentity(1L, "a", 2)
    }

    @Test
    fun outgoingEpisodeRecoveryCannotCancelAnExplicitSelection() = runBlocking {
        missingSegmentStatus = 403
        load()
        val pending = biz.gateResume(1L, "a", 1)
        try {
            intent(PlayerContract.UiIntent.SelectEpisode(1))
            pending.awaitEntered()
            seekPaused(79_000L)
            await { onMain { vm.player.playerError != null } || renewedPlaylists.get() > 0 }
            pending.release()
            awaitPrepared(1L, "a", 1)
            assertEquals(0, renewedPlaylists.get())
        } finally {
            pending.release()
        }
    }

    @Test
    fun selectingTheDisplayedEpisodeCanCancelAPendingSwitch() = runBlocking {
        load()
        seekPaused(24_000L)
        val mediaId = onMain { vm.player.currentMediaItem!!.mediaId }
        val checkpoint = biz.gateNextWrite()
        val pending = biz.gateResume(1L, "a", 1)
        intent(PlayerContract.UiIntent.SelectEpisode(1))
        pending.awaitEntered()
        checkpoint.awaitEntered()
        intent(PlayerContract.UiIntent.SelectEpisode(0))
        pending.release()
        pending.awaitReturned()
        await { ingest.activeRoot() == origin(1L, "a", 0) }
        settle()
        assertPlayingIdentity(1L, "a", 0)
        onMain {
            assertEquals(mediaId, vm.player.currentMediaItem!!.mediaId)
            assertEquals(24_000L, vm.player.currentPosition)
            assertFalse(vm.player.playWhenReady)
        }
        checkpoint.release()
    }

    @Test
    fun cancelledCastReplacementPublishesAndSavesTheConfirmedEpisode() = runBlocking {
        load()
        startCasting()
        cast.setPosition(20_000L, 122_880L)
        val replacement = Gate()
        val pending = biz.gateResume(1L, "a", 2)
        cast.nextCommit = replacement
        try {
            intent(PlayerContract.UiIntent.SelectEpisode(1))
            replacement.awaitEntered()
            await { onMain { vm.player.playbackState == Player.STATE_READY } }
            assertEquals(PlayerContract.PresentedEpisode("a", 0), vm.uiState.value.presentedEpisode)
            intent(PlayerContract.UiIntent.SeekTo(99_000L))
            withTimeout(TIMEOUT_MS) { cast.seekQueued.await() }
            intent(PlayerContract.UiIntent.SelectEpisode(2))
            pending.awaitEntered()
            replacement.release()
            await { cast.state.value.currentMediaTitle.contains("Episode 1") }
            withTimeout(TIMEOUT_MS) { cast.seekReturned.await() }
            assertTrue(cast.state.value.currentPositionMs != 99_000L)
            cast.setPosition(72_000L, 122_880L)
            intent(PlayerContract.UiIntent.OnLifecycleStop)
            await { history.getPlaybackHistory(1L, "a", 1)?.positionMs == 72_000L }
            assertEquals(20_000L, history.getPlaybackHistory(1L, "a", 0)?.positionMs)
            assertEquals(PlayerContract.PresentedEpisode("a", 1), vm.uiState.value.presentedEpisode)
        } finally {
            replacement.release()
            pending.release()
        }
    }

    @Test
    fun reselectingThePausedTvEpisodeAfterRejectedReplacementKeepsItsSessionAndClock() = runBlocking {
        load()
        startCasting()
        cast.state.value = cast.state.value.copy(isPlaying = false, currentPositionMs = 31_000L)
        val session = cast.state.value.mediaSessionId
        val replacement = Gate()
        cast.nextCommit = replacement
        cast.rejectNext = true
        try {
            intent(PlayerContract.UiIntent.SelectEpisode(1))
            replacement.awaitEntered()
            assertEquals(31_000L, vm.progress.value.positionMs)
            assertTrue(vm.progress.value.durationMs > 31_000L)
            replacement.release()
            withTimeout(TIMEOUT_MS) { cast.rejected.await() }
            intent(PlayerContract.UiIntent.SelectEpisode(0, "a", 1L))
            await { vm.uiState.value.selectedEpisodeIndex == 0 }
            settle()
            assertEquals(session, cast.state.value.mediaSessionId)
            assertEquals(31_000L, cast.state.value.currentPositionMs)
            assertFalse(cast.state.value.isPlaying)
        } finally {
            replacement.release()
        }
    }

    @Test
    fun reselectingPausedTvEpisodeRestoresItsClockIfTheReplacementAlreadySentItsUri() = runBlocking {
        load()
        startCasting()
        cast.state.value = cast.state.value.copy(isPlaying = false, currentPositionMs = 31_000L)
        val write = biz.gateNextWrite()
        val replacement = Gate()
        cast.nextCommit = replacement
        try {
            intent(PlayerContract.UiIntent.SelectEpisode(1))
            replacement.awaitEntered()
            write.awaitEntered()
            intent(PlayerContract.UiIntent.SelectEpisode(2))
            await { vm.uiState.value.selectedEpisodeIndex == 2 && !vm.uiState.value.isPreparing }
            intent(PlayerContract.UiIntent.SelectEpisode(0, "a", 1L))
            replacement.release()
            withTimeout(TIMEOUT_MS) { cast.commits.first { it >= 3 } }
            val restored = cast.state.value
            assertTrue(restored.currentMediaTitle.contains("Episode 0"))
            assertEquals(31_000L, restored.currentPositionMs)
            assertFalse(restored.isPlaying)
            await { vm.uiState.value.presentedEpisode == PlayerContract.PresentedEpisode("a", 0) }
        } finally {
            write.release()
            replacement.release()
        }
    }

    @Test
    fun lateSourceResumeCannotReplaceTheNewSource() = runBlocking {
        load()
        val oldResume = biz.gateResume(1L, "b", 0)
        intent(PlayerContract.UiIntent.SelectSource("b"))
        oldResume.awaitEntered()
        intent(PlayerContract.UiIntent.SelectSource("c"))
        awaitPrepared(1L, "c", 0)
        oldResume.release()
        oldResume.awaitReturned()
        settle()
        assertPlayingIdentity(1L, "c", 0)
    }

    @Test
    fun lateNextCannotUndoTheMoreRecentPreviousIntent() = runBlocking {
        load(episode = 1)
        val oldResume = biz.gateResume(1L, "a", 2)
        intent(PlayerContract.UiIntent.PlayNext)
        oldResume.awaitEntered()
        intent(PlayerContract.UiIntent.PlayPrevious)
        awaitPrepared(1L, "a", 0)
        oldResume.release()
        oldResume.awaitReturned()
        settle()
        assertPlayingIdentity(1L, "a", 0)
    }

    @Test
    fun selectingAnotherEpisodeSavesTheOldEpisodesFinalClock() = runBlocking {
        load()
        seekPaused(60_000L)
        intent(PlayerContract.UiIntent.SelectEpisode(1))
        awaitPrepared(1L, "a", 1)
        await { history.getPlaybackHistory(1L, "a", 0) != null }
        val saved = history.getPlaybackHistory(1L, "a", 0)!!
        assertEquals(60_000L, saved.positionMs)
        assertEquals("Episode 0", saved.episodeTitle)
        assertFalse(saved.completed)
        assertNull("The new episode must not inherit the old clock", history.getPlaybackHistory(1L, "a", 1))
    }

    @Test
    fun stoppingDuringANewLoadKeepsTheClockBoundToTheActuallyPlayingVideo() = runBlocking {
        load()
        seekPaused(60_000L)
        val pendingLoad = biz.gateLoad(2L)
        intent(PlayerContract.UiIntent.Load(2L, "a", 0))
        pendingLoad.awaitEntered()
        intent(PlayerContract.UiIntent.OnLifecycleStop)
        await { history.getRecentHistory().isNotEmpty() }
        val old = history.getPlaybackHistory(1L, "a", 0)
        assertNotNull("The media still installed in ExoPlayer owns this checkpoint", old)
        assertEquals(60_000L, old!!.positionMs)
        assertNull("Requested video has not started playing", history.getPlaybackHistory(2L, "a", 0))
        pendingLoad.release()
    }

    @Test
    fun stoppingWhileCastingPersistsTheRemoteClockInsteadOfThePausedLocalClock() = runBlocking {
        load()
        seekPaused(30_000L)
        startCasting()
        cast.setPosition(90_000L, 122_880L)
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.castState.currentPositionMs == 90_000L } }
        val write = biz.observeNextWrite()
        intent(PlayerContract.UiIntent.OnLifecycleStop)
        withTimeout(TIMEOUT_MS) { write.await() }
        settle()
        assertEquals(90_000L, history.getPlaybackHistory(1L, "a", 0)!!.positionMs)
        assertEquals("Casting must retain ingest while the player is stopped", origin(1L, "a", 0), ingest.activeRoot())
    }

    @Test
    fun clearingTheViewModelSavesItsLastClockWithoutAnOnStopEvent() = runBlocking {
        load()
        seekPaused(60_000L)
        val write = biz.observeNextWrite()
        onMain { store.clear() }
        withTimeout(TIMEOUT_MS) { write.await() }
        assertEquals(60_000L, history.getPlaybackHistory(1L, "a", 0)!!.positionMs)
    }

    @Test
    fun anOlderBlockedCheckpointCannotOverwritePlaybackCompletion() = runBlocking {
        load()
        seekPaused(60_000L)
        val blockedWrite = biz.gateNextWrite()
        intent(PlayerContract.UiIntent.OnLifecycleStop)
        blockedWrite.awaitEntered()
        val completed = biz.observeCompletion()
        onMain {
            vm.player.seekTo(vm.player.duration)
            vm.player.play()
        }
        await { onMain { vm.player.playbackState == Player.STATE_ENDED } }
        // An ordered writer queues completion behind the blocked checkpoint.
        settle()
        blockedWrite.release()
        blockedWrite.awaitReturned()
        withTimeout(TIMEOUT_MS) { completed.await() }
        settle()
        assertTrue("Late ordinary progress must not reset completed=false", history.getPlaybackHistory(1L, "a", 0)!!.completed)
    }

    @Test
    fun restartingACompletedEpisodeSavesTheNewPlaybackAsIncomplete() = runBlocking {
        load()
        val completedMediaId = onMain { vm.player.currentMediaItem!!.mediaId }
        val completion = biz.observeCompletion()
        onMain {
            vm.player.seekTo(vm.player.duration)
            vm.player.play()
        }
        await { onMain { vm.player.playbackState == Player.STATE_ENDED } }
        withTimeout(TIMEOUT_MS) { completion.await() }
        assertTrue(history.getPlaybackHistory(1L, "a", 0)!!.completed)

        intent(PlayerContract.UiIntent.RestartFromBeginning)
        awaitPrepared(1L, "a", 0)
        onMain { vm.player.play() }
        await { onMain { vm.player.isPlaying } }
        seekPaused(30_000L)
        intent(PlayerContract.UiIntent.OnLifecycleStop)
        await {
            history.getPlaybackHistory(1L, "a", 0)?.let { it.positionMs == 30_000L && !it.completed } == true
        }
        val replay = history.getPlaybackHistory(1L, "a", 0)!!
        assertEquals(30_000L, replay.positionMs)
        assertFalse("Replaying the same episode must start a new incomplete history", replay.completed)
        assertNotEquals("Replay needs a new identity so stale completed-session snapshots remain suppressed",
            completedMediaId, onMain { vm.player.currentMediaItem!!.mediaId })
    }

    private suspend fun load(videoId: Long = 1L, episode: Int = 0) {
        intent(PlayerContract.UiIntent.Load(videoId, "a", episode))
        awaitPrepared(videoId, "a", episode)
    }

    private suspend fun awaitPrepared(videoId: Long, source: String, episode: Int) {
        await {
            onMain {
                val state = vm.uiState.value
                state.videoId == videoId && state.selectedSourceKey == source &&
                    state.selectedEpisodeIndex == episode && !state.isPreparing &&
                    vm.player.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("u") == origin(videoId, source, episode) &&
                    vm.player.playbackState == Player.STATE_READY
            }
        }
        onMain { vm.player.pause() }
    }

    private suspend fun assertPlayingIdentity(videoId: Long, source: String, episode: Int) = onMain {
        assertEquals(videoId, vm.uiState.value.videoId)
        assertEquals(source, vm.uiState.value.selectedSourceKey)
        assertEquals(episode, vm.uiState.value.selectedEpisodeIndex)
        assertEquals(PlayerContract.PresentedEpisode(source, episode), vm.uiState.value.presentedEpisode)
        assertEquals(origin(videoId, source, episode), vm.uiState.value.currentEpisode?.url)
        assertEquals(origin(videoId, source, episode), vm.player.currentMediaItem?.localConfiguration?.uri?.getQueryParameter("u"))
        assertEquals(origin(videoId, source, episode), ingest.activeRoot())
    }

    private suspend fun seekPaused(positionMs: Long) = onMain {
        vm.player.pause()
        vm.player.seekTo(positionMs)
        assertEquals(positionMs, vm.player.currentPosition)
        assertTrue("Fixture must have a real HLS duration", vm.player.duration > positionMs)
    }

    private suspend fun seekMarkerPaused(positionMs: Long) {
        seekPaused(positionMs)
        await { onMain { vm.player.playbackState == Player.STATE_READY && !vm.uiState.value.isBuffering } }
    }

    private suspend fun startCasting() {
        intent(PlayerContract.UiIntent.SelectCastDevice("fixture-device"))
        withTimeout(TIMEOUT_MS) { vm.uiState.first { it.castState.isCasting } }
        // Drain the cast-start handler and its initial progress write before arming a write gate.
        settle()
    }

    private suspend fun intent(intent: PlayerContract.UiIntent) = onMain { vm.handleIntent(intent) }

    private suspend fun settle() {
        onMain { }
        delay(250)
        onMain { }
    }

    private suspend fun await(predicate: suspend () -> Boolean) = withTimeout(TIMEOUT_MS) {
        while (!predicate()) delay(20)
    }

    private suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main) { block() }

    /** A late external result can finish even if its request was cancelled. */
    private class Gate {
        private val entered = CompletableDeferred<Unit>()
        private val released = CompletableDeferred<Unit>()
        private val returned = CompletableDeferred<Unit>()

        suspend fun hold() = withContext(NonCancellable) {
            entered.complete(Unit)
            try {
                released.await()
            } finally {
                returned.complete(Unit)
            }
        }

        suspend fun awaitEntered() = withTimeout(TIMEOUT_MS) { entered.await() }
        suspend fun awaitReturned() = withTimeout(TIMEOUT_MS) { returned.await() }
        fun release() { released.complete(Unit) }
    }

    /** Room remains real; only method arrival/return is controlled. */
    private class GatedBizPort(
        private val history: PlaybackHistoryDao,
        private val downloadById: suspend (Long) -> DownloadTask?
    ) : PlayerBizPort {
        private val loads = ConcurrentHashMap<Long, Gate>()
        private val resumes = ConcurrentHashMap<String, Gate>()
        private val gates = mutableListOf<Gate>()
        private val writeLock = Any()
        private var nextWriteGate: Gate? = null
        private var nextWrite: CompletableDeferred<Unit>? = null
        private var completion: CompletableDeferred<Unit>? = null
        val activeWrites = AtomicInteger()

        fun gateLoad(id: Long) = Gate().also { loads[id] = it; gates += it }
        fun gateResume(id: Long, source: String, episode: Int) = Gate().also {
            resumes["$id:$source:$episode"] = it
            gates += it
        }
        fun gateNextWrite() = Gate().also {
            synchronized(writeLock) { nextWriteGate = it }
            gates += it
        }
        fun observeNextWrite() = CompletableDeferred<Unit>().also { synchronized(writeLock) { nextWrite = it } }
        fun observeCompletion() = CompletableDeferred<Unit>().also { synchronized(writeLock) { completion = it } }
        fun releaseGates() = gates.forEach { it.release() }

        override suspend fun loadVideo(videoId: Long): Result<Video> {
            loads.remove(videoId)?.hold()
            return Result.success(video(videoId))
        }

        override suspend fun loadDownload(taskId: Long): DownloadTask? = downloadById(taskId)

        override suspend fun loadSavedProgress(videoId: Long, sourceKey: String, episodeIndex: Int): PlaybackProgress? {
            resumes.remove("$videoId:$sourceKey:$episodeIndex")?.hold()
            return history.getPlaybackHistory(videoId, sourceKey, episodeIndex)?.let {
                PlaybackProgress(it.positionMs, it.durationMs)
            }
        }

        override suspend fun saveProgress(
            videoId: Long, videoName: String, videoPic: String, sourceKey: String,
            episodeIndex: Int, episodeTitle: String, positionMs: Long, durationMs: Long, originalPositionMs: Long?
        ) {
            val (gate, observer) = synchronized(writeLock) {
                (nextWriteGate to nextWrite).also { nextWriteGate = null; nextWrite = null }
            }
            activeWrites.incrementAndGet()
            try {
                gate?.hold()
                history.insert(PlaybackHistoryEntity(
                    videoId = videoId, videoName = videoName, videoPic = videoPic,
                    sourceKey = sourceKey, episodeIndex = episodeIndex, episodeTitle = episodeTitle,
                    positionMs = positionMs, durationMs = durationMs, updatedAt = System.currentTimeMillis(), completed = false
                ))
                observer?.complete(Unit)
            } finally {
                activeWrites.decrementAndGet()
            }
        }

        override suspend fun markProgressCompleted(videoId: Long, sourceKey: String, episodeIndex: Int) {
            activeWrites.incrementAndGet()
            try {
                history.markCompleted(videoId, sourceKey, episodeIndex, System.currentTimeMillis())
                synchronized(writeLock) { completion?.complete(Unit) }
            } finally {
                activeWrites.decrementAndGet()
            }
        }

        override suspend fun loadPlayerSettings() = PlayerSettings(autoPlayNextEnabled = false)
        override suspend fun savePlayerSettings(settings: PlayerSettings) = Unit
    }

    private class FixtureCastController : CastController {
        override val state = MutableStateFlow(CastState())
        val commits = MutableStateFlow(0)
        private val transport = Mutex()
        var nextCommit: Gate? = null
        var rejectNext = false
        val rejected = CompletableDeferred<Unit>()
        val seekQueued = CompletableDeferred<Unit>()
        val seekReturned = CompletableDeferred<Unit>()
        override suspend fun startDiscovery(timeoutMs: Long) = Unit
        override suspend fun cast(deviceId: String, media: CastMedia): Result<Unit> = transport.withLock {
            withContext(NonCancellable) {
                nextCommit.also { nextCommit = null }?.hold()
                if (rejectNext) {
                    rejectNext = false
                    rejected.complete(Unit)
                    return@withContext Result.failure(IllegalStateException("Fixture TV rejected URI"))
                }
                state.value = state.value.copy(
                    connectedDevice = CastDevice(deviceId, "Fixture TV"),
                    isCasting = true, isPlaying = media.playWhenReady,
                    currentPositionMs = media.positionMs, durationMs = media.durationMs,
                    currentMediaTitle = media.title, currentMediaSubtitle = media.subtitle, mediaSessionId = media.sessionId
                )
                commits.value += 1
                Result.success(Unit)
            }
        }
        fun setPosition(positionMs: Long, durationMs: Long) {
            state.value = state.value.copy(currentPositionMs = positionMs, durationMs = durationMs)
        }
        override suspend fun refreshPlaybackPosition() = Result.success(Unit)
        override suspend fun play() = Result.success(Unit)
        override suspend fun pause() = Result.success(Unit)
        override suspend fun seekTo(positionMs: Long) = seek(positionMs, expected = null, qualified = false)
        override suspend fun seekTo(positionMs: Long, expectedSession: CastSessionId?) =
            seek(positionMs, expectedSession, qualified = true)

        private suspend fun seek(positionMs: Long, expected: CastSessionId?, qualified: Boolean): Result<Unit> {
            seekQueued.complete(Unit)
            try {
                return transport.withLock {
                    if (qualified && state.value.mediaSessionId !== expected) {
                        Result.failure(IllegalStateException("Fixture session changed"))
                    } else {
                        setPosition(positionMs, state.value.durationMs)
                        Result.success(Unit)
                    }
                }
            } finally {
                seekReturned.complete(Unit)
            }
        }
        override suspend fun stopCasting(): Result<Long?> {
            val position = state.value.currentPositionMs
            state.value = CastState()
            return Result.success(position)
        }
        override fun release() { state.value = CastState() }
    }

    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val root = File(base.cacheDir, "player-switching-${UUID.randomUUID()}").also { check(it.mkdirs()) }
        private val preferences = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = File(root, "cache").also { it.mkdirs() }
        override fun getNoBackupFilesDir(): File = File(root, "no-backup").also { it.mkdirs() }
        override fun getFilesDir(): File = File(root, "files").also { it.mkdirs() }
        @Synchronized
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolatedName = "${root.name}_$name"
            preferences += isolatedName
            return baseContext.getSharedPreferences(isolatedName, mode)
        }
        fun cleanUp() {
            preferences.forEach { baseContext.deleteSharedPreferences(it) }
            check(root.deleteRecursively())
        }
    }

    private companion object {
        const val TIMEOUT_MS = 15_000L
        fun origin(id: Long, source: String, episode: Int) = "https://switching.invalid/$id/$source/$episode/index.m3u8"
        fun video(id: Long) = Video(
            id = id, name = "Video $id", pic = "", picThumb = null, actor = null, director = null,
            content = null, area = null, year = null, typeId = null, typeName = null,
            playFrom = "a\$\$\$b\$\$\$c",
            playUrl = listOf("a", "b", "c").joinToString("\$\$\$") { source ->
                (0..2).joinToString("#") { episode -> "Episode $episode\$${origin(id, source, episode)}" }
            }, total = 3
        )

        // 48 AAC-LC ADTS frames at 48 kHz = 1.024 seconds of silence per segment.
        // Generated locally with ffmpeg; keep the first 48 complete frames (28 + 47 * 11 bytes).
        // Actual decodable audio gives ExoPlayer a real clock.
        val SILENT_AAC: ByteArray = Base64.decode(
            "//FMQAOf/N4CAExhdmM2My4yNC4xMDAAAABADv/xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgB//xTEABf/wAACAH//FMQAF//AAAIAf/8UxAAX/8AAAgBw==",
            Base64.DEFAULT
        ).copyOf(545)
        val PLAYLIST = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n")
            repeat(120) { append("#EXTINF:1.024,\n$it.aac\n") }
            append("#EXT-X-ENDLIST\n")
        }
        // This fixture has a real audio clock but no video Surface. Separate renditions
        // use the supported non-video-inspection path rather than waiting for a video frame.
        val AUDIO_MASTER = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="audio",NAME="Audio",DEFAULT=YES,AUTOSELECT=YES,URI="audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=64000,CODECS="mp4a.40.2",AUDIO="audio"
            media.m3u8
        """.trimIndent()
    }
}
