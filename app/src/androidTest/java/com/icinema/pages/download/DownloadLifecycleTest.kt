package com.icinema.pages.download

import com.icinema.testNetworkStatus

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.icinema.data.local.AppDatabase
import com.icinema.data.local.dao.DownloadTaskDao
import com.icinema.data.local.entity.DownloadTaskEntity
import com.icinema.domain.model.DownloadTask
import com.icinema.pages.player.core.PlaybackCacheManager
import com.icinema.pages.player.core.hls.HlsAdRuleStore
import com.icinema.pages.player.core.hls.HlsManifestRewriter
import com.icinema.pages.player.core.hls.HlsPersistentCache
import java.io.File
import java.io.IOException
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real Room, cache files and OkHttp Calls, with all upstream traffic intercepted locally. */
@RunWith(AndroidJUnit4::class)
class DownloadLifecycleTest {
    private lateinit var context: IsolatedContext
    private lateinit var database: AppDatabase
    private lateinit var dao: DownloadTaskDao
    private lateinit var cacheManager: PlaybackCacheManager
    private lateinit var cache: HlsPersistentCache
    private lateinit var client: OkHttpClient
    private lateinit var fixture: HttpFixture
    private lateinit var downloads: EpisodeDownloadManager
    private val stores = mutableListOf<ViewModelStore>()

    @Before
    fun setUp() {
        context = IsolatedContext(InstrumentationRegistry.getInstrumentation().targetContext)
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        dao = database.downloadTaskDao()
        cacheManager = PlaybackCacheManager(context)
        cache = HlsPersistentCache(cacheManager)
        fixture = HttpFixture()
        client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).addInterceptor(fixture).build()
    }

    @After
    fun tearDown() = runBlocking {
        // Release even the deliberately slow cancellation unwind before disposing the test DB.
        fixture.gates.forEach { it.release.countDown(); it.allowCancelledExit.countDown() }
        withContext(Dispatchers.Main) { stores.forEach { it.clear() } }
        if (::downloads.isInitialized) {
            downloads.clearAllTasksAndCache()
            withTimeout(TIMEOUT_MS) {
                while (dao.getAll().isNotEmpty() || fixture.activeBodies.get() != 0) delay(20)
            }
            // Terminal state is observable just before final worker/cache bookkeeping finishes.
            delay(250)
        }
        client.connectionPool.evictAll()
        database.close()
        context.cleanUp()
    }

    @Test
    fun concurrentEnqueueForTheSameUrlKeepsOneStableTaskIdentity() = runBlocking {
        startManager()
        val gate = fixture.holdOnce("/a/1.ts")
        val start = CompletableDeferred<Unit>()
        val ids = (1..24).map {
            async(Dispatchers.IO) { start.await(); enqueue("a") }
        }
        start.complete(Unit)
        val returnedIds = ids.awaitAll()
        assertEquals("REPLACE must not invalidate IDs returned to other callers", 1, returnedIds.toSet().size)
        awaitEntered(gate)
        assertEquals(returnedIds.first(), dao.getAll().single().id)
        gate.release.countDown()
        awaitStatus(returnedIds.first(), DownloadTask.STATUS_COMPLETED)
        assertEquals(1, fixture.count("/a/1.ts"))
    }

    @Test
    fun processRestartPausesRunningAndQueuedTasksWithoutStartingNetwork() = runBlocking {
        val running = dao.insert(entity("a", DownloadTask.STATUS_RUNNING).copy(progress = 50, cachedSegments = 1))
        val queued = dao.insert(entity("b", DownloadTask.STATUS_QUEUED))
        cache.write(segment("a", 1), "video/mp2t") { it.write(HttpFixture.BYTES) }
        startManager()
        awaitStatus(running, DownloadTask.STATUS_PAUSED)
        awaitStatus(queued, DownloadTask.STATUS_PAUSED)
        assertEquals("Opening the process must not opt the user into background traffic", 0, fixture.totalRequests.get())
        assertEquals(50, dao.getById(running)?.progress)
        downloads.resume(running)
        awaitStatus(running, DownloadTask.STATUS_COMPLETED)
        assertEquals("Resume must reuse the previously complete segment", 0, fixture.count("/a/1.ts"))
        assertEquals(1, fixture.count("/a/2.ts"))
        assertEquals(DownloadTask.STATUS_PAUSED, dao.getById(queued)?.status)
    }

    @Test
    fun pausingAAndResumingBDoesNotClearAsCancellationOrCancelOtherCalls() = runBlocking {
        startManager()
        val gate = fixture.holdOnce("/a/1.ts", slowCancelledExit = true)
        val otherGate = fixture.holdOnce("/other/1.ts")
        val unrelated = client.newCall(okhttp3.Request.Builder().url(segment("other", 1)).build())
        val otherBody = async(Dispatchers.IO) { unrelated.execute().use { it.body!!.bytes() } }
        awaitEntered(otherGate)
        val a = enqueue("a")
        awaitEntered(gate)
        val b = dao.insert(entity("b", DownloadTask.STATUS_PAUSED))
        downloads.pause(a)
        awaitStatus(a, DownloadTask.STATUS_PAUSED)
        downloads.resume(b)
        assertTrue("pause must cancel the task's actual blocked Call", gate.cancelled.await(3, TimeUnit.SECONDS))
        assertFalse("A shared OkHttp client must not be cancelled globally", unrelated.isCanceled())
        otherGate.release.countDown()
        assertEquals(HttpFixture.BYTES.size, otherBody.await().size)
        gate.allowCancelledExit.countDown()
        awaitStatus(b, DownloadTask.STATUS_COMPLETED)
        assertEquals(DownloadTask.STATUS_PAUSED, dao.getById(a)?.status)
        assertEquals(0, fixture.count("/a/2.ts"))
        assertFalse(cache.isCached(segment("a", 1)))
    }

    @Test
    fun rapidPauseThenResumeOfTheSameTaskStartsAFreshWorkerAttempt() = runBlocking {
        startManager()
        val gate = fixture.holdOnce("/a/1.ts", slowCancelledExit = true)
        val id = enqueue("a")
        awaitEntered(gate)
        downloads.pause(id)
        downloads.resume(id)
        assertTrue(gate.cancelled.await(3, TimeUnit.SECONDS))
        gate.allowCancelledExit.countDown()
        awaitStatus(id, DownloadTask.STATUS_COMPLETED)
        assertEquals("The cancelled partial body must be retried", 2, fixture.count("/a/1.ts"))
        assertEquals(1, fixture.count("/a/2.ts"))
        assertTrue(cache.isCached(segment("a", 1)))
    }

    @Test
    fun clearWaitsForBlockedWriterBeforeReportingSuccessAndCannotResurrectBytes() = runBlocking {
        startManager()
        val gate = fixture.holdOnce("/a/1.ts", slowCancelledExit = true)
        enqueue("a")
        awaitEntered(gate)
        val viewModel = withContext(Dispatchers.Main) {
            DownloadViewModel(downloads, testNetworkStatus()).also { vm ->
                stores += ViewModelStore().also { it.put("downloads", vm) }
            }
        }
        val effect = async(start = CoroutineStart.UNDISPATCHED) { viewModel.uiEffect.first() }
        withContext(Dispatchers.Main) {
            viewModel.handleIntent(DownloadContract.UiIntent.ConfirmClearAll)
        }
        assertTrue("clear must first cancel its in-flight Call", gate.cancelled.await(3, TimeUnit.SECONDS))
        assertFalse("Success must wait for the worker to stop writing", effect.isCompleted)
        gate.allowCancelledExit.countDown()
        val message = withTimeout(TIMEOUT_MS) { effect.await() }
        assertTrue(message is DownloadContract.UiEffect.ShowMessage)
        assertTrue(dao.getAll().isEmpty())
        assertFalse(cache.isCached(root("a")))
        assertFalse(cache.isCached(segment("a", 1)))
        assertEquals(0L, downloads.cacheBytes.value)
        delay(150)
        assertEquals("No old worker may recreate cache files after clear completes", 0L, cacheManager.cacheSizeBytes())
    }

    @Test
    fun deletingAnActiveTaskCancelsItsWriterAndDoesNotRecreateTheRecord() = runBlocking {
        startManager()
        val gate = fixture.holdOnce("/a/1.ts")
        val id = enqueue("a")
        awaitEntered(gate)
        downloads.deleteTask(id)
        assertTrue("delete must cancel the blocked Call", gate.cancelled.await(3, TimeUnit.SECONDS))
        withTimeout(TIMEOUT_MS) { while (dao.getById(id) != null || fixture.activeBodies.get() != 0) delay(20) }
        delay(150)
        assertNull(dao.getById(id))
        assertFalse(cache.isCached(segment("a", 1)))
        assertEquals(0, fixture.count("/a/2.ts"))
    }

    @Test
    fun explicitlyEnqueuingACompletedTaskRepairsAMissingSegment() = runBlocking {
        startManager()
        val id = enqueue("a")
        awaitStatus(id, DownloadTask.STATUS_COMPLETED)
        cache.removeData(segment("a", 2))
        assertEquals(id, enqueue("a"))
        withTimeout(TIMEOUT_MS) { while (!cache.isCached(segment("a", 2))) delay(20) }
        awaitStatus(id, DownloadTask.STATUS_COMPLETED)
        assertEquals(1, dao.getAll().size)
        assertEquals("Present segments should not be fetched again", 1, fixture.count("/a/1.ts"))
        assertEquals(2, fixture.count("/a/2.ts"))
        assertEquals(100, dao.getById(id)?.progress)
    }

    @Test
    fun repairingAnExpiredSegmentRenewsTheSavedPlaylistAfterTheReplacementArrives() = runBlocking {
        startManager()
        val id = enqueue("a")
        awaitStatus(id, DownloadTask.STATUS_COMPLETED)
        val savedManifest = cache.cachedText(root("a"))!!
        cache.removeData(segment("a", 2))
        fixture.expiredPaths.add("/a/2.ts")
        fixture.playlists["/a/index.m3u8"] = savedManifest.replace("2.ts", "3.ts")
        val replacement = fixture.holdOnce("/a/3.ts")

        downloads.markOfflineCopyMissing(id)
        downloads.resume(id)
        awaitEntered(replacement)
        assertEquals(savedManifest, cache.cachedText(root("a")))
        replacement.release.countDown()

        awaitStatus(id, DownloadTask.STATUS_COMPLETED)
        assertTrue(cache.cachedText(root("a"))!!.contains("3.ts"))
        assertTrue(cache.isCached(segment("a", 3)))
        assertEquals(1, fixture.count("/a/1.ts"))
        assertEquals(2, fixture.count("/a/index.m3u8"))
    }

    @Test
    fun aCachedLiveManifestIsRefetchedAndRejectedRatherThanMarkedOfflineComplete() = runBlocking {
        val live = "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXTINF:4.0,\n1.ts\n"
        cache.writeText(root("a"), "application/vnd.apple.mpegurl", live)
        fixture.playlists["/a/index.m3u8"] = live
        startManager()
        val id = enqueue("a")
        awaitStatus(id, DownloadTask.STATUS_FAILED)
        assertEquals("A cached live window must not freeze the download plan", 1, fixture.count("/a/index.m3u8"))
        assertEquals(0, fixture.count("/a/1.ts"))
        assertTrue(dao.getById(id)?.errorMessage.orEmpty().contains("直播"))
    }

    @Test
    fun aPreviouslyCachedLiveWindowCanRefreshToAFinishedVod() = runBlocking {
        cache.writeText(root("a"), "application/vnd.apple.mpegurl", "#EXTM3U\n#EXTINF:4.0,\n1.ts\n")
        startManager()
        val id = enqueue("a")
        awaitStatus(id, DownloadTask.STATUS_COMPLETED)
        assertEquals(1, fixture.count("/a/index.m3u8"))
        assertTrue(cache.isCached(segment("a", 2)))
        assertEquals(2, dao.getById(id)?.cachedSegments)
    }

    @Test
    fun aPartialUpstreamResponseCannotBecomeACompleteOfflineSegment() = runBlocking {
        fixture.partialResponses += "/a/1.ts"
        startManager()
        val id = enqueue("a")
        awaitStatus(id, DownloadTask.STATUS_FAILED)
        assertFalse("A 206 body is not proof that the whole media resource was received", cache.isCached(segment("a", 1)))
        assertEquals(0, fixture.count("/a/2.ts"))
        assertTrue(dao.getById(id)?.progress != 100)
    }

    @Test
    fun pauseWhileWaitingForAnotherOwnersSegmentLockAllowsAnotherTaskToResume() = runBlocking {
        startManager()
        withHeldResource(segment("a", 1)) { owner ->
            val a = enqueue("a")
            awaitDownloadWaitingForResourceLock("runTask")
            val b = dao.insert(entity("b", DownloadTask.STATUS_PAUSED))
            downloads.pause(a)
            downloads.resume(b)
            withTimeout(3_000L) { awaitStatus(b, DownloadTask.STATUS_COMPLETED) }
            assertEquals(DownloadTask.STATUS_PAUSED, dao.getById(a)?.status)
            assertFalse("Stopping the waiter must leave the independent lock owner running", owner.isDone)
            assertEquals(0, fixture.count("/a/1.ts"))
            assertEquals(0, fixture.count("/a/2.ts"))
        }
    }

    @Test
    fun deleteWhileWaitingForAnotherOwnersSegmentLockDoesNotBlockFollowingCommands() = runBlocking {
        startManager()
        withHeldResource(segment("a", 1)) { owner ->
            val a = enqueue("a")
            awaitDownloadWaitingForResourceLock("runTask")
            val b = dao.insert(entity("b", DownloadTask.STATUS_PAUSED))
            downloads.deleteTask(a)
            downloads.resume(b)
            withTimeout(3_000L) { awaitStatus(b, DownloadTask.STATUS_COMPLETED) }
            assertNull(dao.getById(a))
            assertFalse("Deleting the waiter must not stop the independent lock owner", owner.isDone)
            assertEquals(0, fixture.count("/a/1.ts"))
        }
    }

    @Test
    fun clearWhileWaitingForAnotherOwnersManifestLockCompletesBeforeThatOwnerReleases() = runBlocking {
        startManager()
        withHeldResource(root("a")) { owner ->
            enqueue("a")
            awaitDownloadWaitingForResourceLock("downloadPlaylistText")
            val cleared = CompletableDeferred<Result<Unit>>()
            downloads.clearAllTasksAndCache { cleared.complete(it) }
            withTimeout(3_000L) { cleared.await() }.getOrThrow()
            assertFalse("Clear must not interrupt or wait for an independent resource owner", owner.isDone)
            assertTrue(dao.getAll().isEmpty())
            assertEquals(0L, downloads.cacheBytes.value)
            assertEquals("The cancelled manifest waiter must never make its request", 0, fixture.totalRequests.get())
        }
    }

    private fun startManager(taskDao: DownloadTaskDao = dao) {
        downloads = EpisodeDownloadManager(client, cache, cacheManager, HlsManifestRewriter(), taskDao, testNetworkStatus(),
            com.icinema.pages.player.core.ad.AdRecognitionService(HlsAdRuleStore(context, Gson()), cache))
    }

    private fun request(episode: String) = EpisodeDownloadRequest(42, "Batch fixture", episode, 0, "fixture", root(episode))

    @Test fun batchSkipsCompletedAndActiveResumesPausedAndCountsInvalidInput() = runBlocking {
        startManager()
        downloads.tasks.first()
        val a = enqueue("a")
        awaitStatus(a, DownloadTask.STATUS_COMPLETED)
        val gate = fixture.holdOnce("/b/1.ts")
        val b = enqueue("b")
        awaitEntered(gate)
        val c = dao.insert(entity("c", DownloadTask.STATUS_QUEUED))
        val d = dao.insert(entity("d", DownloadTask.STATUS_PAUSED))
        val result = downloads.enqueueBatch(listOf(request("a"), request("b"), request("c"), request("d"),
            request("e"), request("e"), request("bad").copy(sourceUrl = "https://download.fixture/bad.mp4")))
        assertEquals(BatchDownloadResult(added = 2, skipped = 4, failed = 1), result)
        assertEquals(DownloadTask.STATUS_COMPLETED, dao.getById(a)?.status)
        assertEquals(DownloadTask.STATUS_RUNNING, dao.getById(b)?.status)
        assertEquals(DownloadTask.STATUS_QUEUED, dao.getById(c)?.status)
        assertEquals(DownloadTask.STATUS_QUEUED, dao.getById(d)?.status)
        assertEquals(5, dao.getAll().size)
        gate.release.countDown()
        withTimeout(TIMEOUT_MS) { dao.observeAll().first { rows -> rows.size == 5 && rows.all { it.status == DownloadTask.STATUS_COMPLETED } } }
        assertEquals("Completed episode must not download again", 1, fixture.count("/a/1.ts"))
        assertEquals(1, fixture.count("/e/1.ts"))
        assertEquals(listOf("/a/index.m3u8", "/b/index.m3u8", "/c/index.m3u8", "/d/index.m3u8", "/e/index.m3u8"),
            fixture.playlistOrder.toList())
    }

    @Test fun overlappingConcurrentBatchesKeepStableTasksAndDownloadEachEpisodeOnce() = runBlocking {
        startManager()
        val results = (1..8).map { async(Dispatchers.IO) {
            downloads.enqueueBatch(listOf(request("a"), request("b")))
        } }.awaitAll()
        assertEquals(2, results.sumOf { it.added })
        assertEquals(14, results.sumOf { it.skipped })
        assertEquals(0, results.sumOf { it.failed })
        withTimeout(TIMEOUT_MS) { dao.observeAll().first { rows -> rows.size == 2 && rows.all { it.status == DownloadTask.STATUS_COMPLETED } } }
        assertEquals(1, fixture.count("/a/1.ts"))
        assertEquals(1, fixture.count("/b/1.ts"))
        assertEquals(BatchDownloadResult(0, 0, 0), downloads.enqueueBatch(emptyList()))
    }

    @Test fun resumedOldTasksKeepTheSelectedBatchOrderBehindExistingQueue() = runBlocking {
        startManager()
        downloads.tasks.first()
        val gate = fixture.holdOnce("/a/1.ts")
        enqueue("a")
        awaitEntered(gate)
        dao.insert(entity("c", DownloadTask.STATUS_PAUSED).copy(createdAt = 1, updatedAt = 1))
        assertEquals(BatchDownloadResult(2, 0, 0), downloads.enqueueBatch(listOf(request("b"), request("c"))))
        gate.release.countDown()
        withTimeout(TIMEOUT_MS) { dao.observeAll().first { rows -> rows.size == 3 && rows.all { it.status == DownloadTask.STATUS_COMPLETED } } }
        assertEquals(listOf("/a/index.m3u8", "/b/index.m3u8", "/c/index.m3u8"), fixture.playlistOrder.toList())
    }

    @Test fun leavingDetailAfterBatchInsertionDoesNotStrandAcceptedTasks() = runBlocking {
        val inserted = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        startManager(object : DownloadTaskDao by dao {
            override suspend fun insert(entity: DownloadTaskEntity): Long {
                val id = dao.insert(entity)
                inserted.complete(Unit)
                release.await()
                return id
            }
        })
        val submission = async(Dispatchers.IO) { downloads.enqueueBatch(listOf(request("a"), request("b"))) }
        withTimeout(TIMEOUT_MS) { inserted.await() }
        submission.cancel()
        release.complete(Unit)
        submission.join()
        val accepted = dao.getBySourceUrl(root("a"))!!
        awaitStatus(accepted.id, DownloadTask.STATUS_COMPLETED)
        assertNull("Cancellation stops accepting the rest of the selection", dao.getBySourceUrl(root("b")))
    }

    @Test fun oneStorageFailureDoesNotDiscardTheRestOfTheBatch() = runBlocking {
        startManager(object : DownloadTaskDao by dao {
            override suspend fun getBySourceUrl(sourceUrl: String): DownloadTaskEntity? {
                if (sourceUrl == root("b")) throw IOException("Fixture storage failure")
                return dao.getBySourceUrl(sourceUrl)
            }
        })
        assertEquals(BatchDownloadResult(2, 0, 1), downloads.enqueueBatch(listOf(request("a"), request("b"), request("c"))))
        withTimeout(TIMEOUT_MS) { dao.observeAll().first { rows -> rows.size == 2 && rows.all { it.status == DownloadTask.STATUS_COMPLETED } } }
        assertEquals(0, fixture.count("/b/index.m3u8"))
    }

    private suspend fun enqueue(episode: String): Long = downloads.enqueue(
        videoId = 42L, videoName = "Lifecycle fixture", episodeTitle = episode,
        episodeIndex = 0, sourceKey = "fixture", sourceUrl = root(episode)
    ).getOrThrow()

    private suspend fun awaitStatus(id: Long, status: String) = withTimeout(TIMEOUT_MS) {
        dao.observeAll().first { rows -> rows.any { it.id == id && it.status == status } }
    }

    private suspend fun withHeldResource(url: String, block: suspend (Future<*>) -> Unit) {
        val acquired = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        val owner = executor.submit {
            cache.withResourceLock(url) {
                acquired.countDown()
                check(release.await(15, TimeUnit.SECONDS)) { "Fixture owner was never released" }
                assertFalse("Stopping a download must not interrupt another resource owner", Thread.currentThread().isInterrupted)
            }
        }
        try {
            assertTrue("Fixture owner failed to acquire the resource lock", acquired.await(5, TimeUnit.SECONDS))
            block(owner)
        } finally {
            // Always release before test teardown, including the expected RED command timeout.
            release.countDown()
            try {
                owner.get(5, TimeUnit.SECONDS)
            } finally {
                executor.shutdown()
            }
        }
    }

    private suspend fun awaitDownloadWaitingForResourceLock(caller: String) = withTimeout(5_000L) {
        // Observe the real blocked worker; RUNNING alone is published before the job starts.
        // Both lock() and the planned cancellable tryLock() expose WAITING/TIMED_WAITING.
        while (Thread.getAllStackTraces().none { (thread, stack) ->
                thread.state in setOf(Thread.State.WAITING, Thread.State.TIMED_WAITING) &&
                    stack.any { it.className == HlsPersistentCache::class.java.name && it.methodName == "withResourceLock" } &&
                    stack.any { it.className.startsWith(EpisodeDownloadManager::class.java.name) && it.methodName == caller }
            }) {
            delay(10)
        }
    }

    private fun awaitEntered(gate: BodyGate) {
        assertTrue("The fixture body was not read", gate.entered.await(5, TimeUnit.SECONDS))
    }

    private fun entity(episode: String, status: String) = DownloadTaskEntity(
        videoId = 42L, videoName = "Lifecycle fixture", episodeTitle = episode,
        sourceKey = "fixture", sourceUrl = root(episode), status = status, totalSegments = 2
    )

    private class BodyGate(val slowCancelledExit: Boolean) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val allowCancelledExit = CountDownLatch(1)

        fun awaitRead(call: Call) {
            entered.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
            while (!release.await(10, TimeUnit.MILLISECONDS)) {
                if (call.isCanceled()) {
                    cancelled.countDown()
                    if (slowCancelledExit && !allowCancelledExit.await(10, TimeUnit.SECONDS)) {
                        throw IOException("Fixture cancellation unwind timed out")
                    }
                    throw IOException("Call cancelled while streaming fixture body")
                }
                if (System.nanoTime() > deadline) throw IOException("Fixture body timed out")
            }
            if (call.isCanceled()) throw IOException("Call cancelled")
        }
    }

    private class HttpFixture : Interceptor {
        val playlistOrder = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val totalRequests = AtomicInteger()
        val activeBodies = AtomicInteger()
        val gates = mutableListOf<BodyGate>()
        val playlists = ConcurrentHashMap<String, String>()
        val partialResponses = ConcurrentHashMap.newKeySet<String>()
        val expiredPaths = ConcurrentHashMap.newKeySet<String>()
        private val pendingGates = ConcurrentHashMap<String, BodyGate>()
        private val counts = ConcurrentHashMap<String, AtomicInteger>()

        fun count(path: String): Int = counts[path]?.get() ?: 0

        fun holdOnce(path: String, slowCancelledExit: Boolean = false): BodyGate = BodyGate(slowCancelledExit).also {
            gates += it
            pendingGates[path] = it
        }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val path = request.url.encodedPath
            if (path.endsWith(".m3u8")) playlistOrder.add(path)
            check(request.url.host == "download.fixture") { "External traffic is forbidden: ${request.url}" }
            totalRequests.incrementAndGet()
            counts.getOrPut(path) { AtomicInteger() }.incrementAndGet()
            val type = if (path.endsWith(".m3u8")) "application/vnd.apple.mpegurl" else "video/mp2t"
            val gate = pendingGates.remove(path)
            val body = if (path.endsWith(".m3u8")) {
                (playlists[path] ?: PLAYLIST).toResponseBody(type.toMediaType())
            } else if (gate == null) {
                BYTES.toResponseBody(type.toMediaType())
            } else {
                activeBodies.incrementAndGet()
                object : ResponseBody() {
                    private val stream = object : Source {
                        private var sentPrefix = false
                        private var closed = false
                        private val remaining = Buffer().write(BYTES)

                        override fun read(sink: Buffer, byteCount: Long): Long {
                            if (!sentPrefix) {
                                sentPrefix = true
                                return remaining.read(sink, minOf(128L, byteCount))
                            }
                            gate.awaitRead(chain.call())
                            return remaining.read(sink, byteCount)
                        }

                        override fun timeout(): Timeout = Timeout.NONE
                        override fun close() {
                            if (!closed) { closed = true; activeBodies.decrementAndGet() }
                        }
                    }.buffer()

                    override fun contentType() = type.toMediaType()
                    override fun contentLength() = BYTES.size.toLong()
                    override fun source(): BufferedSource = stream
                }
            }
            val partial = path in partialResponses
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(when {
                    path in expiredPaths -> 403
                    partial -> 206
                    else -> 200
                }).message(if (partial) "Partial Content" else "OK")
                .apply { if (partial) header("Content-Range", "bytes 0-${BYTES.size - 1}/${BYTES.size * 2}") }
                .body(body).build()
        }

        companion object {
            val BYTES = ByteArray(188 * 20) { if (it % 188 == 0) 0x47 else 0x31 }
            private val PLAYLIST = """
                #EXTM3U
                #EXT-X-VERSION:3
                #EXT-X-TARGETDURATION:4
                #EXTINF:4.0,
                1.ts
                #EXTINF:4.0,
                2.ts
                #EXT-X-ENDLIST
            """.trimIndent()
        }
    }

    private class IsolatedContext(base: Context) : ContextWrapper(base) {
        private val root = File(base.cacheDir, "download-lifecycle-${UUID.randomUUID()}").also { check(it.mkdirs()) }
        private val preferenceNames = mutableSetOf<String>()
        override fun getApplicationContext(): Context = this
        override fun getCacheDir(): File = File(root, "cache").also { it.mkdirs() }
        override fun getFilesDir(): File = File(root, "files").also { it.mkdirs() }
        override fun getNoBackupFilesDir(): File = File(root, "no-backup").also { it.mkdirs() }

        @Synchronized
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val isolatedName = "${root.name}_$name"
            preferenceNames += isolatedName
            return baseContext.getSharedPreferences(isolatedName, mode)
        }

        fun cleanUp() {
            preferenceNames.forEach { baseContext.deleteSharedPreferences(it) }
            check(root.deleteRecursively())
        }
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        fun root(episode: String) = "https://download.fixture/$episode/index.m3u8"
        fun segment(episode: String, index: Int) = "https://download.fixture/$episode/$index.ts"
    }
}
