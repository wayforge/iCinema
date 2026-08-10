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

    /** No automatic size cap; user clears from download management. */
    val maxCacheBytes: Long = Long.MAX_VALUE

    fun cacheSizeBytes(): Long {
        val root = hlsCacheDir
        if (!root.exists()) return 0L
        return root.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    fun clearAll(): Boolean {
        val root = hlsCacheDir
        if (!root.exists()) return true
        return root.deleteRecursively().also {
            root.mkdirs()
        }
    }
}
