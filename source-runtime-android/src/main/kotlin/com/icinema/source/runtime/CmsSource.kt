package com.icinema.source.runtime

import okhttp3.OkHttpClient

object CmsSource {
    fun bundledScript(): String = requireNotNull(CmsSource::class.java.getResourceAsStream("/plugins/cms.js")) {
        "Missing bundled CMS plugin"
    }.bufferedReader(Charsets.UTF_8).use { it.readText() }

    fun create(
        providerId: String,
        baseUrl: String,
        httpClient: OkHttpClient = OkHttpClient(),
        scriptSource: () -> String = ::bundledScript
    ): JsContentGateway = JsContentGateway(providerId, baseUrl, scriptSource, httpClient)
}
