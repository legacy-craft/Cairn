package com.example.data

enum class SourceType {
    XYZ,
    WMS
}

enum class WmsVersion(val paramValue: String) {
    V1_1_1("1.1.1"),
    V1_3_0("1.3.0")
}

enum class WmsCrs(val code: String) {
    EPSG_3857("EPSG:3857"),
    EPSG_4326("EPSG:4326")
}

enum class TileMode(val label: String) {
    AUTO("Auto"),
    OFFLINE_ONLY("Solo offline")
}

enum class CacheTier {
    AUTO,
    MANUAL
}

enum class CameraOrientationMode(val label: String, val shortLabel: String) {
    NORTH_UP("Nord in alto", "Nord"),
    POV("POV Navigatore", "POV")
}

enum class PhotoPlacementFilter(val label: String) {
    ALL("Tutte"),
    EXIF_GPS("EXIF GPS"),
    EXIF_TIME("EXIF Ora"),
    MANUAL("Manuali")
}

enum class PhotoAddMode(val label: String) {
    AUTO_EXIF("Auto (EXIF)"),
    MANUAL("Manuale")
}

enum class LayerBlendMode(val label: String) {
    FADE("Dissolvenza"),
    CURTAIN("Tendina")
}

enum class RouteColorMode(val label: String) {
    SOLID("Tinta unita"),
    ELEVATION("Quota"),
    SPEED("Velocità"),
    GRADE("Pendenza")
}

enum class ActivityProfile(
    val displayName: String,
    val shortName: String,
    val defaultIntervalSec: Int,
    val defaultMinDistanceM: Int
) {
    HIKE("Cammino / Trekking", "Trekking", 5, 8),
    RUN("Corsa / Trail", "Trail", 2, 5),
    BIKE("Bici / MTB", "MTB", 1, 6),
    DRIVE("Auto / Moto", "Moto", 1, 12),
    CUSTOM("Personalizzato", "Custom", 3, 8)
}

enum class VideoAspectFormat(
    val label: String,
    val width: Int,
    val height: Int
) {
    VERTICAL_9_16("9:16 Reels / TikTok", 1080, 1920),
    SQUARE_1_1("1:1 Quadrato", 1080, 1080)
}

enum class VideoSoundtrack {
    NONE,
    CAIRN_DRUMS,
    ALPINE_PULSE,
    RIDGE_HORIZON
}

data class BoundingBox(
    val minLat: Double,
    val minLon: Double,
    val maxLat: Double,
    val maxLon: Double
) {
    val isValid: Boolean
        get() = maxLat > minLat && maxLon > minLon
}

data class TrackStats(
    val distanceMeters: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val elevationLossM: Double = 0.0,
    val maxAltitudeM: Double = 0.0,
    val minAltitudeM: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val avgSpeedKmh: Double = 0.0,
    val durationMs: Long = 0L,
    val peakIndex: Int = -1,
    val peakLat: Double = 0.0,
    val peakLon: Double = 0.0
)

data class PhotoPinItem(
    val id: String,
    val uriString: String,
    val fileName: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val timestampMs: Long? = null,
    val matchSource: String = "Manuale",
    val progress: Float = 0.5f, // 0..1 along trimmed track
    val hasExifGps: Boolean = false,
    val hasExifTime: Boolean = false,
    val noteText: String? = null
)

data class VideoExportConfig(
    val format: VideoAspectFormat = VideoAspectFormat.VERTICAL_9_16,
    val baseDurationSeconds: Int = 28,
    val playbackSpeed: Float = 1.0f,
    val durationSeconds: Int = 28,
    val bitrateMbps: Int = 9,
    val fps: Int = 30,
    val trimMeters: Float = 0f,
    val cameraMode: CameraOrientationMode = CameraOrientationMode.NORTH_UP,
    val blendMode: LayerBlendMode = LayerBlendMode.FADE,
    val animateOverlayOpacity: Boolean = false,
    val overlayOpacityStart: Float = 0.45f,
    val overlayOpacityEnd: Float = 0.85f,
    val staticOverlayOpacity: Float = 0.55f,
    val curtainPosition: Float = 0.5f,
    val animateCurtain: Boolean = true,
    val curtainStart: Float = 0.15f,
    val curtainEnd: Float = 0.85f,
    val routeColorMode: RouteColorMode = RouteColorMode.ELEVATION,
    val pauseAtPhotos: Boolean = true,
    val pauseAtPeak: Boolean = true,
    val showSummaryCard: Boolean = true,
    val soundtrack: VideoSoundtrack = VideoSoundtrack.CAIRN_DRUMS,
    val soundtrackVolume: Float = 0.65f
)

data class VideoLabels(
    val peakFmt: String = "PEAK %d m",
    val fieldNote: String = "FIELD NOTE",
    val distance: String = "DISTANCE",
    val gain: String = "ELEV. GAIN",
    val elevation: String = "ELEVATION",
    val maxAlt: String = "MAX ELEV.",
    val maxSpeed: String = "MAX SPEED",
    val durationFmt: String = "DURATION %s",
    val privacyFmt: String = "PRIVACY ±%dm"
)

data class SourceCacheUsage(
    val sourceId: String,
    val sourceName: String,
    val manualBytes: Long,
    val manualCount: Int,
    val autoBytes: Long,
    val autoCount: Int
)

data class WmsLayerInfo(
    val name: String,
    val title: String
)

data class DownloadAreaProgress(
    val isRunning: Boolean = false,
    val doneTiles: Int = 0,
    val totalTiles: Int = 0,
    val downloadedBytes: Long = 0L,
    val failedTiles: Int = 0,
    val sourceName: String = "",
    val completed: Boolean = false,
    val cancelled: Boolean = false
)
