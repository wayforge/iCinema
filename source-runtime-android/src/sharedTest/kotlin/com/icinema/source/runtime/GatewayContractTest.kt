package com.icinema.source.runtime

import com.icinema.source.api.*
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
import java.util.concurrent.TimeUnit

/** Runs unchanged against macOS JNI and Android JNI. No Fake JS executor. */
class GatewayContractTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var gateway: JsContentGateway
    private lateinit var cancelledIo: CompletableDeferred<Unit>

    @Before fun setUp() {
        val cert = HeldCertificate.Builder().commonName("localhost").addSubjectAlternativeName("localhost").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(cert).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        cancelledIo = CompletableDeferred()
        client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .eventListener(object : okhttp3.EventListener() {
                override fun callFailed(call: okhttp3.Call, ioe: java.io.IOException) {
                    if (call.isCanceled()) cancelledIo.complete(Unit)
                }
            }).build()
        gateway = CmsSource.create("legacy-cms", server.url("/").toString(), client)
    }

    @After fun tearDown() {
        server.shutdown()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun respond(json: String) { server.enqueue(MockResponse().setBody(json)) }

    @Test fun classificationBrowseSearchDetailAndPlaybackCrossRealJsAndHttp() = runBlocking {
        respond("""{"code":1,"class":[{"type_id":4,"type_name":"电影","type_pid":0}]}""")
        val category = gateway.categories().getOrThrow().single()
        assertEquals("电影", category.name)
        assertEquals(CategoryRef("legacy-cms", "4"), category.ref)
        val catRequest = server.takeRequest()
        assertEquals("list", catRequest.requestUrl!!.queryParameter("ac"))

        respond(page)
        val result = gateway.browse(category.ref, PageToken.Number(2)).getOrThrow()
        assertEquals("样片😀", result.items.single().title)
        assertEquals(PageToken.Number(3), result.next)
        assertEquals("4", result.items.single().category!!.id)
        val browseRequest = server.takeRequest().requestUrl!!
        assertEquals("2", browseRequest.queryParameter("pg"))
        assertEquals("4", browseRequest.queryParameter("t"))

        respond(page)
        assertEquals("1", gateway.search("电影 & 空格").getOrThrow().items.single().ref.id)
        assertEquals("电影 & 空格", server.takeRequest().requestUrl!!.queryParameter("wd"))

        respond(page)
        val detail = gateway.detail(ContentRef("legacy-cms", "1")).getOrThrow()
        assertEquals("简介", detail.summary)
        assertEquals(listOf("演员甲", "演员乙"), detail.actors)
        assertEquals("hls", detail.options.single().name)
        assertEquals(listOf(0, 2), detail.options.single().episodes.filter { it.resource != null }.map { it.order })
        assertEquals("https://media.test/b.m3u8?token=a\$b", detail.options.single().episodes.last().resource!!.url)
        assertEquals("1", server.takeRequest().requestUrl!!.queryParameter("ids"))

        respond(page)
        val resource = gateway.resolve(PlaybackRequest(detail.card.ref, detail.options.single().id, "2")).getOrThrow()
        assertEquals("https://media.test/b.m3u8?token=a\$b", resource.url)
        server.takeRequest()
        Unit
    }

    @Test fun emptyLastPageDiffersFromMalformedResponseAndBusinessFailure() = runBlocking {
        respond("""{"code":1,"page":1,"pagecount":1,"list":[]}""")
        val empty = gateway.search("empty").getOrThrow()
        assertTrue(empty.items.isEmpty()); assertNull(empty.next)
        for (bad in listOf("<html>login</html>", """{"code":1}""", """{"code":1,"list":[{"vod_id":1}]}""")) {
            respond(bad)
            assertEquals(SourceErrorCode.PARSE, (gateway.search("bad") as SourceResult.Failure).error.code)
        }
        respond("""{"code":0,"msg":"secret server body"}""")
        val failure = gateway.search("bad") as SourceResult.Failure
        assertEquals(SourceErrorCode.REMOTE, failure.error.code)
        assertFalse(failure.error.toString().contains("secret"))
        server.enqueue(MockResponse().setResponseCode(429).setBody("secret"))
        assertEquals(SourceErrorCode.RATE_LIMITED, (gateway.search("bad") as SourceResult.Failure).error.code)
    }

    @Test fun foreignReferencesAndBlankSearchAreRejectedWithoutRequests() = runBlocking {
        assertEquals(SourceErrorCode.CONFIG, (gateway.detail(ContentRef("foreign", "1")) as SourceResult.Failure).error.code)
        assertEquals(SourceErrorCode.CONFIG, (gateway.search(" ") as SourceResult.Failure).error.code)
        assertEquals(0, server.requestCount)
    }

    @Test fun cancellingCallerStopsNativeNetworkCall() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
        val task = launch { gateway.search("slow") }
        withContext(Dispatchers.IO) { assertNotNull(server.takeRequest(5, TimeUnit.SECONDS)) }
        withTimeout(5_000) { task.cancelAndJoin() }
        assertTrue(task.isCancelled)
        // Dispatcher counters are decremented after callbacks; await actual I/O failure instead.
        withTimeout(5_000) { cancelledIo.await() }
        assertTrue(cancelledIo.isCompleted)
    }

    @Test fun enforcesResponseLimitAndRejectsRedirects() = runBlocking {
        val limited = JsContentGateway("legacy-cms", server.url("/").toString(), CmsSource::bundledScript,
            client, RuntimeConfig(maxBodyBytes = 128))
        respond("x".repeat(129))
        assertEquals(SourceErrorCode.LIMIT, (limited.search("x") as SourceResult.Failure).error.code)
        server.takeRequest()
        server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "https://other.test/private"))
        assertEquals(SourceErrorCode.HTTP, (gateway.search("x") as SourceResult.Failure).error.code)
        server.takeRequest()
        assertEquals(2, server.requestCount)
    }

    @Test fun returnedDetailMustMatchRequestedIdentityAndPageEndIsExplicit() = runBlocking {
        respond(page)
        assertEquals(SourceErrorCode.NOT_FOUND,
            (gateway.detail(ContentRef("legacy-cms", "2")) as SourceResult.Failure).error.code)
        server.takeRequest()
        respond(page.replace("\"pagecount\":3", "\"pagecount\":2"))
        assertNull(gateway.search("last", PageToken.Number(2)).getOrThrow().next)
    }

    @Test fun malformedNumericMetadataNeverBecomesAnEmptySuccess() = runBlocking {
        for (code in listOf("true", "[1]", "{}", "null", "\" \"")) {
            respond("""{"code":$code,"list":[]}""")
            assertEquals(SourceErrorCode.PARSE, (gateway.search("invalid") as SourceResult.Failure).error.code)
            server.takeRequest()
        }
        for (count in listOf("true", "[]", "\" \"")) {
            respond("""{"code":1,"pagecount":$count,"list":[]}""")
            assertEquals(SourceErrorCode.PARSE, (gateway.search("invalid") as SourceResult.Failure).error.code)
            server.takeRequest()
        }
    }

    companion object {
        val page = """{"code":1,"page":2,"pagecount":3,"limit":5,"total":11,"list":[{"vod_id":1,"vod_name":"样片😀","vod_pic":"https://img.test/a.jpg","vod_pic_thumb":"https://img.test/t.jpg","vod_actor":"演员甲,演员乙","vod_director":"导演","vod_content":"简介","vod_area":"地区","vod_year":"2026","type_id":4,"type_name":"电影","vod_total":3,"vod_play_from":"hls","vod_play_url":"第1集${'$'}https://media.test/a.m3u8#网页${'$'}https://media.test/play.html#第3集${'$'}https://media.test/b.m3u8?token=a${'$'}b"}]}"""
    }
}
