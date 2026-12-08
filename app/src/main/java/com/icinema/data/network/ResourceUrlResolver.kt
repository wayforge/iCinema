package com.icinema.data.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ResourceUrlResolver @Inject constructor() {
    fun resolve(url: HttpUrl): HttpUrl {
        val host = when (url.host) {
            "vod.dyttimage.com" -> "img.dytt-tupian.com"
            "vip.dytt-tvs.com" -> "svip.dyttplay1.com"
            "play.phimgood.com" -> "play.dyttzyv.com"
            else -> return url
        }
        return url.newBuilder().host(host).build()
    }

    fun resolve(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return url
        val resolved = resolve(parsed)
        return if (resolved === parsed) url else resolved.toString()
    }
}
