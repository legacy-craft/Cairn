package com.example.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object PresetMapSources {
    val all = listOf(
        MapSourceEntity(
            id = "osm_standard",
            name = "OpenStreetMap Standard",
            type = SourceType.XYZ.name,
            urlTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            attribution = "© OpenStreetMap contributors",
            subdomains = "",
            minZoom = 1,
            maxZoom = 19,
            isPreset = true
        ),
        MapSourceEntity(
            id = "cyclosm",
            name = "CyclOSM",
            type = SourceType.XYZ.name,
            urlTemplate = "https://{s}.tile-cyclosm.openstreetmap.fr/cyclosm/{z}/{x}/{y}.png",
            attribution = "© OpenStreetMap contributors | CyclOSM",
            subdomains = "a,b,c",
            minZoom = 1,
            maxZoom = 18,
            isPreset = true
        ),
        MapSourceEntity(
            id = "esri_imagery",
            name = "Esri World Imagery",
            type = SourceType.XYZ.name,
            urlTemplate = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}",
            attribution = "Tiles © Esri — Source: Esri, Maxar, Earthstar Geographics",
            subdomains = "",
            minZoom = 1,
            maxZoom = 18,
            isPreset = true
        ),
        MapSourceEntity(
            id = "esri_topo",
            name = "Esri World Topo Map",
            type = SourceType.XYZ.name,
            urlTemplate = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/{z}/{y}/{x}",
            attribution = "Tiles © Esri — Esri, USGS, NOAA, OpenStreetMap contributors",
            subdomains = "",
            minZoom = 1,
            maxZoom = 18,
            isPreset = true
        ),
        MapSourceEntity(
            id = "esri_street",
            name = "Esri World Street Map",
            type = SourceType.XYZ.name,
            urlTemplate = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Street_Map/MapServer/tile/{z}/{y}/{x}",
            attribution = "Tiles © Esri — Source: Esri, DeLorme, NAVTEQ, OpenStreetMap contributors",
            subdomains = "",
            minZoom = 1,
            maxZoom = 18,
            isPreset = true
        ),
        MapSourceEntity(
            id = "esri_hillshade",
            name = "Esri World Hillshade",
            type = SourceType.XYZ.name,
            urlTemplate = "https://server.arcgisonline.com/ArcGIS/rest/services/Elevation/World_Hillshade/MapServer/tile/{z}/{y}/{x}",
            attribution = "Tiles © Esri — Airbus DS, USGS, NGA, NASA, CGIAR, NCEAS, OS, NMA",
            subdomains = "",
            minZoom = 1,
            maxZoom = 18,
            isPreset = true
        ),
        MapSourceEntity(
            id = "waymarked_hiking",
            name = "Waymarked Trails Hiking",
            type = SourceType.XYZ.name,
            urlTemplate = "https://tile.waymarkedtrails.org/hiking/{z}/{x}/{y}.png",
            attribution = "© OpenStreetMap contributors | Waymarked Trails",
            subdomains = "",
            minZoom = 1,
            maxZoom = 18,
            isPreset = true
        )
    )
}

@Database(
    entities = [
        MapSourceEntity::class,
        TrackEntity::class,
        TrackPointEntity::class,
        TileCacheEntryEntity::class,
        TrackNoteEntity::class,
        ViewpointEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class SentieroDatabase : RoomDatabase() {
    abstract fun mapSourceDao(): MapSourceDao
    abstract fun trackDao(): TrackDao
    abstract fun tileCacheDao(): TileCacheDao
    abstract fun trackNoteDao(): TrackNoteDao
    abstract fun viewpointDao(): ViewpointDao

    companion object {
        private val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `track_notes` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `trackId` INTEGER NOT NULL,
                        `lat` REAL NOT NULL,
                        `lon` REAL NOT NULL,
                        `ele` REAL NOT NULL,
                        `timeMs` INTEGER NOT NULL,
                        `noteText` TEXT NOT NULL,
                        `photoUriString` TEXT,
                        FOREIGN KEY(`trackId`) REFERENCES `tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_track_notes_trackId` ON `track_notes` (`trackId`)")
            }
        }

        private val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `viewpoints` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `note` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `lat` REAL NOT NULL,
                        `lon` REAL NOT NULL,
                        `ele` REAL NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        @Volatile
        private var INSTANCE: SentieroDatabase? = null

        fun getInstance(context: Context): SentieroDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    SentieroDatabase::class.java,
                    "sentiero_local.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            INSTANCE?.let { database ->
                                CoroutineScope(Dispatchers.IO).launch {
                                    database.mapSourceDao().deleteById("opentopomap")
                                    database.mapSourceDao().deleteById("thunderforest_outdoors")
                                    database.mapSourceDao().deleteById("carto_voyager")
                                    database.mapSourceDao().insertAllIgnore(PresetMapSources.all)
                                }
                            }
                        }
                    })
                    .build()
                    .also { db ->
                        INSTANCE = db
                        // Guarantee presets stay synced and remove API-key / retired presets
                        CoroutineScope(Dispatchers.IO).launch {
                            db.mapSourceDao().deleteById("opentopomap")
                            db.mapSourceDao().deleteById("thunderforest_outdoors")
                            db.mapSourceDao().deleteById("carto_voyager")
                            db.mapSourceDao().insertAllIgnore(PresetMapSources.all)
                        }
                    }
            }
        }
    }
}
