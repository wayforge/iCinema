package com.icinema.source.api

import java.net.URI

/** Opaque within a provider; never coerce arbitrary provider ids to numeric app ids. */
data class ContentRef(val providerId: String, val id: String) {
    init { require(providerId.isNotBlank() && id.isNotBlank()) }
}

data class CategoryRef(val providerId: String, val id: String) {
    init { require(providerId.isNotBlank() && id.isNotBlank()) }
}

sealed interface PageToken {
    data class Number(val value: Int) : PageToken { init { require(value >= 1) } }
    data class Cursor(val value: String) : PageToken { init { require(value.isNotBlank()) } }
}

data class ContentPage<T>(val items: List<T>, val next: PageToken?)
data class ContentCategory(val ref: CategoryRef, val name: String, val parent: CategoryRef? = null)
data class ContentCard(
    val ref: ContentRef,
    val title: String,
    val posterUrl: String? = null,
    val thumbnailUrl: String? = null,
    val year: String? = null,
    val category: CategoryRef? = null,
    val kind: String? = null,
    val total: Int? = null
)

data class ContentDetail(
    val card: ContentCard,
    val summary: String?,
    val actors: List<String>,
    val directors: List<String>,
    val area: String?,
    val options: List<PlaybackOption>
)

data class PlaybackOption(val id: String, val name: String, val episodes: List<Episode>)
data class Episode(
    val id: String,
    val title: String,
    val order: Int,
    /** Optional already-resolved direct media; other providers may resolve lazily. */
    val resource: PlaybackResource? = null
)

enum class MediaType { HLS }
data class PlaybackResource(val url: String, val mediaType: MediaType = MediaType.HLS) {
    init {
        val uri = URI(url)
        require((uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
            !uri.host.isNullOrBlank() && uri.rawUserInfo == null && uri.path.orEmpty().endsWith(".m3u8", true))
    }
}

data class PlaybackRequest(val content: ContentRef, val optionId: String, val episodeId: String)
