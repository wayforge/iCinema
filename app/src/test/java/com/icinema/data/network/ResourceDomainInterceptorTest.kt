package com.icinema.data.network

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ResourceDomainInterceptorTest {
    private lateinit var server: SocketHttpServer
    private lateinit var client: OkHttpClient
    private val requests = LinkedBlockingQueue<ReceivedRequest>()
    private val logs = mutableListOf<String>()
    @Volatile
    private var reply: (ReceivedRequest) -> ServerResponse = { ServerResponse(body = "media") }

    @Before
    fun setUp() {
        server = SocketHttpServer { request ->
            requests.add(request)
            reply(request)
        }
        client = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname !in setOf("img.dytt-tupian.com", "svip.dyttplay1.com", "play.dyttzyv.com", "cdn.example.test")) {
                        throw UnknownHostException("Unexpected DNS lookup: $hostname")
                    }
                    return listOf(InetAddress.getByName("127.0.0.1"))
                }
            })
            .addInterceptor(ResourceDomainInterceptor(ResourceUrlResolver(), logs::add))
            .build()
    }

    @After
    fun tearDown() {
        server.close()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
    }

    @Test
    fun `requests migrated host while leaving caller URL untouched`() {
        val original = "http://vod.dyttimage.com:${server.address.port}/poster.webp?sig=a%2Fb&x=1&x=2"
        val request = Request.Builder().url(original).build()

        client.newCall(request).execute().use { response ->
            assertEquals(200, response.code)
            assertEquals("media", response.body!!.string())
            assertEquals("img.dytt-tupian.com", response.request.url.host)
        }

        assertEquals(original, request.url.toString())
        assertEquals("img.dytt-tupian.com:${server.address.port}", requests.single().host)
        assertEquals("/poster.webp?sig=a%2Fb&x=1&x=2", requests.single().target)
    }

    @Test
    fun `preserves range request and partial response headers`() {
        reply = {
            ServerResponse(206, "34567", mapOf("Content-Range" to "bytes 3-7/20"))
        }

        client.newCall(
            Request.Builder().url(oldPlaybackUrl("segment.ts?hash=a%2Bb"))
                .header("Range", "bytes=3-7").build()
        ).execute().use { response ->
            assertEquals(206, response.code)
            assertEquals("bytes 3-7/20", response.header("Content-Range"))
            assertEquals("34567", response.body!!.string())
        }

        assertEquals("bytes=3-7", requests.single().range)
        assertEquals("/segment.ts?hash=a%2Bb", requests.single().target)
    }

    @Test
    fun `preserves HEAD without converting it to GET`() {
        reply = { ServerResponse() }

        client.newCall(Request.Builder().url(oldPlaybackUrl("segment.ts")).head().build())
            .execute().use { assertEquals(200, it.code) }

        assertEquals("HEAD", requests.single().method)
    }

    @Test
    fun `preserves request body and method`() {
        client.newCall(
            Request.Builder().url(oldPlaybackUrl("resource"))
                .post("payload".toRequestBody()).build()
        ).execute().close()

        assertEquals("POST", requests.single().method)
        assertEquals("payload", requests.single().body)
    }

    @Test
    fun `keeps normal redirect handling after migration`() {
        reply = { request ->
            if (request.target == "/index.m3u8") {
                ServerResponse(
                    status = 302,
                    headers = mapOf("Location" to "http://cdn.example.test:${server.address.port}/child.m3u8?sig=a%2Fb")
                )
            } else {
                ServerResponse(body = "#EXTM3U")
            }
        }

        client.newCall(Request.Builder().url(oldPlaybackUrl("index.m3u8")).build())
            .execute().use { response ->
                assertEquals("cdn.example.test", response.request.url.host)
                assertEquals("#EXTM3U", response.body!!.string())
            }

        assertEquals(2, requests.size)
        assertEquals("svip.dyttplay1.com:${server.address.port}", requests.first().host)
        assertEquals("/child.m3u8?sig=a%2Fb", requests.last().target)
    }

    @Test
    fun `returns upstream error without retries or leaking URL secrets`() {
        reply = { ServerResponse(status = 403) }

        client.newCall(
            Request.Builder().url(oldPlaybackUrl("index.m3u8?token=private-token&key=private-key")).build()
        ).execute().use { assertEquals(403, it.code) }

        assertEquals(1, requests.size)
        assertTrue(logs.any { it.contains("manifest") && it.contains("svip.dyttplay1.com") && it.contains("403") })
        assertFalse(logs.joinToString().contains("private-"))
        assertFalse(logs.joinToString().contains("token="))
    }

    @Test
    fun `propagates network errors without retrying or logging exception message`() {
        val failure = IOException("failed URL with private-token")
        val failingClient = client.newBuilder()
            .addInterceptor { throw failure }
            .build()

        val thrown = try {
            failingClient.newCall(Request.Builder().url(oldPlaybackUrl("index.m3u8?token=private-token")).build())
                .execute().close()
            null
        } catch (error: IOException) {
            error
        }

        assertSame(failure, thrown)
        assertTrue(requests.isEmpty())
        assertTrue(logs.any { it.contains("manifest") && it.contains("IOException") })
        assertFalse(logs.joinToString().contains("private-token"))
    }

    @Test
    fun `does not migrate hosts embedded in a loopback proxy query`() {
        val original = "http://127.0.0.1:${server.address.port}/hls?u=https%3A%2F%2Fvip.dytt-tvs.com%2Findex.m3u8"

        client.newCall(Request.Builder().url(original).build()).execute().use { response ->
            assertEquals(original, response.request.url.toString())
        }

        assertEquals("127.0.0.1:${server.address.port}", requests.single().host)
    }

    private fun oldPlaybackUrl(path: String): String =
        "http://vip.dytt-tvs.com:${server.address.port}/$path"

    private data class ReceivedRequest(
        val method: String,
        val host: String?,
        val target: String,
        val range: String?,
        val body: String
    )

    private data class ServerResponse(
        val status: Int = 200,
        val body: String = "",
        val headers: Map<String, String> = emptyMap()
    )

    /** Small loopback fixture using only APIs available to Android's JVM test compiler. */
    private class SocketHttpServer(
        private val respond: (ReceivedRequest) -> ServerResponse
    ) : Closeable {
        private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val address: InetSocketAddress = socket.localSocketAddress as InetSocketAddress
        private val failure = AtomicReference<Throwable>()
        private val worker = thread(name = "resource-domain-test-server", isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { connection ->
                        connection.soTimeout = 5_000
                        val input = BufferedInputStream(connection.getInputStream())
                        val requestLine = input.readHttpLine().split(' ')
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = input.readHttpLine()
                            if (line.isEmpty()) break
                            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                        }
                        val body = ByteArray(headers["content-length"]?.toInt() ?: 0)
                        var offset = 0
                        while (offset < body.size) {
                            val count = input.read(body, offset, body.size - offset)
                            check(count > 0) { "Incomplete request body" }
                            offset += count
                        }
                        val request = ReceivedRequest(
                            requestLine[0], headers["host"], requestLine[1], headers["range"], body.decodeToString()
                        )
                        val response = respond(request)
                        val bytes = response.body.toByteArray()
                        val head = buildString {
                            append("HTTP/1.1 ${response.status} Test\r\n")
                            append("Content-Length: ${bytes.size}\r\nConnection: close\r\n")
                            response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
                            append("\r\n")
                        }
                        connection.getOutputStream().apply {
                            write(head.toByteArray(Charsets.ISO_8859_1))
                            if (request.method != "HEAD") write(bytes)
                            flush()
                        }
                    }
                }
            } catch (error: Throwable) {
                if (error !is SocketException || !socket.isClosed) failure.set(error)
            }
        }

        override fun close() {
            socket.close()
            worker.join(6_000)
            check(!worker.isAlive) { "HTTP test server did not stop" }
            failure.get()?.let { throw AssertionError("HTTP test server failed", it) }
        }

        private fun BufferedInputStream.readHttpLine(): String {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val value = read()
                check(value >= 0) { "Incomplete HTTP headers" }
                if (value == '\n'.code) return bytes.toString("ISO-8859-1").removeSuffix("\r")
                bytes.write(value)
            }
        }
    }
}
