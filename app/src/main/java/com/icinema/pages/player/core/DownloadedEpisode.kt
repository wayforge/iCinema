package com.icinema.pages.player

import com.icinema.domain.model.DownloadTask
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.isSupportedHlsUrl

internal fun DownloadTask.toPlayableEpisode(): PlayableEpisode? {
    if ((!canPlay && !needsRepair) || videoId <= 0L || episodeIndex < 0 || !isSupportedHlsUrl(sourceUrl)) return null
    return PlayableEpisode(episodeIndex, episodeTitle.ifBlank { "第${episodeIndex + 1}集" }, sourceUrl, isHls = true)
}
