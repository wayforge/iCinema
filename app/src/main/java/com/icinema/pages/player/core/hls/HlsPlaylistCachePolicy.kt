package com.icinema.pages.player.core.hls

internal fun isHlsPlaylist(playlist: String): Boolean = playlist.lineSequence().firstOrNull()?.trim() == "#EXTM3U"

/** Master playlists are stable; media playlists without ENDLIST must be refreshed for live HLS. */
internal fun isReusableHlsPlaylist(playlist: String): Boolean {
    val lines = playlist.lineSequence().map(String::trim).toList()
    if (lines.firstOrNull() != "#EXTM3U") return false
    return lines.any { it.equals("#EXT-X-ENDLIST", ignoreCase = true) } ||
        lines.any { it.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) }
}
