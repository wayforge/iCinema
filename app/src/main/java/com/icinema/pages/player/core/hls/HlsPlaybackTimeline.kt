package com.icinema.pages.player.core.hls

import kotlin.math.roundToLong

/** A VOD timeline shared by the published playlist and the player that reads it. */
class HlsPlaybackTimeline internal constructor(
    internal val playlistUrl: String,
    internal val segments: List<HlsMediaSegment>,
    internal val cutUrls: Set<String>,
    internal val canIdentifySegments: Boolean,
    internal val selectedChildren: Map<String, String> = emptyMap(),
    internal val manifests: Map<String, String> = emptyMap(),
    internal val markerAds: Set<String> = emptySet(),
    val inspectionEnabled: Boolean = false
) {
    private val entries = buildList {
        var playbackSeconds = 0.0
        for (segment in segments) {
            val start = segment.startSeconds ?: break
            val duration = segment.durationSeconds ?: break
            if (!start.isFinite() || !duration.isFinite() || duration <= 0) break
            if (segment.url in cutUrls) continue
            val end = playbackSeconds + duration
            add(Entry(segment, playbackSeconds.toMs(), end.toMs(), start.toMs(), (start + duration).toMs()))
            playbackSeconds = end
        }
    }

    /** The original playlist clock stays stable when the next session cuts different ads. */
    val durationMs: Long get() = entries.lastOrNull()?.playbackEndMs ?: 0L

    internal fun toOriginalMs(positionMs: Long): Long {
        if (cutUrls.isEmpty()) return positionMs
        val entry = entries.firstOrNull { positionMs < it.playbackEndMs } ?: entries.lastOrNull() ?: return positionMs
        return (entry.originalStartMs + positionMs - entry.playbackStartMs)
            .coerceIn(entry.originalStartMs, entry.originalEndMs)
    }

    internal fun toPlaybackMs(originalMs: Long): Long {
        if (cutUrls.isEmpty()) return originalMs
        val entry = entries.firstOrNull { originalMs < it.originalEndMs } ?: entries.lastOrNull() ?: return originalMs
        return (entry.playbackStartMs + originalMs - entry.originalStartMs)
            .coerceIn(entry.playbackStartMs, entry.playbackEndMs)
    }

    internal fun segmentAt(positionMs: Long): HlsMediaSegment? = entries.firstOrNull {
        positionMs >= it.playbackStartMs && positionMs < it.playbackEndMs
    }?.let { it.segment.copy(startSeconds = it.playbackStartMs / 1000.0) }

    internal fun snapOutOfAd(positionMs: Long, isAd: (String) -> Boolean): Long {
        if (!canIdentifySegments) return positionMs
        val index = entries.indexOfFirst { positionMs >= it.playbackStartMs && positionMs < it.playbackEndMs }
        if (index < 0 || !isAd(entries[index].segment.url)) return positionMs
        val nextContent = entries.asSequence().drop(index + 1).firstOrNull { !isAd(it.segment.url) }
        if (nextContent != null) return nextContent.playbackStartMs
        // An overbroad rule must not seek past the entire episode.
        return if ((0 until index).any { !isAd(entries[it].segment.url) }) entries.last().playbackEndMs else positionMs
    }

    private data class Entry(
        val segment: HlsMediaSegment,
        val playbackStartMs: Long,
        val playbackEndMs: Long,
        val originalStartMs: Long,
        val originalEndMs: Long
    )

    private fun Double.toMs(): Long = (this * 1000).roundToLong()
}
