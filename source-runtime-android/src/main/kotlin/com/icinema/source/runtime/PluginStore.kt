package com.icinema.source.runtime

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Local, trusted-source installation only. Not a remote plugin authenticity mechanism. */
class PluginStore internal constructor(
    private val storage: PluginStorage,
    private val bundledScript: String,
    private val pluginId: String = "cms"
) {
    constructor(directory: File, bundledScript: String, pluginId: String = "cms") :
        this(FilePluginStorage(directory), bundledScript, pluginId)
    private val lock = Mutex()

    fun read(): String = storage.read() ?: bundledScript

    suspend fun install(script: String, expectedVersion: String? = null) = lock.withLock {
        // Evaluation has no network/file bindings. Broken candidates never replace active.js.
        JsExecutor(RuntimeConfig(), pluginId).run(script) { session ->
            if (expectedVersion != null) require(session.evaluate("plugin.version") == expectedVersion)
        }
        try {
            withContext(Dispatchers.IO) {
                storage.stage(script)
            }
            currentCoroutineContext().ensureActive()
            // Commit point: a single same-directory rename, with no suspending return boundary.
            // Cancellation before here discards the staged file; after here the install is committed.
            storage.activate()
        } catch (error: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { storage.discard() }
            throw error
        }
    }
}

/** Storage transaction boundary; separates potentially slow staging from activation. */
internal interface PluginStorage {
    fun read(): String?
    fun stage(script: String)
    fun activate()
    fun discard()
}

internal class FilePluginStorage(
    private val directory: File,
    private val maxBytes: Long = RuntimeConfig().maxScriptBytes.toLong()
) : PluginStorage {
    private val active get() = File(directory, "active.js")
    private val candidate get() = File(directory, "candidate.tmp")

    override fun read(): String? {
        if (!active.exists()) return null
        require(active.length() <= maxBytes)
        return active.readText(Charsets.UTF_8)
    }

    override fun stage(script: String) {
        check(directory.isDirectory || directory.mkdirs())
        FileOutputStream(candidate).use { stream ->
            stream.write(script.toByteArray(Charsets.UTF_8))
            stream.fd.sync()
        }
    }

    override fun activate() { check(candidate.renameTo(active)) { "Cannot activate plugin" } }
    override fun discard() { candidate.delete() }
}
