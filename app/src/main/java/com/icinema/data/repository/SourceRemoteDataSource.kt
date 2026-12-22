package com.icinema.data.repository

import com.icinema.domain.model.Category
import com.icinema.domain.model.PlaySource
import com.icinema.domain.model.PlayableEpisode
import com.icinema.domain.model.Video
import com.icinema.source.api.*

/** Compatibility belongs to App, not the SDK. Only legacy-cms is exposed to legacy Long ids. */
class SourceRemoteDataSource(private val gateway: ContentGateway) {
    init { require(gateway.provider.id == LEGACY_PROVIDER) }

    suspend fun categories(): List<Category> = gateway.categories().getOrThrow().map {
        require(it.ref.providerId == LEGACY_PROVIDER)
        require(it.parent?.providerId.let { id -> id == null || id == LEGACY_PROVIDER })
        Category(it.ref.id.positiveInt(), it.name, it.parent?.id?.positiveInt())
    }

    suspend fun videos(page: Int, categoryId: Int?, keyword: String?): List<Video> {
        val token = PageToken.Number(page)
        val result = if (!keyword.isNullOrBlank()) gateway.search(keyword, token)
        else gateway.browse(categoryId?.let { CategoryRef(LEGACY_PROVIDER, it.toString()) }, token)
        return result.getOrThrow().items.map { it.toVideo() }
    }

    suspend fun detail(id: Long): Video {
        require(id > 0)
        val ref = ContentRef(LEGACY_PROVIDER, id.toString())
        val detail = gateway.detail(ref).getOrThrow()
        require(detail.card.ref == ref)
        val sources = detail.options.mapNotNull { option ->
            val episodes = option.episodes.mapNotNull { episode ->
                episode.resource?.let { PlayableEpisode(episode.order, episode.title, it.url, it.mediaType == MediaType.HLS) }
            }
            if (episodes.isEmpty()) null else PlaySource(option.name, episodes)
        }
        return detail.card.toVideo().copy(
            actor = detail.actors.joinToString(",").ifBlank { null },
            director = detail.directors.joinToString(",").ifBlank { null },
            content = detail.summary, area = detail.area, structuredPlaySources = sources
        )
    }

    private fun ContentCard.toVideo(): Video {
        require(ref.providerId == LEGACY_PROVIDER)
        require(category?.providerId.let { id -> id == null || id == LEGACY_PROVIDER })
        val id = requireNotNull(ref.id.toLongOrNull()).also { require(it > 0) }
        return Video(id, title, posterUrl.orEmpty(), thumbnailUrl, null, null, null, null, year,
            category?.id?.positiveInt(), kind, null, null, total)
    }

    private fun String.positiveInt() = requireNotNull(toIntOrNull()).also { require(it > 0) }

    companion object { const val LEGACY_PROVIDER = "legacy-cms" }
}
