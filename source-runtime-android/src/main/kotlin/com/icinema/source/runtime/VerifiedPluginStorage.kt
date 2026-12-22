package com.icinema.source.runtime

import com.google.gson.Gson
import com.google.gson.JsonElement
import java.io.File

/** Source (including its version) and its integrity travel in one atomically replaced record. */
internal class VerifiedPluginStorage(directory: File, private val pluginId: String) : PluginStorage {
    private val files = FilePluginStorage(directory, maxBytes = 2L * 1024 * 1024)

    override fun read(): String? = try {
        files.read()?.let {
            val record = Gson().fromJson(it, JsonElement::class.java).asJsonObject
            require(record.text("id") == pluginId)
            val source = record.text("source")
            val bytes = source.toByteArray(Charsets.UTF_8)
            require(bytes.size <= RuntimeConfig().maxScriptBytes)
            require(record.text("sha256") == pluginDigest(bytes))
            source
        }
    } catch (_: Exception) { null } // Corrupted/partial local state never blocks the bundled fallback.

    override fun stage(script: String) = files.stage(Gson().toJson(mapOf(
        "id" to pluginId, "source" to script, "sha256" to pluginDigest(script.toByteArray(Charsets.UTF_8)))))
    override fun activate() = files.activate()
    override fun discard() = files.discard()
}
