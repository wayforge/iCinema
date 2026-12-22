package com.icinema.pages.player.core

import com.icinema.domain.model.PlaybackMarkers

/** One logical episode playback, not one progress tick or player preparation attempt. */
class PlaybackMarkerPolicy {
    private var edited = false
    private var watchingOutro = false
    private var advanced = false

    fun onMarkersEdited() {
        edited = true
    }

    fun onSeek(markers: PlaybackMarkers, originalPositionMs: Long) {
        watchingOutro = markers.outroStartMs?.let { originalPositionMs >= it } == true
    }

    fun shouldAdvance(
        markers: PlaybackMarkers,
        originalPositionMs: Long,
        originalDurationMs: Long,
        hasNext: Boolean,
        autoPlayNext: Boolean
    ): Boolean {
        if (edited || watchingOutro || advanced || !hasNext || !autoPlayNext || !markers.isValid || !markers.outroEnabled) return false
        val outro = markers.outroStartMs?.takeIf { it in 1L until originalDurationMs } ?: return false
        if (originalPositionMs < outro) return false
        advanced = true
        return true
    }
}
