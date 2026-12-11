package com.icinema.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.icinema.data.local.entity.DownloadTaskEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: DownloadTaskEntity): Long

    @Query("SELECT * FROM download_task ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_task ORDER BY updatedAt DESC")
    suspend fun getAll(): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_task WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): DownloadTaskEntity?

    @Query("SELECT * FROM download_task WHERE videoId = :videoId AND sourceKey = :sourceKey AND episodeIndex = :episodeIndex AND status = 'completed' ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getCompletedEpisode(videoId: Long, sourceKey: String, episodeIndex: Int): DownloadTaskEntity?

    @Query("SELECT * FROM download_task WHERE sourceUrl = :sourceUrl LIMIT 1")
    suspend fun getBySourceUrl(sourceUrl: String): DownloadTaskEntity?

    @Query("UPDATE download_task SET status = 'paused', updatedAt = :updatedAt WHERE status IN ('running', 'queued')")
    suspend fun pauseInterruptedTasks(updatedAt: Long)

    @Query("UPDATE download_task SET status = 'queued', errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id AND status = 'running'")
    suspend fun queueIfRunning(id: Long, updatedAt: Long): Int

    @Query("UPDATE download_task SET status = :status, errorMessage = NULL, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String, updatedAt: Long)

    @Query("UPDATE download_task SET status = 'needs_repair', progress = 0, updatedAt = :updatedAt WHERE id = :id AND status = 'completed'")
    suspend fun markOfflineCopyMissing(id: Long, updatedAt: Long)

    @Query(
        """
        UPDATE download_task
        SET progress = :progress,
            status = :status,
            totalSegments = :totalSegments,
            cachedSegments = :cachedSegments,
            adSegmentsDetected = :adSegmentsDetected,
            adSegmentsRemoved = :adSegmentsRemoved,
            errorMessage = :errorMessage,
            updatedAt = :updatedAt
        WHERE id = :id AND (:onlyIfRunning = 0 OR status = 'running')
        """
    )
    suspend fun updateProgress(
        id: Long,
        progress: Int,
        status: String,
        totalSegments: Int,
        cachedSegments: Int,
        adSegmentsDetected: Int,
        adSegmentsRemoved: Int,
        errorMessage: String?,
        updatedAt: Long,
        onlyIfRunning: Boolean = false
    )

    @Query("DELETE FROM download_task WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM download_task")
    suspend fun deleteAll()
}
