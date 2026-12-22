package com.icinema.pages.download

import android.util.Log
import com.icinema.data.local.dao.DownloadTaskDao
import com.icinema.data.local.entity.DownloadTaskEntity
import com.icinema.data.network.NetworkStatus
import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.isSupportedHlsUrl
import com.icinema.pages.player.core.PlaybackCacheManager
import com.icinema.pages.player.core.hls.HlsManifestRewriter
import com.icinema.pages.player.core.hls.HlsPersistentCache
import com.icinema.pages.player.core.hls.HlsProxyFailure
import com.icinema.pages.player.core.hls.isReusableHlsPlaylist
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import com.icinema.pages.player.core.ad.AdRecognitionService

/**
 * Background episode downloader: full HLS tree into [HlsPersistentCache].
 * Classifies ads after each TS; stats feed download management UI.
 */
@Singleton
class EpisodeDownloadManager @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val cache: HlsPersistentCache,
    private val cacheManager: PlaybackCacheManager,
    private val rewriter: HlsManifestRewriter,
    private val dao: DownloadTaskDao,
    private val network: NetworkStatus,
    private val recognition: AdRecognitionService
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val commandMutex = Mutex()
    private val statsMutex = Mutex()
    private val statsRequests = Channel<Unit>(Channel.CONFLATED)
    // Accessed only with commandMutex. Each attempt owns its own cancellation and Call.
    private var active: ActiveDownload? = null
    private var lastQueuedAt = 0L

    private val _cacheBytes = MutableStateFlow(0L)
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    // Acquire the command lock before construction returns: a concurrent enqueue cannot be
    // mistaken for a queued record left behind by a previous process.
    private val initialization = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        commandMutex.withLock { dao.pauseInterruptedTasks(System.currentTimeMillis()) }
    }

    init {
        scope.launch {
            for (ignored in statsRequests) updateCacheBytes()
        }
        scope.launch {
            network.online.collect { online ->
                commandMutex.withLock {
                    if (online) {
                        startNextLocked()
                    } else {
                        val attempt = active ?: return@withLock
                        if (dao.queueIfRunning(attempt.taskId, System.currentTimeMillis()) > 0) {
                            attempt.cancel()
                            finishStoppedLocked(attempt)
                        }
                    }
                }
            }
        }
    }

    val tasks: Flow<List<DownloadTask>> = flow {
        initialization.join()
        emitAll(dao.observeAll().map { list -> list.map { it.toDomain() } })
    }

    fun refreshCacheBytes() {
        statsRequests.trySend(Unit)
    }

    private suspend fun updateCacheBytes() {
        statsMutex.withLock { _cacheBytes.value = cache.totalBytes() }
    }

    suspend fun enqueue(
        videoId: Long,
        videoName: String,
        episodeTitle: String,
        episodeIndex: Int,
        sourceKey: String,
        sourceUrl: String
    ): Result<Long> {
        val url = sourceUrl.trim()
        if (url.isBlank() || !url.contains("m3u8", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("仅支持 HLS/m3u8 下载"))
        }
        return try {
            val id = commandMutex.withLock {
                val id = enqueueLocked(EpisodeDownloadRequest(videoId, videoName, episodeTitle, episodeIndex, sourceKey, url))
                startNextLocked()
                id
            }
            Result.success(id)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /** Unlike an explicit single-episode retry, a batch never requeues a complete offline copy. */
    suspend fun enqueueBatch(requests: List<EpisodeDownloadRequest>): BatchDownloadResult = commandMutex.withLock {
        var added = 0
        var skipped = 0
        var failed = 0
        val seen = mutableSetOf<String>()
        for (request in requests) {
            currentCoroutineContext().ensureActive()
            val url = request.sourceUrl.trim()
            if (request.videoId <= 0 || request.episodeIndex < 0 || request.sourceKey.isBlank() || !isSupportedHlsUrl(url)) {
                failed++
                continue
            }
            if (!seen.add(url)) { skipped++; continue }
            try {
                val existing = dao.getBySourceUrl(url)
                if (existing != null && (existing.status == DownloadTask.STATUS_RUNNING ||
                    existing.status == DownloadTask.STATUS_QUEUED ||
                    existing.status == DownloadTask.STATUS_COMPLETED && existing.progress == 100)) {
                    skipped++
                    continue
                }
                // Once accepted, finish the short database/start handoff even if the detail leaves.
                withContext(NonCancellable) {
                    enqueueLocked(request.copy(sourceUrl = url))
                    startNextLocked()
                }
                added++
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                failed++
            }
        }
        BatchDownloadResult(added, skipped, failed)
    }

    private suspend fun enqueueLocked(request: EpisodeDownloadRequest): Long {
        val existing = dao.getBySourceUrl(request.sourceUrl)
        if (existing != null) {
            // An explicit single download also verifies a previously completed tree.
            if (existing.status != DownloadTask.STATUS_RUNNING && existing.status != DownloadTask.STATUS_QUEUED) {
                dao.updateStatus(existing.id, DownloadTask.STATUS_QUEUED, nextQueuedAt())
            }
            return existing.id
        }
        return dao.insert(DownloadTaskEntity(videoId = request.videoId, videoName = request.videoName,
            episodeTitle = request.episodeTitle, episodeIndex = request.episodeIndex, sourceKey = request.sourceKey,
            sourceUrl = request.sourceUrl, status = DownloadTask.STATUS_QUEUED, updatedAt = nextQueuedAt()))
    }

    // The queue uses submission time, including retries; millisecond ties retain the selected order.
    private fun nextQueuedAt(): Long = maxOf(System.currentTimeMillis(), lastQueuedAt + 1).also { lastQueuedAt = it }

    fun pause(taskId: Long) {
        command {
            val task = dao.getById(taskId) ?: return@command
            if (task.status == DownloadTask.STATUS_RUNNING || task.status == DownloadTask.STATUS_QUEUED) {
                stopLocked(taskId, DownloadTask.STATUS_PAUSED)
            }
        }
    }

    fun markOfflineCopyMissing(taskId: Long) {
        command { dao.markOfflineCopyMissing(taskId, System.currentTimeMillis()) }
    }

    fun resume(taskId: Long): Job =
        command {
            val task = dao.getById(taskId) ?: return@command
            if (task.status != DownloadTask.STATUS_RUNNING &&
                task.status != DownloadTask.STATUS_QUEUED
            ) {
                dao.updateStatus(taskId, DownloadTask.STATUS_QUEUED, nextQueuedAt())
            }
            startNextLocked()
        }

    fun cancel(taskId: Long) {
        command {
            val task = dao.getById(taskId) ?: return@command
            if (task.status != DownloadTask.STATUS_COMPLETED) stopLocked(taskId, DownloadTask.STATUS_CANCELLED)
        }
    }

    fun deleteTask(taskId: Long) {
        command {
            val attempt = active?.takeIf { it.taskId == taskId }
            attempt?.cancel()
            dao.delete(taskId)
            finishStoppedLocked(attempt)
            startNextLocked()
        }
    }

    fun clearAllTasksAndCache(onComplete: (Result<Unit>) -> Unit = {}) {
        command {
            val result = runCatching {
                val attempt = active
                attempt?.cancel()
                // The cache epoch then fences other old cache writers; our own worker is gone.
                finishStoppedLocked(attempt)
                dao.deleteAll()
                cache.clearAll()
                updateCacheBytes()
            }
            onComplete(result)
        }
    }

    // UNDISPATCHED reserves the mutex in invocation order, including pause immediately followed
    // by resume. Blocking HTTP runs only in the separate attempt job, never under this mutex.
    private fun command(block: suspend () -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            commandMutex.withLock { block() }
        }

    private suspend fun stopLocked(taskId: Long, status: String) {
        val attempt = active?.takeIf { it.taskId == taskId }
        attempt?.cancel()
        dao.updateStatus(taskId, status, System.currentTimeMillis())
        finishStoppedLocked(attempt)
        startNextLocked()
    }

    private suspend fun finishStoppedLocked(attempt: ActiveDownload?) {
        if (attempt == null) return
        attempt.job.join()
        if (active === attempt) active = null
    }

    private suspend fun startNextLocked() {
        if (active != null || !network.online.value) return
        val next = dao.getAll().filter { it.status == DownloadTask.STATUS_QUEUED }
            .minWithOrNull(compareBy<DownloadTaskEntity> { it.updatedAt }.thenBy { it.id }) ?: return
        dao.updateStatus(next.id, DownloadTask.STATUS_RUNNING, System.currentTimeMillis())
        val attempt = ActiveDownload(next.id)
        attempt.job = scope.launch(start = CoroutineStart.LAZY) { runTask(next, attempt) }
        active = attempt
        attempt.job.invokeOnCompletion {
            scope.launch {
                commandMutex.withLock {
                    if (active === attempt) {
                        active = null
                        startNextLocked()
                    }
                }
            }
        }
        attempt.job.start()
    }

    private suspend fun runTask(entity: DownloadTaskEntity, attempt: ActiveDownload) {
        val id = entity.id
        try {
            try {
                downloadEpisode(entity, attempt, refresh = false)
            } catch (expired: ExpiredDownloadAddress) {
                if (!network.online.value) throw expired
                downloadEpisode(entity, attempt, refresh = true)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            attempt.ensureActive()
            if (network.online.value) {
                Log.e(TAG, "task failed id=$id err=${error.message}", error)
                fail(id, error.message ?: "下载失败")
            } else {
                dao.queueIfRunning(id, System.currentTimeMillis())
            }
        } finally {
            refreshCacheBytes()
        }
    }

    private suspend fun downloadEpisode(entity: DownloadTaskEntity, attempt: ActiveDownload, refresh: Boolean) {
        val id = entity.id
        val plan = collectEpisodePlan(entity.sourceUrl, attempt, refresh)
        if (plan.resources.isEmpty()) throw IOException("未解析到可下载分片")
        val total = plan.resources.size
        var processed = 0
        var adDetected = 0
        var contentCached = 0

        // Protect the whole discovered tree before fetching any of its media/key/map bytes.
        attempt.ensureActive()
        cache.protect(plan.playlistUrls + plan.resources.map { it.url })
        for (item in plan.resources) {
            attempt.ensureActive()
            val isAd = cache.withResourceLock(item.url, checkCancelled = attempt::ensureActive) {
                attempt.ensureActive()
                // Keep referenced bytes: a rule can be disabled, and a playing session
                // may already have received the original manifest.
                if (!cache.isPersisted(item.url)) downloadOne(item.url, attempt)
                attempt.ensureActive()
                item.isMedia && classifyMedia(
                    playlistUrl = item.playlistUrl ?: plan.mediaPlaylistUrl ?: entity.sourceUrl,
                    segmentUrl = item.url
                )
            }
            attempt.ensureActive()
            processed += 1
            if (isAd) {
                adDetected += 1
            } else if (item.isMedia) {
                contentCached += 1
            }
            if (processed == total || processed % PROGRESS_EVERY == 0) {
                patch(
                    id = id,
                    progress = progressOf(processed, total),
                    status = DownloadTask.STATUS_RUNNING,
                    total = total,
                    cached = contentCached,
                    adDetected = adDetected,
                    adRemoved = 0,
                    error = null
                )
                delay(ITEM_YIELD_MS)
            }
        }

        // Publish child manifests before their parents, after their resources have been saved.
        plan.renewedManifests.entries.toList().asReversed().forEach { (url, body) ->
            cache.withResourceLock(url, checkCancelled = attempt::ensureActive) {
                attempt.ensureActive()
                cache.writeText(url, HLS_CONTENT_TYPE, body)
            }
        }
        attempt.ensureActive()
        patch(
            id = id,
            progress = 100,
            status = DownloadTask.STATUS_COMPLETED,
            total = total,
            cached = contentCached,
            adDetected = adDetected,
            adRemoved = 0,
            error = null
        )
        Log.i(TAG, "task completed id=$id total=$total content=$contentCached ad=$adDetected")
    }

    private fun classifyMedia(
        playlistUrl: String,
        segmentUrl: String
    ): Boolean {
        if (!isMediaSegmentUrl(segmentUrl)) return false
        return recognition.inspect(playlistUrl, segmentUrl) == AdRecognitionService.Decision.Ad
    }

    private data class ResourceItem(
        val url: String,
        val playlistUrl: String?,
        val isMedia: Boolean
    )

    private data class EpisodePlan(
        val resources: List<ResourceItem>,
        val mediaPlaylistUrl: String?,
        val playlistUrls: List<String>,
        val renewedManifests: Map<String, String>
    )

    private fun collectEpisodePlan(rootUrl: String, attempt: ActiveDownload, refresh: Boolean): EpisodePlan {
        val ordered = linkedSetOf<String>()
        val playlists = linkedSetOf<String>()
        val mediaUrls = linkedSetOf<String>()
        val renewedManifests = linkedMapOf<String, String>()
        var mediaPlaylistUrl: String? = null

        fun walk(playlistUrl: String, depth: Int, primary: Boolean = true) {
            if (depth > 2) return
            attempt.ensureActive()
            if (!playlists.add(playlistUrl)) return
            // Protect manifests before publishing them too, including the root/master.
            cache.protect(listOf(playlistUrl))
            val body = downloadPlaylistText(playlistUrl, attempt, refresh)
            if (refresh) renewedManifests[playlistUrl] = body
            val children = rewriter.extractChildManifestUrls(playlistUrl, body)
            val media = rewriter.extractMediaSegments(playlistUrl, body)
            if (media.isEmpty() && children.isNotEmpty()) {
                val variants = rewriter.variants(playlistUrl, body)
                val pick = variants.getOrNull(variants.size / 2)
                walk(pick?.url ?: children[children.size / 2], depth + 1, primary)
                rewriter.audioRendition(playlistUrl, body, pick?.audioGroup)?.let { audio ->
                    walk(audio, depth + 1, primary = false)
                }
                return
            }
            if (media.isNotEmpty()) {
                if (!body.lineSequence().any { it.trim().equals("#EXT-X-ENDLIST", ignoreCase = true) }) {
                    throw IOException("直播清单尚未结束，暂不支持离线下载")
                }
                if (primary) {
                    mediaPlaylistUrl = playlistUrl
                    mediaUrls.addAll(media.map { it.url })
                }
            }
            val rewritten = rewriter.rewrite(
                playlistUrl = playlistUrl,
                playlist = body,
                knownAdResourceUrls = emptySet()
            ) { url, _ -> url }
            rewritten.prefetchUrls.forEach { ordered.add(it) }
        }
        walk(rootUrl, 0)

        val resources = ordered.map { url ->
            ResourceItem(
                url = url,
                playlistUrl = mediaPlaylistUrl,
                isMedia = url in mediaUrls
            )
        }
        return EpisodePlan(resources, mediaPlaylistUrl, playlists.toList(), renewedManifests)
    }

    private fun downloadPlaylistText(url: String, attempt: ActiveDownload, refresh: Boolean): String = cache.withResourceLock(url, checkCancelled = attempt::ensureActive) {
        attempt.ensureActive()
        if (!refresh && cache.isPersisted(url)) {
            cache.persistedText(url)?.takeIf(::isReusableHlsPlaylist)?.let { return@withResourceLock it }
        }
        val request = Request.Builder().url(url).apply {
            if (refresh) header("Cache-Control", "no-cache")
        }.build()
        attempt.withCall(okHttpClient.newCall(request)) { response ->
            if (response.code in HlsProxyFailure.expiredStatusCodes) throw ExpiredDownloadAddress("清单", response.code)
            if (response.code != 200) throw IOException("清单请求失败: HTTP ${response.code}")
            val body = response.body ?: throw IOException("清单内容为空")
            val text = attempt.checkedInput(body.byteStream()).bufferedReader().readText()
            attempt.ensureActive()
            if (text.isBlank()) throw IOException("清单内容为空")
            if (!refresh && isReusableHlsPlaylist(text)) {
                cache.writeText(url, HLS_CONTENT_TYPE, text)
            }
            text
        }
    }

    /** Called while holding the resource lock, after a second cache lookup. */
    private fun downloadOne(url: String, attempt: ActiveDownload) {
        attempt.withCall(okHttpClient.newCall(Request.Builder().url(url).get().build())) { response ->
            if (response.code in HlsProxyFailure.expiredStatusCodes) throw ExpiredDownloadAddress("分片", response.code)
            if (response.code != 200) throw IOException("分片请求失败: HTTP ${response.code}")
            val body = response.body ?: throw IOException("分片内容为空")
            cache.writeFromStream(
                url = url,
                contentType = body.contentType()?.toString(),
                input = attempt.checkedInput(body.byteStream()),
                expectedLength = body.contentLength().takeIf { it >= 0L }
            )
        }
    }

    private class ExpiredDownloadAddress(resourceType: String, statusCode: Int) :
        IOException("${resourceType}请求失败: HTTP $statusCode")

    private class ActiveDownload(val taskId: Long) {
        lateinit var job: Job
        private val callLock = Any()
        @Volatile private var stopped = false
        private var call: Call? = null

        fun cancel() {
            synchronized(callLock) {
                stopped = true
                call?.cancel()
            }
            job.cancel()
        }

        fun ensureActive() {
            job.ensureActive()
            if (stopped) throw CancellationException("Download stopped")
        }

        fun <T> withCall(next: Call, block: (Response) -> T): T {
            synchronized(callLock) {
                ensureActive()
                call = next
            }
            try {
                return next.execute().use { response ->
                    ensureActive()
                    block(response).also { ensureActive() }
                }
            } finally {
                synchronized(callLock) { if (call === next) call = null }
            }
        }

        // Check both sides of a blocking read: a cancelled/slow body must not publish partial
        // bytes even when a custom interceptor or network stream returns after cancellation.
        fun checkedInput(input: InputStream): InputStream = object : FilterInputStream(input) {
            override fun read(): Int {
                ensureActive()
                return `in`.read().also { ensureActive() }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                ensureActive()
                return `in`.read(buffer, offset, length).also { ensureActive() }
            }
        }
    }

    private suspend fun patch(
        id: Long,
        progress: Int,
        status: String,
        total: Int,
        cached: Int,
        adDetected: Int,
        adRemoved: Int,
        error: String?
    ) {
        dao.updateProgress(
            id = id,
            progress = progress.coerceIn(0, 100),
            status = status,
            totalSegments = total,
            cachedSegments = cached,
            adSegmentsDetected = adDetected.coerceAtLeast(0),
            adSegmentsRemoved = adRemoved.coerceAtLeast(0),
            errorMessage = error,
            updatedAt = System.currentTimeMillis(),
            onlyIfRunning = true
        )
    }

    private suspend fun fail(id: Long, message: String) {
        val current = dao.getById(id)
        dao.updateProgress(
            id = id,
            progress = current?.progress ?: 0,
            status = DownloadTask.STATUS_FAILED,
            totalSegments = current?.totalSegments ?: 0,
            cachedSegments = current?.cachedSegments ?: 0,
            adSegmentsDetected = current?.adSegmentsDetected ?: 0,
            adSegmentsRemoved = current?.adSegmentsRemoved ?: 0,
            errorMessage = message,
            updatedAt = System.currentTimeMillis(),
            onlyIfRunning = true
        )
    }

    private fun progressOf(done: Int, total: Int): Int {
        if (total <= 0) return 0
        return ((done * 100L) / total).toInt().coerceIn(0, 100)
    }

    private fun isMediaSegmentUrl(url: String): Boolean {
        val lower = url.substringBefore('?').lowercase()
        return lower.endsWith(".ts") ||
            lower.endsWith(".m4s") ||
            lower.endsWith(".mp4") ||
            lower.endsWith(".aac")
    }

    private fun normalize(url: String): String = url.trim().substringBefore('?')

    private fun DownloadTaskEntity.toDomain(): DownloadTask {
        return DownloadTask(
            id = id,
            videoId = videoId,
            videoName = videoName,
            episodeTitle = episodeTitle,
            episodeIndex = episodeIndex,
            sourceKey = sourceKey,
            sourceUrl = sourceUrl,
            progress = progress,
            status = status,
            totalSegments = totalSegments,
            cachedSegments = cachedSegments,
            adSegmentsDetected = adSegmentsDetected,
            adSegmentsRemoved = adSegmentsRemoved,
            errorMessage = errorMessage,
            createdAt = createdAt,
            updatedAt = updatedAt
        )
    }

    private companion object {
        private const val TAG = "iCinemaDownload"
        private const val HLS_CONTENT_TYPE = "application/vnd.apple.mpegurl"
        private const val ITEM_YIELD_MS = 20L
        private const val PROGRESS_EVERY = 3
    }
}
