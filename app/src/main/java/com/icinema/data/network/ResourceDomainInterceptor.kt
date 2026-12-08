package com.icinema.data.network

import java.io.IOException
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

class ResourceDomainInterceptor(
    private val resolver: ResourceUrlResolver,
    private val log: (String) -> Unit = {}
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = resolver.resolve(original.url)
        val request = if (url === original.url) original else original.newBuilder().url(url).build()
        val kind = resourceKind(url)

        // Do not log URL paths, signed queries, response bodies or exception messages.
        return try {
            chain.proceed(request).also { response ->
                log("$kind host=${response.request.url.host} status=${response.code}")
            }
        } catch (error: IOException) {
            log("$kind host=${url.host} failure=${error.javaClass.simpleName}")
            throw error
        }
    }

    private fun resourceKind(url: HttpUrl): String {
        val path = url.encodedPath.lowercase(Locale.ROOT)
        return when {
            path.startsWith("/api.php/provide/vod") -> "api"
            path.endsWith(".m3u8") -> "manifest"
            url.host == "img.dytt-tupian.com" -> "image"
            else -> "resource"
        }
    }
}
