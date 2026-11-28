package com.example.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface VideoItemDao {
    @Query("SELECT * FROM video_items ORDER BY addedAtMs DESC")
    fun observeAll(): Flow<List<VideoItemEntity>>

    @Query("SELECT * FROM video_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): VideoItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: VideoItemEntity)

    @Query("DELETE FROM video_items WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlists ORDER BY updatedAtMs DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: String): PlaylistEntity?

    @Query(
        """
        SELECT v.* FROM video_items v
        INNER JOIN playlist_entries pe ON v.id = pe.videoId
        WHERE pe.playlistId = :playlistId
        ORDER BY pe.positionIndex ASC
        """
    )
    fun observeVideosForPlaylist(playlistId: String): Flow<List<VideoItemEntity>>

    @Query(
        """
        SELECT v.* FROM video_items v
        INNER JOIN playlist_entries pe ON v.id = pe.videoId
        WHERE pe.playlistId = :playlistId
        ORDER BY pe.positionIndex ASC
        """
    )
    suspend fun getVideosForPlaylist(playlistId: String): List<VideoItemEntity>

    @Query("SELECT * FROM playlist_entries ORDER BY playlistId, positionIndex ASC")
    fun observeAllEntries(): Flow<List<PlaylistEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun renamePlaylist(id: String, name: String, updatedAtMs: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: String)

    @Query("SELECT COALESCE(MAX(positionIndex), -1) FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun getMaxPositionIndex(playlistId: String): Int

    @Insert
    suspend fun insertEntry(entry: PlaylistEntryEntity)

    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun clearEntries(playlistId: String)

    @Query("UPDATE playlists SET updatedAtMs = :updatedAtMs WHERE id = :playlistId")
    suspend fun touchPlaylist(playlistId: String, updatedAtMs: Long)

    @Transaction
    suspend fun replacePlaylistEntries(playlistId: String, orderedVideoIds: List<String>, nowMs: Long) {
        clearEntries(playlistId)
        orderedVideoIds.forEachIndexed { index, videoId ->
            insertEntry(
                PlaylistEntryEntity(
                    playlistId = playlistId,
                    videoId = videoId,
                    positionIndex = index
                )
            )
        }
        touchPlaylist(playlistId, nowMs)
    }
}

@Dao
interface DestinationDao {
    @Query("SELECT * FROM destination_profiles ORDER BY createdAtMs ASC")
    fun observeAll(): Flow<List<DestinationProfileEntity>>

    @Query("SELECT * FROM destination_profiles WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): DestinationProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: DestinationProfileEntity)

    @Query("UPDATE destination_profiles SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM destination_profiles WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface StreamingSessionDao {
    @Query("SELECT * FROM streaming_sessions ORDER BY startedAtMs DESC")
    fun observeAll(): Flow<List<StreamingSessionEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: StreamingSessionEntity)

    @Query("DELETE FROM streaming_sessions")
    suspend fun clearAll()
}
