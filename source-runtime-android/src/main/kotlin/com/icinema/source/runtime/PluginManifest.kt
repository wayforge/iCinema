package com.icinema.source.runtime

import com.google.gson.Gson
import com.google.gson.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

internal val pluginIdPattern = Regex("[a-z][a-z0-9-]{0,63}")

internal data class PluginVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<PluginVersion> {
    override fun compareTo(other: PluginVersion): Int = compareValuesBy(this, other,
        PluginVersion::major, PluginVersion::minor, PluginVersion::patch)

    companion object {
        fun parse(value: String): PluginVersion {
            require(Regex("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)").matches(value))
            val parts = value.split('.').map { it.toInt() }
            return PluginVersion(parts[0], parts[1], parts[2])
        }
    }
}

internal data class PluginRelease(val id: String, val version: String, val apiVersion: Int,
    val url: HttpUrl, val sha256: String)

/** Repository-scoped HTTPS transport policy. Only immutable commit paths are executable. */
internal class PluginRepository(manifestUrl: String) {
    val manifest = manifestUrl.toHttpUrl()
    private val prefix: List<String>

    init {
        require(manifest.isHttps && manifest.username.isEmpty() && manifest.password.isEmpty())
        require(manifest.query == null && manifest.fragment == null)
        require(manifest.pathSegments.size >= 4 && manifest.pathSegments.last() == "manifest.json")
        prefix = manifest.pathSegments.take(2)
        require(prefix.all { Regex("[A-Za-z0-9_.-]+").matches(it) && it != "." && it != ".." })
    }

    fun scriptUrl(value: String): HttpUrl = value.toHttpUrl().also {
        require(it.scheme == manifest.scheme && it.host == manifest.host && it.port == manifest.port)
        require(it.username.isEmpty() && it.password.isEmpty() && it.query == null && it.fragment == null)
        require(it.pathSegments.size >= 4 && it.pathSegments.take(2) == prefix)
        require(Regex("[a-f0-9]{40}").matches(it.pathSegments[2]))
        require(it.pathSegments.drop(3).all { p -> Regex("[A-Za-z0-9_.-]+").matches(p) && p != "." && p != ".." })
        require(it.pathSegments.last().endsWith(".js"))
    }

    fun parse(body: String): List<PluginRelease> {
        val root = Gson().fromJson(body, JsonElement::class.java).asJsonObject
        require(root.integer("schemaVersion") == 1)
        val entries = root.getAsJsonArray("plugins")
        require(entries.size() <= 64)
        return entries.map {
            val item = it.asJsonObject
            val id = item.text("id").also { id -> require(pluginIdPattern.matches(id)) }
            require(item.text("name").length <= 128)
            val version = item.text("version").also { v -> PluginVersion.parse(v) }
            PluginRelease(id, version, item.integer("apiVersion"), scriptUrl(item.text("url")),
                item.text("sha256").also { hash -> require(Regex("[a-f0-9]{64}").matches(hash)) })
        }.also { require(it.distinctBy(PluginRelease::id).size == it.size) }
    }
}
