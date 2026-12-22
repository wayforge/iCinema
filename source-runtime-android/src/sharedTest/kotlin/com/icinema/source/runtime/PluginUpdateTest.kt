package com.icinema.source.runtime

import com.google.gson.Gson
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The update transport and the JS execution are real on both JVM and Android. */
class PluginUpdateTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var dir: File
    private val commit = "a".repeat(40)

    @Before fun setUp() {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(tls.sslSocketFactory(), false); start() }
        client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        dir = File.createTempFile("plugin-updates", "test").apply { delete(); mkdirs() }
    }

    @After fun tearDown() {
        server.shutdown()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        dir.deleteRecursively()
    }

    private fun source(id: String, version: String, name: String = version) =
        RuntimeSafetyTest.script(version, name).replace("key:'cms'", "key:'$id'")

    private fun manager() = PluginManager(dir, server.url("/owner/plugins/main/manifest.json").toString(),
        listOf(PluginDefinition("cms", source("cms", "1.0.0")),
            PluginDefinition("update-probe", source("update-probe", "1.0.0"))), client)

    private fun entry(id: String, version: String, body: String) = mapOf(
        "id" to id, "name" to id, "version" to version, "apiVersion" to 1,
        "url" to server.url("/owner/plugins/$commit/$id.js").toString(),
        "sha256" to digest(body.toByteArray()))

    private fun manifest(vararg entries: Map<String, Any>) = Gson().toJson(mapOf("schemaVersion" to 1, "plugins" to entries))
    private fun respond(body: String) { server.enqueue(MockResponse().setBody(body)) }

    @Test fun twoPluginsUpdateIndependentlyAndSurviveReopening() = runBlocking {
        val cms = source("cms", "1.1.0", "cms-v2")
        val probe = source("update-probe", "2.0.0", "probe-v2")
        respond(manifest(entry("cms", "1.1.0", cms), entry("update-probe", "2.0.0", probe)))
        respond(cms); respond(probe)
        val sdk = manager()
        val api = sdk.gateway("legacy-cms", "cms", "https://api.example.test/")
        assertEquals("1.0.0", api.categories().getOrThrow().single().name)
        assertEquals(listOf(PluginUpdateStatus.UPDATED, PluginUpdateStatus.UPDATED),
            sdk.refreshPlugins().plugins.map { it.status })
        assertEquals("cms-v2", api.categories().getOrThrow().single().name)
        val reopened = manager()
        assertEquals(mapOf("cms" to "1.1.0", "update-probe" to "2.0.0"), reopened.installedVersions())
        assertEquals("probe-v2", reopened.gateway("probe", "update-probe", "https://api.example.test/")
            .categories().getOrThrow().single().name)
        val requests = List(3) { server.takeRequest().path!! }
        assertTrue(requests.drop(1).all { it.contains(commit) })
    }

    @Test fun badDownloadsKeepOldScriptWhileOtherPluginUpdates() = runBlocking {
        val badBodies = listOf("broken (", source("other", "1.1.0"),
            source("cms", "9.0.0"), source("cms", "1.1.0").replace("apiVersion:1", "apiVersion:2"))
        for ((index, bad) in badBodies.withIndex()) {
            val probe = source("update-probe", "1.0.${index + 1}")
            respond(manifest(entry("cms", "1.1.0", bad), entry("update-probe", "1.0.${index + 1}", probe)))
            respond(bad); respond(probe)
            val sdk = manager()
            val result = sdk.refreshPlugins()
            assertEquals(PluginUpdateStatus.FAILED, result.plugins[0].status)
            assertEquals(PluginUpdateStatus.UPDATED, result.plugins[1].status)
            assertEquals("1.0.0", sdk.installedVersions()["cms"])
        }
    }

    @Test fun mismatchedDigestInvalidUtf8AndOversizeNeverActivate() = runBlocking {
        val good = source("cms", "1.1.0")
        respond(manifest(entry("cms", "1.1.0", good))); respond("changed")
        assertEquals(PluginUpdateStatus.FAILED, manager().refreshPlugins().plugins[0].status)
        val invalid = byteArrayOf(0xc3.toByte(), 0x28)
        val badUtf8 = entry("cms", "1.1.0", good).toMutableMap().apply { put("sha256", digest(invalid)) }
        respond(manifest(badUtf8)); server.enqueue(MockResponse().setBody(okio.Buffer().write(invalid)))
        assertEquals(PluginUpdateStatus.FAILED, manager().refreshPlugins().plugins[0].status)
        respond(manifest(entry("cms", "1.1.0", good)))
        server.enqueue(MockResponse().setChunkedBody("x".repeat(RuntimeConfig().maxScriptBytes + 1), 4096))
        assertEquals(PluginUpdateStatus.FAILED, manager().refreshPlugins().plugins[0].status)
        assertEquals("1.0.0", manager().installedVersions()["cms"])
    }

    @Test fun invalidCatalogIsRejectedBeforeAnyPluginDownload() = runBlocking {
        val item = entry("cms", "1.1.0", source("cms", "1.1.0"))
        val invalid = listOf(manifest(item, item), manifest(item.toMutableMap().apply {
            put("url", server.url("/someone/else/$commit/cms.js").toString())
        }), manifest(item.toMutableMap().apply {
            put("url", server.url("/owner/plugins/main/cms.js").toString())
        }), manifest(item.toMutableMap().apply { put("version", "1.0.0-beta") }),
            """{"schemaVersion":true,"plugins":[]}""")
        for (body in invalid) {
            respond(body)
            assertTrue(manager().refreshPlugins().manifestFailed)
            assertEquals("/owner/plugins/main/manifest.json", server.takeRequest().path)
        }
        assertEquals(invalid.size, server.requestCount)
    }

    @Test fun downgradeSameVersionTamperingAndUnsupportedProtocolDoNotDownload() = runBlocking {
        val sdk = manager()
        for (item in listOf(entry("cms", "0.9.0", source("cms", "0.9.0")),
            entry("cms", "1.0.0", source("cms", "1.0.0", "tampered")),
            entry("cms", "1.1.0", source("cms", "1.1.0")).toMutableMap().apply { put("apiVersion", 2) })) {
            respond(manifest(item))
            assertEquals(PluginUpdateStatus.REJECTED, sdk.refreshPlugins().plugins[0].status)
            server.takeRequest()
        }
        respond(manifest(entry("cms", "1.0.0", source("cms", "1.0.0"))))
        assertEquals(PluginUpdateStatus.CURRENT, sdk.refreshPlugins().plugins[0].status)
        server.takeRequest()
        assertEquals(4, server.requestCount)
    }

    @Test fun unregisteredPluginIsNeverDownloadedAndRedirectIsNotFollowed() = runBlocking {
        respond(manifest(entry("stranger", "1.1.0", source("stranger", "1.1.0"))))
        assertTrue(manager().refreshPlugins().plugins.all { it.status == PluginUpdateStatus.NOT_LISTED })
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", server.url("/private")))
        assertTrue(manager().refreshPlugins().manifestFailed)
        server.takeRequest()
        assertEquals(2, server.requestCount)
    }

    @Test fun corruptLocalRecordAndIncompleteCandidateFallBackToBundled() = runBlocking {
        val updated = source("cms", "1.1.0")
        respond(manifest(entry("cms", "1.1.0", updated))); respond(updated)
        assertEquals(PluginUpdateStatus.UPDATED, manager().refreshPlugins().plugins[0].status)
        File(dir, "cms/active.js").writeText("truncated")
        File(dir, "cms/candidate.tmp").writeText(updated)
        assertEquals("1.0.0", manager().installedVersions()["cms"])
    }

    @Test fun cancellingDownloadPreservesVersionAndStopsNativeCall() = runBlocking {
        val stopped = CompletableDeferred<Unit>()
        val observedClient = client.newBuilder().eventListener(object : okhttp3.EventListener() {
            override fun callFailed(call: okhttp3.Call, ioe: java.io.IOException) {
                if (call.isCanceled()) stopped.complete(Unit)
            }
        }).build()
        val sdk = PluginManager(dir, server.url("/owner/plugins/main/manifest.json").toString(),
            listOf(PluginDefinition("cms", source("cms", "1.0.0"))), observedClient)
        val updated = source("cms", "1.1.0")
        respond(manifest(entry("cms", "1.1.0", updated)))
        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
        val job = launch { sdk.refreshPlugins() }
        withContext(Dispatchers.IO) {
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
            assertNotNull(server.takeRequest(5, TimeUnit.SECONDS))
        }
        withTimeout(5_000) { job.cancelAndJoin(); stopped.await() }
        assertTrue(job.isCancelled)
        assertEquals("1.0.0", sdk.installedVersions()["cms"])
    }

    @Test fun inFlightCallKeepsOldSnapshotAndSubsequentCallUsesNewScript() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        fun script(version: String, name: String) = """var plugin={key:'cms',apiVersion:1,version:'$version',
            request:function(){return {path:'data',query:{}};},
            parse:function(){return [{id:'1',name:'$name',parentId:null}];}};"""
        val updated = script("1.1.0", "new")
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path == "/data" -> {
                    started.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                    MockResponse().setBody("{}")
                }
                request.path!!.endsWith("manifest.json") -> MockResponse().setBody(manifest(entry("cms", "1.1.0", updated)))
                else -> MockResponse().setBody(updated)
            }
        }
        val sdk = PluginManager(dir, server.url("/owner/plugins/main/manifest.json").toString(),
            listOf(PluginDefinition("cms", script("1.0.0", "old"))), client)
        val api = sdk.gateway("fixture", "cms", server.url("/").toString())
        try {
            val first = async { api.categories().getOrThrow().single().name }
            withTimeout(5_000) { started.await() }
            assertEquals(PluginUpdateStatus.UPDATED, sdk.refreshPlugins().plugins.single().status)
            release.countDown()
            assertEquals("old", first.await())
            assertEquals("new", api.categories().getOrThrow().single().name)
        } finally { release.countDown() }
    }

    @Test fun concurrentRefreshesDownloadOnceAndNeverOverwriteNewerWithOlderCatalog() = runBlocking {
        val downloads = AtomicInteger()
        val catalogs = AtomicInteger()
        val updated = source("cms", "1.1.0")
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                if (request.path!!.endsWith("manifest.json")) {
                    val version = if (catalogs.incrementAndGet() <= 4) "1.1.0" else "1.0.1"
                    return MockResponse().setBody(manifest(entry("cms", version, source("cms", version))))
                }
                downloads.incrementAndGet()
                return MockResponse().setBody(updated).setBodyDelay(100, TimeUnit.MILLISECONDS)
            }
        }
        val sdk = manager()
        val results = (1..8).map { async(Dispatchers.Default) { sdk.refreshPlugins() } }.awaitAll()
        assertEquals(1, results.count { it.plugins[0].status == PluginUpdateStatus.UPDATED })
        assertEquals(3, results.count { it.plugins[0].status == PluginUpdateStatus.CURRENT })
        assertEquals(4, results.count { it.plugins[0].status == PluginUpdateStatus.REJECTED })
        assertEquals(1, downloads.get())
        assertEquals("1.1.0", manager().installedVersions()["cms"])
        assertEquals("1.1.0", sdk.gateway("fixture", "cms", "https://api.example.test/")
            .categories().getOrThrow().single().name)
    }

    @Test fun networkFailureAfterActivationPreservesExecutableVersionAcrossReopening() = runBlocking {
        val updated = source("cms", "1.1.0", "last-good")
        respond(manifest(entry("cms", "1.1.0", updated))); respond(updated)
        val sdk = manager()
        assertEquals(PluginUpdateStatus.UPDATED, sdk.refreshPlugins().plugins[0].status)
        server.enqueue(MockResponse().setResponseCode(503))
        assertTrue(sdk.refreshPlugins().manifestFailed)
        assertEquals("1.1.0", manager().installedVersions()["cms"])
        assertEquals("last-good", manager().gateway("fixture", "cms", "https://api.example.test/")
            .categories().getOrThrow().single().name)
    }

    companion object {
        fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }
}
