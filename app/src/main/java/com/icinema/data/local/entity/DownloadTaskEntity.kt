package com.icinema.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "download_task",
    indices = [
        Index(value = ["sourceUrl"], unique = true),
        Index(value = ["videoId", "sourceKey", "episodeIndex"])
    ]
)
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val videoId: Long,
    val videoName: String,
    val episodeTitle: String,
    val episodeIndex: Int = 0,
    val sourceKey: String = "",
    val sourceUrl: String = "",
    val progress: Int = 0,
    val status: String = "queued",
    val totalSegments: Int = 0,
    val cachedSegments: Int = 0,
    val adSegmentsDetected: Int = 0,
    val adSegmentsRemoved: Int = 0,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
