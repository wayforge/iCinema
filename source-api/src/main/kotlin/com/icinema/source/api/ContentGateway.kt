package com.icinema.source.api

/** Stable consumer contract. No CMS DTOs, bridge JSON, Android or App models. */
interface ContentGateway {
    val provider: ProviderInfo
    suspend fun categories(): SourceResult<List<ContentCategory>>
    suspend fun browse(category: CategoryRef? = null, page: PageToken? = null): SourceResult<ContentPage<ContentCard>>
    suspend fun search(keyword: String, page: PageToken? = null): SourceResult<ContentPage<ContentCard>>
    suspend fun detail(ref: ContentRef): SourceResult<ContentDetail>
    suspend fun resolve(request: PlaybackRequest): SourceResult<PlaybackResource>
}

enum class SourceCapability { CATEGORIES, BROWSE, SEARCH, DETAIL, RESOLVE }
data class ProviderInfo(val id: String, val name: String, val capabilities: Set<SourceCapability>)

enum class SourceErrorCode {
    CONFIG, UNSUPPORTED, NETWORK, TIMEOUT, HTTP, LOGIN_REQUIRED, BLOCKED,
    RATE_LIMITED, NOT_FOUND, PARSE, REMOTE, LIMIT
}

/** Safe diagnostics only, never response bodies, request URLs or JS exceptions. */
data class SourceError(val code: SourceErrorCode, val providerId: String, val httpStatus: Int? = null)
class SourceException(val error: SourceError) : Exception("${error.providerId}: ${error.code}")

sealed interface SourceResult<out T> {
    data class Success<T>(val value: T) : SourceResult<T>
    data class Failure(val error: SourceError) : SourceResult<Nothing>

    fun getOrThrow(): T = when (this) {
        is Success -> value
        is Failure -> throw SourceException(error)
    }
}
