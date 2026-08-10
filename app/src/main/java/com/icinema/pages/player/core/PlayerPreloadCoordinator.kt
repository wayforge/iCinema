package com.icinema.pages.player.core

import com.icinema.domain.model.PlayableEpisode
import com.icinema.pages.player.core.hls.HlsPlaybackGateway
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlayerPreloadCoordinator @Inject constructor(
    private val hlsPlaybackGateway: HlsPlaybackGateway
) {
    fun preload(videoId: Long, sourceKey: String, episode: PlayableEpisode?) {
        if (episode == null || !episode.isHls) return
        hlsPlaybackGateway.prefetchNextEpisodeManifest(episode.url)
    }

    fun clearFor(videoId: Long, sourceKey: String, episodeIndex: Int) {
        // Reserved for keyed preload eviction; do not cancel active episode ingest here.
    }

    fun release() {
        hlsPlaybackGateway.cancelEpisodeIngest()
    }
}
