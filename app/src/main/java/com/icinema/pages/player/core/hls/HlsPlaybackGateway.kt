package com.icinema.pages.player.core.hls

import android.util.Log
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.withContext

/**
 * Unified entry for local playback and cast: L1 ingest until first content TS ready,
 * freeze known ads into the VOD playlist, then L2 proxy URL.
 */
@Singleton
class HlsPlaybackGateway @Inject constructor(
    private val deliveryProxy: HlsDeliveryProxy,
    private val ingestEngine: HlsIngestEngine,
    private val adRuleStore: HlsAdRuleStore
) {
    suspend fun prepare(
        originUrl: String,
        target: HlsProxyTarget
    ): Result<HlsPrepareResult> {
        return runCatching {
            Log.i(TAG, "prepare begin target=$target url=${originUrl.take(120)}")
            // Download page / prior cache: if first content TS exists, open proxy immediately.
            // awaitReady also tries disk first, then networks only for missing prefix.
            val ready = ingestEngine.awaitReady(originUrl)
            val fromDisk = ready && ingestEngine.progress.value.ready
            if (!ready) {
                val detail = ingestEngine.progress.value.errorMessage
                    ?: "片源准备超时，请检查网络后重试"
                Log.e(TAG, "prepare not ready: $detail")
                error(detail)
            }
            ingestEngine.freezeAdIndex(originUrl)
            val playbackUrl = deliveryProxy.proxyUrl(
                originUrl = originUrl,
                type = HlsProxyResourceType.Manifest,
                target = target
            )
            val progress = ingestEngine.progress.value
            Log.i(
                TAG,
                "prepare OK fromDisk=$fromDisk target=$target " +
                    "content=${progress.contentSegmentsCached}/${progress.contentSegmentsTotal} " +
                    "ads=${progress.adSegmentsDropped} proxy=$playbackUrl"
            )
            HlsPrepareResult(
                playbackUrl = playbackUrl,
                originUrl = originUrl,
                target = target,
                progress = progress
            )
        }
    }

    fun preparePlaybackUrl(originUrl: String): String {
        ingestEngine.startSession(originUrl)
        return deliveryProxy.proxyUrl(
            originUrl = originUrl,
            type = HlsProxyResourceType.Manifest,
            target = HlsProxyTarget.Loopback
        )
    }

    fun resourcePlaybackUrl(originUrl: String): String {
        return deliveryProxy.resourceUrl(originUrl, HlsProxyTarget.Loopback)
    }

    suspend fun prepareSegmentPreview(
        playlistUrl: String,
        segmentUrl: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            deliveryProxy.prepareSegmentPreview(playlistUrl, segmentUrl)
        }
    }

    fun prefetchNextEpisodeManifest(originUrl: String) {
        Log.i(TAG, "prefetch next manifest url=${originUrl.take(120)}")
        ingestEngine.prefetchManifest(originUrl, includeInitialResources = false)
    }

    fun cancelEpisodeIngest() {
        Log.i(TAG, "cancel episode ingest")
        ingestEngine.cancelSession()
    }

    fun contentBufferedUntilMs(originUrl: String, playbackPositionMs: Long): Long {
        return ingestEngine.contentBufferedUntilMs(originUrl, playbackPositionMs)
    }

    /** Mid-playback ad detections that may require a clean-playlist reload to skip. */
    val hlsAdDetectedEvents: SharedFlow<HlsAdDetectedEvent>
        get() = ingestEngine.adDetectedEvents

    fun activeOriginUrl(): String? = ingestEngine.activeRoot()

    /** If [positionMs] is inside an ad still on the frozen player timeline, snap past it. */
    fun snapOutOfAd(originUrl: String, positionMs: Long): Long {
        return ingestEngine.snapOutOfAd(originUrl, positionMs)
    }

    fun markCurrentSegmentAsAd(
        originUrl: String,
        playbackPositionMs: Long,
        videoTitle: String,
        episodeTitle: String
    ): Result<MarkedHlsAdSegment> {
        return deliveryProxy.markCurrentSegmentAsAd(
            originUrl = originUrl,
            playbackPositionMs = playbackPositionMs,
            videoTitle = videoTitle,
            episodeTitle = episodeTitle
        )
    }

    fun recordDetectedSegment(
        candidate: HlsAdDetectionCandidate,
        videoTitle: String,
        episodeTitle: String
    ) {
        val durationSeconds = candidate.segmentStartPositionMs
            ?.let { start -> candidate.segmentEndPositionMs?.minus(start) }
            ?.takeIf { it > 0L }
            ?.div(1000.0)
            ?: candidate.rule.durationSeconds
        adRuleStore.recordDetectedSegment(
            rule = candidate.rule,
            playlistUrl = candidate.playlistUrl,
            segmentUrl = candidate.segmentUrl,
            segmentStartPositionMs = candidate.segmentStartPositionMs,
            segmentEndPositionMs = candidate.segmentEndPositionMs,
            durationSeconds = durationSeconds,
            contentFingerprint = candidate.contentFingerprint,
            videoTitle = videoTitle,
            episodeTitle = episodeTitle,
            detectedBy = when {
                candidate.contentFingerprint != null &&
                    candidate.rule.contentSha256 == candidate.contentFingerprint.sha256 ->
                    if (candidate.rule.matchScope == HlsAdMatchScope.GlobalFingerprint) {
                        "全局内容指纹"
                    } else {
                        "内容指纹"
                    }
                candidate.rule.matchScope == HlsAdMatchScope.GlobalFingerprint -> "全局内容指纹"
                else -> "规则匹配"
            }
        )
    }

    private companion object {
        private const val TAG = "iCinemaHlsGateway"
    }
}
