package com.example.data

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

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
    val navRoutingOptions: com.example.nav.ValhallaRoutingOptions = com.example.nav.ValhallaRoutingOptions.DEFAULT,
    val backupTreeUri: String? = null,
    val lastBackupMs: Long = 0L
)

data class SavedVideoSession(
    val trackId: Long,
    val baseSourceId: String?,
    val overlaySourceId: String?,
    val config: VideoExportConfig,
    val photoPins: List<PhotoPinItem>,
    val photoFilter: PhotoPlacementFilter,
    val photoAddMode: PhotoAddMode,
    val exportFilePath: String?,
    val exportGalleryUri: String?
)

class PreferencesStore(private val context: Context) {
    private val fastPrefs: SharedPreferences =
        context.getSharedPreferences("sentiero_fast_cache", Context.MODE_PRIVATE)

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
        val NAV_ROUTING_OPTIONS_JSON = stringPreferencesKey("nav_routing_options_json")
        val BACKUP_TREE_URI = stringPreferencesKey("backup_tree_uri")
        val LAST_BACKUP_MS = longPreferencesKey("last_backup_ms")
        val MIGRATED_DEFAULT_OSM_V1 = booleanPreferencesKey("migrated_default_osm_v1")
    }

    private fun cleanSourceId(raw: String?, fallback: String): String =
        raw?.takeUnless { it == "opentopomap" || it == "carto_voyager" || it == "thunderforest_outdoors" } ?: fallback

    fun readFastPrefsSnapshot(): UserMapPreferences {
        val fp = fastPrefs
        val recCam = runCatching {
            CameraOrientationMode.valueOf(fp.getString("record_camera_mode", null) ?: CameraOrientationMode.NORTH_UP.name)
        }.getOrDefault(CameraOrientationMode.NORTH_UP)
        val orient = fp.getString("map_orientation_mode", null)?.let { MapOrientationMode.fromStored(it) }
            ?: if (recCam == CameraOrientationMode.POV) MapOrientationMode.POV_3D else MapOrientationMode.NORTH_UP
        return UserMapPreferences(
            baseSourceId = cleanSourceId(fp.getString("base_source_id", null), "osm_standard"),
            overlaySourceId = cleanSourceId(fp.getString("overlay_source_id", null), "esri_imagery"),
            overlayOpacity = fp.getFloat("overlay_opacity", 0.0f).coerceIn(0f, 1f),
            tileMode = runCatching {
                TileMode.valueOf(fp.getString("tile_mode", null) ?: TileMode.AUTO.name)
            }.getOrDefault(TileMode.AUTO),
            autoCacheLimitMb = fp.getInt("auto_cache_limit_mb", 400).coerceIn(100, 1000),
            activityProfile = ActivityProfile.fromStored(fp.getString("activity_profile", null)),
            customIntervalSec = fp.getInt("custom_interval_sec", 3).coerceIn(1, 30),
            customMinDistanceM = fp.getInt("custom_min_dist_m", 8).coerceIn(1, 50),
            hasSavedCamera = fp.getBoolean("has_saved_camera", false),
            lastMapLat = fp.getString("last_map_lat", null)?.toDoubleOrNull() ?: 46.5405,
            lastMapLon = fp.getString("last_map_lon", null)?.toDoubleOrNull() ?: 12.1357,
            lastMapZoom = fp.getFloat("last_map_zoom", 12.0f).coerceIn(2f, 18f),
            recordCameraMode = recCam,
            mapOrientationMode = orient,
            showGhostTracks = fp.getBoolean("show_ghost_tracks", false),
            routeColorMode = runCatching {
                RouteColorMode.valueOf(fp.getString("route_color_mode", null) ?: RouteColorMode.ELEVATION.name)
            }.getOrDefault(RouteColorMode.ELEVATION),
            warmGpsStandby = fp.getBoolean("warm_gps_standby", false),
            navAvoidRoads = fp.getBoolean("nav_avoid_roads", true),
            navVoiceEnabled = fp.getBoolean("nav_voice_enabled", true),
            navRoutingOptions = com.example.nav.ValhallaRoutingOptions.fromJsonString(fp.getString("nav_routing_options_json", null)),
            backupTreeUri = fp.getString("backup_tree_uri", null)?.takeIf { it.isNotBlank() },
            lastBackupMs = fp.getLong("last_backup_ms", 0L)
        )
    }

    fun syncFastPrefsFrom(prefs: UserMapPreferences) {
        fastPrefs.edit()
            .putString("base_source_id", prefs.baseSourceId)
            .putString("overlay_source_id", prefs.overlaySourceId)
            .putFloat("overlay_opacity", prefs.overlayOpacity.coerceIn(0f, 1f))
            .putString("tile_mode", prefs.tileMode.name)
            .putInt("auto_cache_limit_mb", prefs.autoCacheLimitMb.coerceIn(100, 1000))
            .putString("activity_profile", prefs.activityProfile.name)
            .putInt("custom_interval_sec", prefs.customIntervalSec.coerceIn(1, 30))
            .putInt("custom_min_dist_m", prefs.customMinDistanceM.coerceIn(1, 50))
            .putBoolean("has_saved_camera", prefs.hasSavedCamera)
            .putString("last_map_lat", prefs.lastMapLat.toString())
            .putString("last_map_lon", prefs.lastMapLon.toString())
            .putFloat("last_map_zoom", prefs.lastMapZoom.coerceIn(2f, 18f))
            .putString("record_camera_mode", prefs.recordCameraMode.name)
            .putString("map_orientation_mode", prefs.mapOrientationMode.name)
            .putBoolean("show_ghost_tracks", prefs.showGhostTracks)
            .putString("route_color_mode", prefs.routeColorMode.name)
            .putBoolean("warm_gps_standby", prefs.warmGpsStandby)
            .putBoolean("nav_avoid_roads", prefs.navAvoidRoads)
            .putBoolean("nav_voice_enabled", prefs.navVoiceEnabled)
            .putString("nav_routing_options_json", prefs.navRoutingOptions.sanitized().toJson().toString())
            .putString("backup_tree_uri", prefs.backupTreeUri)
            .putLong("last_backup_ms", prefs.lastBackupMs)
            .apply()
    }

    fun saveActiveTab(tabName: String) {
        fastPrefs.edit().putString("active_tab", tabName).apply()
    }

    fun readActiveTab(): String? = fastPrefs.getString("active_tab", null)

    fun saveVideoSession(session: SavedVideoSession) {
        val root = JSONObject().apply {
            put("trackId", session.trackId)
            if (session.baseSourceId != null) put("baseSourceId", session.baseSourceId)
            if (session.overlaySourceId != null) put("overlaySourceId", session.overlaySourceId)
            put("photoFilter", session.photoFilter.name)
            put("photoAddMode", session.photoAddMode.name)
            if (!session.exportFilePath.isNullOrBlank()) put("exportFilePath", session.exportFilePath)
            if (!session.exportGalleryUri.isNullOrBlank()) put("exportGalleryUri", session.exportGalleryUri)
            val cfg = session.config
            put("config", JSONObject().apply {
                put("format", cfg.format.name)
                put("resolution", cfg.resolution.name)
                put("baseDurationSeconds", cfg.baseDurationSeconds)
                put("playbackSpeed", cfg.playbackSpeed.toDouble())
                put("durationSeconds", cfg.durationSeconds)
                put("bitrateMbps", cfg.bitrateMbps)
                put("bitrateKbps", cfg.bitrateKbps)
                put("fps", cfg.fps)
                put("trimMeters", cfg.trimMeters.toDouble())
                put("cameraMode", cfg.cameraMode.name)
                put("routeColorMode", cfg.routeColorMode.name)
                put("pauseAtPhotos", cfg.pauseAtPhotos)
                put("pauseAtPeak", cfg.pauseAtPeak)
                put("soundtrack", cfg.soundtrack.name)
                put("soundtrackVolume", cfg.soundtrackVolume.toDouble())
                put("mapZoomOffset", cfg.mapZoomOffset.toDouble())
                if (!cfg.customAudioUri.isNullOrBlank()) put("customAudioUri", cfg.customAudioUri)
                if (!cfg.customAudioName.isNullOrBlank()) put("customAudioName", cfg.customAudioName)
                put("customAudioDurationMs", cfg.customAudioDurationMs)
                put("customAudioStartMs", cfg.customAudioStartMs)
            })
            val pinsArr = JSONArray()
            for (pin in session.photoPins) {
                pinsArr.put(JSONObject().apply {
                    put("id", pin.id)
                    put("uriString", pin.uriString)
                    put("fileName", pin.fileName)
                    if (pin.lat != null) put("lat", pin.lat)
                    if (pin.lon != null) put("lon", pin.lon)
                    if (pin.timestampMs != null) put("timestampMs", pin.timestampMs)
                    put("matchSource", pin.matchSource)
                    put("progress", pin.progress.toDouble())
                    put("hasExifGps", pin.hasExifGps)
                    put("hasExifTime", pin.hasExifTime)
                    if (!pin.noteText.isNullOrBlank()) put("noteText", pin.noteText)
                })
            }
            put("photoPins", pinsArr)
        }
        fastPrefs.edit().putString("video_session_json", root.toString()).apply()
    }

    fun clearVideoSession() {
        fastPrefs.edit().remove("video_session_json").apply()
    }

    fun readVideoSession(): SavedVideoSession? {
        val raw = fastPrefs.getString("video_session_json", null) ?: return null
        return runCatching {
            val root = JSONObject(raw)
            val trackId = root.optLong("trackId", -1L)
            if (trackId <= 0L) return null
            val cObj = root.optJSONObject("config") ?: JSONObject()
            val resolution = runCatching {
                VideoResolution.valueOf(cObj.optString("resolution", VideoResolution.HD_720.name))
            }.getOrDefault(VideoResolution.HD_720)
            val cfg = VideoExportConfig(
                format = runCatching {
                    VideoAspectFormat.valueOf(cObj.optString("format", VideoAspectFormat.VERTICAL_9_16.name))
                }.getOrDefault(VideoAspectFormat.VERTICAL_9_16),
                resolution = resolution,
                baseDurationSeconds = cObj.optInt("baseDurationSeconds", 28).coerceIn(10, 120),
                playbackSpeed = cObj.optDouble("playbackSpeed", 1.0).toFloat().coerceIn(0.25f, 4.0f),
                durationSeconds = cObj.optInt("durationSeconds", 28).coerceIn(10, 120),
                bitrateMbps = cObj.optInt("bitrateMbps", 3).coerceIn(1, 12),
                bitrateKbps = cObj.optInt("bitrateKbps", resolution.recommendedBitrateKbps)
                    .coerceIn(resolution.minBitrateKbps, resolution.maxBitrateKbps),
                fps = cObj.optInt("fps", 30).coerceIn(24, 30),
                trimMeters = cObj.optDouble("trimMeters", 0.0).toFloat().coerceAtLeast(0f),
                cameraMode = runCatching {
                    CameraOrientationMode.valueOf(cObj.optString("cameraMode", CameraOrientationMode.NORTH_UP.name))
                }.getOrDefault(CameraOrientationMode.NORTH_UP),
                routeColorMode = runCatching {
                    RouteColorMode.valueOf(cObj.optString("routeColorMode", RouteColorMode.SOLID.name))
                }.getOrDefault(RouteColorMode.SOLID),
                pauseAtPhotos = cObj.optBoolean("pauseAtPhotos", true),
                pauseAtPeak = cObj.optBoolean("pauseAtPeak", true),
                soundtrack = runCatching {
                    VideoSoundtrack.valueOf(cObj.optString("soundtrack", VideoSoundtrack.RIDGE_HORIZON.name))
                }.getOrDefault(VideoSoundtrack.RIDGE_HORIZON),
                soundtrackVolume = cObj.optDouble("soundtrackVolume", 0.65).toFloat().coerceIn(0f, 1f),
                mapZoomOffset = cObj.optDouble("mapZoomOffset", 0.0).toFloat()
                    .coerceIn(VideoExportConfig.MIN_MAP_ZOOM_OFFSET, VideoExportConfig.MAX_MAP_ZOOM_OFFSET),
                customAudioUri = cObj.optString("customAudioUri", "").takeIf { it.isNotBlank() },
                customAudioName = cObj.optString("customAudioName", "").takeIf { it.isNotBlank() },
                customAudioDurationMs = cObj.optLong("customAudioDurationMs", 0L),
                customAudioStartMs = cObj.optLong("customAudioStartMs", 0L)
            )
            val pinsArr = root.optJSONArray("photoPins") ?: JSONArray()
            val pins = ArrayList<PhotoPinItem>(pinsArr.length())
            for (i in 0 until pinsArr.length()) {
                val pObj = pinsArr.optJSONObject(i) ?: continue
                pins.add(
                    PhotoPinItem(
                        id = pObj.optString("id", "pin_$i"),
                        uriString = pObj.optString("uriString", ""),
                        fileName = pObj.optString("fileName", ""),
                        lat = if (pObj.has("lat")) pObj.optDouble("lat") else null,
                        lon = if (pObj.has("lon")) pObj.optDouble("lon") else null,
                        timestampMs = if (pObj.has("timestampMs")) pObj.optLong("timestampMs") else null,
                        matchSource = pObj.optString("matchSource", "Manuale"),
                        progress = pObj.optDouble("progress", 0.5).toFloat().coerceIn(0.03f, 0.96f),
                        hasExifGps = pObj.optBoolean("hasExifGps", false),
                        hasExifTime = pObj.optBoolean("hasExifTime", false),
                        noteText = pObj.optString("noteText", "").takeIf { it.isNotBlank() }
                    )
                )
            }
            SavedVideoSession(
                trackId = trackId,
                baseSourceId = root.optString("baseSourceId", "").takeIf { it.isNotBlank() }?.let { cleanSourceId(it, "") }?.takeIf { it.isNotBlank() },
                overlaySourceId = root.optString("overlaySourceId", "").takeIf { it.isNotBlank() }?.let { cleanSourceId(it, "") }?.takeIf { it.isNotBlank() },
                config = cfg,
                photoPins = pins,
                photoFilter = runCatching {
                    PhotoPlacementFilter.valueOf(root.optString("photoFilter", PhotoPlacementFilter.ALL.name))
                }.getOrDefault(PhotoPlacementFilter.ALL),
                photoAddMode = runCatching {
                    PhotoAddMode.valueOf(root.optString("photoAddMode", PhotoAddMode.AUTO_EXIF.name))
                }.getOrDefault(PhotoAddMode.AUTO_EXIF),
                exportFilePath = root.optString("exportFilePath", "").takeIf { it.isNotBlank() },
                exportGalleryUri = root.optString("exportGalleryUri", "").takeIf { it.isNotBlank() }
            )
        }.getOrNull()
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
            navRoutingOptions = com.example.nav.ValhallaRoutingOptions.fromJsonString(p[Keys.NAV_ROUTING_OPTIONS_JSON]),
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
                    fastPrefs.edit().putString("base_source_id", "osm_standard").apply()
                }
                p[Keys.MIGRATED_DEFAULT_OSM_V1] = true
            }
        }
    }

    suspend fun setBaseSourceId(id: String) {
        fastPrefs.edit().putString("base_source_id", id).apply()
        context.sentieroPrefs.edit { it[Keys.BASE_SOURCE_ID] = id }
    }

    suspend fun setOverlaySourceId(id: String) {
        fastPrefs.edit().putString("overlay_source_id", id).apply()
        context.sentieroPrefs.edit { it[Keys.OVERLAY_SOURCE_ID] = id }
    }

    suspend fun setOverlayOpacity(opacity: Float) {
        val clamped = opacity.coerceIn(0f, 1f)
        fastPrefs.edit().putFloat("overlay_opacity", clamped).apply()
        context.sentieroPrefs.edit { it[Keys.OVERLAY_OPACITY] = clamped }
    }

    suspend fun setTileMode(mode: TileMode) {
        fastPrefs.edit().putString("tile_mode", mode.name).apply()
        context.sentieroPrefs.edit { it[Keys.TILE_MODE] = mode.name }
    }

    suspend fun setAutoCacheLimitMb(mb: Int) {
        val clamped = mb.coerceIn(100, 1000)
        fastPrefs.edit().putInt("auto_cache_limit_mb", clamped).apply()
        context.sentieroPrefs.edit { it[Keys.AUTO_CACHE_LIMIT_MB] = clamped }
    }

    suspend fun setActivityProfile(profile: ActivityProfile) {
        fastPrefs.edit().putString("activity_profile", profile.name).apply()
        context.sentieroPrefs.edit { it[Keys.ACTIVITY_PROFILE] = profile.name }
    }

    suspend fun setCustomGpsParams(intervalSec: Int, minDistanceM: Int) {
        val i = intervalSec.coerceIn(1, 30)
        val d = minDistanceM.coerceIn(1, 50)
        fastPrefs.edit().putInt("custom_interval_sec", i).putInt("custom_min_dist_m", d).apply()
        context.sentieroPrefs.edit {
            it[Keys.CUSTOM_INTERVAL_SEC] = i
            it[Keys.CUSTOM_MIN_DIST_M] = d
        }
    }

    suspend fun saveLastCamera(lat: Double, lon: Double, zoom: Float) {
        val z = zoom.coerceIn(2f, 18f)
        fastPrefs.edit()
            .putBoolean("has_saved_camera", true)
            .putString("last_map_lat", lat.toString())
            .putString("last_map_lon", lon.toString())
            .putFloat("last_map_zoom", z)
            .apply()
        context.sentieroPrefs.edit {
            it[Keys.HAS_SAVED_CAMERA] = true
            it[Keys.LAST_LAT] = lat.toString()
            it[Keys.LAST_LON] = lon.toString()
            it[Keys.LAST_ZOOM] = z
        }
    }

    suspend fun setRecordCameraMode(mode: CameraOrientationMode) {
        fastPrefs.edit().putString("record_camera_mode", mode.name).apply()
        context.sentieroPrefs.edit { it[Keys.RECORD_CAMERA_MODE] = mode.name }
    }

    suspend fun setMapOrientationMode(mode: MapOrientationMode) {
        val recCam = if (mode == MapOrientationMode.POV_3D) CameraOrientationMode.POV else CameraOrientationMode.NORTH_UP
        fastPrefs.edit()
            .putString("map_orientation_mode", mode.name)
            .putString("record_camera_mode", recCam.name)
            .apply()
        context.sentieroPrefs.edit {
            it[Keys.MAP_ORIENTATION_MODE] = mode.name
            it[Keys.RECORD_CAMERA_MODE] = recCam.name
        }
    }

    suspend fun setShowGhostTracks(show: Boolean) {
        fastPrefs.edit().putBoolean("show_ghost_tracks", show).apply()
        context.sentieroPrefs.edit { it[Keys.SHOW_GHOST_TRACKS] = show }
    }

    suspend fun setRouteColorMode(mode: RouteColorMode) {
        fastPrefs.edit().putString("route_color_mode", mode.name).apply()
        context.sentieroPrefs.edit { it[Keys.ROUTE_COLOR_MODE] = mode.name }
    }

    suspend fun setWarmGpsStandby(enabled: Boolean) {
        fastPrefs.edit().putBoolean("warm_gps_standby", enabled).apply()
        context.sentieroPrefs.edit { it[Keys.WARM_GPS_STANDBY] = enabled }
    }

    suspend fun setNavAvoidRoads(avoid: Boolean) {
        fastPrefs.edit().putBoolean("nav_avoid_roads", avoid).apply()
        context.sentieroPrefs.edit { it[Keys.NAV_AVOID_ROADS] = avoid }
    }

    suspend fun setNavVoiceEnabled(enabled: Boolean) {
        fastPrefs.edit().putBoolean("nav_voice_enabled", enabled).apply()
        context.sentieroPrefs.edit { it[Keys.NAV_VOICE_ENABLED] = enabled }
    }

    suspend fun setNavRoutingOptions(options: com.example.nav.ValhallaRoutingOptions) {
        val json = options.sanitized().toJson().toString()
        fastPrefs.edit().putString("nav_routing_options_json", json).apply()
        context.sentieroPrefs.edit { it[Keys.NAV_ROUTING_OPTIONS_JSON] = json }
    }

    suspend fun setBackupTreeUri(uri: String?) {
        fastPrefs.edit().apply {
            if (uri.isNullOrBlank()) remove("backup_tree_uri") else putString("backup_tree_uri", uri)
        }.apply()
        context.sentieroPrefs.edit {
            if (uri.isNullOrBlank()) {
                it.remove(Keys.BACKUP_TREE_URI)
            } else {
                it[Keys.BACKUP_TREE_URI] = uri
            }
        }
    }

    suspend fun setLastBackupMs(ms: Long) {
        fastPrefs.edit().putLong("last_backup_ms", ms).apply()
        context.sentieroPrefs.edit { it[Keys.LAST_BACKUP_MS] = ms }
    }

    suspend fun restorePreferences(prefs: UserMapPreferences) {
        syncFastPrefsFrom(prefs)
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
            it[Keys.NAV_ROUTING_OPTIONS_JSON] = prefs.navRoutingOptions.sanitized().toJson().toString()
        }
    }
}
