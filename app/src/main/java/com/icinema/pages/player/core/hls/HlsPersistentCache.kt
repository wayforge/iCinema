package com.icinema.pages.player.core.hls

import com.icinema.pages.player.core.PlaybackCacheManager
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HlsPersistentCache internal constructor(
    private val rootDir: File,
    private val maxBytes: Long,
    private val reserveBytes: Long = 256L * 1024L * 1024L,
    private val freeBytes: () -> Long = { rootDir.usableSpace },
    private val moveFile: (File, File) -> Boolean = { source, target -> source.renameTo(target) },
    private val devNullOutput: OutputStream = DEV_NULL_OUTPUT_STREAM
) {
    @Inject
    constructor(cacheManager: PlaybackCacheManager) : this(
        rootDir = cacheManager.hlsCacheDir,
        maxBytes = cacheManager.maxCacheBytes
    ) {
        cacheManager.bindCache(sizeBytes = { indexedBytes }, clear = { clearAll() })
    }

    private val stateLock = Any()
    private val resourceLocks = Array(64) { ReentrantLock() }
    // Only executing blocks are pinned; waiters and unrelated stripe collisions are not.
    private val activeKeys = HashMap<String, Int>()
    private val epoch = AtomicLong()
    // Insertion order is updated explicitly on consumption, never by availability/stat queries.
    private val entries = LinkedHashMap<String, CacheEntry>()
    private val protectedKeys = HashSet<String>()
    private val playbackKeys = HashSet<String>()
    private val playbackKeepKeys = HashSet<String>()
    private val temporary = HlsTemporaryCache()
    @Volatile var temporaryPlayback: Boolean = false
        private set
    private val fileSizes = HashMap<String, Long>()
    private var automaticBytes = 0L
    @Volatile private var indexedBytes = 0L
    @Volatile private var initialized = false

    // Even construction on the UI thread never enumerates or migrates the directory there.
    private val initialization = FutureTask {
        synchronized(stateLock) { initializeLocked() }
    }.also { INDEX_EXECUTOR.execute(it) }

    /** Changes on clear, without initializing or touching the filesystem. */
    val generation: Long get() = epoch.get()

    /** Persist before enqueueing download URLs, including URLs that have no data yet. */
    fun protect(urls: Collection<String>) {
        val keys = urls.mapTo(HashSet()) { hash(it) }
        ensureInitialized()
        synchronized(stateLock) {
            keys.removeAll(protectedKeys)
            if (keys.isEmpty()) return
            persistProtectionLocked(protectedKeys + keys)
            for (key in keys) {
                entries[key]?.let { automaticBytes -= it.length }
                protectedKeys.add(key)
            }
        }
    }

    /** Hold this through lookup, network fetch and file consumption for a whole resource. */
    fun <T> withResourceLock(url: String, block: () -> T): T = withKeyLock(hash(url), block = block)

    /** Check cancellation while waiting and once more after acquisition, before executing block. */
    fun <T> withResourceLock(url: String, checkCancelled: () -> Unit, block: () -> T): T =
        withKeyLock(hash(url), checkCancelled, block = block)

    private fun <T> withKeyLock(key: String, checkCancelled: (() -> Unit)? = null,
                                lockKey: String = key, block: () -> T): T {
        val lock = resourceLock(lockKey)
        if (checkCancelled == null) {
            lock.lock()
        } else {
            while (true) {
                checkCancelled()
                if (lock.tryLock(50L, TimeUnit.MILLISECONDS)) break
            }
        }
        try {
            checkCancelled?.invoke()
            synchronized(stateLock) { activeKeys[key] = (activeKeys[key] ?: 0) + 1 }
            try {
                return block()
            } finally {
                synchronized(stateLock) {
                    val remaining = activeKeys.getValue(key) - 1
                    if (remaining == 0) activeKeys.remove(key) else activeKeys[key] = remaining
                }
            }
        } finally {
            lock.unlock()
        }
    }

    fun cachedResource(url: String, contentType: String? = null): CachedResource? {
        val key = hash(url)
        temporary.get(key)?.let { return CachedResource(dataFile(key), contentType ?: it.contentType, it.length, it) }
        try { ensureInitialized() } catch (_: IOException) { return null }
        return withKeyLock(key) {
            consumeResource(key, url, contentType)
        }
    }

    private fun consumeResource(key: String, url: String, contentType: String? = null): CachedResource? =
        synchronized(stateLock) {
            val entry = validEntryLocked(key) ?: return@synchronized null
            entries.remove(key)
            entries[key] = entry
            val file = dataFile(key)
            file.setLastModified(System.currentTimeMillis())
            CachedResource(file, contentType ?: entry.meta.contentType ?: guessContentType(url), entry.length)
        }

    /** Availability only: does not wait for a network/resource lock or refresh LRU/mtime. */
    fun isCached(url: String): Boolean {
        val key = hash(url)
        if (temporary.get(key) != null) return true
        try { ensureInitialized() } catch (_: IOException) { return false }
        return synchronized(stateLock) { validEntryLocked(key) != null }
    }

    fun isPersisted(url: String): Boolean {
        ensureInitialized()
        return synchronized(stateLock) { validEntryLocked(hash(url)) != null }
    }

    internal fun retainPlaybackResources(all: Collection<String>, keep: Collection<String>, checkCancelled: () -> Unit = {}) {
        val allKeys = all.flatMapTo(HashSet()) { checkCancelled(); listOf(hash(it), onlineManifestKey(it)) }
        val keepKeys = keep.flatMapTo(HashSet()) { checkCancelled(); listOf(hash(it), onlineManifestKey(it)) }
        checkCancelled()
        val retained = synchronized(stateLock) {
            playbackKeys.clear(); playbackKeys.addAll(allKeys)
            playbackKeepKeys.clear(); playbackKeepKeys.addAll(keepKeys)
            keepKeys + activeKeys.keys
        }
        temporary.retain(retained)
    }

    internal fun endTemporaryPlayback() {
        temporary.clear()
        temporaryPlayback = false
        synchronized(stateLock) { playbackKeys.clear(); playbackKeepKeys.clear() }
    }

    internal fun canReceiveTemporary(): Boolean = temporary.canReceive()
    internal fun temporaryReleaseVersion(): Long = temporary.releaseVersion()

    /** Drop cached bytes, keeping metadata and persistent download protection. */
    fun removeData(url: String) {
        val key = hash(url)
        ensureInitialized()
        withKeyLock(key) {
            synchronized(stateLock) {
                val file = dataFile(key)
                if (file.exists() && !file.delete()) return@withKeyLock
                entries.remove(key)?.let { if (key !in protectedKeys) automaticBytes -= it.length }
                accountFileLocked(file)
            }
        }
    }

    fun cachedText(url: String): String? = withResourceLock(url) {
        val resource = cachedResource(url) ?: return@withResourceLock null
        runCatching { resource.openStream().bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
    }

    /** Offline downloads must use the manifest that survives process/session exit. */
    fun persistedText(url: String): String? = withResourceLock(url) {
        ensureInitialized()
        val resource = consumeResource(hash(url), url) ?: return@withResourceLock null
        resource.openStream().bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    internal fun cachedPlaybackManifest(url: String, offline: Boolean): String? {
        if (!offline) {
            val key = onlineManifestKey(url)
            withKeyLock(key, lockKey = hash(url)) {
                runCatching {
                    (temporary.get(key)?.openStream() ?: consumeResource(key, url)?.openStream())
                        ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            }?.let { return it }
        }
        return cachedText(url)
    }

    /** Renewed CDN addresses must not replace the manifest of an existing download. */
    internal fun writePlaybackManifest(url: String, contentType: String, text: String, refresh: Boolean,
                                       expectedGeneration: Long? = null) = withResourceLock(url) {
        val original = hash(url)
        val renewed = onlineManifestKey(url)
        val key = synchronized(stateLock) {
            if (original in protectedKeys && validEntryLocked(original) != null &&
                (refresh || validEntryLocked(renewed) != null)) renewed else original
        }
        withKeyLock(key, lockKey = original) {
            try {
                ensureInitialized()
                writeLocked(key, contentType, expectedGeneration) { it.write(text.toByteArray(Charsets.UTF_8)) }
            } catch (error: IOException) {
                if (expectedGeneration != null) checkEpoch(expectedGeneration)
                val bytes = text.toByteArray(Charsets.UTF_8)
                temporary.receive(key, bytes.inputStream(), contentType, bytes.size.toLong()) {
                    if (expectedGeneration != null) checkEpoch(expectedGeneration)
                }
                temporaryPlayback = true
            }
            Unit
        }
    }

    private fun onlineManifestKey(url: String): String = hash("online-hls-manifest:$url")

    /** Read committed identity only. Never wait behind a downloader or compute a legacy hash. */
    internal fun committedFingerprint(url: String): HlsContentFingerprint? {
        val key = hash(url)
        temporary.get(key)?.let { return HlsContentFingerprint(it.sha256, it.length) }
        if (!initialized) return null
        return synchronized(stateLock) {
            val entry = validEntryLocked(key) ?: return@synchronized null
            val sha = entry.meta.sha256?.takeIf { it.isNotBlank() } ?: return@synchronized null
            if (entry.meta.length != entry.length) return@synchronized null
            HlsContentFingerprint(sha, entry.length)
        }
    }

    fun contentFingerprint(url: String): HlsContentFingerprint? {
        val key = hash(url)
        temporary.get(key)?.let { return HlsContentFingerprint(it.sha256, it.length) }
        ensureInitialized()
        return withKeyLock(key) {
            val snapshot = synchronized(stateLock) {
                val entry = validEntryLocked(key) ?: return@withKeyLock null
                entry to epoch.get()
            }
            val (entry, startEpoch) = snapshot
            val knownSha = entry.meta.sha256
            if (!knownSha.isNullOrBlank() && entry.meta.length == entry.length) {
                return@withKeyLock HlsContentFingerprint(knownSha, entry.length)
            }
            runCatching {
                val digest = MessageDigest.getInstance("SHA-256")
                dataFile(key).inputStream().use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read > 0) digest.update(buffer, 0, read)
                    }
                }
                val fingerprint = HlsContentFingerprint(digest.digest().toHexString(), entry.length)
                synchronized(stateLock) {
                    if (epoch.get() != startEpoch || validEntryLocked(key) == null) return@withKeyLock null
                    val meta = CacheMeta(entry.meta.contentType ?: guessContentType(url), fingerprint.sha256, entry.length)
                    // An optional fingerprint sidecar failing must not hide otherwise readable legacy data.
                    runCatching { replaceMetaLocked(key, meta) }
                    entries[key] = entry.copy(meta = meta)
                }
                fingerprint
            }.getOrNull()
        }
    }

    fun write(url: String, contentType: String?, writer: (OutputStream) -> Unit): CachedResource =
        write(url, contentType, expectedGeneration = null, writer = writer)

    fun write(
        url: String,
        contentType: String?,
        expectedGeneration: Long?,
        writer: (OutputStream) -> Unit
    ): CachedResource =
        withResourceLock(url) {
            writeLocked(hash(url), contentType ?: guessContentType(url), expectedGeneration, writer)
        }

    private fun writeLocked(key: String, contentType: String, expectedGeneration: Long?,
                            writer: (OutputStream) -> Unit): CachedResource {
        val pending = beginWrite(key, expectedLength = null, expectedGeneration = expectedGeneration)
        try {
            writer(pending)
            return pending.finish(contentType)
        } finally {
            pending.abort()
        }
    }

    /** Strict tee: input/output and cache failures propagate. Caller owns both streams. */
    fun writeFromStream(
        url: String,
        contentType: String?,
        input: InputStream,
        output: OutputStream,
        expectedLength: Long? = null,
        expectedGeneration: Long? = null
    ): CachedResource = withResourceLock(url) {
        val pending = beginWrite(hash(url), expectedLength, expectedGeneration)
        try {
            copyStream(input, output, expectedLength) { bytes, count -> pending.write(bytes, 0, count) }
            pending.finish(contentType ?: guessContentType(url))
        } finally {
            pending.abort()
        }
    }

    fun writeFromStream(
        url: String,
        contentType: String?,
        input: InputStream,
        expectedLength: Long? = null,
        expectedGeneration: Long? = null
    ): CachedResource = writeFromStream(url, contentType, input, devNullOutput, expectedLength, expectedGeneration)

    /** A disk failure is retried with a new complete response; never serve a partial tee. */
    internal fun receivePlayback(url: String, contentType: String?, input: InputStream,
                                 expectedLength: Long?, expectedGeneration: Long,
                                 inMemory: Boolean, checkActive: () -> Unit): CachedResource = withResourceLock(url) {
        checkActive()
        checkEpoch(expectedGeneration)
        val type = contentType ?: guessContentType(url)
        if (inMemory) {
            val value = temporary.receive(hash(url), input, type, expectedLength) {
                checkActive(); checkEpoch(expectedGeneration)
            }
            temporaryPlayback = true
            return@withResourceLock CachedResource(dataFile(hash(url)), type, value.length, value)
        }
        fun <T> disk(block: () -> T): T = try { block() } catch (error: IOException) {
            checkActive(); checkEpoch(expectedGeneration)
            throw HlsCacheWriteException(error)
        }
        val pending = disk { beginWrite(hash(url), expectedLength, expectedGeneration) }
        try {
            val buffer = ByteArray(64 * 1024)
            var length = 0L
            while (true) {
                checkActive()
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                disk { pending.write(buffer, 0, read) }
                length += read
            }
            if (expectedLength != null && expectedLength >= 0 && length != expectedLength) {
                throw IOException("Incomplete upstream HLS resource")
            }
            disk { pending.finish(type) }
        } finally { pending.abort() }
    }

    /**
     * Playback tee. Only cache IO failures are swallowed; each network chunk is output once.
     * A failed cache write is abandoned, while input/client failures always escape.
     */
    fun streamAndCache(
        url: String,
        contentType: String?,
        input: InputStream,
        output: OutputStream,
        expectedLength: Long? = null,
        expectedGeneration: Long? = null
    ) = withResourceLock(url) {
        var pending = try {
            beginWrite(hash(url), expectedLength, expectedGeneration)
        } catch (_: IOException) {
            null
        }
        try {
            copyStream(input, output, expectedLength) { bytes, count ->
                try {
                    pending?.write(bytes, 0, count)
                } catch (_: IOException) {
                    pending?.abort()
                    pending = null
                }
            }
            try {
                pending?.finish(contentType ?: guessContentType(url))
            } catch (_: IOException) {
                // All input has already reached the client; discard only the cache attempt.
            }
        } finally {
            pending?.abort()
        }
        Unit
    }

    fun writeText(url: String, contentType: String?, text: String, expectedGeneration: Long? = null): CachedResource =
        write(url, contentType, expectedGeneration) { it.write(text.toByteArray(Charsets.UTF_8)) }

    fun guessContentType(url: String): String {
        val lower = url.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            lower.endsWith(".ts") -> "video/mp2t"
            lower.endsWith(".m4s") || lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".vtt") -> "text/vtt"
            else -> "application/octet-stream"
        }
    }

    /** Committed resources and sidecars, excluding protection bookkeeping and in-flight files. */
    fun totalBytes(): Long {
        ensureInitialized()
        return indexedBytes
    }

    fun clearAll() {
        // Wait for the one-time scan, never for resource/network locks.
        runCatching { ensureInitialized() }
        synchronized(stateLock) {
            epoch.incrementAndGet()
            entries.clear()
            temporary.clear()
            temporaryPlayback = false
            protectedKeys.clear()
            automaticBytes = 0L
            fileSizes.clear()
            indexedBytes = 0L
            ensureRoot()
            var failed = false
            rootDir.listFiles()?.forEach { file ->
                if (!file.deleteRecursively()) failed = true
                accountFileLocked(file)
            }
            // Keep the migration marker so new data is never mistaken for legacy after clear.
            persistProtectionLocked(emptySet())
            initialized = true
            if (failed) throw IOException("Could not clear all HLS cache files")
        }
    }

    private fun copyStream(
        input: InputStream,
        output: OutputStream,
        expectedLength: Long?,
        cacheChunk: (ByteArray, Int) -> Unit
    ) {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var length = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            // Output exceptions are outside the cache-only catch in streamAndCache.
            output.write(buffer, 0, read)
            length += read
            cacheChunk(buffer, read)
        }
        // This is an upstream completeness failure, including when caching was already disabled.
        if (expectedLength != null && expectedLength >= 0L && length != expectedLength) {
            throw IOException("Incomplete upstream HLS resource: expected $expectedLength bytes, received $length")
        }
        output.flush()
    }

    private fun beginWrite(key: String, expectedLength: Long?, expectedGeneration: Long? = null): PendingWrite {
        ensureInitialized()
        synchronized(stateLock) {
            if (expectedGeneration != null) checkEpoch(expectedGeneration)
            ensureRoot()
            checkBudgetLocked(key, expectedLength?.takeIf { it >= 0L } ?: 0L)
            checkDiskSpace(0L)
            return PendingWrite(key, epoch.get(), expectedLength?.takeIf { it >= 0L })
        }
    }

    private inner class PendingWrite(
        private val key: String,
        private val startEpoch: Long,
        private val expectedLength: Long?
    ) : OutputStream() {
        private val temp = tempFile(dataFile(key))
        private val digest = MessageDigest.getInstance("SHA-256")
        private val fileOutput = try {
            temp.outputStream()
        } catch (error: IOException) {
            temp.delete()
            throw error
        }
        private var length = 0L
        private var closed = false

        override fun write(b: Int) {
            write(byteArrayOf(b.toByte()), 0, 1)
        }

        override fun write(bytes: ByteArray, off: Int, len: Int) {
            if (closed) throw IOException("Cache writer closed")
            synchronized(stateLock) {
                checkEpoch(startEpoch)
                checkBudgetLocked(key, length + len)
                checkDiskSpace(len.toLong())
                fileOutput.write(bytes, off, len)
            }
            digest.update(bytes, off, len)
            length += len
        }

        override fun flush() = fileOutput.flush()

        override fun close() {
            if (!closed) {
                closed = true
                fileOutput.close()
            }
        }

        fun finish(contentType: String): CachedResource {
            close()
            if (length <= 0L || (expectedLength != null && length != expectedLength)) {
                throw IOException("Incomplete HLS resource: expected $expectedLength bytes, received $length")
            }
            val meta = CacheMeta(contentType, digest.digest().toHexString(), length)
            val metaTemp = tempFile(metaFile(key))
            try {
                synchronized(stateLock) {
                    checkEpoch(startEpoch)
                    checkBudgetLocked(key, length)
                    val body = metaBody(meta)
                    checkDiskSpace(body.size.toLong())
                    // Finish all potentially space-consuming writes before replacing old data.
                    metaTemp.outputStream().use { it.write(body) }
                    val target = dataFile(key)
                    if (!moveFile(temp, target)) throw IOException("Could not atomically replace HLS cache data")
                    val metadata = metaFile(key)
                    if (!metaTemp.renameTo(metadata)) {
                        // The data is complete. Never leave an obsolete length/hash attached to it.
                        if (!metadata.delete() && metadata.exists()) {
                            entries.remove(key)?.let { if (key !in protectedKeys) automaticBytes -= it.length }
                            accountFileLocked(target)
                            throw IOException("Could not replace HLS cache metadata")
                        }
                    }
                    entries.remove(key)?.let { if (key !in protectedKeys) automaticBytes -= it.length }
                    entries[key] = CacheEntry(length, meta)
                    if (key !in protectedKeys) automaticBytes += length
                    accountFileLocked(target)
                    accountFileLocked(metadata)
                    trimLocked(excludeKey = key)
                    return CachedResource(target, contentType, length)
                }
            } finally {
                metaTemp.delete()
            }
        }

        fun abort() {
            runCatching { close() }
            temp.delete()
        }
    }

    private fun checkBudgetLocked(key: String, length: Long) {
        if (key !in protectedKeys && length > maxBytes) throw IOException("HLS resource exceeds automatic cache budget")
    }

    private fun checkDiskSpace(additionalBytes: Long) {
        synchronized(stateLock) {
            fun enough(): Boolean {
                val available = freeBytes()
                return available >= reserveBytes && additionalBytes <= available - reserveBytes
            }
            if (enough()) return
            // First reclaim other videos, then unneeded portions of the current video.
            for (currentVideo in listOf(false, true)) {
                val iterator = entries.iterator()
                while (!enough() && iterator.hasNext()) {
                    val (key, entry) = iterator.next()
                    if ((key in playbackKeys) != currentVideo || key in protectedKeys ||
                        key in activeKeys || key in playbackKeepKeys) continue
                    val data = dataFile(key)
                    if (data.exists() && !data.delete()) continue
                    automaticBytes -= entry.length
                    iterator.remove()
                    accountFileLocked(data)
                    val meta = metaFile(key)
                    meta.delete(); accountFileLocked(meta)
                }
                if (enough()) return
            }
            throw IOException("Insufficient disk space for HLS cache reserve")
        }
    }

    private fun checkEpoch(startEpoch: Long) {
        if (startEpoch != epoch.get()) throw IOException("HLS cache was cleared during write")
    }

    private fun trimLocked(excludeKey: String) {
        val iterator = entries.iterator()
        while (automaticBytes > maxBytes && iterator.hasNext()) {
            val (key, entry) = iterator.next()
            // Never acquire resource locks while holding stateLock; pin only the actual serving keys.
            if (key == excludeKey || key in protectedKeys || key in activeKeys) continue
            val data = dataFile(key)
            if (data.exists() && !data.delete()) continue
            automaticBytes -= entry.length
            iterator.remove()
            accountFileLocked(data)
            val meta = metaFile(key)
            meta.delete()
            accountFileLocked(meta)
        }
    }

    private fun validEntryLocked(key: String): CacheEntry? {
        val entry = entries[key] ?: return null
        val file = dataFile(key)
        val length = file.length()
        if (length != entry.length) {
            if (key !in protectedKeys) automaticBytes += length - entry.length
            entries[key] = entry.copy(length = length)
            accountFileLocked(file)
        }
        if (length <= 0L || (entry.meta.length != null && entry.meta.length != length)) return null
        return if (length == entry.length) entry else entry.copy(length = length)
    }

    private fun initializeLocked() {
        ensureRoot()
        val files = rootDir.listFiles() ?: throw IOException("Could not list HLS cache directory")
        for (file in files) {
            if (file.name.endsWith(".tmp")) file.delete() else accountFileLocked(file)
        }
        val protection = protectionFile()
        if (protection.exists()) {
            val lines = protection.readLines(Charsets.UTF_8)
            if (lines.firstOrNull() != PROTECTION_VERSION) throw IOException("Invalid HLS cache protection state")
            protectedKeys.addAll(lines.drop(1).filter { it.length == 64 })
        } else {
            // No prior version marker: all existing data may be a user download.
            files.filter { it.name.endsWith(DATA_SUFFIX) }
                .mapTo(protectedKeys) { it.name.removeSuffix(DATA_SUFFIX) }
            persistProtectionLocked(protectedKeys)
        }
        files.asSequence().filter { it.isFile && it.name.endsWith(DATA_SUFFIX) }
            .sortedBy { it.lastModified() }
            .forEach { file ->
                val key = file.name.removeSuffix(DATA_SUFFIX)
                val length = file.length()
                entries[key] = CacheEntry(length, readMeta(key))
                if (key !in protectedKeys) automaticBytes += length
            }
        initialized = true
    }

    private fun ensureInitialized() {
        if (initialized) return
        try {
            initialization.get()
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Interrupted initializing HLS cache", error)
        } catch (error: ExecutionException) {
            throw (error.cause as? IOException ?: IOException("Could not initialize HLS cache", error.cause))
        }
    }

    private fun ensureRoot() {
        if (!rootDir.isDirectory && !rootDir.mkdirs()) throw IOException("Could not create HLS cache directory")
    }

    private fun accountFileLocked(file: File) {
        if (file.name == PROTECTION_FILE_NAME) return
        val length = if (file.isFile) file.length() else 0L
        val previous = if (length > 0L) fileSizes.put(file.name, length) else fileSizes.remove(file.name)
        indexedBytes += length - (previous ?: 0L)
    }

    private fun persistProtectionLocked(keys: Set<String>) {
        val target = protectionFile()
        val temp = tempFile(target)
        try {
            temp.outputStream().use { output ->
                output.write((PROTECTION_VERSION + "\n").toByteArray(Charsets.UTF_8))
                for (key in keys) output.write((key + "\n").toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            if (!temp.renameTo(target)) throw IOException("Could not persist HLS cache protection")
            accountFileLocked(target)
        } finally {
            temp.delete()
        }
    }

    private fun replaceMetaLocked(key: String, meta: CacheMeta) {
        val target = metaFile(key)
        val temp = tempFile(target)
        try {
            temp.writeBytes(metaBody(meta))
            if (!temp.renameTo(target)) throw IOException("Could not replace HLS fingerprint metadata")
            accountFileLocked(target)
        } finally {
            temp.delete()
        }
    }

    private fun metaBody(meta: CacheMeta): ByteArray = buildString {
        meta.contentType?.let { append("contentType=").append(it).append('\n') }
        meta.sha256?.let { append("sha256=").append(it).append('\n') }
        meta.length?.let { append("length=").append(it).append('\n') }
    }.toByteArray(Charsets.UTF_8)

    private fun readMeta(key: String): CacheMeta {
        val file = metaFile(key)
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (text.isBlank()) return CacheMeta()
        // Backward compatible: plain content-type string without keys.
        if (!text.contains('=') && !text.contains('\n')) return CacheMeta(contentType = text.trim())
        var contentType: String? = null
        var sha256: String? = null
        var length: Long? = null
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            val value = line.substringAfter('=', "").trim()
            when (line.substringBefore('=', "").trim()) {
                "contentType" -> contentType = value.takeIf { it.isNotBlank() }
                "sha256" -> sha256 = value.takeIf { it.isNotBlank() }
                "length" -> length = value.toLongOrNull()
                "" -> if (contentType == null) contentType = line.takeIf { it.isNotBlank() }
            }
        }
        return CacheMeta(contentType, sha256, length)
    }

    private fun resourceLock(key: String): ReentrantLock = resourceLocks[(key.hashCode() and Int.MAX_VALUE) % resourceLocks.size]
    private fun dataFile(key: String): File = File(rootDir, "$key$DATA_SUFFIX")
    private fun metaFile(key: String): File = File(rootDir, "$key$META_SUFFIX")
    private fun protectionFile(): File = File(rootDir, PROTECTION_FILE_NAME)
    private fun tempFile(target: File): File = File(rootDir, "${target.name}.${TEMP_FILE_COUNTER.incrementAndGet()}.tmp")

    private fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).toHexString()

    private fun ByteArray.toHexString(): String {
        val chars = CharArray(size * 2)
        for (index in indices) {
            val value = this[index].toInt() and 0xff
            chars[index * 2] = HEX[value ushr 4]
            chars[index * 2 + 1] = HEX[value and 15]
        }
        return String(chars)
    }

    class CachedResource internal constructor(val file: File, val contentType: String, val length: Long,
                                                  private val memory: HlsTemporaryCache.Resource? = null) {
        fun openStream(offset: Long = 0L): InputStream {
            val input = memory?.openStream() ?: file.inputStream()
            try {
                var remaining = offset
                while (remaining > 0) {
                    val skipped = input.skip(remaining)
                    if (skipped <= 0) {
                        if (input.read() < 0) throw IOException("Incomplete cached HLS resource")
                        remaining--
                    } else remaining -= skipped
                }
                return input
            } catch (error: Exception) { input.close(); throw error }
        }
    }

    private data class CacheEntry(val length: Long, val meta: CacheMeta)
    private data class CacheMeta(val contentType: String? = null, val sha256: String? = null, val length: Long? = null)

    private companion object {
        private const val DATA_SUFFIX = ".data"
        private const val META_SUFFIX = ".meta"
        private const val PROTECTION_VERSION = "version=1"
        private const val PROTECTION_FILE_NAME = ".protected-v1"
        private const val HEX = "0123456789abcdef"
        private val TEMP_FILE_COUNTER = AtomicLong()
        private val INDEX_EXECUTOR = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "hls-cache-index").apply { isDaemon = true }
        }
        private val DEV_NULL_OUTPUT_STREAM = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
    }
}
