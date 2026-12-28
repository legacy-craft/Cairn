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

enum class MapOrientationMode {
    NORTH_UP,
    COURSE_UP,
    COMPASS_UP,
    POV_3D;

    companion object {
        fun fromStored(raw: String?): MapOrientationMode =
            runCatching { valueOf(raw ?: NORTH_UP.name) }.getOrDefault(NORTH_UP)
    }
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
    HIKE("Trekking", "Trekking", 3, 6),
    BIKE("Bike", "Bike", 1, 6),
    MOTO("Moto", "Moto", 1, 12),
    DRIVE("Auto", "Auto", 2, 25),
    CUSTOM("Personalizzato", "Custom", 3, 8);

    companion object {
        fun fromStored(raw: String?): ActivityProfile = when (raw) {
            "RUN" -> HIKE
            else -> runCatching { valueOf(raw ?: HIKE.name) }.getOrDefault(HIKE)
        }
    }
}

enum class ViewpointCategory {
    PANORAMA,
    PEAK,
    WATER,
    SHELTER,
    PARKING;

    companion object {
        fun fromStored(raw: String?): ViewpointCategory =
            runCatching { valueOf(raw ?: PANORAMA.name) }.getOrDefault(PANORAMA)
    }
}

enum class VideoAspectFormat(
    val label: String,
    val width: Int,
    val height: Int
) {
    VERTICAL_9_16("9:16 Reels / TikTok", 1080, 1920),
    SQUARE_1_1("1:1 Quadrato", 1080, 1080),
    LANDSCAPE_16_9("16:9 Orizzontale", 1920, 1080)
}

enum class VideoResolution(
    val shortPx: Int,
    val height916: Int,
    val recommendedBitrateKbps: Int,
    val minBitrateKbps: Int,
    val maxBitrateKbps: Int
) {
    HD_720(shortPx = 720, height916 = 1280, recommendedBitrateKbps = 3000, minBitrateKbps = 1500, maxBitrateKbps = 4500),
    FHD_1080(shortPx = 1080, height916 = 1920, recommendedBitrateKbps = 5500, minBitrateKbps = 3000, maxBitrateKbps = 10000);

    fun widthFor(format: VideoAspectFormat): Int = when (format) {
        VideoAspectFormat.VERTICAL_9_16 -> shortPx
        VideoAspectFormat.SQUARE_1_1 -> shortPx
        VideoAspectFormat.LANDSCAPE_16_9 -> height916
    }

    fun heightFor(format: VideoAspectFormat): Int = when (format) {
        VideoAspectFormat.VERTICAL_9_16 -> height916
        VideoAspectFormat.SQUARE_1_1 -> shortPx
        VideoAspectFormat.LANDSCAPE_16_9 -> shortPx
    }
}

enum class VideoSoundtrack {
    NONE,
    CAIRN_DRUMS,
    ALPINE_PULSE,
    RIDGE_HORIZON,
    CUSTOM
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
    val resolution: VideoResolution = VideoResolution.HD_720,
    val baseDurationSeconds: Int = 28,
    val playbackSpeed: Float = 1.0f,
    val durationSeconds: Int = 28,
    val bitrateMbps: Int = 3,
    val bitrateKbps: Int = VideoResolution.HD_720.recommendedBitrateKbps,
    val fps: Int = 30,
    val trimMeters: Float = 0f,
    val cameraMode: CameraOrientationMode = CameraOrientationMode.NORTH_UP,
    val animateOverlayOpacity: Boolean = false,
    val overlayOpacityStart: Float = 0.45f,
    val overlayOpacityEnd: Float = 0.85f,
    val staticOverlayOpacity: Float = 0.55f,
    val routeColorMode: RouteColorMode = RouteColorMode.SOLID,
    val pauseAtPhotos: Boolean = true,
    val pauseAtPeak: Boolean = true,
    val soundtrack: VideoSoundtrack = VideoSoundtrack.RIDGE_HORIZON,
    val soundtrackVolume: Float = 0.65f,
    val mapZoomOffset: Float = 0f,
    val customAudioUri: String? = null,
    val customAudioName: String? = null,
    val customAudioDurationMs: Long = 0L,
    val customAudioStartMs: Long = 0L
) {
    companion object {
        const val MIN_MAP_ZOOM_OFFSET = 0.0f
        const val MAX_MAP_ZOOM_OFFSET = 4.5f
    }

    val exportWidth: Int get() = resolution.widthFor(format)
    val exportHeight: Int get() = resolution.heightFor(format)
    val hasActiveAudio: Boolean
        get() = soundtrack != VideoSoundtrack.NONE &&
            (soundtrack != VideoSoundtrack.CUSTOM || !customAudioUri.isNullOrBlank())
    val estimatedSizeMb: Double
        get() {
            val videoMb = (bitrateKbps.toDouble() / 8.0) * durationSeconds / 1000.0
            val audioMb = when (soundtrack) {
                VideoSoundtrack.NONE -> 0.0
                VideoSoundtrack.CUSTOM -> if (!customAudioUri.isNullOrBlank()) (128.0 / 8.0) * durationSeconds / 1000.0 else 0.0
                else -> (96.0 / 8.0) * durationSeconds / 1000.0
            }
            return videoMb + audioMb
        }
}

data class VideoLabels(
    val peakFmt: String = "PEAK %d m",
    val fieldNote: String = "FIELD NOTE",
    val distance: String = "DISTANCE",
    val gain: String = "ELEV. GAIN",
    val elevation: String = "ELEVATION",
    val maxAlt: String = "MAX ELEV.",
    val maxSpeed: String = "MAX SPEED",
    val durationFmt: String = "DURATION %s",
    val privacyFmt: String = "PRIVACY ±%dm",
    val start: String = "START",
    val avgSpeed: String = "AVG SPEED",
    val time: String = "TIME",
    val photo: String = "PHOTO",
    val summit: String = "SUMMIT"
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
    val title: String,
    val abstractText: String = ""
)

data class WmsCapabilitiesResult(
    val layers: List<WmsLayerInfo> = emptyList(),
    val suggestedGetMapUrl: String? = null,
    val serviceTitle: String = "",
    val supportedFormats: List<String> = emptyList()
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

data class MeasuredPoint(
    val lat: Double,
    val lon: Double,
    val label: String = ""
)
