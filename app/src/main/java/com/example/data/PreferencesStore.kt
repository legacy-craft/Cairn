package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sentieroPrefs by preferencesDataStore(name = "sentiero_settings")

data class UserMapPreferences(
    val baseSourceId: String = "osm_standard",
    val overlaySourceId: String = "esri_imagery",
    val overlayOpacity: Float = 0.0f,
    val tileMode: TileMode = TileMode.AUTO,
    val autoCacheLimitMb: Int = 400,
    val activityProfile: ActivityProfile = ActivityProfile.HIKE,
    val customIntervalSec: Int = 3,
    val customMinDistanceM: Int = 8,
    val hasSavedCamera: Boolean = false,
    val lastMapLat: Double = 46.5405,
    val lastMapLon: Double = 12.1357,
    val lastMapZoom: Float = 12.0f,
    val recordCameraMode: CameraOrientationMode = CameraOrientationMode.NORTH_UP,
    val mapOrientationMode: MapOrientationMode = MapOrientationMode.NORTH_UP,
    val showGhostTracks: Boolean = false,
    val routeColorMode: RouteColorMode = RouteColorMode.ELEVATION,
    val warmGpsStandby: Boolean = false,
    val navAvoidRoads: Boolean = true,
    val navVoiceEnabled: Boolean = true,
    val backupTreeUri: String? = null,
    val lastBackupMs: Long = 0L
)

class PreferencesStore(private val context: Context) {
    private object Keys {
        val BASE_SOURCE_ID = stringPreferencesKey("base_source_id")
        val OVERLAY_SOURCE_ID = stringPreferencesKey("overlay_source_id")
        val OVERLAY_OPACITY = floatPreferencesKey("overlay_opacity")
        val TILE_MODE = stringPreferencesKey("tile_mode")
        val AUTO_CACHE_LIMIT_MB = intPreferencesKey("auto_cache_limit_mb")
        val ACTIVITY_PROFILE = stringPreferencesKey("activity_profile")
        val CUSTOM_INTERVAL_SEC = intPreferencesKey("custom_interval_sec")
        val CUSTOM_MIN_DIST_M = intPreferencesKey("custom_min_dist_m")
        val HAS_SAVED_CAMERA = booleanPreferencesKey("has_saved_camera")
        val LAST_LAT = stringPreferencesKey("last_map_lat")
        val LAST_LON = stringPreferencesKey("last_map_lon")
        val LAST_ZOOM = floatPreferencesKey("last_map_zoom")
        val RECORD_CAMERA_MODE = stringPreferencesKey("record_camera_mode")
        val MAP_ORIENTATION_MODE = stringPreferencesKey("map_orientation_mode")
        val SHOW_GHOST_TRACKS = booleanPreferencesKey("show_ghost_tracks")
        val ROUTE_COLOR_MODE = stringPreferencesKey("route_color_mode")
        val WARM_GPS_STANDBY = booleanPreferencesKey("warm_gps_standby")
        val NAV_AVOID_ROADS = booleanPreferencesKey("nav_avoid_roads")
        val NAV_VOICE_ENABLED = booleanPreferencesKey("nav_voice_enabled")
        val BACKUP_TREE_URI = stringPreferencesKey("backup_tree_uri")
        val LAST_BACKUP_MS = longPreferencesKey("last_backup_ms")
        val MIGRATED_DEFAULT_OSM_V1 = booleanPreferencesKey("migrated_default_osm_v1")
    }

    val prefsFlow: Flow<UserMapPreferences> = context.sentieroPrefs.data.map { p ->
        UserMapPreferences(
            baseSourceId = p[Keys.BASE_SOURCE_ID]?.takeUnless { it == "opentopomap" || it == "carto_voyager" || it == "thunderforest_outdoors" } ?: "osm_standard",
            overlaySourceId = p[Keys.OVERLAY_SOURCE_ID]?.takeUnless { it == "opentopomap" || it == "carto_voyager" || it == "thunderforest_outdoors" } ?: "esri_imagery",
            overlayOpacity = (p[Keys.OVERLAY_OPACITY] ?: 0.0f).coerceIn(0f, 1f),
            tileMode = runCatching {
                TileMode.valueOf(p[Keys.TILE_MODE] ?: TileMode.AUTO.name)
            }.getOrDefault(TileMode.AUTO),
            autoCacheLimitMb = (p[Keys.AUTO_CACHE_LIMIT_MB] ?: 400).coerceIn(100, 1000),
            activityProfile = ActivityProfile.fromStored(p[Keys.ACTIVITY_PROFILE]),
            customIntervalSec = (p[Keys.CUSTOM_INTERVAL_SEC] ?: 3).coerceIn(1, 30),
            customMinDistanceM = (p[Keys.CUSTOM_MIN_DIST_M] ?: 8).coerceIn(1, 50),
            hasSavedCamera = p[Keys.HAS_SAVED_CAMERA] ?: false,
            lastMapLat = p[Keys.LAST_LAT]?.toDoubleOrNull() ?: 46.5405,
            lastMapLon = p[Keys.LAST_LON]?.toDoubleOrNull() ?: 12.1357,
            lastMapZoom = (p[Keys.LAST_ZOOM] ?: 12.0f).coerceIn(2f, 18f),
            recordCameraMode = runCatching {
                CameraOrientationMode.valueOf(p[Keys.RECORD_CAMERA_MODE] ?: CameraOrientationMode.NORTH_UP.name)
            }.getOrDefault(CameraOrientationMode.NORTH_UP),
            mapOrientationMode = p[Keys.MAP_ORIENTATION_MODE]?.let { MapOrientationMode.fromStored(it) }
                ?: if (p[Keys.RECORD_CAMERA_MODE] == CameraOrientationMode.POV.name) MapOrientationMode.POV_3D else MapOrientationMode.NORTH_UP,
            showGhostTracks = p[Keys.SHOW_GHOST_TRACKS] ?: false,
            routeColorMode = runCatching {
                RouteColorMode.valueOf(p[Keys.ROUTE_COLOR_MODE] ?: RouteColorMode.ELEVATION.name)
            }.getOrDefault(RouteColorMode.ELEVATION),
            warmGpsStandby = p[Keys.WARM_GPS_STANDBY] ?: false,
            navAvoidRoads = p[Keys.NAV_AVOID_ROADS] ?: true,
            navVoiceEnabled = p[Keys.NAV_VOICE_ENABLED] ?: true,
            backupTreeUri = p[Keys.BACKUP_TREE_URI]?.takeIf { it.isNotBlank() },
            lastBackupMs = p[Keys.LAST_BACKUP_MS] ?: 0L
        )
    }

    suspend fun migrateDefaultBaseToOsm() {
        context.sentieroPrefs.edit { p ->
            if (p[Keys.MIGRATED_DEFAULT_OSM_V1] != true) {
                val cur = p[Keys.BASE_SOURCE_ID]
                if (cur == null || cur == "opentopomap") {
                    p[Keys.BASE_SOURCE_ID] = "osm_standard"
                }
                p[Keys.MIGRATED_DEFAULT_OSM_V1] = true
            }
        }
    }

    suspend fun setBaseSourceId(id: String) {
        context.sentieroPrefs.edit { it[Keys.BASE_SOURCE_ID] = id }
    }

    suspend fun setOverlaySourceId(id: String) {
        context.sentieroPrefs.edit { it[Keys.OVERLAY_SOURCE_ID] = id }
    }

    suspend fun setOverlayOpacity(opacity: Float) {
        context.sentieroPrefs.edit { it[Keys.OVERLAY_OPACITY] = opacity.coerceIn(0f, 1f) }
    }

    suspend fun setTileMode(mode: TileMode) {
        context.sentieroPrefs.edit { it[Keys.TILE_MODE] = mode.name }
    }

    suspend fun setAutoCacheLimitMb(mb: Int) {
        context.sentieroPrefs.edit { it[Keys.AUTO_CACHE_LIMIT_MB] = mb.coerceIn(100, 1000) }
    }

    suspend fun setActivityProfile(profile: ActivityProfile) {
        context.sentieroPrefs.edit { it[Keys.ACTIVITY_PROFILE] = profile.name }
    }

    suspend fun setCustomGpsParams(intervalSec: Int, minDistanceM: Int) {
        context.sentieroPrefs.edit {
            it[Keys.CUSTOM_INTERVAL_SEC] = intervalSec.coerceIn(1, 30)
            it[Keys.CUSTOM_MIN_DIST_M] = minDistanceM.coerceIn(1, 50)
        }
    }

    suspend fun saveLastCamera(lat: Double, lon: Double, zoom: Float) {
        context.sentieroPrefs.edit {
            it[Keys.HAS_SAVED_CAMERA] = true
            it[Keys.LAST_LAT] = lat.toString()
            it[Keys.LAST_LON] = lon.toString()
            it[Keys.LAST_ZOOM] = zoom.coerceIn(2f, 18f)
        }
    }

    suspend fun setRecordCameraMode(mode: CameraOrientationMode) {
        context.sentieroPrefs.edit { it[Keys.RECORD_CAMERA_MODE] = mode.name }
    }

    suspend fun setMapOrientationMode(mode: MapOrientationMode) {
        context.sentieroPrefs.edit {
            it[Keys.MAP_ORIENTATION_MODE] = mode.name
            it[Keys.RECORD_CAMERA_MODE] = if (mode == MapOrientationMode.POV_3D) {
                CameraOrientationMode.POV.name
            } else {
                CameraOrientationMode.NORTH_UP.name
            }
        }
    }

    suspend fun setShowGhostTracks(show: Boolean) {
        context.sentieroPrefs.edit { it[Keys.SHOW_GHOST_TRACKS] = show }
    }

    suspend fun setRouteColorMode(mode: RouteColorMode) {
        context.sentieroPrefs.edit { it[Keys.ROUTE_COLOR_MODE] = mode.name }
    }

    suspend fun setWarmGpsStandby(enabled: Boolean) {
        context.sentieroPrefs.edit { it[Keys.WARM_GPS_STANDBY] = enabled }
    }

    suspend fun setNavAvoidRoads(avoid: Boolean) {
        context.sentieroPrefs.edit { it[Keys.NAV_AVOID_ROADS] = avoid }
    }

    suspend fun setNavVoiceEnabled(enabled: Boolean) {
        context.sentieroPrefs.edit { it[Keys.NAV_VOICE_ENABLED] = enabled }
    }

    suspend fun setBackupTreeUri(uri: String?) {
        context.sentieroPrefs.edit {
            if (uri.isNullOrBlank()) {
                it.remove(Keys.BACKUP_TREE_URI)
            } else {
                it[Keys.BACKUP_TREE_URI] = uri
            }
        }
    }

    suspend fun setLastBackupMs(ms: Long) {
        context.sentieroPrefs.edit { it[Keys.LAST_BACKUP_MS] = ms }
    }

    suspend fun restorePreferences(prefs: UserMapPreferences) {
        context.sentieroPrefs.edit {
            it[Keys.BASE_SOURCE_ID] = prefs.baseSourceId
            it[Keys.OVERLAY_SOURCE_ID] = prefs.overlaySourceId
            it[Keys.OVERLAY_OPACITY] = prefs.overlayOpacity.coerceIn(0f, 1f)
            it[Keys.TILE_MODE] = prefs.tileMode.name
            it[Keys.AUTO_CACHE_LIMIT_MB] = prefs.autoCacheLimitMb.coerceIn(100, 1000)
            it[Keys.ACTIVITY_PROFILE] = prefs.activityProfile.name
            it[Keys.CUSTOM_INTERVAL_SEC] = prefs.customIntervalSec.coerceIn(1, 30)
            it[Keys.CUSTOM_MIN_DIST_M] = prefs.customMinDistanceM.coerceIn(1, 50)
            it[Keys.HAS_SAVED_CAMERA] = prefs.hasSavedCamera
            it[Keys.LAST_LAT] = prefs.lastMapLat.toString()
            it[Keys.LAST_LON] = prefs.lastMapLon.toString()
            it[Keys.LAST_ZOOM] = prefs.lastMapZoom.coerceIn(2f, 18f)
            it[Keys.RECORD_CAMERA_MODE] = prefs.recordCameraMode.name
            it[Keys.MAP_ORIENTATION_MODE] = prefs.mapOrientationMode.name
            it[Keys.SHOW_GHOST_TRACKS] = prefs.showGhostTracks
            it[Keys.ROUTE_COLOR_MODE] = prefs.routeColorMode.name
            it[Keys.WARM_GPS_STANDBY] = prefs.warmGpsStandby
            it[Keys.NAV_AVOID_ROADS] = prefs.navAvoidRoads
            it[Keys.NAV_VOICE_ENABLED] = prefs.navVoiceEnabled
        }
    }
}
