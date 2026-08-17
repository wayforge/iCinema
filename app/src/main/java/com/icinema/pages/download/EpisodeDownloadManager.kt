package com.icinema.pages.download

import android.util.Log
import com.icinema.data.local.dao.DownloadTaskDao
import com.icinema.data.local.entity.DownloadTaskEntity
import com.icinema.domain.model.DownloadTask
import com.icinema.pages.player.core.PlaybackCacheManager
import com.icinema.pages.player.core.hls.HlsAdRuleStore
import com.icinema.pages.player.core.hls.HlsManifestRewriter
import com.icinema.pages.player.core.hls.HlsPersistentCache
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Background episode downloader: full HLS tree into [HlsPersistentCache].
 * Classifies ads after each TS and drops ad bytes; stats feed download management UI.
 */
@Singleton
class EpisodeDownloadManager @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val cache: HlsPersistentCache,
    private val cacheManager: PlaybackCacheManager,
    private val rewriter: HlsManifestRewriter,
    private val adRuleStore: HlsAdRuleStore,
    private val dao: DownloadTaskDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val workerMutex = Mutex()
    private val workerRunning = AtomicBoolean(false)
    private val activeTaskId = AtomicLong(-1L)
    /** 0=none, 1=pause, 2=cancel */
    private val stopMode = AtomicLong(0L)

    private val _cacheBytes = MutableStateFlow(cacheManager.cacheSizeBytes())
    val cacheBytes: StateFlow<Long> = _cacheBytes.asStateFlow()

    val tasks: Flow<List<DownloadTask>> = dao.observeAll().map { list ->
        list.map { it.toDomain() }
    }

    fun refreshCacheBytes() {
        _cacheBytes.value = cacheManager.cacheSizeBytes()
    }

    /**
     * Play/cast entry: always register a visible download task, resume if paused/failed,
     * then caller can open HLS proxy against the same cache.
     */
    suspend fun ensureForPlayback(
        videoId: Long,
        videoName: String,
        episodeTitle: String,
        episodeIndex: Int,
        sourceKey: String,
        sourceUrl: String
    ): Result<Long> = enqueue(
        videoId = videoId,
        videoName = videoName,
        episodeTitle = episodeTitle,
        episodeIndex = episodeIndex,
        sourceKey = sourceKey,
        sourceUrl = sourceUrl,
        forPlayback = true
    )

    suspend fun enqueue(
        videoId: Long,
        videoName: String,
        episodeTitle: String,
        episodeIndex: Int,
        sourceKey: String,
        sourceUrl: String,
        forPlayback: Boolean = false
    ): Result<Long> {
        val url = sourceUrl.trim()
        if (url.isBlank() || !url.contains("m3u8", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("仅支持 HLS/m3u8 下载"))
        }
        return runCatching {
            val existing = dao.getBySourceUrl(url)
            if (existing != null) {
                when (existing.status) {
                    DownloadTask.STATUS_RUNNING,
                    DownloadTask.STATUS_QUEUED -> {
                        ensureWorker()
                        existing.id
                    }
                    DownloadTask.STATUS_COMPLETED -> {
                        // Incomplete complete edge-case or user wants fill — keep visible.
                        if (existing.progress < 100 || forPlayback) {
                            // Touch updatedAt so it rises in the list while playing.
                            patch(
                                id = existing.id,
                                progress = existing.progress.coerceAtLeast(0),
                                status = if (existing.progress >= 100) {
                                    DownloadTask.STATUS_COMPLETED
                                } else {
                                    DownloadTask.STATUS_QUEUED
                                },
                                total = existing.totalSegments,
                                cached = existing.cachedSegments,
                                adDetected = existing.adSegmentsDetected,
                                adRemoved = existing.adSegmentsRemoved,
                                error = null
                            )
                            if (existing.progress < 100) ensureWorker()
                        }
                        existing.id
                    }
                    else -> {
                        // Paused / cancelled / failed — resume without wiping disk progress.
                        patch(
                            id = existing.id,
                            progress = existing.progress,
                            status = DownloadTask.STATUS_QUEUED,
                            total = existing.totalSegments,
                            cached = existing.cachedSegments,
                            adDetected = existing.adSegmentsDetected,
                            adRemoved = existing.adSegmentsRemoved,
                            error = null
                        )
                        ensureWorker()
                        existing.id
                    }
                }
            } else {
                val now = System.currentTimeMillis()
                val id = dao.insert(
                    DownloadTaskEntity(
                        videoId = videoId,
                        videoName = videoName,
                        episodeTitle = episodeTitle,
                        episodeIndex = episodeIndex,
                        sourceKey = sourceKey,
                        sourceUrl = url,
                        progress = 0,
                        status = DownloadTask.STATUS_QUEUED,
                        totalSegments = 0,
                        cachedSegments = 0,
                        adSegmentsDetected = 0,
                        adSegmentsRemoved = 0,
                        errorMessage = null,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                ensureWorker()
                Log.i(TAG, "task enqueued id=$id playback=$forPlayback url=${url.take(96)}")
                id
            }
        }
    }

    fun pause(taskId: Long) {
        scope.launch {
            val task = dao.getById(taskId) ?: return@launch
            pauseTask(task, reason = "id")
        }
    }

    /** Pause download tied to a play/cast source when player finishes or cast ends. */
    fun pauseBySourceUrl(sourceUrl: String) {
        val url = sourceUrl.trim()
        if (url.isBlank()) return
        scope.launch {
            val task = dao.getBySourceUrl(url) ?: return@launch
            pauseTask(task, reason = "sourceUrl")
        }
    }

    private suspend fun pauseTask(task: DownloadTaskEntity, reason: String) {
        when (task.status) {
            DownloadTask.STATUS_RUNNING -> {
                if (activeTaskId.get() == task.id) stopMode.set(STOP_PAUSE)
                // Optimistic UI update; worker will also write PAUSED when it stops.
                patch(
                    id = task.id,
                    progress = task.progress,
                    status = DownloadTask.STATUS_PAUSED,
                    total = task.totalSegments,
                    cached = task.cachedSegments,
                    adDetected = task.adSegmentsDetected,
                    adRemoved = task.adSegmentsRemoved,
                    error = null
                )
                Log.i(TAG, "task pause id=${task.id} reason=$reason (running)")
            }
            DownloadTask.STATUS_QUEUED -> {
                patch(
                    id = task.id,
                    progress = task.progress,
                    status = DownloadTask.STATUS_PAUSED,
                    total = task.totalSegments,
                    cached = task.cachedSegments,
                    adDetected = task.adSegmentsDetected,
                    adRemoved = task.adSegmentsRemoved,
                    error = null
                )
                Log.i(TAG, "task pause id=${task.id} reason=$reason (queued)")
            }
            else -> Unit
        }
    }

    fun resume(taskId: Long) {
        scope.launch {
            val task = dao.getById(taskId) ?: return@launch
            if (task.status == DownloadTask.STATUS_RUNNING ||
                task.status == DownloadTask.STATUS_QUEUED
            ) {
                ensureWorker()
                return@launch
            }
            if (task.status == DownloadTask.STATUS_COMPLETED && task.progress >= 100) {
                return@launch
            }
            stopMode.set(STOP_NONE)
            patch(
                id = taskId,
                progress = task.progress,
                status = DownloadTask.STATUS_QUEUED,
                total = task.totalSegments,
                cached = task.cachedSegments,
                adDetected = task.adSegmentsDetected,
                adRemoved = task.adSegmentsRemoved,
                error = null
            )
            ensureWorker()
            Log.i(TAG, "task resume id=$taskId progress=${task.progress}")
        }
    }

    fun cancel(taskId: Long) {
        scope.launch {
            if (activeTaskId.get() == taskId) {
                stopMode.set(STOP_CANCEL)
            }
            val task = dao.getById(taskId) ?: return@launch
            if (task.status == DownloadTask.STATUS_COMPLETED) return@launch
            patch(
                id = taskId,
                progress = task.progress,
                status = DownloadTask.STATUS_CANCELLED,
                total = task.totalSegments,
                cached = task.cachedSegments,
                adDetected = task.adSegmentsDetected,
                adRemoved = task.adSegmentsRemoved,
                error = null
            )
        }
    }

    fun deleteTask(taskId: Long) {
        scope.launch {
            if (activeTaskId.get() == taskId) stopMode.set(STOP_CANCEL)
            dao.delete(taskId)
        }
    }

    fun clearAllTasksAndCache() {
        scope.launch {
            stopMode.set(STOP_CANCEL)
            dao.deleteAll()
            cache.clearAll()
            refreshCacheBytes()
            Log.i(TAG, "cleared all download tasks and cache")
        }
    }

    private fun ensureWorker() {
        if (!workerRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                workerMutex.withLock {
                    while (true) {
                        val next = dao.getAll().firstOrNull {
                            it.status == DownloadTask.STATUS_QUEUED
                        } ?: break
                        runTask(next)
                    }
                }
            } finally {
                workerRunning.set(false)
                if (dao.getAll().any { it.status == DownloadTask.STATUS_QUEUED }) {
                    ensureWorker()
                }
            }
        }
    }

    private suspend fun runTask(entity: DownloadTaskEntity) {
        val id = entity.id
        // Skip if user paused/cancelled while queued.
        val latest = dao.getById(id) ?: return
        if (latest.status == DownloadTask.STATUS_PAUSED ||
            latest.status == DownloadTask.STATUS_CANCELLED ||
            latest.status == DownloadTask.STATUS_COMPLETED
        ) {
            return
        }
        activeTaskId.set(id)
        stopMode.set(STOP_NONE)
        Log.i(TAG, "task start id=$id url=${entity.sourceUrl.take(96)}")
        patch(
            id = id,
            progress = entity.progress.coerceAtLeast(0),
            status = DownloadTask.STATUS_RUNNING,
            total = entity.totalSegments,
            cached = entity.cachedSegments,
            adDetected = entity.adSegmentsDetected,
            adRemoved = entity.adSegmentsRemoved,
            error = null
        )
        try {
            val plan = collectEpisodePlan(entity.sourceUrl)
            if (plan.resources.isEmpty()) {
                fail(id, "未解析到可下载分片")
                return
            }
            val total = plan.resources.size
            var processed = 0
            var adDetected = 0
            var adRemoved = 0
            var contentCached = 0
            var skippedCached = 0
            var networkFetched = 0

            val mediaUrls = plan.resources.filter { it.isMedia }.map { it.url }
            val urlAds = if (plan.mediaPlaylistUrl != null && mediaUrls.isNotEmpty()) {
                adRuleStore.matchingAdUrls(plan.mediaPlaylistUrl, mediaUrls, recordHits = false)
                    .mapTo(hashSetOf()) { normalize(it) }
            } else {
                emptySet()
            }
            val strippedAds = linkedSetOf<String>().apply { addAll(urlAds) }

            // Full playlist fetch (ads included for CDN chains). Playback strips ads separately.
            for (item in plan.resources) {
                val mode = stopMode.get()
                if (mode != STOP_NONE) {
                    val status = if (mode == STOP_PAUSE) {
                        DownloadTask.STATUS_PAUSED
                    } else {
                        DownloadTask.STATUS_CANCELLED
                    }
                    Log.i(
                        TAG,
                        "task stop mode=$mode id=$id status=$status " +
                            "processed=$processed skip=$skippedCached net=$networkFetched"
                    )
                    patch(
                        id = id,
                        progress = progressOf(processed, total),
                        status = status,
                        total = total,
                        cached = contentCached,
                        adDetected = adDetected,
                        adRemoved = adRemoved,
                        error = null
                    )
                    return
                }

                val key = normalize(item.url)
                val onDisk = cache.isCached(item.url)
                val knownAd = item.isMedia && key in urlAds

                when {
                    knownAd && onDisk -> {
                        cache.removeData(item.url)
                        strippedAds.add(item.url)
                        adDetected += 1
                        adRemoved += 1
                        processed += 1
                        skippedCached += 1
                    }
                    // Content / key / map already cached — skip network.
                    onDisk -> {
                        processed += 1
                        skippedCached += 1
                        if (item.isMedia) {
                            val classified = classifyMedia(
                                playlistUrl = item.playlistUrl
                                    ?: plan.mediaPlaylistUrl
                                    ?: entity.sourceUrl,
                                segmentUrl = item.url,
                                preMarkedAd = false
                            )
                            if (classified.isAd) {
                                strippedAds.add(item.url)
                                adDetected += 1
                                if (classified.removed) adRemoved += 1
                            } else {
                                contentCached += 1
                            }
                        }
                    }
                    // Missing — real network download (resume point).
                    else -> {
                        val ok = downloadOne(item.url)
                        if (!ok) {
                            fail(id, "分片下载失败: ${item.url.substringAfterLast('/')}")
                            return
                        }
                        networkFetched += 1
                        processed += 1
                        if (item.isMedia) {
                            val classified = classifyMedia(
                                playlistUrl = item.playlistUrl
                                    ?: plan.mediaPlaylistUrl
                                    ?: entity.sourceUrl,
                                segmentUrl = item.url,
                                preMarkedAd = false
                            )
                            if (classified.isAd) {
                                strippedAds.add(item.url)
                                adDetected += 1
                                if (classified.removed) adRemoved += 1
                            } else if (cache.isCached(item.url)) {
                                contentCached += 1
                            }
                        }
                    }
                }

                if (processed == total || processed % PROGRESS_EVERY == 0) {
                    if (strippedAds.isNotEmpty()) {
                        adRuleStore.rememberStrippedAdUrls(strippedAds)
                    }
                    patch(
                        id = id,
                        progress = progressOf(processed, total),
                        status = DownloadTask.STATUS_RUNNING,
                        total = total,
                        cached = contentCached,
                        adDetected = adDetected,
                        adRemoved = adRemoved,
                        error = null
                    )
                    Log.i(
                        TAG,
                        "task progress id=$id $processed/$total " +
                            "content=$contentCached ad=$adDetected removed=$adRemoved " +
                            "skip=$skippedCached net=$networkFetched"
                    )
                }
                // Only yield after real network work; resume skip should be fast.
                if (networkFetched > 0 && networkFetched % PROGRESS_EVERY == 0) {
                    delay(ITEM_YIELD_MS)
                }
            }

            if (strippedAds.isNotEmpty()) {
                adRuleStore.rememberStrippedAdUrls(strippedAds)
            }
            patch(
                id = id,
                progress = 100,
                status = DownloadTask.STATUS_COMPLETED,
                total = total,
                cached = contentCached,
                adDetected = adDetected,
                adRemoved = adRemoved,
                error = null
            )
            refreshCacheBytes()
            Log.i(
                TAG,
                "task completed id=$id total=$total content=$contentCached " +
                    "ad=$adDetected removed=$adRemoved skip=$skippedCached net=$networkFetched"
            )
        } catch (error: Exception) {
            Log.e(TAG, "task failed id=$id err=${error.message}", error)
            fail(id, error.message ?: "下载失败")
        } finally {
            activeTaskId.set(-1L)
            stopMode.set(STOP_NONE)
            refreshCacheBytes()
        }
    }

    private data class Classified(
        val isAd: Boolean,
        val removed: Boolean
    )

    private fun classifyMedia(
        playlistUrl: String,
        segmentUrl: String,
        preMarkedAd: Boolean
    ): Classified {
        if (!isMediaSegmentUrl(segmentUrl)) {
            return Classified(isAd = false, removed = false)
        }
        val fingerprint = cache.contentFingerprint(segmentUrl)
        val matched = adRuleStore.matchingAdRules(
            playlistUrl = playlistUrl,
            segmentUrl = segmentUrl,
            contentFingerprint = fingerprint,
            recordHits = false
        )
        val isAd = matched.isNotEmpty() || preMarkedAd
        if (!isAd) {
            return Classified(isAd = false, removed = false)
        }
        val hadBytes = cache.isCached(segmentUrl)
        if (hadBytes) {
            cache.removeData(segmentUrl)
        }
        return Classified(isAd = true, removed = hadBytes)
    }

    private data class ResourceItem(
        val url: String,
        val playlistUrl: String?,
        val isMedia: Boolean
    )

    private data class EpisodePlan(
        val resources: List<ResourceItem>,
        val mediaPlaylistUrl: String?
    )

    private suspend fun collectEpisodePlan(rootUrl: String): EpisodePlan {
        val ordered = linkedSetOf<String>()
        val mediaPlaylists = linkedSetOf<String>()
        var mediaPlaylistUrl: String? = null

        fun walk(playlistUrl: String, depth: Int) {
            if (depth > 2) return
            val body = downloadPlaylistText(playlistUrl) ?: return
            cache.writeText(playlistUrl, HLS_CONTENT_TYPE, body)
            val children = rewriter.extractChildManifestUrls(playlistUrl, body)
            val media = rewriter.extractMediaSegments(playlistUrl, body)
            if (media.isEmpty() && children.isNotEmpty()) {
                val pick = if (children.size == 1) children.first() else children[children.size / 2]
                walk(pick, depth + 1)
                return
            }
            if (media.isNotEmpty()) {
                mediaPlaylistUrl = playlistUrl
                mediaPlaylists.add(playlistUrl)
            }
            val rewritten = rewriter.rewrite(
                playlistUrl = playlistUrl,
                playlist = body,
                knownAdResourceUrls = emptySet()
            ) { url, _ -> url }
            rewritten.prefetchUrls.forEach { ordered.add(it) }
        }
        walk(rootUrl, 0)

        val mediaUrlSet = mediaPlaylistUrl?.let { pl ->
            rewriter.extractMediaSegments(pl, cache.cachedText(pl).orEmpty())
                .map { it.url }
                .toSet()
        }.orEmpty()

        val resources = ordered.map { url ->
            ResourceItem(
                url = url,
                playlistUrl = mediaPlaylistUrl,
                isMedia = url in mediaUrlSet || isMediaSegmentUrl(url)
            )
        }
        return EpisodePlan(resources = resources, mediaPlaylistUrl = mediaPlaylistUrl)
    }

    private fun downloadPlaylistText(url: String): String? {
        cache.cachedText(url)?.takeIf { it.isNotBlank() }?.let { return it }
        val request = Request.Builder().url(url).get().build()
        return okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.e(TAG, "playlist http ${response.code} $url")
                return@use null
            }
            response.body?.string()?.takeIf { it.isNotBlank() }
        }
    }

    private fun downloadOne(url: String): Boolean {
        return runCatching {
            val request = Request.Builder().url(url).get().build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.e(TAG, "segment http ${response.code} ${url.takeLast(48)}")
                    return@use false
                }
                val body = response.body ?: return@use false
                cache.writeFromStream(
                    url = url,
                    contentType = body.contentType()?.toString(),
                    input = body.byteStream()
                )
                true
            }
        }.getOrDefault(false)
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
            updatedAt = System.currentTimeMillis()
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
            updatedAt = System.currentTimeMillis()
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
        private const val STOP_NONE = 0L
        private const val STOP_PAUSE = 1L
        private const val STOP_CANCEL = 2L
    }
}
