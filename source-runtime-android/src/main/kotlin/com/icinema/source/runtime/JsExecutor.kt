package com.icinema.source.runtime

import app.cash.zipline.EngineApi
import app.cash.zipline.InterruptHandler
import app.cash.zipline.QuickJs
import com.google.gson.Gson
import com.google.gson.JsonElement
import kotlinx.coroutines.*
import java.util.concurrent.Executors

data class RuntimeConfig(
    val callTimeoutMs: Long = 15_000,
    val memoryLimitBytes: Long = 16 * 1024 * 1024,
    val stackLimitBytes: Long = 256 * 1024,
    val maxBodyBytes: Long = 4 * 1024 * 1024,
    val maxScriptBytes: Int = 256 * 1024,
    val maxConcurrentCalls: Int = 4
) {
    init {
        require(callTimeoutMs in 1..120_000 && memoryLimitBytes >= 1024 * 1024)
        require(stackLimitBytes >= 64 * 1024 && maxBodyBytes in 1..16 * 1024 * 1024)
        require(maxScriptBytes in 1..1024 * 1024 && maxConcurrentCalls in 1..16)
    }
}

/** All native interaction for a call stays on one thread, including destruction. */
@OptIn(EngineApi::class)
internal class JsExecutor(private val config: RuntimeConfig, private val pluginId: String = "cms") {
    suspend fun <T> run(script: String, block: suspend (Session) -> T): T {
        require(script.toByteArray(Charsets.UTF_8).size <= config.maxScriptBytes) { "Script limit" }
        Executors.newSingleThreadExecutor { r -> Thread(r, "content-js").apply { isDaemon = true } }
            .asCoroutineDispatcher().use { dispatcher ->
                return withContext(dispatcher) {
                    val job = currentCoroutineContext().job
                    val deadline = System.nanoTime() + config.callTimeoutMs * 1_000_000
                    QuickJs.create().use { js ->
                        js.memoryLimit = config.memoryLimitBytes
                        js.maxStackSize = config.stackLimitBytes
                        js.interruptHandler = InterruptHandler { !job.isActive || System.nanoTime() >= deadline }
                        val session = Session(js, job, deadline, config)
                        session.evaluate(script)
                        session.evaluate("""
                            if (typeof plugin !== 'object' || plugin.apiVersion !== 1 || plugin.key !== ${Gson().toJson(pluginId)} ||
                                typeof plugin.version !== 'string' || !plugin.version ||
                                typeof plugin.request !== 'function' || typeof plugin.parse !== 'function') {
                                throw new Error('Invalid plugin contract');
                            }
                            function __invoke(method, args) {
                                var value = plugin[method].apply(plugin, args);
                                if (value && typeof value.then === 'function') throw new Error('Async unsupported');
                                return JSON.stringify(value);
                            }
                        """.trimIndent())
                        block(session)
                    }
                }
            }
    }

    internal class Session(
        private val js: QuickJs,
        private val job: Job,
        private val deadline: Long,
        private val config: RuntimeConfig
    ) {
        fun evaluate(code: String): Any? {
            job.ensureActive()
            try {
                return js.evaluate(code, "provider.js")
            } catch (e: Exception) {
                job.ensureActive()
                if (System.nanoTime() >= deadline) throw ScriptDeadlineException()
                // Do not expose script source, URLs or returned server content.
                throw InvalidScriptException()
            }
        }

        fun call(method: String, vararg args: Any?): JsonElement {
            val value = evaluate("__invoke(${Gson().toJson(method)}, ${Gson().toJson(args)})")
            require(value is String && value.toByteArray().size <= config.maxBodyBytes) { "Invalid script result" }
            return requireNotNull(Gson().fromJson(value, JsonElement::class.java))
        }
    }
}

internal class ScriptDeadlineException : Exception()
internal class InvalidScriptException : Exception()
