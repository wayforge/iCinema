package com.icinema.source.runtime

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okio.Buffer
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal fun pluginDigest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it) }

internal fun strictPluginText(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes)).toString()

/** Dedicated downloader: never inherits App interceptors, credentials, cookie jar or cache. */
internal class PluginDownload(client: OkHttpClient) {
    private val client = client.newBuilder().apply {
        interceptors().clear()
        networkInterceptors().clear()
        authenticator(Authenticator.NONE)
        proxyAuthenticator(Authenticator.NONE)
        cookieJar(CookieJar.NO_COOKIES)
        cache(null)
        followRedirects(false)
        followSslRedirects(false)
        callTimeout(15, TimeUnit.SECONDS)
        connectTimeout(10, TimeUnit.SECONDS)
        readTimeout(10, TimeUnit.SECONDS)
    }.build()

    suspend fun get(url: HttpUrl, limit: Long): ByteArray = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { continuation.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val bytes = response.use {
                        check(it.isSuccessful) { "Plugin HTTP failure" }
                        val body = requireNotNull(it.body)
                        require(body.contentLength() <= limit) { "Plugin body limit" }
                        val buffer = Buffer()
                        val source = body.source()
                        while (buffer.size <= limit) {
                            if (source.read(buffer, minOf(8192L, limit + 1 - buffer.size)) == -1L) break
                        }
                        require(buffer.size <= limit) { "Plugin body limit" }
                        buffer.readByteArray()
                    }
                    continuation.resume(bytes)
                } catch (error: Exception) { continuation.resumeWithException(error) }
            }
        })
    }
}
