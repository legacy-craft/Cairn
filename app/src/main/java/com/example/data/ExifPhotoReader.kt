package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

object ExifPhotoReader {
    private val exifDateFmt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply {
        timeZone = TimeZone.getDefault()
    }

    fun readPhotoPin(
        context: Context,
        uri: Uri,
        trackPoints: List<TrackPointEntity>,
        fallbackIndex: Int,
        totalPicked: Int,
        preferManual: Boolean = false
    ): PhotoPinItem {
        val fileName = resolveFileName(context, uri)
        var lat: Double? = null
        var lon: Double? = null
        var timestampMs: Long? = null

        try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                val latLong = exif.latLong
                if (latLong != null && latLong.size == 2) {
                    lat = latLong[0]
                    lon = latLong[1]
                }
                val dateStr = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                if (!dateStr.isNullOrBlank()) {
                    timestampMs = runCatching { exifDateFmt.parse(dateStr)?.time }.getOrNull()
                }
            }
        } catch (_: Exception) {
            // Gracefully fall back to manual distribution if EXIF unavailable
        }

        val hasGps = lat != null && lon != null
        val hasTime = timestampMs != null

        val (progress, matchSource) = if (preferManual) {
            ((fallbackIndex + 1f) / (totalPicked + 1f)).coerceIn(0.08f, 0.92f) to "Manuale"
        } else {
            matchPhotoToTrack(
                lat = lat,
                lon = lon,
                timestampMs = timestampMs,
                trackPoints = trackPoints,
                fallbackIndex = fallbackIndex,
                totalPicked = totalPicked
            )
        }

        return PhotoPinItem(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            fileName = fileName,
            lat = lat,
            lon = lon,
            timestampMs = timestampMs,
            matchSource = matchSource,
            progress = progress,
            hasExifGps = hasGps,
            hasExifTime = hasTime
        )
    }

    /** Re-evaluates EXIF placement for an existing photo pin against the current trimmed track */
    fun reapplyExif(
        pin: PhotoPinItem,
        trackPoints: List<TrackPointEntity>,
        fallbackIndex: Int,
        totalPins: Int
    ): PhotoPinItem {
        val (progress, matchSource) = matchPhotoToTrack(
            lat = pin.lat,
            lon = pin.lon,
            timestampMs = pin.timestampMs,
            trackPoints = trackPoints,
            fallbackIndex = fallbackIndex,
            totalPicked = totalPins
        )
        return pin.copy(progress = progress, matchSource = matchSource)
    }

    private fun matchPhotoToTrack(
        lat: Double?,
        lon: Double?,
        timestampMs: Long?,
        trackPoints: List<TrackPointEntity>,
        fallbackIndex: Int,
        totalPicked: Int
    ): Pair<Float, String> {
        if (trackPoints.size < 2) {
            return ((fallbackIndex + 1f) / (totalPicked + 1f)).coerceIn(0.08f, 0.92f) to "Manuale"
        }

        val cumDist = GeoUtils.cumulativeDistances(trackPoints)

        // Priority 1: EXIF GPS coordinates matched to nearest point on track (within 5 km)
        if (lat != null && lon != null) {
            var bestIdx = 0
            var bestDist = Double.MAX_VALUE
            trackPoints.forEachIndexed { idx, pt ->
                val d = GeoUtils.haversineMeters(lat, lon, pt.lat, pt.lon)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = idx
                }
            }
            if (bestDist <= 5000.0) {
                return GeoUtils.distanceProgressForIndex(bestIdx, cumDist, trackPoints.size).coerceIn(0.05f, 0.95f) to "EXIF GPS"
            }
        }

        // Priority 2: EXIF DateTimeOriginal matched along track time window
        if (timestampMs != null) {
            val startT = trackPoints.first().timeMs
            val endT = trackPoints.last().timeMs
            if (endT > startT && timestampMs in (startT - 1800_000L)..(endT + 1800_000L)) {
                var bestIdx = 0
                var bestDiff = Long.MAX_VALUE
                trackPoints.forEachIndexed { idx, pt ->
                    val diff = kotlin.math.abs(pt.timeMs - timestampMs)
                    if (diff < bestDiff) {
                        bestDiff = diff
                        bestIdx = idx
                    }
                }
                return GeoUtils.distanceProgressForIndex(bestIdx, cumDist, trackPoints.size).coerceIn(0.05f, 0.95f) to "EXIF Ora"
            }
        }

        // Fallback when photo has no geolocation/matching timestamp (e.g. privacy-stripped photos)
        return ((fallbackIndex + 1f) / (totalPicked + 1f)).coerceIn(0.08f, 0.92f) to "Manuale"
    }

    private fun resolveFileName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "Foto"
    }
}
