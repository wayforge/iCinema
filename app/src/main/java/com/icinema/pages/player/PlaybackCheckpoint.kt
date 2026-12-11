package com.icinema.pages.player

import android.util.Log
import com.icinema.pages.player.core.hls.HlsPlaybackTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Installed media identity, independent of the next selection shown by the UI. */
internal data class PlaybackIdentity(
    val sessionId: Long,
    val videoId: Long,
    val videoName: String,
    val videoPic: String,
    val sourceKey: String,
    val episodeIndex: Int,
    val episodeTitle: String,
    val originUrl: String,
    val timeline: HlsPlaybackTimeline? = null
) {
    val mediaId: String get() = "$sessionId:$videoId:$sourceKey:$episodeIndex"
    val castTitle: String get() = listOf(videoName, episodeTitle)
        .filter { it.isNotBlank() }.joinToString(" - ").ifBlank { "iCinema" }
}

internal data class PlaybackCheckpoint(
    val identity: PlaybackIdentity,
    val positionMs: Long,
    val durationMs: Long,
    val completed: Boolean = false
)

/** A single writer drains captured checkpoints even after the ViewModel's scope is cancelled. */
internal class PlaybackCheckpointWriter(private val bizPort: PlayerBizPort) {
    private val checkpoints = Channel<PlaybackCheckpoint>(Channel.UNLIMITED)

    init {
        CoroutineScope(Dispatchers.IO).launch {
            val completedSessions = hashSetOf<Long>()
            for (checkpoint in checkpoints) {
                val identity = checkpoint.identity
                if (identity.sessionId in completedSessions) continue
                try {
                    // Completion must also work for a short episode with no earlier periodic save.
                    bizPort.saveProgress(
                        videoId = identity.videoId,
                        videoName = identity.videoName,
                        videoPic = identity.videoPic,
                        sourceKey = identity.sourceKey,
                        episodeIndex = identity.episodeIndex,
                        episodeTitle = identity.episodeTitle,
                        positionMs = checkpoint.positionMs,
                        durationMs = checkpoint.durationMs,
                        originalPositionMs = identity.timeline?.toOriginalMs(checkpoint.positionMs)
                    )
                    if (checkpoint.completed) {
                        bizPort.markProgressCompleted(identity.videoId, identity.sourceKey, identity.episodeIndex)
                        completedSessions.add(identity.sessionId)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Log.e("iCinemaPlayer", "Unable to persist playback checkpoint", error)
                }
            }
        }
    }

    fun enqueue(checkpoint: PlaybackCheckpoint): Boolean {
        if (checkpoint.durationMs <= 0L || checkpoint.positionMs < 0L) return false
        return checkpoints.trySend(checkpoint).isSuccess
    }

    fun close() {
        checkpoints.close()
    }
}
