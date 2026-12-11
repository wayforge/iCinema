package com.icinema.pages.player.core.hls

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HlsPersistentCacheTest {

    private lateinit var root: File

    @Before
    fun setUp() {
        root = createTempDir(prefix = "hls-cache-test-")
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun `automatic resources stay within budget using LRU`() {
        val cache = cache(maxBytes = 10L)

        cache.writeText("https://example.test/first.ts", null, "123456")
        val newest = cache.writeText("https://example.test/second.ts", null, "abcdef")

        assertFalse(cache.isCached("https://example.test/first.ts"))
        assertTrue(cache.isCached("https://example.test/second.ts"))
        assertTrue(newest.file.exists())
        assertEquals(6L, cache.cachedResource("https://example.test/second.ts")?.length)
    }

    @Test
    fun `protected resource survives automatic eviction and protection persists`() {
        val url = "https://example.test/download.ts"
        val cache = cache(maxBytes = 10L)
        cache.writeText(url, null, "123456")
        cache.protect(listOf(url))

        val reopened = cache(maxBytes = 10L)
        reopened.writeText("https://example.test/automatic.ts", null, "abcdef")

        assertTrue(reopened.isCached(url))
        assertTrue(reopened.isCached("https://example.test/automatic.ts"))
    }

    @Test
    fun `existing data file is conservatively protected on first use`() {
        val legacyUrl = "https://example.test/legacy.ts"
        File(root, "${sha256(legacyUrl)}.data").writeText("legacy", Charsets.UTF_8)
        val cache = cache(maxBytes = 6L)

        cache.writeText("https://example.test/new.ts", null, "newer!")

        assertTrue(cache.isCached(legacyUrl))
        assertTrue(cache.isCached("https://example.test/new.ts"))
    }

    @Test
    fun `failed replacement keeps old data and leaves no temp file`() {
        val url = "https://example.test/replaced.ts"
        cache().writeText(url, null, "old")
        val cache = cache(moveFile = { _, _ -> false })

        assertThrows(IOException::class.java) {
            cache.writeText(url, null, "new")
        }

        assertEquals("old", cache.cachedText(url))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `clearAll epoch prevents an in-flight write from being published`() {
        val enteredWrite = CountDownLatch(1)
        val releaseWrite = CountDownLatch(1)
        val cache = cache()
        val error = AtomicReference<Throwable?>()
        val writer = Thread {
            runCatching {
                cache.write("https://example.test/race.ts", null) { output ->
                    enteredWrite.countDown()
                    check(releaseWrite.await(2, TimeUnit.SECONDS))
                    output.write("race".toByteArray())
                }
            }.onFailure(error::set)
        }

        writer.start()
        try {
            assertTrue(enteredWrite.await(2, TimeUnit.SECONDS))
            cache.clearAll()
        } finally {
            releaseWrite.countDown()
        }
        writer.join(2_000)

        assertNotNull(error.get())
        assertFalse(cache.isCached("https://example.test/race.ts"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `short stream is rejected without replacing existing data`() {
        val url = "https://example.test/short.ts"
        val cache = cache()
        cache.writeText(url, null, "old")

        assertThrows(IOException::class.java) {
            cache.writeFromStream(
                url = url,
                contentType = null,
                input = ByteArrayInputStream("new".toByteArray()),
                expectedLength = 4L
            )
        }

        assertEquals("old", cache.cachedText(url))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `insufficient disk reserve rejects write before publishing`() {
        val cache = cache(
            reserveBytes = 256L,
            freeBytes = { 258L }
        )

        assertThrows(IOException::class.java) {
            cache.writeText("https://example.test/low-space.ts", null, "12345")
        }

        assertFalse(cache.isCached("https://example.test/low-space.ts"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `resource larger than budget is rejected without returning a missing file`() {
        val cache = cache(maxBytes = 4L)

        assertThrows(IOException::class.java) {
            cache.writeText("https://example.test/too-large.ts", null, "12345")
        }

        assertFalse(cache.isCached("https://example.test/too-large.ts"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `newly written resource remains available when older entries are evicted`() {
        val cache = cache(maxBytes = 6L)
        cache.writeText("https://example.test/old.ts", null, "1234")

        val newest = cache.writeText("https://example.test/new.ts", null, "5678")

        assertTrue(newest.file.exists())
        assertTrue(cache.isCached("https://example.test/new.ts"))
        assertEquals("5678", cache.cachedText("https://example.test/new.ts"))
    }

    @Test
    fun `stream write computes fingerprint and forwards bulk output`() {
        val input = "stream payload".toByteArray()
        val output = BulkCountingOutputStream()
        val cache = cache()

        val resource = cache.writeFromStream(
            url = "https://example.test/segment.m4s",
            contentType = "video/mp4",
            input = ByteArrayInputStream(input),
            output = output
        )

        assertArrayEquals(input, resource.file.readBytes())
        assertEquals(1, output.bulkWrites)
        assertEquals(0, output.singleByteWrites)
        assertEquals(sha256(input), cache.contentFingerprint("https://example.test/segment.m4s")?.sha256)
    }

    @Test
    fun `default stream sink receives bulk writes`() {
        val sink = BulkCountingOutputStream()
        val cache = cache(devNullOutput = sink)

        cache.writeFromStream(
            url = "https://example.test/default-sink.ts",
            contentType = null,
            input = ByteArrayInputStream(ByteArray(4096) { 7 })
        )

        assertTrue(sink.bulkWrites > 0)
        assertEquals(0, sink.singleByteWrites)
    }

    @Test
    fun `resource lock is reentrant and serializes same URL`() {
        val cache = cache()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val secondEntered = CountDownLatch(1)
        val first = Thread {
            cache.withResourceLock("same", {
                entered.countDown()
                check(release.await(2, TimeUnit.SECONDS))
            })
        }
        val second = Thread {
            cache.withResourceLock("same", { secondEntered.countDown() })
        }

        cache.withResourceLock("nested", {
            cache.withResourceLock("nested", { assertTrue(true) })
        })
        first.start()
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        second.start()
        assertFalse(secondEntered.await(100, TimeUnit.MILLISECONDS))
        release.countDown()
        first.join(2_000)
        second.join(2_000)
        assertTrue(secondEntered.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun `cancelled waiter exits while another thread still holds resource lock`() {
        val cache = cache()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val waiterStarted = CountDownLatch(1)
        val waiterFinished = CountDownLatch(1)
        val cancelled = AtomicBoolean()
        val blockRan = AtomicBoolean()
        val failure = CancellationException("task paused")
        val waiterError = AtomicReference<Throwable?>()
        val holder = Thread {
            cache.withResourceLock("held-resource") {
                held.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
        }
        val waiter = Thread {
            waiterStarted.countDown()
            try {
                cache.withResourceLock("held-resource", checkCancelled = {
                    if (cancelled.get()) throw failure
                }) { blockRan.set(true) }
            } catch (error: Throwable) {
                waiterError.set(error)
            } finally {
                waiterFinished.countDown()
            }
        }
        holder.start()
        try {
            assertTrue(held.await(2, TimeUnit.SECONDS))
            waiter.start()
            assertTrue(waiterStarted.await(2, TimeUnit.SECONDS))
            cancelled.set(true)

            assertTrue("Cancellation must finish before the holder releases", waiterFinished.await(2, TimeUnit.SECONDS))
            assertTrue(waiterError.get() === failure)
            assertFalse(blockRan.get())
        } finally {
            release.countDown()
            holder.join(2_000)
            waiter.join(2_000)
        }
    }

    @Test
    fun `cancellation after acquisition releases lock without running block`() {
        val cache = cache()
        val checks = AtomicInteger()
        val failure = CancellationException("cancelled at acquisition")
        val blockRan = AtomicBoolean()

        val thrown = assertThrows(CancellationException::class.java) {
            cache.withResourceLock("cancel-on-acquire", checkCancelled = {
                if (checks.incrementAndGet() == 2) throw failure
            }) { blockRan.set(true) }
        }
        assertTrue(thrown === failure)
        assertFalse(blockRan.get())

        val acquired = CountDownLatch(1)
        val subsequent = Thread {
            cache.withResourceLock("cancel-on-acquire") { acquired.countDown() }
        }.apply { isDaemon = true }
        subsequent.start()
        assertTrue("Post-acquisition cancellation must unlock", acquired.await(2, TimeUnit.SECONDS))
        subsequent.join(2_000)
    }

    @Test
    fun `colliding resource stripes do not let automatic cache grow without limit`() {
        val cache = cache(maxBytes = 4L)
        val first = "https://review.invalid/15.ts"
        val second = "https://review.invalid/16.ts"
        val third = "https://review.invalid/17.ts"
        cache.writeText(first, null, "1111")
        cache.writeText(second, null, "2222")

        val newest = cache.writeText(third, null, "3333")

        assertFalse(cache.isCached(first))
        assertFalse(cache.isCached(second))
        assertTrue(cache.isCached(third))
        assertTrue(newest.file.exists())
        assertEquals(4L, root.listFiles().orEmpty().filter { it.name.endsWith(".data") }.sumOf { it.length() })
    }

    @Test
    fun `stale expected generation rejects a new writer after clear`() {
        val cache = cache()
        val staleGeneration = cache.generation
        cache.clearAll()

        assertThrows(IOException::class.java) {
            cache.writeText("stale-write", null, "old-session", expectedGeneration = staleGeneration)
        }

        assertFalse(cache.isCached("stale-write"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".data") || it.name.endsWith(".tmp") })
    }

    @Test
    fun `clearAll removes protected state`() {
        val url = "https://example.test/cleared.ts"
        val cache = cache(maxBytes = 4L)
        cache.writeText(url, null, "1234")
        cache.protect(listOf(url))
        cache.clearAll()

        cache.writeText(url, null, "1234")
        cache.writeText("https://example.test/other.ts", null, "5678")

        assertFalse(cache.isCached(url))
        assertTrue(cache.isCached("https://example.test/other.ts"))
    }

    @Test
    fun `access refreshes automatic resource LRU order`() {
        val cache = cache(maxBytes = 8L)
        cache.writeText("first", null, "1111")
        cache.writeText("second", null, "2222")
        assertNotNull(cache.cachedResource("first"))

        cache.writeText("third", null, "3333")

        assertTrue(cache.isCached("first"))
        assertFalse(cache.isCached("second"))
        assertTrue(cache.isCached("third"))
    }

    @Test
    fun `isCached statistics do not refresh automatic resource LRU order`() {
        val cache = cache(maxBytes = 8L)
        cache.writeText("first", null, "1111")
        cache.writeText("second", null, "2222")

        assertTrue(cache.isCached("first"))
        cache.writeText("third", null, "3333")

        assertFalse(cache.isCached("first"))
        assertTrue(cache.isCached("second"))
        assertTrue(cache.isCached("third"))
    }

    @Test
    fun `reopening does not migrate newly automatic resources into protected entries`() {
        cache(maxBytes = 4L).writeText("first", null, "1111")
        val reopened = cache(maxBytes = 4L)

        reopened.writeText("second", null, "2222")

        assertFalse(reopened.isCached("first"))
        assertTrue(reopened.isCached("second"))
    }

    @Test
    fun `protection persists even before a URL has been downloaded`() {
        cache(maxBytes = 4L).protect(listOf("download"))
        val reopened = cache(maxBytes = 4L)

        reopened.writeText("download", null, "12345678")
        reopened.writeText("automatic", null, "1234")

        assertEquals("12345678", reopened.cachedText("download"))
        assertTrue(reopened.isCached("automatic"))
    }

    @Test
    fun `truncated existing file is not returned as a full cached resource`() {
        val cache = cache()
        val file = cache.writeText("truncated", null, "12345678").file
        file.writeText("123")

        assertFalse(cache.isCached("truncated"))
        assertEquals(null, cache.cachedResource("truncated"))
        assertEquals(null, cache.cachedText("truncated"))
        assertEquals(null, cache.contentFingerprint("truncated"))
    }

    @Test
    fun `writer exception preserves previous resource and removes partial temp`() {
        val cache = cache()
        cache.writeText("old", null, "original")

        assertThrows(IOException::class.java) {
            cache.write("old", null) { output ->
                output.write("partial".toByteArray())
                throw IOException("source failed")
            }
        }

        assertEquals("original", cache.cachedText("old"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `trim skips cached file while resource lock serves it and converges on later write`() {
        val cache = cache(maxBytes = 4L)
        cache.writeText("serving", null, "1111")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val error = AtomicReference<Throwable?>()
        val serving = Thread {
            runCatching {
                cache.withResourceLock("serving") {
                    val resource = requireNotNull(cache.cachedResource("serving"))
                    entered.countDown()
                    check(release.await(2, TimeUnit.SECONDS))
                    assertEquals("1111", resource.file.readText())
                }
            }.onFailure(error::set)
        }
        serving.start()
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val newest = cache.writeText("new", null, "2222")
            assertTrue(newest.file.exists())
            assertTrue(cache.isCached("serving"))
        } finally {
            release.countDown()
            serving.join(2_000)
        }
        assertEquals(null, error.get())

        cache.writeText("last", null, "3333")

        assertFalse(cache.isCached("serving"))
        assertFalse(cache.isCached("new"))
        assertTrue(cache.isCached("last"))
    }

    @Test
    fun `streamAndCache forwards all bytes when disk reserve prevents caching`() {
        val cache = cache(reserveBytes = 256L, freeBytes = { 0L })
        val bytes = ByteArray(24_000) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()

        cache.streamAndCache("low-disk", null, ByteArrayInputStream(bytes), output, bytes.size.toLong())

        assertArrayEquals(bytes, output.toByteArray())
        assertFalse(cache.isCached("low-disk"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `streamAndCache propagates client output error without caching partial data`() {
        val cache = cache()
        val failure = IOException("client disconnected")
        val output = object : OutputStream() {
            override fun write(b: Int) { throw failure }
            override fun write(b: ByteArray, off: Int, len: Int) { throw failure }
        }

        val thrown = assertThrows(IOException::class.java) {
            cache.streamAndCache("client-error", null, ByteArrayInputStream(ByteArray(20_000)), output)
        }

        assertTrue(thrown === failure)
        assertFalse(cache.isCached("client-error"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `cache failure after first chunk neither drops nor repeats later output`() {
        val available = AtomicLong(Long.MAX_VALUE)
        val cache = cache(freeBytes = available::get)
        val bytes = ByteArray(30_000) { (it % 193).toByte() }
        val input = object : ByteArrayInputStream(bytes) {
            var reads = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (++reads == 2) available.set(0L)
                return super.read(b, off, len)
            }
        }
        val output = ByteArrayOutputStream()

        cache.streamAndCache("midstream-disk-error", null, input, output, bytes.size.toLong())

        assertArrayEquals(bytes, output.toByteArray())
        assertFalse(cache.isCached("midstream-disk-error"))
        assertTrue(root.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `streamAndCache propagates upstream failure even after cache is disabled`() {
        val cache = cache(reserveBytes = 1L, freeBytes = { 0L })
        val failure = IOException("upstream reset")
        val input = object : InputStream() {
            override fun read(): Int = throw failure
        }

        val thrown = assertThrows(IOException::class.java) {
            cache.streamAndCache("upstream-error", null, input, ByteArrayOutputStream())
        }

        assertTrue(thrown === failure)
        assertFalse(cache.isCached("upstream-error"))
    }

    @Test
    fun `streamAndCache rejects upstream short read even with caching disabled`() {
        val cache = cache(reserveBytes = 1L, freeBytes = { 0L })

        assertThrows(IOException::class.java) {
            cache.streamAndCache("short-upstream", null, ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), 2L)
        }

        assertFalse(cache.isCached("short-upstream"))
    }

    @Test
    fun `clear increments generation and reports no resource bytes`() {
        val cache = cache()
        val originalGeneration = cache.generation
        cache.writeText("before-clear", null, "1234")
        assertTrue(cache.totalBytes() >= 4L)

        cache.clearAll()

        assertEquals(originalGeneration + 1L, cache.generation)
        assertEquals(0L, cache.totalBytes())
    }

    @Test
    fun `repeated totalBytes queries use index instead of walking directory`() {
        val scans = AtomicInteger()
        val directory = object : File(root.absolutePath) {
            override fun listFiles(): Array<File>? {
                scans.incrementAndGet()
                return super.listFiles()
            }
        }
        val cache = HlsPersistentCache(directory, 100L, 0L, { Long.MAX_VALUE })
        cache.writeText("indexed", null, "1234")
        val firstSize = cache.totalBytes()
        val initialScans = scans.get()

        repeat(20) { assertEquals(firstSize, cache.totalBytes()) }

        assertEquals(initialScans, scans.get())
    }

    @Test
    fun `old plain content type metadata remains readable`() {
        val url = "legacy-type"
        File(root, "${sha256(url)}.data").writeText("abc")
        File(root, "${sha256(url)}.meta").writeText("video/mp2t")
        val cache = cache()

        assertEquals("video/mp2t", cache.cachedResource(url)?.contentType)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", cache.contentFingerprint(url)?.sha256)
    }

    private fun cache(
        maxBytes: Long = 512L * 1024L * 1024L,
        reserveBytes: Long = 0L,
        freeBytes: () -> Long = { Long.MAX_VALUE },
        moveFile: (File, File) -> Boolean = { source, target -> source.renameTo(target) },
        devNullOutput: OutputStream = OutputStreamDiscardingWrites()
    ): HlsPersistentCache {
        return HlsPersistentCache(
            rootDir = root,
            maxBytes = maxBytes,
            reserveBytes = reserveBytes,
            freeBytes = freeBytes,
            moveFile = moveFile,
            devNullOutput = devNullOutput
        )
    }

    private fun sha256(value: String): String = sha256(value.toByteArray(Charsets.UTF_8))

    private fun sha256(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value).joinToString("") { "%02x".format(it) }

    private class BulkCountingOutputStream : OutputStream() {
        var bulkWrites = 0
        var singleByteWrites = 0

        override fun write(b: Int) {
            singleByteWrites++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            bulkWrites++
        }
    }

    private class OutputStreamDiscardingWrites : OutputStream() {
        override fun write(b: Int) = Unit

        override fun write(b: ByteArray, off: Int, len: Int) = Unit
    }
}
