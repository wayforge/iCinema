package com.icinema.pages.player.core

import com.icinema.cast.CastController
import com.icinema.cast.CastMedia
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Owns playback ingest across screens and casting; offline downloads have their own worker. */
@Singleton
class PlaybackSessionCoordinator @Inject constructor(
    private val gateway: HlsPlaybackGateway,
    private val castController: CastController
) {
    private val lock = Any()
    private val owners = mutableMapOf<Any, String>()
    private var castOrigin: String? = null

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            castController.state.collect {
                synchronized(lock) {
                    val current = castController.state.value
                    if (!current.isCasting && !current.isConnecting) {
                        val origin = castOrigin
                        castOrigin = null
                        origin?.let(::cancelIfUnused)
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

    suspend fun cast(origin: String, deviceId: String, media: CastMedia): Result<Unit> {
        // A connecting request must outlive the local owner's release, and release on cancellation.
        val pendingOwner = Any()
        retain(pendingOwner, origin)
        try {
            val result = castController.cast(deviceId, media)
            if (result.isSuccess) {
                synchronized(lock) {
                    val previous = castOrigin
                    castOrigin = origin
                    if (previous != null && previous != origin) cancelIfUnused(previous)
                }
            }
            return result
        } finally {
            release(pendingOwner)
        }
    }

    private fun cancelIfUnused(origin: String) {
        if (origin != castOrigin && origin !in owners.values && gateway.activeOriginUrl() == origin) {
            gateway.cancelEpisodeIngest()
        }
    }
}
