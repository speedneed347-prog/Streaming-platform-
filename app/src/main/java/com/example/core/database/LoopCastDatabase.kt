package com.example.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VideoItemEntity::class,
        PlaylistEntity::class,
        PlaylistEntryEntity::class,
        DestinationProfileEntity::class,
        StreamingSessionEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class LoopCastDatabase : RoomDatabase() {
    abstract fun videoItemDao(): VideoItemDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun destinationDao(): DestinationDao
    abstract fun streamingSessionDao(): StreamingSessionDao

    companion object {
        fun create(context: Context): LoopCastDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                LoopCastDatabase::class.java,
                "loopcast_live.db"
            ).fallbackToDestructiveMigration(true).build()
        }
    }
}
