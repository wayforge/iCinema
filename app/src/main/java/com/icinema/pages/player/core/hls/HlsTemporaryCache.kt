package com.icinema.pages.player.core.hls

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.security.MessageDigest
import java.util.Collections

/** Playback-only storage. Reservations include in-flight bodies, not just committed entries. */
internal class HlsTemporaryCache(private val budget: Long = 64L * 1024 * 1024) {
    class Full : IOException("临时缓存已满，等待释放已播放片段")
    data class Resource(val chunks: List<ByteArray>, val length: Long, val contentType: String, val sha256: String) {
        fun openStream(): InputStream = SequenceInputStream(Collections.enumeration(chunks.map(::ByteArrayInputStream)))
    }

    private val resources = mutableMapOf<String, Resource>()
    private var reserved = 0L
    private var generation = 0L
    private var released = 0L
    @Synchronized fun canReceive(): Boolean = reserved < budget
    @Synchronized fun releaseVersion(): Long = released

    @Synchronized fun get(key: String): Resource? = resources[key]

    @Synchronized fun retain(keys: Set<String>) {
        val iterator = resources.iterator()
        while (iterator.hasNext()) {
            val (key, value) = iterator.next()
            if (key !in keys) { reserved -= value.length; iterator.remove(); released++ }
        }
    }

    @Synchronized fun clear() {
        generation++
        released++
        reserved -= resources.values.sumOf { it.length }
        resources.clear()
        // Old in-flight writers still occupy memory until their cancellation unwinds.
    }

    fun receive(key: String, input: InputStream, contentType: String, expectedLength: Long?,
                checkActive: () -> Unit): Resource {
        val knownLength = expectedLength?.takeIf { it >= 0 }
        val allowance = knownLength ?: budget
        if (allowance > budget) throw IOException("片段过大，无法临时播放，请释放存储空间后重试")
        val startGeneration = synchronized(this) {
            if (knownLength != null && allowance > budget - reserved) throw Full()
            if (knownLength != null) reserved += allowance
            generation
        }
        var reservation = knownLength ?: 0L
        var retained = 0L
        try {
            val chunks = mutableListOf<ByteArray>()
            val digest = MessageDigest.getInstance("SHA-256")
            var length = 0L
            while (length < allowance) {
                checkActive()
                val chunkSize = minOf(64L * 1024, allowance - length).toInt()
                if (knownLength == null) synchronized(this) {
                    if (generation != startGeneration) throw IOException("Temporary cache session changed")
                    if (chunkSize > budget - reserved) throw Full()
                    reserved += chunkSize; reservation += chunkSize
                }
                val chunk = ByteArray(chunkSize)
                var count = 0
                while (count < chunk.size) {
                    checkActive()
                    val read = input.read(chunk, count, chunk.size - count)
                    if (read < 0) break
                    if (read > 0) count += read
                }
                if (count == 0) break
                val bytes = if (count == chunk.size) chunk else chunk.copyOf(count)
                chunks += bytes
                digest.update(bytes)
                length += count
                if (count < chunk.size) break
            }
            checkActive()
            if (input.read() != -1) throw IOException("片段过大，无法临时播放，请释放存储空间后重试")
            if (length <= 0 || expectedLength != null && expectedLength >= 0 && length != expectedLength) {
                throw IOException("Incomplete temporary HLS resource")
            }
            val resource = Resource(chunks, length, contentType,
                digest.digest().joinToString("") { "%02x".format(it) })
            synchronized(this) {
                if (generation != startGeneration) throw IOException("Temporary cache session changed")
                resources.put(key, resource)?.let { reserved -= it.length }
                retained = length
            }
            return resource
        } finally {
            synchronized(this) {
                reserved -= reservation - retained
            }
        }
    }
}

/** Distinguishes disk failures from upstream/client IO; only this permits temporary retry. */
internal class HlsCacheWriteException(cause: IOException) : IOException(cause.message, cause)
