package com.icinema.pages.player.core.hls

import kotlin.math.roundToLong

/**
 * Pure clean-timeline math for ad skipping.
 *
 * Clean timeline = original segment order with ad segments removed;
 * content durations are preserved, so a content segment's clean start is the
 * sum of durations of all non-ad segments before it.
 */
internal object HlsAdTimelineMath {

    /**
     * Clean-timeline position (ms) where playback should land to skip the ad run
     * starting at [adIndex]: accumulated duration of all non-ad segments before it.
     * The first non-ad segment after the ad run starts exactly at this position.
     * When only ads remain after [adIndex], this equals end-of-content on the clean timeline.
     *
     * @return null when [adIndex] is out of bounds.
     */
    fun cleanSeekTargetMs(
        durationsSeconds: List<Double?>,
        isAdFlags: List<Boolean>,
        adIndex: Int
    ): Long? {
        if (adIndex < 0 || adIndex >= durationsSeconds.size) return null
        var cleanSeconds = 0.0
        for (i in 0 until adIndex) {
            if (!isAdFlags[i]) {
                cleanSeconds += durationsSeconds[i] ?: 0.0
            }
        }
        return (cleanSeconds * 1000).roundToLong().coerceAtLeast(0L)
    }
}
