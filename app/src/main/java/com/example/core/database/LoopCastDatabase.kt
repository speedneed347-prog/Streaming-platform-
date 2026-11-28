package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

import com.example.downloader.data.DownloadTaskDao
import com.example.downloader.data.DownloadTaskEntity
import com.example.downloader.data.MIGRATION_1_2

@Database(
    entities = [
        VideoItemEntity::class,
        PlaylistEntity::class,
        PlaylistEntryEntity::class,
        DestinationProfileEntity::class,
        StreamingSessionEntity::class,
        DownloadTaskEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class LoopCastDatabase : RoomDatabase() {
    abstract fun videoItemDao(): VideoItemDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun destinationDao(): DestinationDao
    abstract fun streamingSessionDao(): StreamingSessionDao
    abstract fun downloadTaskDao(): DownloadTaskDao

    companion object {
        fun create(context: Context): LoopCastDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                LoopCastDatabase::class.java,
                "loopcast_live.db"
            )
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration(true)
                .build()
        }
    }
}
