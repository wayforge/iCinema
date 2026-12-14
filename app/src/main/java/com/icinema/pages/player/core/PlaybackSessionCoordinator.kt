package com.icinema.pages.player.core

import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.cast.CastSessionId
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns playback ingest across screens and casting; offline downloads have their own worker. */
@Singleton
class PlaybackSessionCoordinator @Inject constructor(
    private val gateway: HlsPlaybackGateway,
    private val castController: CastController
) {
    internal class CastSession(val id: CastSessionId, val origin: String)

    private val lock = Any()
    private val castMutex = Mutex()
    private val owners = mutableMapOf<Any, String>()
    private var activeCast: CastSession? = null

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            castController.state.collect {
                synchronized(lock) {
                    val current = castController.state.value
                    if (!current.isCasting && !current.isConnecting) {
                        val previous = activeCast
                        activeCast = null
                        previous?.origin?.let(::cancelIfUnused)
                    }
                }
            }
        }
    }

    fun retain(owner: Any, origin: String) = synchronized(lock) {
        val previous = owners.put(owner, origin)
        if (previous != null && previous != origin) cancelIfUnused(previous)
    }

    fun release(owner: Any) = synchronized(lock) {
        owners.remove(owner)?.let(::cancelIfUnused)
    }

    internal fun activeCastSession(): CastSession? = synchronized(lock) {
        val current = castController.state.value
        val sessionId = current.mediaSessionId
        activeCast?.takeIf { current.isCasting && (sessionId == null || it.id === sessionId) }
    }

    suspend fun cast(origin: String, deviceId: String, media: CastMedia): Result<Unit> {
        val session = CastSession(media.sessionId ?: CastSessionId(), origin)
        retain(session, origin)
        try {
            return castMutex.withLock {
                var completed = false
                try {
                    castController.cast(deviceId, media.copy(sessionId = session.id)).also {
                        completed = it.isSuccess
                    }
                } finally {
                    synchronized(lock) {
                        val current = castController.state.value
                        // A cancelled caller may have installed the media; transport state is authoritative.
                        // Controllers that do not expose a session ID can confirm with a successful result.
                        val sessionId = current.mediaSessionId
                        if (current.isCasting && (sessionId === session.id || (sessionId == null && completed))) {
                            val previous = activeCast
                            activeCast = session
                            previous?.origin?.let(::cancelIfUnused)
                        }
                    }
                }
            }
        } finally {
            release(session)
        }
    }

    private fun cancelIfUnused(origin: String) {
        if (origin != activeCast?.origin && origin !in owners.values && gateway.activeOriginUrl() == origin) {
            gateway.cancelEpisodeIngest()
        }
    }
}
