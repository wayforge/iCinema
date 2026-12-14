package com.icinema.cast

import kotlinx.coroutines.flow.StateFlow

data class CastDevice(
    val id: String,
    val name: String,
    val manufacturer: String = "",
    val modelName: String = ""
)

data class CastMedia(
    val url: String,
    val title: String,
    val subtitle: String = "",
    val imageUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val contentType: String = HLS_CONTENT_TYPE,
    val sessionId: CastSessionId? = null,
    val playWhenReady: Boolean = true
) {
    companion object {
        const val HLS_CONTENT_TYPE = "application/vnd.apple.mpegurl"
    }
}

/** A remote media commit, distinct even when the same URL and title are cast again. */
class CastSessionId

data class CastState(
    val isSearching: Boolean = false,
    val isConnecting: Boolean = false,
    val devices: List<CastDevice> = emptyList(),
    val connectedDevice: CastDevice? = null,
    val isCasting: Boolean = false,
    val isPlaying: Boolean = false,
    val currentMediaTitle: String = "",
    val currentMediaSubtitle: String = "",
    val currentMediaImageUrl: String = "",
    val currentPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null,
    val mediaSessionId: CastSessionId? = null
)

interface CastController {
    val state: StateFlow<CastState>

    suspend fun startDiscovery(timeoutMs: Long = 8_000L)

    suspend fun cast(deviceId: String, media: CastMedia): Result<Unit>

    suspend fun play(): Result<Unit>

    suspend fun pause(): Result<Unit>

    suspend fun setPlaying(playing: Boolean, expectedSession: CastSessionId?): Result<Unit> {
        val current = state.value
        if (!current.isCasting || current.mediaSessionId !== expectedSession) {
            return Result.failure(IllegalStateException("投屏媒体已切换"))
        }
        return if (playing) play() else pause()
    }

    suspend fun seekTo(positionMs: Long): Result<Unit>

    suspend fun seekTo(positionMs: Long, expectedSession: CastSessionId?): Result<Unit> {
        val current = state.value
        if (!current.isCasting || current.mediaSessionId !== expectedSession) {
            return Result.failure(IllegalStateException("投屏媒体已切换"))
        }
        return seekTo(positionMs)
    }

    suspend fun refreshPlaybackPosition(): Result<Unit>

    suspend fun stopCasting(): Result<Long?>

    suspend fun stopCasting(expectedSession: CastSessionId?): Result<Long?> {
        if (state.value.mediaSessionId !== expectedSession) {
            return Result.failure(IllegalStateException("投屏媒体已切换"))
        }
        return stopCasting()
    }

    fun release()
}
