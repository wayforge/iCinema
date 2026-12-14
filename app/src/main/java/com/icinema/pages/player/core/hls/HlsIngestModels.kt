package com.icinema.pages.player.core.hls

class HlsInspectionCacheMiss : java.io.IOException("目标片段尚未缓存，请联网后重试")

internal object HlsProxyFailure {
    const val HEADER = "X-iCinema-Hls-Failure"
    const val EXPIRED = "upstream-url-expired"
    const val OFFLINE_MISS = "offline-cache-miss"
    val expiredStatusCodes = setOf(401, 403, 404, 410)
}

enum class HlsIngestPhase {
    Idle,
    Ingesting,
    Ready,
    Failed
}

data class HlsIngestProgress(
    val rootUrl: String? = null,
    val phase: HlsIngestPhase = HlsIngestPhase.Idle,
    val ready: Boolean = false,
    val contentSegmentsTotal: Int = 0,
    val contentSegmentsCached: Int = 0,
    val adSegmentsDropped: Int = 0,
    val errorMessage: String? = null
) {
    val contentPercent: Int
        get() {
            if (contentSegmentsTotal <= 0) return if (ready) 100 else 0
            return ((contentSegmentsCached * 100L) / contentSegmentsTotal).toInt().coerceIn(0, 100)
        }
}

data class HlsPrepareResult(
    val playbackUrl: String,
    val originUrl: String,
    val target: HlsProxyTarget,
    val progress: HlsIngestProgress,
    val timeline: HlsPlaybackTimeline? = null
)

/**
 * Emitted when L1 classification identifies a downloaded media segment as an ad
 * after the playback manifest may already have been served to the player.
 */
data class HlsAdDetectedEvent(
    val rootUrl: String,
    val playlistUrl: String,
    val segmentUrl: String,
    val detectedAtMs: Long
) {
    /** Query-stripped identity used for dedup and skip evaluation. */
    val normalizedSegmentUrl: String
        get() = segmentUrl.trim().substringBefore('?')
}
