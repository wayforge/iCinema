package com.icinema.pages.player

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackCheckpointWriterTest {
    @Test
    fun returningToTheLastPersistedPositionMustFollowAnInFlightNewerPosition() = runBlocking {
        val biz = BlockingProgressPort()
        val writer = PlaybackCheckpointWriter(biz)
        val identity = PlaybackIdentity(1L, 1L, "Video", "", "a", 0, "Episode", "https://fixture.invalid/index.m3u8")
        val sixtySeconds = PlaybackCheckpoint(identity, 60_000L, 120_000L)
        try {
            writer.enqueue(sixtySeconds)
            biz.awaitStored(1L, 60_000L)
            writer.enqueue(PlaybackCheckpoint(identity, 90_000L, 120_000L))
            // Entering the next save proves the writer finished persisting the earlier 60s.
            withTimeout(TIMEOUT_MS) { biz.ninetySecondWriteEntered.await() }
            writer.enqueue(sixtySeconds)

            // A separate episode is a queue barrier, so the assertion needs no sleeps or join API.
            writer.enqueue(PlaybackCheckpoint(identity.copy(sessionId = 2L, videoId = 2L), 1_000L, 120_000L))
            biz.releaseNinetySecondWrite.complete(Unit)
            biz.awaitStored(2L, 1_000L)

            assertEquals(60_000L, biz.loadSavedProgress(1L, "a", 0)!!.positionMs)
        } finally {
            biz.releaseNinetySecondWrite.complete(Unit)
            writer.close()
        }
    }

    /** The real writer drives these stored rows; the gate delays only the external persistence call. */
    private class BlockingProgressPort : PlayerBizPort by FakePlayerBizPort() {
        private val rows = ConcurrentHashMap<Triple<Long, String, Int>, PlaybackProgress>()
        private val stored = Channel<Pair<Long, Long>>(Channel.UNLIMITED)
        val ninetySecondWriteEntered = CompletableDeferred<Unit>()
        val releaseNinetySecondWrite = CompletableDeferred<Unit>()

        override suspend fun saveProgress(
            videoId: Long, videoName: String, videoPic: String, sourceKey: String,
            episodeIndex: Int, episodeTitle: String, positionMs: Long, durationMs: Long, originalPositionMs: Long?
        ) {
            if (videoId == 1L && positionMs == 90_000L) {
                ninetySecondWriteEntered.complete(Unit)
                releaseNinetySecondWrite.await()
            }
            rows[Triple(videoId, sourceKey, episodeIndex)] = PlaybackProgress(positionMs, durationMs, originalPositionMs)
            stored.send(videoId to positionMs)
        }

        override suspend fun loadSavedProgress(videoId: Long, sourceKey: String, episodeIndex: Int): PlaybackProgress? {
            return rows[Triple(videoId, sourceKey, episodeIndex)]
        }

        suspend fun awaitStored(videoId: Long, positionMs: Long) = withTimeout(TIMEOUT_MS) {
            while (stored.receive() != (videoId to positionMs)) {
                // Earlier rows may precede the checkpoint used as the queue barrier.
            }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
