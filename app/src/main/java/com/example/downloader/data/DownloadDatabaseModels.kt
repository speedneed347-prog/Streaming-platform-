package com.example.downloader.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "download_tasks",
    indices = [Index("sourceUrl"), Index("status"), Index("createdAtMs")]
)
data class DownloadTaskEntity(
    @PrimaryKey val id: String,
    val sourceUrl: String,
    val downloadUrl: String,
    val audioStreamUrl: String?,
    val fileName: String,
    val title: String,
    val providerName: String,
    val mimeType: String,
    val containerFormat: String,
    val resolutionLabel: String,
    val width: Int,
    val height: Int,
    val videoCodec: String,
    val fps: Int,
    val hasAudio: Boolean,
    val status: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val supportsRangeResume: Boolean,
    val rangeResumeNotice: String?,
    val errorMessage: String?,
    val stagingFilePath: String?,
    val localUriString: String?,
    val storageLocationDisplay: String,
    val thumbnailPath: String?,
    val mediaLibraryVideoId: String?,
    val eTag: String?,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val completedAtMs: Long?
)

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE sourceUrl = :url OR downloadUrl = :url LIMIT 5")
    suspend fun findByUrl(url: String): List<DownloadTaskEntity>

    @Query("SELECT * FROM download_tasks WHERE fileName = :fileName AND status = 'COMPLETED' LIMIT 1")
    suspend fun findCompletedByFileName(fileName: String): DownloadTaskEntity?

    @Query("SELECT * FROM download_tasks WHERE status = 'QUEUED' ORDER BY createdAtMs ASC")
    suspend fun getQueuedTasks(): List<DownloadTaskEntity>

    @Query("SELECT COALESCE(SUM(downloadedBytes), 0) FROM download_tasks WHERE status = 'COMPLETED'")
    fun observeTotalCompletedBytes(): Flow<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DownloadTaskEntity)

    @Query(
        """
        UPDATE download_tasks
        SET status = :status,
            downloadedBytes = :downloadedBytes,
            totalBytes = :totalBytes,
            speedBytesPerSec = :speedBytesPerSec,
            etaSeconds = :etaSeconds,
            supportsRangeResume = :supportsRangeResume,
            rangeResumeNotice = :rangeResumeNotice,
            errorMessage = :errorMessage,
            updatedAtMs = :updatedAtMs
        WHERE id = :id
        """
    )
    suspend fun updateTransferProgress(
        id: String,
        status: String,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long,
        etaSeconds: Long,
        supportsRangeResume: Boolean,
        rangeResumeNotice: String?,
        errorMessage: String?,
        updatedAtMs: Long
    )

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM download_tasks WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearTerminalHistory()
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `download_tasks` (
                `id` TEXT NOT NULL,
                `sourceUrl` TEXT NOT NULL,
                `downloadUrl` TEXT NOT NULL,
                `audioStreamUrl` TEXT,
                `fileName` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `providerName` TEXT NOT NULL,
                `mimeType` TEXT NOT NULL,
                `containerFormat` TEXT NOT NULL,
                `resolutionLabel` TEXT NOT NULL,
                `width` INTEGER NOT NULL,
                `height` INTEGER NOT NULL,
                `videoCodec` TEXT NOT NULL,
                `fps` INTEGER NOT NULL,
                `hasAudio` INTEGER NOT NULL,
                `status` TEXT NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `totalBytes` INTEGER NOT NULL,
                `speedBytesPerSec` INTEGER NOT NULL,
                `etaSeconds` INTEGER NOT NULL,
                `supportsRangeResume` INTEGER NOT NULL,
                `rangeResumeNotice` TEXT,
                `errorMessage` TEXT,
                `stagingFilePath` TEXT,
                `localUriString` TEXT,
                `storageLocationDisplay` TEXT NOT NULL,
                `thumbnailPath` TEXT,
                `mediaLibraryVideoId` TEXT,
                `eTag` TEXT,
                `createdAtMs` INTEGER NOT NULL,
                `updatedAtMs` INTEGER NOT NULL,
                `completedAtMs` INTEGER,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_sourceUrl` ON `download_tasks` (`sourceUrl`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_status` ON `download_tasks` (`status`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_download_tasks_createdAtMs` ON `download_tasks` (`createdAtMs`)")
    }
}
