package com.icinema.pages.player.core.hls

import kotlin.math.roundToLong

/**
 * Seek math on the **player** timeline (frozen playlist).
 * Ad segments still present in that playlist occupy time; skipping them
 * seeks to the end of the consecutive ad run, not a rewritten clean clock.
 */
internal object HlsAdTimelineMath {

    /**
     * Player-timeline position (ms) at the end of the ad run containing [adIndex]:
     * sum of all visible segment durations through that run (inclusive).
     * That is the start of the next content segment, or end-of-stream.
     */
    fun skipAdRunEndMs(
        durationsSeconds: List<Double?>,
        isAdFlags: List<Boolean>,
        adIndex: Int
    ): Long? {
        if (adIndex < 0 || adIndex >= durationsSeconds.size) return null
        var end = adIndex
        while (end + 1 < isAdFlags.size && isAdFlags[end + 1]) {
            end += 1
        }
        var seconds = 0.0
        for (i in 0..end) {
            seconds += durationsSeconds[i] ?: 0.0
        }
        return (seconds * 1000).roundToLong().coerceAtLeast(0L)
    }

    /**
     * If [positionMs] falls inside an ad run, snap forward to that run's end;
     * otherwise return [positionMs] unchanged.
     */
    fun snapOutOfAdMs(
        positionMs: Long,
        durationsSeconds: List<Double?>,
        isAdFlags: List<Boolean>
    ): Long {
        if (durationsSeconds.isEmpty() || durationsSeconds.size != isAdFlags.size) {
            return positionMs
        }
        val positionSeconds = positionMs.coerceAtLeast(0L) / 1000.0
        var elapsed = 0.0
        for (i in durationsSeconds.indices) {
            val duration = durationsSeconds[i] ?: 0.0
            val end = elapsed + duration
            if (positionSeconds >= elapsed && positionSeconds < end) {
                return if (isAdFlags[i]) {
                    skipAdRunEndMs(durationsSeconds, isAdFlags, i) ?: positionMs
                } else {
                    positionMs
                }
            }
            elapsed = end
        }
        return positionMs
    }
}
