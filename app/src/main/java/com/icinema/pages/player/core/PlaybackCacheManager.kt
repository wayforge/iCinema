package com.icinema.pages.player.core

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackCacheManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    val hlsCacheDir: File by lazy {
        File(context.noBackupFilesDir, "hls-proxy").also { it.mkdirs() }
    }

    /** Automatic playback cache grows until the disk-space reserve requires reclamation. */
    val maxCacheBytes: Long = Long.MAX_VALUE

    @Volatile private var sizeBytes: (() -> Long)? = null
    @Volatile private var clearCache: (() -> Unit)? = null

    internal fun bindCache(sizeBytes: () -> Long, clear: () -> Unit) {
        this.sizeBytes = sizeBytes
        clearCache = clear
    }

    fun cacheSizeBytes(): Long {
        // HlsPersistentCache builds its index on IO and maintains this snapshot on mutations.
        // Until that first scan completes, the snapshot is zero rather than UI-thread disk IO.
        return sizeBytes?.invoke() ?: 0L
    }

    fun clearAll(): Boolean {
        clearCache?.let { clear -> return runCatching { clear(); true }.getOrDefault(false) }
        val root = hlsCacheDir
        if (!root.exists()) return true
        return root.deleteRecursively().also {
            root.mkdirs()
        }
    }
}
