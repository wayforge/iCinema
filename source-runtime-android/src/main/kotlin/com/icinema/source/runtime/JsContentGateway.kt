package com.icinema.source.runtime

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.icinema.source.api.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Single-provider implementation; aggregation can wrap this contract later. */
class JsContentGateway(
    providerId: String,
    baseUrl: String,
    private val scriptSource: () -> String,
    httpClient: OkHttpClient,
    private val config: RuntimeConfig = RuntimeConfig(),
    private val pluginId: String = "cms"
) : ContentGateway {
    override val provider = ProviderInfo(providerId, "CMS", SourceCapability.entries.toSet())
    private val base = baseUrl.toHttpUrl().also {
        require(providerId.isNotBlank() && it.isHttps && it.username.isEmpty() && it.password.isEmpty())
        require(it.query == null && it.fragment == null)
    }
    private val client = httpClient.newBuilder().followRedirects(false).followSslRedirects(false)
        .cookieJar(CookieJar.NO_COOKIES).cache(null).build()
    private val slots = Semaphore(config.maxConcurrentCalls)
    private val decoder = SourceJson(providerId)

    override suspend fun categories() = execute("categories", emptyMap(), decoder::categories)

    override suspend fun browse(category: CategoryRef?, page: PageToken?): SourceResult<ContentPage<ContentCard>> {
        if (category != null && category.providerId != provider.id) return configError()
        if (page is PageToken.Cursor) return unsupported()
        return execute("browse", mapOf("categoryId" to category?.id, "page" to ((page as? PageToken.Number)?.value ?: 1)), decoder::page)
    }

    override suspend fun search(keyword: String, page: PageToken?): SourceResult<ContentPage<ContentCard>> {
        if (keyword.isBlank()) return configError()
        if (page is PageToken.Cursor) return unsupported()
        return execute("search", mapOf("keyword" to keyword, "page" to ((page as? PageToken.Number)?.value ?: 1)), decoder::page)
    }

    override suspend fun detail(ref: ContentRef): SourceResult<ContentDetail> {
        if (ref.providerId != provider.id) return configError()
        return execute("detail", mapOf("id" to ref.id)) { value ->
            decoder.detail(value).also { require(it.card.ref == ref) }
        }
    }

    override suspend fun resolve(request: PlaybackRequest): SourceResult<PlaybackResource> {
        if (request.content.providerId != provider.id || request.optionId.isBlank() || request.episodeId.isBlank()) return configError()
        return execute("resolve", mapOf("id" to request.content.id, "optionId" to request.optionId, "episodeId" to request.episodeId), decoder::resource)
    }

    private fun configError() = SourceResult.Failure(SourceError(SourceErrorCode.CONFIG, provider.id))
    private fun unsupported() = SourceResult.Failure(SourceError(SourceErrorCode.UNSUPPORTED, provider.id))

    private suspend fun <T> execute(operation: String, args: Map<String, Any?>, decode: (JsonElement) -> T): SourceResult<T> {
        return try {
            withTimeoutOrNull(config.callTimeoutMs) {
                slots.withPermit {
                    val script = withContext(Dispatchers.IO) { scriptSource() }
                    JsExecutor(config, pluginId).run(script) { js ->
                        val plan = js.call("request", operation, args).asJsonObject
                        val value = if (plan.has("value")) plan.get("value") else {
                            val body = fetch(plan)
                            js.call("parse", operation, args, body)
                        }
                        if (value.isJsonObject && value.asJsonObject.has("error")) {
                            val code = SourceErrorCode.valueOf(value.asJsonObject.text("error"))
                            SourceResult.Failure(SourceError(code, provider.id))
                        } else SourceResult.Success(decode(value))
                    }
                }
            } ?: SourceResult.Failure(SourceError(SourceErrorCode.TIMEOUT, provider.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ScriptDeadlineException) {
            SourceResult.Failure(SourceError(SourceErrorCode.TIMEOUT, provider.id))
        } catch (e: SourceException) {
            SourceResult.Failure(e.error)
        } catch (e: IOException) {
            SourceResult.Failure(SourceError(SourceErrorCode.NETWORK, provider.id))
        } catch (e: Exception) {
            SourceResult.Failure(SourceError(SourceErrorCode.PARSE, provider.id))
        }
    }

    private suspend fun fetch(plan: JsonObject): String {
        val path = plan.text("path")
        require(!path.startsWith("/") && !path.contains(':') && !path.contains('\\'))
        val url = requireNotNull(base.resolve(path))
        require(url.scheme == base.scheme && url.host == base.host && url.port == base.port)
        val builder = url.newBuilder()
        for ((key, value) in plan.getAsJsonObject("query").entrySet()) {
            require(value.isJsonPrimitive && value.asJsonPrimitive.isString)
            builder.addQueryParameter(key, value.asString)
        }
        val call = client.newCall(Request.Builder().url(builder.build()).get().build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use {
                            if (!it.isSuccessful) {
                                val code = when (it.code) {
                                    401 -> SourceErrorCode.LOGIN_REQUIRED
                                    403 -> SourceErrorCode.BLOCKED
                                    404 -> SourceErrorCode.NOT_FOUND
                                    429 -> SourceErrorCode.RATE_LIMITED
                                    else -> SourceErrorCode.HTTP
                                }
                                throw SourceException(SourceError(code, provider.id, it.code))
                            }
                            val body = requireNotNull(it.body)
                            if (body.contentLength() > config.maxBodyBytes) throw SourceException(SourceError(SourceErrorCode.LIMIT, provider.id))
                            val bytes = body.source().readByteArrayBounded(config.maxBodyBytes)
                            bytes.toString(Charsets.UTF_8)
                        }
                        continuation.resume(result)
                    } catch (e: Exception) { continuation.resumeWithException(e) }
                }
            })
        }
    }

    private fun okio.BufferedSource.readByteArrayBounded(limit: Long): ByteArray {
        val buffer = okio.Buffer()
        while (buffer.size <= limit) {
            if (read(buffer, minOf(8192L, limit + 1 - buffer.size)) == -1L) return buffer.readByteArray()
        }
        throw SourceException(SourceError(SourceErrorCode.LIMIT, provider.id))
    }
}
