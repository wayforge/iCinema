package com.icinema.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Preserve all previously exported database versions before Room's additive 9 → 10 migration. */
internal val legacyMigrations: Array<Migration> = (2..8).map { version ->
    object : Migration(version, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            if (version < 3) {
                db.execSQL("ALTER TABLE playback_history ADD COLUMN videoName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE playback_history ADD COLUMN videoPic TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE playback_history ADD COLUMN episodeTitle TEXT NOT NULL DEFAULT ''")
            }
            if (version < 4) {
                db.execSQL("CREATE TABLE favorite (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, videoId INTEGER NOT NULL, videoName TEXT NOT NULL, videoPic TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX index_favorite_videoId ON favorite (videoId)")
            }
            if (version < 5) {
                db.execSQL("CREATE TABLE search_history (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, keyword TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX index_search_history_keyword ON search_history (keyword)")
            }
            if (version < 6) {
                db.execSQL("CREATE TABLE download_task (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, videoId INTEGER NOT NULL, videoName TEXT NOT NULL, episodeTitle TEXT NOT NULL, progress INTEGER NOT NULL, status TEXT NOT NULL, updatedAt INTEGER NOT NULL)")
            }
            if (version < 7) {
                db.execSQL("ALTER TABLE playback_history ADD COLUMN completed INTEGER NOT NULL DEFAULT 0")
            }
            if (version < 8) {
                db.execSQL("ALTER TABLE download_task ADD COLUMN episodeIndex INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_task ADD COLUMN sourceKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE download_task ADD COLUMN sourceUrl TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE download_task ADD COLUMN totalSegments INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_task ADD COLUMN cachedSegments INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE download_task ADD COLUMN errorMessage TEXT")
                db.execSQL("ALTER TABLE download_task ADD COLUMN createdAt INTEGER NOT NULL DEFAULT 0")
                // These versions had no source address; keep the record without inventing a playable URL.
                db.execSQL("UPDATE download_task SET sourceUrl = 'legacy-download:' || id, createdAt = updatedAt")
                db.execSQL("CREATE UNIQUE INDEX index_download_task_sourceUrl ON download_task (sourceUrl)")
                db.execSQL("CREATE INDEX index_download_task_videoId_sourceKey_episodeIndex ON download_task (videoId, sourceKey, episodeIndex)")
            }
            db.execSQL("ALTER TABLE download_task ADD COLUMN adSegmentsDetected INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE download_task ADD COLUMN adSegmentsRemoved INTEGER NOT NULL DEFAULT 0")
        }
    }
}.toTypedArray()
