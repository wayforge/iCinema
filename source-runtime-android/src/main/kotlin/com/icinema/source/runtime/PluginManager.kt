package com.icinema.source.runtime

import com.icinema.source.api.ContentGateway
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File

data class PluginDefinition(val id: String, val bundledScript: String) {
    init { require(pluginIdPattern.matches(id)) }
}

enum class PluginUpdateStatus { UPDATED, CURRENT, NOT_LISTED, REJECTED, FAILED }
data class PluginUpdateResult(val id: String, val version: String?, val status: PluginUpdateStatus)
data class PluginRefreshResult(val plugins: List<PluginUpdateResult>, val manifestFailed: Boolean = false)

/** One manager per private directory/process. Has no Android/App lifecycle or data-layer dependency. */
class PluginManager(
    directory: File,
    manifestUrl: String,
    definitions: List<PluginDefinition>,
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val repository = PluginRepository(manifestUrl)
    private val download = PluginDownload(httpClient)
    private val refreshLock = Mutex()
    private val stores = definitions.also {
        require(it.isNotEmpty() && it.size <= 64 && it.distinctBy(PluginDefinition::id).size == it.size)
    }.associate { definition -> definition.id to PluginStore(
        VerifiedPluginStorage(File(directory, definition.id), definition.id), definition.bundledScript, definition.id) }

    fun gateway(providerId: String, pluginId: String, baseUrl: String): ContentGateway {
        val store = requireNotNull(stores[pluginId]) { "Plugin not registered" }
        return JsContentGateway(providerId, baseUrl, store::read, httpClient, pluginId = pluginId)
    }

    suspend fun installedVersions(): Map<String, String> = stores.mapValues { (id, store) ->
        version(id, withContext(Dispatchers.IO) { store.read() })
    }

    suspend fun refreshPlugins(): PluginRefreshResult = refreshLock.withLock {
        val releases = try {
            repository.parse(strictPluginText(download.get(repository.manifest, 128L * 1024))).associateBy { it.id }
        } catch (error: CancellationException) { throw error }
        catch (_: Exception) { return@withLock PluginRefreshResult(emptyList(), manifestFailed = true) }

        val results = stores.map { (id, store) ->
            var currentVersion: String? = null
            try {
                val current = withContext(Dispatchers.IO) { store.read() }
                currentVersion = version(id, current)
                val release = releases[id]
                val status = when {
                    release == null -> PluginUpdateStatus.NOT_LISTED
                    release.apiVersion != 1 -> PluginUpdateStatus.REJECTED
                    PluginVersion.parse(release.version) < PluginVersion.parse(currentVersion) -> PluginUpdateStatus.REJECTED
                    release.version == currentVersion -> {
                        if (release.sha256 == pluginDigest(current.toByteArray(Charsets.UTF_8))) PluginUpdateStatus.CURRENT
                        else PluginUpdateStatus.REJECTED
                    }
                    else -> {
                        val bytes = download.get(release.url, RuntimeConfig().maxScriptBytes.toLong())
                        require(pluginDigest(bytes) == release.sha256)
                        val script = strictPluginText(bytes)
                        store.install(script, release.version)
                        currentVersion = release.version
                        PluginUpdateStatus.UPDATED
                    }
                }
                PluginUpdateResult(id, currentVersion, status)
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { PluginUpdateResult(id, currentVersion, PluginUpdateStatus.FAILED) }
        }
        PluginRefreshResult(results)
    }

    private suspend fun version(id: String, script: String): String = JsExecutor(RuntimeConfig(), id).run(script) {
        val value = it.evaluate("plugin.version")
        require(value is String)
        PluginVersion.parse(value)
        value
    }
}
