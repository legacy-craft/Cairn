package com.example.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "map_sources")
data class MapSourceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String, // "XYZ" or "WMS"
    val urlTemplate: String,
    val attribution: String,
    val subdomains: String = "", // comma-separated, e.g. "a,b,c"
    val minZoom: Int = 0,
    val maxZoom: Int = 18,
    val isPreset: Boolean = false,
    val wmsVersion: String = "1.3.0",
    val wmsCrs: String = "EPSG:3857",
    val wmsLayers: String = "",
    val wmsFormat: String = "image/png",
    val wmsTransparent: Boolean = true
) {
    val sourceType: SourceType
        get() = runCatching { SourceType.valueOf(type) }.getOrDefault(SourceType.XYZ)

    val parsedWmsVersion: WmsVersion
        get() = if (wmsVersion == "1.1.1") WmsVersion.V1_1_1 else WmsVersion.V1_3_0

    val parsedWmsCrs: WmsCrs
        get() = if (wmsCrs == "EPSG:4326") WmsCrs.EPSG_4326 else WmsCrs.EPSG_3857
}

@Entity(tableName = "tracks")
data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val activityProfile: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationMs: Long,
    val distanceMeters: Double,
    val elevationGainM: Double,
    val elevationLossM: Double,
    val maxAltitudeM: Double,
    val maxSpeedKmh: Double,
    val pointCount: Int,
    val segmentCount: Int,
    val gpxFilePath: String,
    val isRecording: Boolean = false,
    val isDemo: Boolean = false
)

@Entity(
    tableName = "track_points",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("trackId")]
)
data class TrackPointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    val segmentIndex: Int,
    val lat: Double,
    val lon: Double,
    val ele: Double,
    val timeMs: Long,
    val speedMs: Float,
    val accuracyM: Float
)

@Entity(
    tableName = "tile_cache_entries",
    indices = [Index("sourceId"), Index("tier"), Index("lastAccessMs")]
)
data class TileCacheEntryEntity(
    @PrimaryKey val cacheKey: String, // "{tier}/{sourceId}/{z}/{x}/{y}"
    val sourceId: String,
    val tier: String, // "AUTO" or "MANUAL"
    val z: Int,
    val x: Int,
    val y: Int,
    val filePath: String,
    val sizeBytes: Long,
    val lastAccessMs: Long
)

@Entity(
    tableName = "track_notes",
    foreignKeys = [
        ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("trackId")]
)
data class TrackNoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    val lat: Double,
    val lon: Double,
    val ele: Double,
    val timeMs: Long,
    val noteText: String,
    val photoUriString: String? = null
)

@Entity(tableName = "viewpoints")
data class ViewpointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val note: String = "",
    val category: String = "PANORAMA",
    val lat: Double,
    val lon: Double,
    val ele: Double = 0.0,
    val createdAtMs: Long = System.currentTimeMillis()
)
