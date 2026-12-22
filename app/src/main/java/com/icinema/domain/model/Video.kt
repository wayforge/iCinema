package com.icinema.domain.model

import java.net.URI

/**
 * Domain 层视频模型
 * 由 domain 层使用，不依赖 data 层
 */
data class Video(
    val id: Long,
    val name: String,
    val pic: String,
    val picThumb: String?,
    val actor: String?,
    val director: String?,
    val content: String?,
    val area: String?,
    val year: String?,
    val typeId: Int?,
    val typeName: String?,
    val playFrom: String?,
    val playUrl: String?,
    val total: Int?,
    // Null only for legacy cached records; new remote data never reconstructs CMS strings.
    val structuredPlaySources: List<PlaySource>? = null
) {
    val playSources: List<PlaySource>
        get() = toPlaySources()

    /**
     * 向后兼容 detail 现有选源/选集 UI。
     */
    val playGroups: List<Pair<String, List<Pair<String, String>>>>
        get() = playSources.map { source ->
            source.key to source.episodes.map { it.title to it.url }
        }

    fun toPlaySources(): List<PlaySource> {
        structuredPlaySources?.let { return it }
        if (playFrom.isNullOrBlank() || playUrl.isNullOrBlank()) return emptyList()

        val sourceList = playFrom.split("$$$")
            .map { it.trim() }
        val urlGroupList = playUrl.split("$$$")

        return sourceList.mapIndexedNotNull { sourceIndex, sourceKey ->
            if (sourceKey.isEmpty()) return@mapIndexedNotNull null
            val episodes = parseEpisodeGroup(urlGroupList.getOrNull(sourceIndex).orEmpty())
            if (episodes.isEmpty()) null else PlaySource(key = sourceKey, episodes = episodes)
        }
    }

    private fun parseEpisodeGroup(group: String): List<PlayableEpisode> {
        return group.split("#")
            .mapIndexedNotNull { index, rawEpisode ->
                val parts = rawEpisode.split("$", limit = 2)
                if (parts.size != 2) {
                    return@mapIndexedNotNull null
                }

                val title = parts[0].trim().ifBlank { "第${index + 1}集" }
                val url = parts[1].trim()
                if (!isSupportedHlsUrl(url)) {
                    return@mapIndexedNotNull null
                }

                PlayableEpisode(
                    index = index,
                    title = title,
                    url = url,
                    isHls = true
                )
            }
    }
}

/** The playback gateway consumes HTTP HLS manifests; web player pages need a separate resolver. */
fun isSupportedHlsUrl(url: String): Boolean = runCatching {
    val uri = URI(url)
    (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) &&
        !uri.host.isNullOrBlank() && uri.path.orEmpty().endsWith(".m3u8", ignoreCase = true)
}.getOrDefault(false)
