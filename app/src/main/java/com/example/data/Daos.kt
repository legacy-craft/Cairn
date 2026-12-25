package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface MapSourceDao {
    @Query("SELECT * FROM map_sources ORDER BY isPreset DESC, name ASC")
    fun observeAll(): Flow<List<MapSourceEntity>>

    @Query("SELECT * FROM map_sources ORDER BY isPreset DESC, name ASC")
    suspend fun getAll(): List<MapSourceEntity>

    @Query("SELECT * FROM map_sources WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MapSourceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(source: MapSourceEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(sources: List<MapSourceEntity>)

    @Query("DELETE FROM map_sources WHERE id = :id AND isPreset = 0")
    suspend fun deleteCustom(id: String)

    @Query("DELETE FROM map_sources WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks WHERE isRecording = 0 ORDER BY startedAtMs DESC")
    fun observeCompletedTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE isRecording = 0 ORDER BY startedAtMs DESC")
    suspend fun getCompletedTracks(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE isRecording = 1 ORDER BY startedAtMs DESC LIMIT 1")
    suspend fun getActiveRecording(): TrackEntity?

    @Query("SELECT * FROM tracks WHERE id = :id LIMIT 1")
    suspend fun getTrackById(id: Long): TrackEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrack(track: TrackEntity): Long

    @Update
    suspend fun updateTrack(track: TrackEntity)

    @Query("DELETE FROM tracks WHERE id = :id")
    suspend fun deleteTrack(id: Long)

    @Insert
    suspend fun insertPoint(point: TrackPointEntity): Long

    @Insert
    suspend fun insertPoints(points: List<TrackPointEntity>)

    @Query("SELECT * FROM track_points WHERE trackId = :trackId ORDER BY segmentIndex ASC, timeMs ASC, id ASC")
    suspend fun getPointsForTrack(trackId: Long): List<TrackPointEntity>

    @Query("SELECT * FROM track_points WHERE trackId = :trackId ORDER BY segmentIndex ASC, timeMs ASC, id ASC")
    fun observePointsForTrack(trackId: Long): Flow<List<TrackPointEntity>>
}

data class SourceTierSum(
    val sourceId: String,
    val tier: String,
    val totalBytes: Long,
    val tileCount: Int
)

@Dao
interface TileCacheDao {
    @Query("SELECT * FROM tile_cache_entries WHERE cacheKey = :key LIMIT 1")
    suspend fun getEntry(key: String): TileCacheEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TileCacheEntryEntity)

    @Query("UPDATE tile_cache_entries SET lastAccessMs = :nowMs WHERE cacheKey = :key")
    suspend fun touch(key: String, nowMs: Long)

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM tile_cache_entries WHERE tier = 'AUTO'")
    suspend fun getAutoTotalBytes(): Long

    @Query("SELECT * FROM tile_cache_entries WHERE tier = 'AUTO' ORDER BY lastAccessMs ASC LIMIT :limit")
    suspend fun getOldestAutoEntries(limit: Int): List<TileCacheEntryEntity>

    @Query("DELETE FROM tile_cache_entries WHERE cacheKey IN (:keys)")
    suspend fun deleteByKeys(keys: List<String>)

    @Query("SELECT sourceId, tier, COALESCE(SUM(sizeBytes), 0) AS totalBytes, COUNT(*) AS tileCount FROM tile_cache_entries GROUP BY sourceId, tier")
    fun observeUsageSummary(): Flow<List<SourceTierSum>>

    @Query("SELECT filePath FROM tile_cache_entries WHERE sourceId = :sourceId AND tier = :tier")
    suspend fun getPathsForSourceAndTier(sourceId: String, tier: String): List<String>

    @Query("DELETE FROM tile_cache_entries WHERE sourceId = :sourceId AND tier = :tier")
    suspend fun deleteForSourceAndTier(sourceId: String, tier: String)

    @Query("SELECT filePath FROM tile_cache_entries WHERE sourceId = :sourceId")
    suspend fun getAllPathsForSource(sourceId: String): List<String>

    @Query("DELETE FROM tile_cache_entries WHERE sourceId = :sourceId")
    suspend fun deleteAllForSource(sourceId: String)

    @Query("SELECT filePath FROM tile_cache_entries WHERE tier = 'AUTO'")
    suspend fun getAllAutoPaths(): List<String>

    @Query("SELECT filePath FROM tile_cache_entries")
    suspend fun getAllPaths(): List<String>

    @Query("DELETE FROM tile_cache_entries WHERE tier = 'AUTO'")
    suspend fun clearAuto()

    @Query("DELETE FROM tile_cache_entries")
    suspend fun clearAll()
}

@Dao
interface TrackNoteDao {
    @Query("SELECT * FROM track_notes WHERE trackId = :trackId ORDER BY timeMs ASC")
    fun observeNotesForTrack(trackId: Long): Flow<List<TrackNoteEntity>>

    @Query("SELECT * FROM track_notes ORDER BY timeMs ASC")
    fun observeAllNotes(): Flow<List<TrackNoteEntity>>

    @Query("SELECT * FROM track_notes WHERE trackId = :trackId ORDER BY timeMs ASC")
    suspend fun getNotesForTrack(trackId: Long): List<TrackNoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNote(note: TrackNoteEntity): Long

    @Query("DELETE FROM track_notes WHERE id = :id")
    suspend fun deleteNote(id: Long)
}

@Dao
interface ViewpointDao {
    @Query("SELECT * FROM viewpoints ORDER BY createdAtMs DESC")
    fun observeAll(): Flow<List<ViewpointEntity>>

    @Query("SELECT * FROM viewpoints ORDER BY createdAtMs DESC")
    suspend fun getAll(): List<ViewpointEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(viewpoint: ViewpointEntity): Long

    @Update
    suspend fun update(viewpoint: ViewpointEntity)

    @Query("DELETE FROM viewpoints WHERE id = :id")
    suspend fun deleteById(id: Long)
}
