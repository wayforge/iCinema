package com.icinema.pages.player

import com.icinema.data.network.NetworkStatus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.cast.CastState
import com.icinema.cast.CastOverlayViewModel
import com.icinema.data.local.AppDatabase
import com.icinema.data.local.PlaybackMarkerStore
import com.icinema.pages.player.core.ad.AdRecognitionService
import com.icinema.pages.player.core.hls.HlsPlaybackInspection
import com.icinema.data.local.dao.DownloadTaskDao
import com.icinema.data.local.entity.DownloadTaskEntity
import com.icinema.data.network.ResourceUrlResolver
import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.Video
import com.icinema.domain.model.WatchHistoryItem
import com.icinema.pages.detail.DetailBizPort
import com.icinema.pages.detail.DetailContract
import com.icinema.pages.detail.DetailReducer
import com.icinema.pages.detail.DetailViewModel
import com.icinema.pages.download.EpisodeDownloadManager
import com.icinema.pages.player.core.PlaybackCacheManager
import com.icinema.pages.player.core.PlaybackMediaSourceFactory
import com.icinema.pages.player.core.PlayerPreloadCoordinator
import com.icinema.pages.player.core.PlaybackSessionCoordinator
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Tests real download records and shared-cache delivery, not calls to a mocked manager. */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class PlaybackDownloadIsolationTest {
    private lateinit var context: IsolatedContext
    private lateinit var database: AppDatabase
    private lateinit var dao: DownloadTaskDao
    private lateinit var cache: HlsPersistentCache
    private lateinit var ingest: HlsIngestEngine
    private lateinit var gateway: HlsPlaybackGateway
    private lateinit var rules: HlsAdRuleStore
    private lateinit var sessions: PlaybackSessionCoordinator
    private lateinit var downloads: EpisodeDownloadManager
    private lateinit var upstream: OkHttpClient
    private lateinit var localHttp: OkHttpClient
    private lateinit var fixture: HlsFixture
    private val online = MutableStateFlow(true)
    private val network = NetworkStatus(online)
    private val stores = mutableListOf<ViewModelStore>()
    private val cast = RecordingCastController()
    private val video = Video(
        id = 42L,
        name = "Playback isolation fixture",
        pic = "",
        picThumb = null,
        actor = null,
        director = null,
        content = null,
        area = null,
        year = null,
        typeId = null,
        typeName = null,
        playFrom = SOURCE_KEY,
        playUrl = "Episode 1\$$ORIGIN",
        total = 1
    )

    @Before
    fun setUp() {
        // The test runs under the target UID; isolate all writes below a unique test directory.
        context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        dao = database.downloadTaskDao()
        fixture = HlsFixture()
        upstream = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .addInterceptor(fixture)
            .build()
        localHttp = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .callTimeout(5, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                check(chain.request().url.host == "127.0.0.1") { "Only loopback is allowed" }
                chain.proceed(chain.request())
            }
            .build()
        val cacheManager = PlaybackCacheManager(context)
        cache = HlsPersistentCache(cacheManager)
        val rewriter = HlsManifestRewriter()
        rules = HlsAdRuleStore(context, Gson())
        ingest = HlsIngestEngine(upstream, cache, rewriter, rules, network, AdRecognitionService(rules, cache))
        val proxy = HlsDeliveryProxy(upstream, rewriter, cache, rules, ingest, network)
        gateway = HlsPlaybackGateway(proxy, ingest, rules)
        sessions = PlaybackSessionCoordinator(gateway, cast)
        downloads = EpisodeDownloadManager(upstream, cache, cacheManager, rewriter, dao, network, AdRecognitionService(rules, cache))
    }

    @After
    fun tearDown() = runBlocking {
        if (!::ingest.isInitialized) {
            if (::database.isInitialized) database.close()
            if (::context.isInitialized) context.cleanUp()
            return@runBlocking
        }
        // Clear lifecycle owners on Main, even after an assertion fails.
        withContext(Dispatchers.Main) {
            stores.forEach { it.clear() }
            stores.clear()
        }
        ingest.cancelSession()
        fixture.releaseFirstSegment.countDown()
        fixture.releaseSecondSegment.countDown()
        // Workers own IO scopes. Let actual downloads settle before closing their Room DB.
        withTimeout(TIMEOUT_MS) {
            while (fixture.activeRequests.get() != 0 || dao.getAll().any {
                    it.status == DownloadTask.STATUS_QUEUED || it.status == DownloadTask.STATUS_RUNNING
                }) {
                delay(25)
            }
        }
        // Terminal updates precede the worker's final DAO read/cache accounting.
        delay(250)
        upstream.dispatcher.cancelAll()
        upstream.connectionPool.evictAll()
        localHttp.dispatcher.cancelAll()
        localHttp.connectionPool.evictAll()
        database.close()
        context.cleanUp()
    }

    @Test
    fun filteredEpisodesKeepTheirSavedIdentityAndAdjacentPlayback() = runBlocking {
        val series = video.copy(playUrl = "网页\$https://fixture.invalid/play.html#第一集\$$ORIGIN#网页\$https://fixture.invalid/other.html#第二集\$$ORIGIN")
        val player = createPlayer(series)
        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, SOURCE_KEY, 3)) }
        withTimeout(TIMEOUT_MS) { player.uiState.first { it.currentEpisode?.index == 3 } }
        assertEquals("第二集", player.uiState.value.currentEpisode?.title)
        assertEquals(false, player.uiState.value.canPlayNext)
        onMain { player.handleIntent(PlayerContract.UiIntent.PlayPrevious) }
        withTimeout(TIMEOUT_MS) { player.uiState.first { it.currentEpisode?.index == 1 } }
        assertTrue(player.uiState.value.canPlayNext)
        onMain { player.handleIntent(PlayerContract.UiIntent.PlayNext) }
        withTimeout(TIMEOUT_MS) { player.uiState.first { it.currentEpisode?.index == 3 } }
        assertTrue(dao.getAll().isEmpty())
    }

    @Test
    fun completedHistorySkipsUnsupportedEntriesWithoutChangingDownloadIdentity() = runBlocking {
        val series = video.copy(playUrl = "网页\$https://fixture.invalid/play.html#第一集\$$ORIGIN#网页\$https://fixture.invalid/other.html#第二集\$$ORIGIN")
        val biz = FixtureDetailBizPort(series)
        biz.latest = WatchHistoryItem(1, video.id, video.name, "", SOURCE_KEY, 1,
            "第一集", 60_000, 60_000, 100, true)
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        assertEquals(3, detail.uiState.value.selectedEpisode)
        onMain { detail.handleIntent(DetailContract.UiIntent.DownloadEpisode(3)) }
        val task = awaitTerminalTask()
        assertEquals(3, task.episodeIndex)
        assertEquals("第二集", task.episodeTitle)
    }

    @Test
    fun playerReportsPreparationWhileWaitingForTheFirstSegment() = runBlocking {
        fixture.holdFirstSegment = true
        val player = createPlayer()
        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, SOURCE_KEY, 0)) }
        assertTrue(fixture.firstSegmentRequested.await(5, TimeUnit.SECONDS))
        assertTrue("Waiting for the gateway must be visible to the player UI", player.uiState.value.isPreparing)
        fixture.releaseFirstSegment.countDown()
        withTimeout(TIMEOUT_MS) {
            while (onMain { player.player.currentMediaItem } == null) delay(25)
        }
        assertEquals(false, player.uiState.value.isPreparing)
    }

    @Test
    fun stoppingCastKeepsTheLocalPlayersIngestUntilThatPlayerLeaves() = runBlocking {
        val player = createPlayer()
        loadPlayer(player)
        onMain { player.handleIntent(PlayerContract.UiIntent.SelectCastDevice("fixture-device")) }
        withTimeout(TIMEOUT_MS) { cast.state.first { it.isCasting } }
        val playerStore = stores.first()
        val overlay = onMain { own(CastOverlayViewModel(cast, gateway)) }
        onMain { overlay.stopCasting() }
        withTimeout(TIMEOUT_MS) { cast.state.first { !it.isCasting } }
        delay(150)
        assertEquals("An open local player must keep its session", ORIGIN, ingest.activeRoot())
        onMain { playerStore.clear() }
        assertEquals(null, ingest.activeRoot())
    }

    @Test
    fun openingAndDismissingDetailCastPickerNeverPreparesMedia() = runBlocking {
        val detail = createDetail()
        loadDetail(detail)
        onMain { detail.handleIntent(DetailContract.UiIntent.OpenCastFlow(SOURCE_KEY, 0)) }
        delay(500)
        assertEquals("Opening a menu must not prepare media", 0, fixture.totalRequests.get())
        onMain { detail.handleIntent(DetailContract.UiIntent.DismissCastFlow) }
        assertEquals(null, ingest.activeRoot())
        assertTrue(dao.getAll().isEmpty())
    }

    @Test
    fun castKeepsIngestAfterPlayerExitAndOverlayStopReleasesIt() = runBlocking {
        val player = createPlayer()
        loadPlayer(player)
        onMain { player.handleIntent(PlayerContract.UiIntent.SelectCastDevice("fixture-device")) }
        withTimeout(TIMEOUT_MS) { cast.state.first { it.isCasting } }
        onMain { stores.last().clear() }
        assertEquals("Casting must retain the episode after player exit", ORIGIN, ingest.activeRoot())

        val overlay = onMain { own(CastOverlayViewModel(cast, gateway)) }
        onMain { overlay.stopCasting() }
        withTimeout(TIMEOUT_MS) { cast.state.first { !it.isCasting } }
        delay(150)
        assertEquals("The last playback owner must release ingest after casting stops", null, ingest.activeRoot())
    }

    @Test
    fun leavingThePlayerWhileCastConnectsDoesNotLeaveAnOrphanedIngest() = runBlocking {
        cast.connectionGate = CompletableDeferred()
        val player = createPlayer()
        loadPlayer(player)
        onMain { player.handleIntent(PlayerContract.UiIntent.SelectCastDevice("fixture-device")) }
        withTimeout(TIMEOUT_MS) { cast.state.first { it.isConnecting } }
        onMain { stores.last().clear() }
        withTimeout(TIMEOUT_MS) { cast.state.first { !it.isConnecting } }
        delay(150)
        assertEquals("A cancelled connection must release ingest after its player leaves", null, ingest.activeRoot())
    }

    @Test
    fun returningFromPlaybackRefreshesDetailSelectionWithoutReloadingVideo() = runBlocking {
        val series = video.copy(
            playFrom = "first\$\$\$second",
            playUrl = "Episode 1\$$ORIGIN\$\$\$Episode 1\$$ORIGIN#Episode 2\$$ORIGIN#Episode 3\$$ORIGIN"
        )
        val biz = FixtureDetailBizPort(series)
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        assertEquals("first", detail.uiState.value.selectedPlaySource)
        biz.latest = WatchHistoryItem(1, video.id, video.name, "", "second", 2,
            "Episode 3", 30_000, 60_000, 100, false)

        onMain { detail.handleIntent(DetailContract.UiIntent.RefreshPlayback) }
        // Flush the VM's Main dispatcher work without depending on a state that is currently missing.
        onMain { }
        assertEquals("second", detail.uiState.value.selectedPlaySource)
        assertEquals(2, detail.uiState.value.selectedEpisode)
        assertTrue(detail.uiState.value.hasPlaybackHistory)
        assertEquals(30_000L, detail.uiState.value.playbackHistory?.positionMs)
        assertEquals(false, detail.uiState.value.playbackHistory?.completed)
        assertEquals("Refreshing resume state must not fetch video metadata", 1, biz.videoLoads)
    }

    @Test
    fun moreActionsKeepCapturedSourceWithoutChangingSelectionOrTv() = runBlocking {
        val series = video.copy(playFrom = "first\$\$\$second",
            playUrl = "First\$$ORIGIN\$\$\$Second\$$ORIGIN")
        val detail = onMain { own(DetailViewModel(FixtureDetailBizPort(series), DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        onMain { detail.handleIntent(DetailContract.UiIntent.OpenCastFlow("second", 0, video.id)) }
        assertEquals("first", detail.uiState.value.selectedPlaySource)
        assertEquals(null, cast.media.value)
        onMain { detail.handleIntent(DetailContract.UiIntent.DismissCastFlow) }
        onMain { detail.handleIntent(DetailContract.UiIntent.DownloadEpisode(0, "second", video.id)) }
        assertEquals("second", awaitTerminalTask().sourceKey)
        assertEquals("first", detail.uiState.value.selectedPlaySource)
        assertEquals(null, cast.media.value)
    }

    @Test
    fun batchRejectsStaleSnapshotsAndTracksCompletionRepairAndDeletion() = runBlocking {
        val series = video.copy(playFrom = "first\$\$\$second",
            playUrl = "First\$$ORIGIN\$\$\$Second\$$ORIGIN")
        val detail = onMain { own(DetailViewModel(FixtureDetailBizPort(series), DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        val first = series.playSources[0].episodes
        val second = series.playSources[1].episodes
        onMain {
            detail.handleIntent(DetailContract.UiIntent.SelectPlaySource("second"))
            for (intent in listOf(
                DetailContract.UiIntent.DownloadEpisodes(video.id, "first", first),
                DetailContract.UiIntent.DownloadEpisodes(43, "second", second),
                DetailContract.UiIntent.DownloadEpisodes(video.id, "second", listOf(second.single().copy(url = "$ORIGIN?stale=1"))),
                DetailContract.UiIntent.DownloadEpisodes(video.id, "second", listOf(second.single().copy(isHls = false))),
                DetailContract.UiIntent.DownloadEpisodes(video.id, "second", emptyList())
            )) detail.handleIntent(intent)
            assertFalse(detail.uiState.value.isBatchSubmitting)
        }
        assertTrue(dao.getAll().isEmpty())
        onMain {
            val intent = DetailContract.UiIntent.DownloadEpisodes(video.id, "second", second)
            detail.handleIntent(intent)
            detail.handleIntent(intent)
        }
        val completed = awaitTerminalTask()
        assertEquals(DownloadTask.STATUS_COMPLETED, completed.status)
        assertEquals("second", completed.sourceKey)
        withTimeout(TIMEOUT_MS) { detail.uiState.first { state ->
            !state.isBatchSubmitting && state.downloadTasks.singleOrNull()?.isFullyDownloaded == true
        } }
        assertEquals("second", detail.uiState.value.selectedPlaySource)
        assertEquals(0, detail.uiState.value.selectedEpisode)
        assertNull(cast.media.value)
        assertNull(ingest.activeRoot())
        val requests = fixture.totalRequests.get()
        onMain { detail.handleIntent(DetailContract.UiIntent.DownloadEpisodes(video.id, "second", second)) }
        withTimeout(TIMEOUT_MS) { detail.uiState.first { !it.isBatchSubmitting } }
        assertEquals(requests, fixture.totalRequests.get())
        onMain {
            detail.handleIntent(DetailContract.UiIntent.ClearVideo)
            detail.handleIntent(DetailContract.UiIntent.LoadVideo(video.id))
        }
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.video != null } }
        assertTrue("Recreating detail must retain completed downloads without a new Room emission",
            detail.uiState.value.downloadTasks.single().isFullyDownloaded)
        downloads.markOfflineCopyMissing(completed.id)
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.downloadTasks.singleOrNull()?.needsRepair == true } }
        downloads.deleteTask(completed.id)
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.downloadTasks.isEmpty() } }
        Unit
    }

    @Test
    fun dismissDuringPreparationDiscardsDelayedCastResult() = runBlocking {
        fixture.holdFirstSegment = true
        val detail = createDetail()
        loadDetail(detail)
        onMain {
            detail.handleIntent(DetailContract.UiIntent.OpenCastFlow(SOURCE_KEY, 0))
            detail.handleIntent(DetailContract.UiIntent.SelectCastDevice("fixture-device"))
        }
        assertTrue(fixture.firstSegmentRequested.await(5, TimeUnit.SECONDS))
        onMain { detail.handleIntent(DetailContract.UiIntent.DismissCastFlow) }
        fixture.releaseFirstSegment.countDown()
        delay(500)
        assertEquals(null, cast.media.value)
        assertEquals(false, detail.uiState.value.isCastSheetVisible)
        assertTrue(dao.getAll().isEmpty())
    }

    @Test
    fun openingAnotherEpisodeMenuDoesNotReplaceAnActivePlayerSession() = runBlocking {
        val player = createPlayer()
        loadPlayer(player)
        val other = video.copy(playFrom = "other", playUrl = "Other\$https://fixture.invalid/not-started.m3u8")
        val detail = onMain { own(DetailViewModel(FixtureDetailBizPort(other), DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        onMain { detail.handleIntent(DetailContract.UiIntent.OpenCastFlow("other", 0, video.id)) }
        delay(100)
        assertEquals(ORIGIN, ingest.activeRoot())
        assertEquals(0, fixture.unexpectedRequests.get())
        onMain { detail.handleIntent(DetailContract.UiIntent.DismissCastFlow) }
        assertEquals(ORIGIN, ingest.activeRoot())
    }

    @Test
    fun changingVideoDuringPreparationDiscardsDelayedCastResult() = runBlocking {
        fixture.holdFirstSegment = true
        val next = video.copy(id = 43)
        val biz = object : DetailBizPort by FixtureDetailBizPort(video) {
            override suspend fun loadVideo(videoId: Long) = Result.success(if (videoId == video.id) video else next)
        }
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        onMain {
            detail.handleIntent(DetailContract.UiIntent.OpenCastFlow(SOURCE_KEY, 0))
            detail.handleIntent(DetailContract.UiIntent.SelectCastDevice("fixture-device"))
        }
        assertTrue(fixture.firstSegmentRequested.await(5, TimeUnit.SECONDS))
        onMain { detail.handleIntent(DetailContract.UiIntent.LoadVideo(next.id)) }
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.video?.id == next.id } }
        fixture.releaseFirstSegment.countDown()
        delay(200)
        assertEquals(null, cast.media.value)
        assertEquals(null, detail.uiState.value.pendingCastTarget)
        onMain { detail.handleIntent(DetailContract.UiIntent.DownloadEpisode(0, SOURCE_KEY, video.id)) }
        delay(100)
        assertTrue(dao.getAll().isEmpty())
    }

    @Test
    fun completedFiftiethEpisodeUsesNextRealEpisodeButRetainsHistoryPresentation() = runBlocking {
        val series = video.copy(playUrl = (0 until 100).joinToString("#") { "第${it + 1}集\$$ORIGIN" })
        val biz = FixtureDetailBizPort(series)
        biz.latest = WatchHistoryItem(1, video.id, video.name, "", SOURCE_KEY, 49,
            "第50集", 925_000, 925_000, 100, true)
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        assertEquals(50, detail.uiState.value.selectedEpisode)
        assertEquals(49, detail.uiState.value.playbackHistory?.episodeIndex)
        assertEquals(true, detail.uiState.value.playbackHistory?.completed)
        biz.latest = biz.latest?.copy(completed = false)
        onMain { detail.handleIntent(DetailContract.UiIntent.RefreshPlayback) }
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.selectedEpisode == 49 } }
        assertEquals(925_000L, detail.uiState.value.playbackHistory?.positionMs)
    }

    @Test
    fun freshDetailRestoresHistoryThatWasMissingFromCachedMetadata() = runBlocking {
        val fresh = video.copy(playUrl = "Episode 1\$$ORIGIN#Episode 2\$$ORIGIN")
        val biz = FixtureDetailBizPort(fresh).apply {
            cached = video
            latest = WatchHistoryItem(1, video.id, video.name, "", SOURCE_KEY, 1,
                "Episode 2", 7_000, 12_000, 58, false)
        }
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        val loaded = withTimeout(TIMEOUT_MS) { detail.uiState.first { it.video == fresh && !it.showingSavedDetails } }
        assertEquals(1, loaded.selectedEpisode)
        assertFalse(loaded.restoredByFallback)
    }

    @Test
    fun successfulCastKeepsItsOwnAdSkipIdentityAfterMenuCloses() = runBlocking {
        val series = video.copy(playUrl = "Local\$https://fixture.invalid/local.m3u8#Television\$$ORIGIN")
        val detail = onMain { own(DetailViewModel(FixtureDetailBizPort(series), DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        onMain {
            detail.handleIntent(DetailContract.UiIntent.OpenCastFlow(SOURCE_KEY, 1, video.id))
            detail.handleIntent(DetailContract.UiIntent.SelectCastDevice("fixture-device"))
        }
        withTimeout(TIMEOUT_MS) { detail.uiState.first { !it.isCastSheetVisible && it.castState.isCasting } }
        assertEquals(0, detail.uiState.value.selectedEpisode)
        assertEquals(null, detail.uiState.value.pendingCastTarget)
        withContext(Dispatchers.IO) {
            gateway.markCurrentSegmentAsAd(ORIGIN, 0, video.name, "Television").getOrThrow()
        }
        withTimeout(TIMEOUT_MS) { cast.seekPosition.first { it == 4_000L } }
        // Opening another menu must not move the ad-skip identity off the television episode.
        onMain { detail.handleIntent(DetailContract.UiIntent.OpenCastFlow(SOURCE_KEY, 0, video.id)) }
        assertEquals(0, detail.uiState.value.selectedEpisode)
        assertEquals("${video.name} - Television", cast.media.value?.title)
        assertTrue(dao.getAll().isEmpty())
    }

    @Test
    fun completedFinalEpisodeStaysFinalAndExposesRealCompletion() = runBlocking {
        val biz = FixtureDetailBizPort(video)
        biz.latest = WatchHistoryItem(1, video.id, video.name, "", SOURCE_KEY, 0,
            "Episode 1", 12_000, 12_000, 100, true)
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        assertEquals(0, detail.uiState.value.selectedEpisode)
        assertEquals(true, detail.uiState.value.playbackHistory?.completed)
        assertEquals(12_000L, detail.uiState.value.playbackHistory?.positionMs)
    }

    @Test
    fun cachedPlaybackAppliesFingerprintRulesLearnedFromAnotherPlaylist() = runBlocking {
        withContext(Dispatchers.IO) {
            upstream.newCall(Request.Builder().url(ORIGIN).build()).execute().use {
                cache.writeText(ORIGIN, "application/vnd.apple.mpegurl", it.body!!.string())
            }
            (1..3).forEach { index ->
                cache.write(segmentUrl(index), "video/mp2t") { it.write(HlsFixture.segmentBytes(index)) }
            }
            rules.upsertMarkedSegment(
                playlistUrl = "https://fixture.invalid/another/index.m3u8",
                segmentUrl = "https://fixture.invalid/another/ad.ts",
                durationSeconds = 4.0,
                contentFingerprint = cache.contentFingerprint(segmentUrl(1))!!,
                videoTitle = "Another video",
                episodeTitle = "Another episode"
            )
        }

        val prepared = withContext(Dispatchers.IO) {
            gateway.prepare(ORIGIN, com.icinema.pages.player.core.hls.HlsProxyTarget.Loopback).getOrThrow()
        }
        val manifest = withContext(Dispatchers.IO) {
            localHttp.newCall(Request.Builder().url(prepared.playbackUrl).build()).execute().use {
                assertEquals(200, it.code)
                it.body!!.string()
            }
        }
        assertEquals("Cached ads must be excluded before the playback timeline is frozen", 2,
            manifest.lineSequence().count { it.startsWith("#EXTINF:") })
        assertEquals(1, prepared.progress.adSegmentsDropped)
        assertTrue("Replaying cached content must not create a download", dao.getAll().isEmpty())
    }

    @Test
    fun ordinaryPlaybackUsesTheCacheProxyWithoutCreatingADownloadTask() = runBlocking {
        val player = createPlayer()
        val playbackUrl = loadPlayer(player)

        assertCachedProxy(playbackUrl)
        assertTrue("Watching must not register an offline download", dao.getAll().isEmpty())
    }

    @Test
    fun detailCastMenuAndDeviceSelectionDoNotResumeAPausedDownload() = runBlocking {
        val pausedId = dao.insert(
            DownloadTaskEntity(
                videoId = video.id,
                videoName = video.name,
                episodeTitle = "Episode 1",
                sourceKey = SOURCE_KEY,
                sourceUrl = ORIGIN,
                status = DownloadTask.STATUS_PAUSED,
                progress = 33,
                totalSegments = 3,
                cachedSegments = 1,
                createdAt = 123L,
                updatedAt = 456L
            )
        )
        val paused = dao.getById(pausedId)
        val detail = createDetail()
        loadDetail(detail)

        onMain { detail.handleIntent(DetailContract.UiIntent.OpenCastFlow(SOURCE_KEY, 0)) }
        delay(500)
        assertEquals("Opening a menu must not prepare media", 0, fixture.totalRequests.get())
        assertEquals("Opening the cast picker must leave paused downloads untouched", paused, dao.getById(pausedId))

        onMain { detail.handleIntent(DetailContract.UiIntent.SelectCastDevice("fixture-device")) }
        val media = withTimeout(TIMEOUT_MS) { cast.media.first { it != null } }!!
        assertCachedProxy(media.url)
        assertEquals("Casting must not resume or rewrite an offline download", listOf(paused), dao.getAll())
    }

    @Test
    fun explicitDownloadEpisodeStillCreatesAndCompletesARealDownloadTask() = runBlocking {
        val detail = createDetail()
        loadDetail(detail)
        assertTrue(dao.getAll().isEmpty())

        onMain { detail.handleIntent(DetailContract.UiIntent.DownloadEpisode(0)) }
        val task = awaitTerminalTask()

        assertEquals(1, dao.getAll().size)
        assertEquals(video.id, task.videoId)
        assertEquals(SOURCE_KEY, task.sourceKey)
        assertEquals(ORIGIN, task.sourceUrl)
        assertEquals(DownloadTask.STATUS_COMPLETED, task.status)
        assertEquals(100, task.progress)
        assertEquals(3, task.totalSegments)
        assertEquals(3, task.cachedSegments)
        (1..3).forEach { assertTrue(cache.isCached(segmentUrl(it))) }
    }

    @Test
    fun downloadedEpisodeOpensOfflineWithoutLoadingCmsDetail() = runBlocking {
        val id = downloads.enqueue(video.id, video.name, "Saved episode", 14, SOURCE_KEY, ORIGIN).getOrThrow()
        assertEquals(DownloadTask.STATUS_COMPLETED, awaitTerminalTask().status)
        val task = downloads.tasks.first().single()
        val biz = FixturePlayerBizPort(video, task)
        online.value = false
        val player = createPlayer(biz = biz)

        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, SOURCE_KEY, 14, id)) }
        val playbackUrl = withTimeout(TIMEOUT_MS) {
            var url = onMain { player.player.currentMediaItem?.localConfiguration?.uri }
            while (url == null) {
                delay(25)
                url = onMain { player.player.currentMediaItem?.localConfiguration?.uri }
            }
            url.toString()
        }
        assertEquals(0, biz.videoLoads)
        assertEquals(14, player.uiState.value.currentEpisode?.index)
        assertCachedProxy(playbackUrl)
    }

    @Test
    fun completedDownloadIgnoresTheRefreshedOnlinePlaylist() = runBlocking {
        val id = downloads.enqueue(video.id, video.name, "Saved episode", 14, SOURCE_KEY, ORIGIN).getOrThrow()
        assertEquals(DownloadTask.STATUS_COMPLETED, awaitTerminalTask().status)
        val task = downloads.tasks.first().single()
        cache.writePlaybackManifest(ORIGIN, "application/vnd.apple.mpegurl", """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            renewed.ts
            #EXT-X-ENDLIST
        """.trimIndent(), refresh = true)
        fixture.totalRequests.set(0)
        val biz = FixturePlayerBizPort(video, task)
        val player = createPlayer(biz = biz)

        val resources = downloadedPlaylistResources(player, id)
        assertEquals((1..3).map(::segmentUrl), resources.map { it.queryParameter("u") })
        for (index in listOf(0, 2, 1)) {
            localHttp.newCall(Request.Builder().url(resources[index]).build()).execute().use {
                assertEquals(200, it.code)
                assertArrayEquals(HlsFixture.segmentBytes(index + 1), it.body!!.bytes())
            }
        }
        assertEquals(0, biz.videoLoads)
        assertEquals(0, fixture.totalRequests.get())
    }

    @Test
    fun aMissingDownloadedSegmentIsNeverFetchedByThePlayer() = runBlocking {
        val id = downloads.enqueue(video.id, video.name, "Saved episode", 14, SOURCE_KEY, ORIGIN).getOrThrow()
        assertEquals(DownloadTask.STATUS_COMPLETED, awaitTerminalTask().status)
        val task = downloads.tasks.first().single()
        cache.removeData(segmentUrl(3))
        fixture.totalRequests.set(0)
        val player = createPlayer(biz = FixturePlayerBizPort(video, task))

        val resources = downloadedPlaylistResources(player, id)
        localHttp.newCall(Request.Builder().url(resources.last()).build()).execute().use {
            assertEquals(503, it.code)
        }
        assertEquals(0, fixture.totalRequests.get())
    }

    @Test
    fun anUnreadableOfflineDownloadIsNoLongerListedAsCompleted() = runBlocking {
        val id = downloads.enqueue(video.id, video.name, "Saved episode", 14, SOURCE_KEY, ORIGIN).getOrThrow()
        assertEquals(DownloadTask.STATUS_COMPLETED, awaitTerminalTask().status)
        val task = downloads.tasks.first().single()
        cache.removeData(segmentUrl(1))
        fixture.totalRequests.set(0)
        val player = createPlayer(biz = FixturePlayerBizPort(video, task))

        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, SOURCE_KEY, 14, id)) }
        withTimeout(TIMEOUT_MS) { player.uiState.first { it.downloadNeedsRepair } }
        withTimeout(3_000) {
            downloads.tasks.first { tasks -> tasks.single().status != DownloadTask.STATUS_COMPLETED }
        }
        assertEquals("Detecting missing data may not start a download", 0, fixture.totalRequests.get())
    }

    private suspend fun downloadedPlaylistResources(player: PlayerViewModel, id: Long): List<okhttp3.HttpUrl> {
        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, SOURCE_KEY, 14, id)) }
        val playbackUrl = withTimeout(TIMEOUT_MS) {
            var url = onMain { player.player.currentMediaItem?.localConfiguration?.uri }
            while (url == null) {
                val error = player.uiState.value.error
                check(error == null) { "Could not open the downloaded episode: $error" }
                delay(25)
                url = onMain { player.player.currentMediaItem?.localConfiguration?.uri }
            }
            url.toString()
        }
        return localHttp.newCall(Request.Builder().url(playbackUrl).build()).execute().use {
            assertEquals(200, it.code)
            it.body!!.string().lineSequence().filter { line -> line.isNotBlank() && !line.startsWith("#") }
                .map { line -> line.toHttpUrl() }.toList()
        }
    }

    @Test
    fun disconnectingDuringDetailLoadDoesNotPlayADifferentCachedSource() = runBlocking {
        val requestedSource = "requested-source"
        val cmsStarted = CompletableDeferred<Unit>()
        val biz = object : PlayerBizPort by FixturePlayerBizPort(video) {
            override suspend fun loadVideo(videoId: Long): Result<Video> {
                cmsStarted.complete(Unit)
                awaitCancellation()
            }

            override suspend fun loadCachedVideo(videoId: Long): Video = video
        }
        val player = createPlayer(biz = biz)
        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, requestedSource, 0)) }
        withTimeout(TIMEOUT_MS) { cmsStarted.await() }
        online.value = false

        val state = withTimeout(TIMEOUT_MS) {
            player.uiState.first { !it.isLoading && (it.error != null || it.currentEpisode != null) }
        }
        assertEquals(requestedSource, state.selectedSourceKey)
        assertEquals(null, state.currentEpisode)
    }

    @Test
    fun detailRefreshesTheSavedSnapshotAfterReconnecting() = runBlocking {
        val biz = FixtureDetailBizPort(video).apply { cached = video.copy(name = "Saved title") }
        online.value = false
        val detail = onMain { own(DetailViewModel(biz, DetailReducer(), cast, gateway, downloads, sessions, network, markerStore())) }
        loadDetail(detail)
        assertEquals("Saved title", detail.uiState.value.video?.name)
        assertEquals(0, biz.videoLoads)
        online.value = true
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.video?.name == video.name && !it.showingSavedDetails } }
        assertEquals(1, biz.videoLoads)
    }

    @Test
    fun clearingThePlayerDoesNotPauseAnExplicitDownloadAlreadyInProgress() = runBlocking {
        fixture.holdSecondSegment = true
        val detail = createDetail()
        loadDetail(detail)
        onMain { detail.handleIntent(DetailContract.UiIntent.DownloadEpisode(0)) }
        withTimeout(TIMEOUT_MS) {
            dao.observeAll().first { tasks -> tasks.singleOrNull()?.status == DownloadTask.STATUS_RUNNING }
        }
        assertTrue("Fixture download did not reach its second segment", fixture.secondSegmentRequested.await(5, TimeUnit.SECONDS))
        val player = createPlayer()
        loadPlayer(player)

        onMain { stores.last().clear() }
        // pauseBySourceUrl runs asynchronously; keep the worker blocked while it can act.
        delay(500)
        val afterExit = dao.getBySourceUrl(ORIGIN)
        assertNotNull(afterExit)
        assertEquals("Leaving the player must not pause an explicit offline download", DownloadTask.STATUS_RUNNING, afterExit?.status)

        fixture.releaseSecondSegment.countDown()
        val completed = awaitTerminalTask()
        assertEquals(DownloadTask.STATUS_COMPLETED, completed.status)
        assertEquals(100, completed.progress)
        assertTrue("Download must continue past the blocked segment after player disposal", cache.isCached(segmentUrl(3)))
    }

    private suspend fun createPlayer(playerVideo: Video = video, biz: PlayerBizPort = FixturePlayerBizPort(playerVideo)): PlayerViewModel = onMain {
        own(
            PlayerViewModel(
                context = context,
                bizPort = biz,
                reducer = PlayerReducer(),
                playbackMediaSourceFactory = PlaybackMediaSourceFactory(context, ResourceDataSpecResolver(ResourceUrlResolver())),
                preloadCoordinator = PlayerPreloadCoordinator(gateway),
                playbackSessions = sessions,
                hlsPlaybackGateway = gateway,
                castController = cast,
                network = network,
                downloadManager = downloads,
                playbackInspection = HlsPlaybackInspection(ingest, AdRecognitionService(rules, cache), cache),
                markerStore = markerStore()
            )
        )
    }

    private suspend fun createDetail(): DetailViewModel = onMain {
        own(DetailViewModel(FixtureDetailBizPort(video), DetailReducer(), cast, gateway, downloads, sessions, network, markerStore()))
    }

    private fun markerStore() = PlaybackMarkerStore(context.getSharedPreferences("player_settings", Context.MODE_PRIVATE))

    private fun <T : ViewModel> own(viewModel: T): T {
        stores += ViewModelStore().also { it.put("fixture", viewModel) }
        return viewModel
    }

    private suspend fun loadPlayer(player: PlayerViewModel): String {
        onMain { player.handleIntent(PlayerContract.UiIntent.Load(video.id, SOURCE_KEY, 0)) }
        return withTimeout(TIMEOUT_MS) {
            var url: String? = null
            while (url == null) {
                url = onMain { player.player.currentMediaItem?.localConfiguration?.uri?.toString() }
                if (url == null) delay(25)
            }
            url
        }
    }

    private suspend fun loadDetail(detail: DetailViewModel) {
        onMain { detail.handleIntent(DetailContract.UiIntent.LoadVideo(video.id)) }
        withTimeout(TIMEOUT_MS) { detail.uiState.first { it.video != null } }
    }

    private suspend fun awaitTerminalTask(): DownloadTaskEntity = withTimeout(TIMEOUT_MS) {
        dao.observeAll().first { tasks ->
            tasks.singleOrNull()?.status in setOf(
                DownloadTask.STATUS_COMPLETED,
                DownloadTask.STATUS_FAILED,
                DownloadTask.STATUS_PAUSED,
                DownloadTask.STATUS_CANCELLED
            )
        }.single()
    }

    private suspend fun assertCachedProxy(playbackUrl: String) = withContext(Dispatchers.IO) {
        val proxyUrl = playbackUrl.toHttpUrl()
        assertTrue("Playback must use the real HLS proxy", proxyUrl.encodedPath.contains("hls"))
        assertTrue(cache.isCached(ORIGIN))
        assertTrue(cache.isCached(segmentUrl(1)))
        // A cast URL may advertise a LAN interface. Preserve its token but use loopback.
        val localUrl = proxyUrl.newBuilder().host("127.0.0.1").build()
        val manifest = localHttp.newCall(Request.Builder().url(localUrl).build()).execute().use {
            assertEquals(200, it.code)
            it.body!!.string()
        }
        assertTrue(manifest.startsWith("#EXTM3U"))
        val resourceUrl = manifest.lineSequence().first { it.isNotBlank() && !it.startsWith("#") }.toHttpUrl()
        assertEquals(proxyUrl.port, resourceUrl.port)
        assertTrue("Manifest must point at cached proxy resources", resourceUrl.encodedPath.contains("resource"))
        val bytes = localHttp.newCall(
            Request.Builder().url(resourceUrl.newBuilder().host("127.0.0.1").build()).build()
        ).execute().use {
            assertEquals(200, it.code)
            it.body!!.bytes()
        }
        assertArrayEquals(HlsFixture.segmentBytes(1), bytes)
        assertEquals("No upstream request may escape the fixture", 0, fixture.unexpectedRequests.get())
    }

    private suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main) { block() }

    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val root = File(base.cacheDir, "playback-download-isolation-${UUID.randomUUID()}").also { check(it.mkdirs()) }
        private val preferenceNames = mutableSetOf<String>()

        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = File(root, "cache").also { it.mkdirs() }
        override fun getNoBackupFilesDir(): File = File(root, "no-backup").also { it.mkdirs() }
        override fun getFilesDir(): File = File(root, "files").also { it.mkdirs() }

        @Synchronized
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolatedName = "${root.name}_$name"
            preferenceNames += isolatedName
            return baseContext.getSharedPreferences(isolatedName, mode)
        }

        fun cleanUp() {
            preferenceNames.forEach { baseContext.deleteSharedPreferences(it) }
            check(root.deleteRecursively()) { "Could not remove test-only cache directory" }
        }
    }

    private class HlsFixture : Interceptor {
        @Volatile var holdFirstSegment = false
        val firstSegmentRequested = CountDownLatch(1)
        val releaseFirstSegment = CountDownLatch(1)
        @Volatile var holdSecondSegment = false
        val secondSegmentRequested = CountDownLatch(1)
        val releaseSecondSegment = CountDownLatch(1)
        val activeRequests = AtomicInteger()
        val unexpectedRequests = AtomicInteger()
        val totalRequests = AtomicInteger()

        override fun intercept(chain: Interceptor.Chain): Response {
            totalRequests.incrementAndGet()
            activeRequests.incrementAndGet()
            try {
                val request = chain.request()
                val url = request.url
                val index = url.encodedPath.substringAfterLast('/').removeSuffix(".ts").toIntOrNull()
                if (url.host != "fixture.invalid" || (url.toString() != ORIGIN && index !in 1..3)) {
                    unexpectedRequests.incrementAndGet()
                    throw IOException("Unexpected fixture request: $url")
                }
                if (index == 2 && holdSecondSegment) {
                    secondSegmentRequested.countDown()
                    if (!releaseSecondSegment.await(15, TimeUnit.SECONDS)) throw IOException("Fixture gate timed out")
                }
                if (index == 1 && holdFirstSegment) {
                    firstSegmentRequested.countDown()
                    if (!releaseFirstSegment.await(15, TimeUnit.SECONDS)) throw IOException("Fixture gate timed out")
                }
                val contentType = if (index == null) "application/vnd.apple.mpegurl" else "video/mp2t"
                val body = if (index == null) PLAYLIST.toByteArray() else segmentBytes(index)
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            } finally {
                activeRequests.decrementAndGet()
            }
        }

        companion object {
            // Opaque TS bytes are enough to exercise cache delivery; decoding is not under test.
            fun segmentBytes(index: Int) = ByteArray(188 * 4) { offset ->
                if (offset % 188 == 0) 0x47.toByte() else index.toByte()
            }

            private val PLAYLIST = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:4
                #EXT-X-MEDIA-SEQUENCE:0
                #EXTINF:4.0,
                1.ts
                #EXTINF:4.0,
                2.ts
                #EXTINF:4.0,
                3.ts
                #EXT-X-ENDLIST
            """.trimIndent()
        }
    }

    private class FixturePlayerBizPort(private val video: Video, private val downloaded: DownloadTask? = null) : PlayerBizPort {
        var videoLoads = 0
        override suspend fun loadVideo(videoId: Long): Result<Video> {
            videoLoads++
            return Result.success(video)
        }
        override suspend fun loadDownload(taskId: Long): DownloadTask? = downloaded?.takeIf { it.id == taskId }
        override suspend fun loadSavedProgress(videoId: Long, sourceKey: String, episodeIndex: Int): PlaybackProgress? = null
        override suspend fun saveProgress(
            videoId: Long, videoName: String, videoPic: String, sourceKey: String,
            episodeIndex: Int, episodeTitle: String, positionMs: Long, durationMs: Long, originalPositionMs: Long?
        ) = Unit
        override suspend fun markProgressCompleted(videoId: Long, sourceKey: String, episodeIndex: Int) = Unit
        override suspend fun loadPlayerSettings() = PlayerSettings(autoPlayNextEnabled = false)
        override suspend fun savePlayerSettings(settings: PlayerSettings) = Unit
    }

    private class FixtureDetailBizPort(private val video: Video) : DetailBizPort {
        var latest: WatchHistoryItem? = null
        var cached: Video? = null
        var videoLoads = 0
        override suspend fun loadCachedVideo(videoId: Long): Video? = cached
        override suspend fun loadVideo(videoId: Long): Result<Video> {
            videoLoads++
            return Result.success(video)
        }
        override suspend fun loadLatestPlayback(videoId: Long): Result<WatchHistoryItem?> = Result.success(latest)
        override suspend fun isFavorite(videoId: Long) = Result.success(false)
        override suspend fun toggleFavorite(video: Video) = Result.success(true)
    }

    private class RecordingCastController : CastController {
        override val state = MutableStateFlow(CastState())
        val media = MutableStateFlow<CastMedia?>(null)
        val seekPosition = MutableStateFlow<Long?>(null)
        var connectionGate: CompletableDeferred<Unit>? = null
        override suspend fun startDiscovery(timeoutMs: Long) = Unit
        override suspend fun cast(deviceId: String, media: CastMedia): Result<Unit> {
            state.value = state.value.copy(isConnecting = true)
            try {
                connectionGate?.await()
                this.media.value = media
                state.value = state.value.copy(isCasting = true, isPlaying = true,
                    currentMediaTitle = media.title, currentMediaSubtitle = media.subtitle)
                return Result.success(Unit)
            } finally {
                state.value = state.value.copy(isConnecting = false)
            }
        }
        override suspend fun play() = Result.success(Unit)
        override suspend fun pause() = Result.success(Unit)
        override suspend fun seekTo(positionMs: Long): Result<Unit> {
            seekPosition.value = positionMs
            return Result.success(Unit)
        }
        override suspend fun refreshPlaybackPosition() = Result.success(Unit)
        override suspend fun stopCasting(): Result<Long?> {
            state.value = CastState()
            return Result.success(null)
        }
        override fun release() = Unit
    }

    private companion object {
        const val SOURCE_KEY = "fixture"
        const val ORIGIN = "https://fixture.invalid/episode/index.m3u8"
        const val TIMEOUT_MS = 10_000L
        fun segmentUrl(index: Int) = "https://fixture.invalid/episode/$index.ts"
    }
}
