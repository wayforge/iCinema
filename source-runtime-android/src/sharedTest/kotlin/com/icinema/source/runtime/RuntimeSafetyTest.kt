package com.icinema.source.runtime

import com.icinema.source.api.*
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RuntimeSafetyTest {
    private val client = OkHttpClient()
    private fun gateway(script: () -> String, config: RuntimeConfig = RuntimeConfig()) =
        JsContentGateway("fixture", "https://api.example.test/", script, client, config)

    @Test fun infiniteJsIsInterruptedByBudgetAndFreshCallsStillWork() = runBlocking {
        val source = script(request = "while(true){}")
        val result = withTimeout(5_000) {
            gateway({ source }, RuntimeConfig(callTimeoutMs = 100)).search("x")
        }
        assertEquals(SourceErrorCode.TIMEOUT, (result as SourceResult.Failure).error.code)
        assertTrue(gateway({ script() }).categories().getOrThrow().isEmpty())
    }

    @Test fun parentCancellationInterruptsSynchronousJs() = runBlocking {
        val job = launch(Dispatchers.Default) { gateway({ script(request = "while(true){}") }).search("x") }
        delay(200)
        withTimeout(5_000) { job.cancelAndJoin() }
        assertTrue(job.isCancelled)
    }

    @Test fun heapAndStackLimitsFailSafelyWithoutPoisoningFutureInstances() = runBlocking {
        for (body in listOf("var a=[];while(true){a.push(new Array(10000).fill('x'));}", "function f(){return 1+f();}f();")) {
            val result = gateway({ script(request = body) }, RuntimeConfig(memoryLimitBytes = 2 * 1024 * 1024)).search("x")
            assertTrue(result is SourceResult.Failure)
        }
        assertTrue(gateway({ script() }).categories().getOrThrow().isEmpty())
    }

    @Test fun requestCannotEscapeConfiguredOriginAndAsyncValuesAreRejected() = runBlocking {
        for (request in listOf("return {path:'https://evil.test/a',query:{}};", "return {path:'//evil.test/a',query:{}};", "return Promise.resolve({path:'a',query:{}});")) {
            val result = gateway({ script(request = request) }).search("x")
            assertTrue(result is SourceResult.Failure)
        }
    }

    @Test fun pluginIdentityIsConfiguredRatherThanHardcodedToCms() = runBlocking {
        val source = script(category = "independent").replace("key:'cms'", "key:'update-probe'")
        val api = JsContentGateway("fixture", "https://api.example.test/", { source }, client,
            pluginId = "update-probe")
        assertEquals("independent", api.categories().getOrThrow().single().name)
        val wrong = gateway({ source }).categories()
        assertTrue(wrong is SourceResult.Failure)
    }

    @Test fun pluginUpdatesAreValidatedAtomicAndSurviveReopening() = runBlocking {
        val dir = File.createTempFile("source-store", "test").apply { delete(); mkdirs() }
        try {
            val store = PluginStore(dir, script(version = "1", category = "v1"))
            val api = gateway(store::read)
            assertEquals("v1", api.categories().getOrThrow().single().name)
            store.install(script(version = "2", category = "v2"))
            assertEquals("v2", api.categories().getOrThrow().single().name)
            assertThrows(Exception::class.java) { runBlocking { store.install("broken (") } }
            assertEquals("v2", api.categories().getOrThrow().single().name)
            assertThrows(Exception::class.java) { runBlocking { store.install(script().replace("apiVersion:1", "apiVersion:999")) } }
            // Simulates a process stopping halfway through writing an uncommitted candidate.
            File(dir, "candidate.tmp").writeText("partial")
            val reopened = PluginStore(dir, script(version = "1", category = "v1"))
            assertEquals("v2", gateway(reopened::read).categories().getOrThrow().single().name)
        } finally { dir.listFiles()?.forEach { it.delete() }; dir.delete() }
    }

    @Test fun cancellingDuringStagingKeepsPreviouslyActivePlugin() = runBlocking {
        val dir = File.createTempFile("source-cancel", "test").apply { delete(); mkdirs() }
        val staged = CompletableDeferred<Unit>()
        val resumeWrite = java.util.concurrent.CountDownLatch(1)
        try {
            val files = FilePluginStorage(dir)
            val store = PluginStore(object : PluginStorage by files {
                override fun stage(script: String) {
                    files.stage(script)
                    staged.complete(Unit)
                    check(resumeWrite.await(5, java.util.concurrent.TimeUnit.SECONDS))
                }
            }, script(category = "v1"))
            val install = launch { store.install(script(version = "2", category = "v2")) }
            withTimeout(5_000) { staged.await() }
            install.cancel()
            resumeWrite.countDown()
            withTimeout(5_000) { install.join() }
            assertTrue(install.isCancelled)
            assertEquals("v1", gateway(store::read).categories().getOrThrow().single().name)
        } finally {
            resumeWrite.countDown()
            dir.listFiles()?.forEach { it.delete() }; dir.delete()
        }
    }

    companion object {
        fun script(version: String = "1", category: String? = null, request: String = "return {value:[]};"): String {
            val categories = if (category == null) "[]" else "[{id:'1',name:'$category',parentId:null}]"
            return """var plugin={key:'cms',apiVersion:1,version:'$version',request:function(op,args){if(op==='categories')return {value:$categories};$request},parse:function(){return null;}};"""
        }
    }
}
