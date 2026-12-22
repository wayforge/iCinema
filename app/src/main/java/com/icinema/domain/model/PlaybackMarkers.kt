package com.icinema.domain.model

data class PlaybackMarkerKey(val videoId: Long, val sourceKey: String)

enum class PlaybackMarkerKind { IntroEnd, OutroStart }

/** Fixed points on the original source clock, before any HLS ad cuts. */
data class PlaybackMarkers(
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    val introEnabled: Boolean = true,
    val outroEnabled: Boolean = true
) {
    companion object {
        /** The full source range means no skipping; either end may remain unset. */
        fun fromRange(startMs: Long, endMs: Long, durationMs: Long): PlaybackMarkers? {
            if (durationMs <= 0L || startMs < 0L || endMs > durationMs || startMs >= endMs) return null
            return PlaybackMarkers(startMs.takeIf { it > 0L }, endMs.takeIf { it < durationMs })
        }
    }

    val isEmpty: Boolean get() = introEndMs == null && outroStartMs == null
    val isValid: Boolean get() =
        (introEndMs == null || introEndMs > 0L) &&
            (outroStartMs == null || outroStartMs > 0L) &&
            (introEndMs == null || outroStartMs == null || introEndMs < outroStartMs)

    fun position(kind: PlaybackMarkerKind): Long? = when (kind) {
        PlaybackMarkerKind.IntroEnd -> introEndMs
        PlaybackMarkerKind.OutroStart -> outroStartMs
    }

    fun enabled(kind: PlaybackMarkerKind): Boolean = when (kind) {
        PlaybackMarkerKind.IntroEnd -> introEnabled
        PlaybackMarkerKind.OutroStart -> outroEnabled
    }

    fun mark(kind: PlaybackMarkerKind, positionMs: Long, durationMs: Long): PlaybackMarkers? {
        if (durationMs <= 0L || positionMs <= 0L || positionMs >= durationMs) return null
        val next = when (kind) {
            PlaybackMarkerKind.IntroEnd -> copy(introEndMs = positionMs, introEnabled = true)
            PlaybackMarkerKind.OutroStart -> copy(outroStartMs = positionMs, outroEnabled = true)
        }
        return next.takeIf { it.isValid }
    }

    fun clear(kind: PlaybackMarkerKind): PlaybackMarkers = when (kind) {
        PlaybackMarkerKind.IntroEnd -> copy(introEndMs = null, introEnabled = true)
        PlaybackMarkerKind.OutroStart -> copy(outroStartMs = null, outroEnabled = true)
    }

    fun setEnabled(kind: PlaybackMarkerKind, enabled: Boolean): PlaybackMarkers = when (kind) {
        PlaybackMarkerKind.IntroEnd -> copy(introEnabled = enabled)
        PlaybackMarkerKind.OutroStart -> copy(outroEnabled = enabled)
    }

    fun startPosition(positionMs: Long, durationMs: Long): Long {
        val intro = introEndMs?.takeIf { isValid && introEnabled && it in 1L until durationMs }
        return maxOf(positionMs.coerceAtLeast(0L), intro ?: 0L)
    }
}
