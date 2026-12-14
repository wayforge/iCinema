package com.icinema.pages.player.core

import android.graphics.Bitmap
import android.os.Handler
import android.util.Log
import com.icinema.pages.player.core.hls.HlsAdRange
import com.icinema.pages.player.core.hls.HlsPlaybackInspection
import com.icinema.pages.player.core.hls.HlsPlaybackTimeline
import com.icinema.pages.player.core.hls.HlsInspectionCacheMiss
import com.icinema.pages.player.core.hls.HlsVideoLoadProgress
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ensureActive

data class AdPlaybackState(
    val enabled: Boolean = false,
    val holding: Boolean = false,
    val heldFrame: Bitmap? = null,
    val heldPositionMs: Long = 0L,
    val targetMs: Long = 0L,
    val checkedSegments: Int = 0,
    val ads: List<HlsAdRange> = emptyList(),
    val error: String? = null,
    val willResume: Boolean = true,
    val cacheMissing: Boolean = false,
    val loading: HlsVideoLoadProgress = HlsVideoLoadProgress(),
    val waitingForFrame: Boolean = false
)

/** Main-thread owner of inspection, boundary stops and user playback intent. */
class AdPlaybackController(
    private val player: ExoPlayer,
    private val inspection: HlsPlaybackInspection,
    private val scope: CoroutineScope
) {
    private val mutableState = MutableStateFlow(AdPlaybackState())
    val state = mutableState.asStateFlow()
    private val handler = Handler(player.applicationLooper)
    private var session: HlsPlaybackInspection.Session? = null
    private var window: HlsPlaybackInspection.Window? = null
    private var task: Job? = null
    private var progressTask: Job? = null
    private var boundary: PlayerMessage? = null
    @Volatile private var epoch = 0L
    private var desiredPlaying = true
    private var foreground = true
    private var frameReady: CompletableDeferred<Unit>? = null
    @Volatile private var awaitingTarget: Long? = null
    private var previousSurfaceTimestamp = 0L
    private var currentFrameConfirmed = false
    private var lastFrameMs: Long? = null
    private var lastFrameRejection: String? = null
    var captureFrame: (() -> Bitmap?)? = null
    var surfaceTimestamp: (() -> Long)? = null

    val enabled: Boolean get() = session != null
    val heldPositionMs: Long? get() = state.value.takeIf { it.holding }?.heldPositionMs
    val pendingTargetMs: Long? get() = state.value.takeIf { it.holding }?.targetMs
    val preparedOffline: Boolean get() = session?.allowNetwork == false

    init {
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
                if (enabled && this@AdPlaybackController.state.value.holding) logPreparation("player_state=$state")
            }

            override fun onLoadStarted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                                       mediaLoadData: MediaLoadData) {
                logLoad("load_started", loadEventInfo, mediaLoadData)
            }

            override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                                         mediaLoadData: MediaLoadData) {
                logLoad("load_completed", loadEventInfo, mediaLoadData)
            }

            override fun onLoadCanceled(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo,
                                        mediaLoadData: MediaLoadData) {
                logLoad("load_canceled", loadEventInfo, mediaLoadData)
            }

            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                                    initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (enabled && state.value.holding) logPreparation("decoder_initialized durationMs=$initializationDurationMs")
            }
        })
        player.setVideoFrameMetadataListener(VideoFrameMetadataListener frame@{ timeUs, releaseTimeNs, _, _ ->
            if (awaitingTarget == null) return@frame
            val deliveredEpoch = epoch
            val delayMs = ((releaseTimeNs - System.nanoTime()) / 1_000_000L).coerceIn(0L, 1_000L) + 32L
            handler.postDelayed({ confirmFrame(deliveredEpoch, timeUs / 1000L) }, delayMs)
        })
    }

    private fun confirmFrame(deliveredEpoch: Long, frameMs: Long) {
        val target = awaitingTarget ?: return
        if (deliveredEpoch != epoch || !state.value.holding) return
        if (lastFrameMs != frameMs) {
            lastFrameMs = frameMs
            logPreparation("frame")
        }
        if (frameMs < target - 50L || frameMs > target + 2_000L || state.value.ads.any { frameMs in it }) {
            lastFrameRejection = "outside_target_or_ad"
            return
        }
        val textureTimestamp = surfaceTimestamp?.invoke() ?: 0L
        if (textureTimestamp == 0L || textureTimestamp == previousSurfaceTimestamp) {
            lastFrameRejection = "texture_unchanged"
            handler.postDelayed({ confirmFrame(deliveredEpoch, frameMs) }, 16L)
            return
        }
        if (player.currentPosition < target - 50L) {
            lastFrameRejection = "position_before_target"
            return
        }
        logPreparation("frame_confirmed")
        awaitingTarget = null
        currentFrameConfirmed = true
        mutableState.value = state.value.copy(holding = false, heldFrame = null, error = null, waitingForFrame = false)
        frameReady?.complete(Unit)
        if (desiredPlaying && foreground) player.play()
    }

    suspend fun prepare(rootUrl: String, timeline: HlsPlaybackTimeline?, positionMs: Long,
                        allowNetwork: Boolean, playWhenReady: Boolean): Long {
        detach()
        desiredPlaying = playWhenReady
        session = timeline?.let { inspection.session(rootUrl, it, allowNetwork) }
        val current = session ?: return positionMs
        progressTask = scope.launch {
            while (session === current) {
                val loading = withContext(Dispatchers.IO) { inspection.progress(current) }
                if (session === current) mutableState.value = state.value.copy(loading = loading)
                delay(500L)
            }
        }
        mutableState.value = AdPlaybackState(enabled = true, holding = true,
            heldPositionMs = positionMs, targetMs = positionMs, willResume = desiredPlaying)
        val currentEpoch = epoch
        val ready = inspection.inspect(current, positionMs) { count ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                if (epoch == currentEpoch) mutableState.value = state.value.copy(checkedSegments = count)
            }
        }
        if (epoch != currentEpoch) throw CancellationException("Playback preparation superseded")
        window = ready
        mutableState.value = state.value.copy(targetMs = ready.startMs, ads = ready.ads)
        return ready.startMs
    }

    /** Called after installing the media item, before prepare/play can expose its first frame. */
    fun installed() {
        if (!enabled) return
        if (state.value.targetMs >= (session?.durationMs ?: Long.MAX_VALUE)) {
            mutableState.value = state.value.copy(holding = false)
            return
        }
        previousSurfaceTimestamp = surfaceTimestamp?.invoke() ?: 0L
        awaitingTarget = state.value.targetMs
        mutableState.value = state.value.copy(waitingForFrame = true)
        lastFrameMs = null
        lastFrameRejection = null
        logPreparation("installed")
        val pendingFrame = CompletableDeferred<Unit>()
        frameReady = pendingFrame
        val installedEpoch = epoch
        armBoundary()
        task = scope.launch {
            var waitingForFrame = true
            try {
                withTimeout(15_000L) { pendingFrame.await() }
                if (epoch != installedEpoch) return@launch
                waitingForFrame = false
                watch()
            } catch (error: Exception) {
                if (epoch != installedEpoch) return@launch
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                fail(if (error is kotlinx.coroutines.TimeoutCancellationException) {
                    if (waitingForFrame) "后续画面准备超时，请重试" else "片段检查超时，请重试或切换线路"
                }
                    else error.message ?: "片段检查失败，请重试或切换线路", error is HlsInspectionCacheMiss)
            }
        }
    }

    fun seek(positionMs: Long): Boolean {
        val current = session ?: return false
        val target = positionMs.coerceIn(0L, current.durationMs)
        request(target)
        return true
    }

    fun toggle(): Boolean {
        if (!enabled) return false
        desiredPlaying = if (state.value.holding) !desiredPlaying else !player.playWhenReady
        mutableState.value = state.value.copy(willResume = desiredPlaying)
        if (desiredPlaying && !state.value.holding && foreground) player.play() else player.pause()
        return true
    }

    fun playWhenPermitted() {
        desiredPlaying = true
        mutableState.value = state.value.copy(willResume = true)
        if (enabled && !state.value.holding && foreground) player.play()
    }

    fun setForeground(value: Boolean) {
        foreground = value
        if (!value && enabled) {
            desiredPlaying = false
            mutableState.value = state.value.copy(willResume = false)
            player.pause()
        }
    }

    fun recheck() {
        if (enabled) request(pendingTargetMs ?: player.currentPosition)
    }

    fun speedChanged() {
        if (enabled) armBoundary()
    }

    fun bufferedUntil(positionMs: Long, playerBufferedMs: Long): Long =
        window?.let { minOf(playerBufferedMs, it.playableUntilMs).coerceAtLeast(positionMs) } ?: playerBufferedMs

    fun detach() {
        epoch += 1L
        task?.cancel()
        task = null
        boundary?.cancel()
        boundary = null
        frameReady?.cancel()
        frameReady = null
        awaitingTarget = null
        progressTask?.cancel()
        progressTask = null
        session?.let(inspection::close)
        session = null
        window = null
        currentFrameConfirmed = false
        mutableState.value = AdPlaybackState()
    }

    private fun request(targetMs: Long) {
        val current = session ?: return
        inspection.retry(current)
        val oldTask = task
        epoch += 1L
        val requestEpoch = epoch
        oldTask?.cancel()
        boundary?.cancel()
        boundary = null
        awaitingTarget = null
        frameReady?.cancel()
        player.pause()
        val previous = state.value
        val frame = previous.heldFrame ?: runCatching { captureFrame?.invoke() }.getOrNull()
        mutableState.value = previous.copy(holding = true, heldFrame = frame,
            heldPositionMs = if (previous.holding) previous.heldPositionMs else player.currentPosition,
            targetMs = targetMs, checkedSegments = 0, error = null, willResume = desiredPlaying,
            cacheMissing = false, waitingForFrame = false)
        lastFrameMs = null
        lastFrameRejection = null
        logPreparation("request")
        task = scope.launch {
            var waitingForFrame = false
            try {
                oldTask?.join() // One writer per inspection session, including after rapid seeks.
                logPreparation("prior_task_joined")
                val ready = inspection.inspect(current, targetMs) { count ->
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                        if (epoch == requestEpoch) mutableState.value = state.value.copy(checkedSegments = count)
                    }
                }
                if (epoch != requestEpoch) return@launch
                window = ready
                mutableState.value = state.value.copy(targetMs = ready.startMs, ads = ready.ads)
                logPreparation("inspection_ready gate=${ready.playableUntilMs} checked=${ready.checkedUntilMs}")
                val samePosition = player.currentPosition == ready.startMs
                if (samePosition && currentFrameConfirmed && frame != null && ready.ads.none { ready.startMs in it }) {
                    // A same-millisecond seek may be a Media3 no-op. The checked current
                    // frame already belongs to this session; do not wait for a new one.
                    mutableState.value = state.value.copy(holding = false, heldFrame = null)
                    armBoundary()
                    if (desiredPlaying && foreground && !state.value.holding) player.play()
                    watch()
                    return@launch
                }
                val reusePeriod = player.playerError == null &&
                    (player.playbackState == androidx.media3.common.Player.STATE_READY ||
                        player.playbackState == androidx.media3.common.Player.STATE_BUFFERING)
                currentFrameConfirmed = false
                // A loading period also accepts a new target. Rapid seeks must not tear
                // down the manifest, sample queues and decoder on every BUFFERING event.
                if (!reusePeriod) player.stop()
                awaitingTarget = ready.startMs
                mutableState.value = state.value.copy(waitingForFrame = true)
                previousSurfaceTimestamp = surfaceTimestamp?.invoke() ?: 0L
                val pendingFrame = CompletableDeferred<Unit>()
                frameReady = pendingFrame
                armBoundary()
                player.seekTo(ready.startMs)
                if (!reusePeriod) player.prepare()
                logPreparation(if (reusePeriod) "cached_seek" else "decoder_reprepare")
                if (epoch != requestEpoch) return@launch
                if (ready.startMs >= current.durationMs) {
                    awaitingTarget = null
                    mutableState.value = state.value.copy(holding = false, heldFrame = null)
                    if (desiredPlaying && foreground) player.play()
                } else {
                    waitingForFrame = true
                    if (reusePeriod && withTimeoutOrNull(1_200L) { pendingFrame.await(); true } != true) {
                        // Some HLS seeks reset queues despite the buffered clock. Only then
                        // rebuild the period, avoiding the old loader dependency without
                        // charging every successfully buffered seek a decoder restart.
                        if (epoch != requestEpoch) return@launch
                        player.stop()
                        previousSurfaceTimestamp = surfaceTimestamp?.invoke() ?: 0L
                        player.seekTo(ready.startMs)
                        player.prepare()
                        logPreparation("cached_seek_reprepare")
                    }
                    withTimeout(15_000L) { pendingFrame.await() }
                }
                waitingForFrame = false
                watch()
            } catch (error: Exception) {
                if (epoch != requestEpoch) return@launch
                if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                fail(if (error is kotlinx.coroutines.TimeoutCancellationException) {
                    if (waitingForFrame) "后续画面准备超时，请重试" else "片段检查超时，请重试或切换线路"
                }
                    else error.message ?: "片段准备失败，请重试或切换线路", error is HlsInspectionCacheMiss)
            }
        }
    }

    private suspend fun watch() {
        while (enabled) {
            delay(250L)
            val current = session ?: return
            if (inspection.rulesChanged(current)) {
                request(player.currentPosition)
                return
            }
            val position = player.currentPosition
            val ready = withContext(Dispatchers.IO) {
                val context = kotlinx.coroutines.currentCoroutineContext()
                inspection.updatePosition(current, position) { context.ensureActive() }
                inspection.snapshot(current, position) { context.ensureActive() }
            }
            if (session !== current) return
            window = ready
            mutableState.value = state.value.copy(ads = ready.ads)
            armBoundary()
        }
    }

    private fun armBoundary() {
        boundary?.cancel()
        val ready = window ?: return
        val current = session ?: return
        if (ready.playableUntilMs >= current.durationMs) return
        val gate = ready.playableUntilMs
        val expectedEpoch = epoch
        val marginMs = (150L * player.playbackParameters.speed).toLong().coerceAtLeast(150L)
        boundary = player.createMessage { _, _ ->
            if (epoch == expectedEpoch && !state.value.holding) {
                request(if (ready.ads.any { gate in it }) gate else player.currentPosition)
            }
        }.setLooper(player.applicationLooper).setPosition((gate - marginMs).coerceAtLeast(ready.startMs))
            .setDeleteAfterDelivery(true).send()
        if (player.currentPosition >= gate - marginMs && !state.value.holding) {
            request(if (ready.ads.any { gate in it }) gate else player.currentPosition)
        }
    }

    private fun fail(message: String, cacheMissing: Boolean = false) {
        logPreparation("failed reason=$message")
        player.pause()
        awaitingTarget = null
        val previous = state.value
        mutableState.value = previous.copy(holding = true,
            heldFrame = previous.heldFrame ?: runCatching { captureFrame?.invoke() }.getOrNull(),
            heldPositionMs = if (previous.holding) previous.heldPositionMs else player.currentPosition,
            targetMs = if (previous.holding) previous.targetMs else player.currentPosition,
            error = message, willResume = desiredPlaying, cacheMissing = cacheMissing, waitingForFrame = false)
    }

    private fun logPreparation(stage: String) {
        Log.i("iCinemaAdPlayback", "$stage epoch=$epoch target=${state.value.targetMs} " +
            "position=${player.currentPosition} buffered=${player.bufferedPosition} " +
            "playbackState=${player.playbackState} frame=$lastFrameMs rejection=$lastFrameRejection " +
            "texture=${surfaceTimestamp?.invoke()} previousTexture=$previousSurfaceTimestamp")
    }

    private fun logLoad(stage: String, info: LoadEventInfo, data: MediaLoadData) {
        if (!enabled || !state.value.holding) return
        logPreparation("$stage id=${info.loadTaskId} type=${data.dataType} " +
            "startMs=${data.mediaStartTimeMs} endMs=${data.mediaEndTimeMs} " +
            "bytes=${info.bytesLoaded} durationMs=${info.loadDurationMs}")
    }
}
