package com.icinema.pages.player.core.hls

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
    val progress: HlsIngestProgress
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
