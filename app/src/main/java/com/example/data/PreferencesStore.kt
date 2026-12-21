package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.sentieroPrefs by preferencesDataStore(name = "sentiero_settings")

data class UserMapPreferences(
    val baseSourceId: String = "opentopomap",
    val overlaySourceId: String = "esri_imagery",
    val overlayOpacity: Float = 0.0f,
    val tileMode: TileMode = TileMode.AUTO,
    val autoCacheLimitMb: Int = 400,
    val activityProfile: ActivityProfile = ActivityProfile.HIKE,
    val customIntervalSec: Int = 3,
    val customMinDistanceM: Int = 8,
    val lastMapLat: Double = 46.5405, // Dolomiti default framing
    val lastMapLon: Double = 12.1357,
    val lastMapZoom: Float = 12.0f,
    val recordCameraMode: CameraOrientationMode = CameraOrientationMode.NORTH_UP,
    val blendMode: LayerBlendMode = LayerBlendMode.FADE,
    val curtainPosition: Float = 0.5f,
    val showGhostTracks: Boolean = false,
    val routeColorMode: RouteColorMode = RouteColorMode.ELEVATION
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
        val LAST_LAT = stringPreferencesKey("last_map_lat")
        val LAST_LON = stringPreferencesKey("last_map_lon")
        val LAST_ZOOM = floatPreferencesKey("last_map_zoom")
        val RECORD_CAMERA_MODE = stringPreferencesKey("record_camera_mode")
        val BLEND_MODE = stringPreferencesKey("blend_mode")
        val CURTAIN_POS = floatPreferencesKey("curtain_pos")
        val SHOW_GHOST_TRACKS = androidx.datastore.preferences.core.booleanPreferencesKey("show_ghost_tracks")
        val ROUTE_COLOR_MODE = stringPreferencesKey("route_color_mode")
    }

    val prefsFlow: Flow<UserMapPreferences> = context.sentieroPrefs.data.map { p ->
        UserMapPreferences(
            baseSourceId = p[Keys.BASE_SOURCE_ID] ?: "opentopomap",
            overlaySourceId = p[Keys.OVERLAY_SOURCE_ID] ?: "esri_imagery",
            overlayOpacity = (p[Keys.OVERLAY_OPACITY] ?: 0.0f).coerceIn(0f, 1f),
            tileMode = runCatching {
                TileMode.valueOf(p[Keys.TILE_MODE] ?: TileMode.AUTO.name)
            }.getOrDefault(TileMode.AUTO),
            autoCacheLimitMb = (p[Keys.AUTO_CACHE_LIMIT_MB] ?: 400).coerceIn(100, 1000),
            activityProfile = runCatching {
                ActivityProfile.valueOf(p[Keys.ACTIVITY_PROFILE] ?: ActivityProfile.HIKE.name)
            }.getOrDefault(ActivityProfile.HIKE),
            customIntervalSec = (p[Keys.CUSTOM_INTERVAL_SEC] ?: 3).coerceIn(1, 30),
            customMinDistanceM = (p[Keys.CUSTOM_MIN_DIST_M] ?: 8).coerceIn(1, 50),
            lastMapLat = p[Keys.LAST_LAT]?.toDoubleOrNull() ?: 46.5405,
            lastMapLon = p[Keys.LAST_LON]?.toDoubleOrNull() ?: 12.1357,
            lastMapZoom = (p[Keys.LAST_ZOOM] ?: 12.0f).coerceIn(2f, 18f),
            recordCameraMode = runCatching {
                CameraOrientationMode.valueOf(p[Keys.RECORD_CAMERA_MODE] ?: CameraOrientationMode.NORTH_UP.name)
            }.getOrDefault(CameraOrientationMode.NORTH_UP),
            blendMode = runCatching {
                LayerBlendMode.valueOf(p[Keys.BLEND_MODE] ?: LayerBlendMode.FADE.name)
            }.getOrDefault(LayerBlendMode.FADE),
            curtainPosition = (p[Keys.CURTAIN_POS] ?: 0.5f).coerceIn(0.05f, 0.95f),
            showGhostTracks = p[Keys.SHOW_GHOST_TRACKS] ?: false,
            routeColorMode = runCatching {
                RouteColorMode.valueOf(p[Keys.ROUTE_COLOR_MODE] ?: RouteColorMode.ELEVATION.name)
            }.getOrDefault(RouteColorMode.ELEVATION)
        )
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
            it[Keys.LAST_LAT] = lat.toString()
            it[Keys.LAST_LON] = lon.toString()
            it[Keys.LAST_ZOOM] = zoom.coerceIn(2f, 18f)
        }
    }

    suspend fun setRecordCameraMode(mode: CameraOrientationMode) {
        context.sentieroPrefs.edit { it[Keys.RECORD_CAMERA_MODE] = mode.name }
    }

    suspend fun setBlendMode(mode: LayerBlendMode) {
        context.sentieroPrefs.edit { it[Keys.BLEND_MODE] = mode.name }
    }

    suspend fun setCurtainPosition(pos: Float) {
        context.sentieroPrefs.edit { it[Keys.CURTAIN_POS] = pos.coerceIn(0.05f, 0.95f) }
    }

    suspend fun setShowGhostTracks(show: Boolean) {
        context.sentieroPrefs.edit { it[Keys.SHOW_GHOST_TRACKS] = show }
    }

    suspend fun setRouteColorMode(mode: RouteColorMode) {
        context.sentieroPrefs.edit { it[Keys.ROUTE_COLOR_MODE] = mode.name }
    }
}
