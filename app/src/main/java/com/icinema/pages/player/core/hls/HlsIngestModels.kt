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
