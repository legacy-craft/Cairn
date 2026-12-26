package com.example.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

object GeoUtils {
    private const val EARTH_RADIUS_M = 6371008.8
    private const val ORIGIN_SHIFT = 20037508.342789244 // pi * 6378137

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        val c = 2 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return EARTH_RADIUS_M * c
    }

    /** Perpendicular distance in meters from (lat, lon) to the geodesic segment A->B. */
    fun pointToSegmentMeters(
        lat: Double,
        lon: Double,
        latA: Double,
        lonA: Double,
        latB: Double,
        lonB: Double
    ): Double {
        val segLen = haversineMeters(latA, lonA, latB, lonB)
        if (segLen < 0.5) return haversineMeters(lat, lon, latA, lonA)
        val refLatRad = Math.toRadians((latA + latB) * 0.5)
        val mPerDegLat = 111_132.92
        val mPerDegLon = 111_319.49 * cos(refLatRad).coerceAtLeast(0.01)
        val ax = (lonA - lon) * mPerDegLon
        val ay = (latA - lat) * mPerDegLat
        val bx = (lonB - lon) * mPerDegLon
        val by = (latB - lat) * mPerDegLat
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6) return sqrt(ax * ax + ay * ay)
        val t = (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0)
        val px = ax + t * dx
        val py = ay + t * dy
        return sqrt(px * px + py * py)
    }

    /** Forward azimuth bearing in degrees [0..360) from point 1 to point 2 */
    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lon2 - lon1)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        val brng = Math.toDegrees(kotlin.math.atan2(y, x))
        return (((brng + 360.0) % 360.0)).toFloat()
    }

    /** Smoothly interpolates between two compass angles taking the shortest circular arc */
    fun lerpAngleDegrees(current: Float, target: Float, alpha: Float): Float {
        val delta = signedAngleDiffDegrees(current, target)
        return ((current + delta * alpha) + 360f) % 360f
    }

    /** Signed shortest angular difference (target - from) normalized to [-180, 180]. */
    fun signedAngleDiffDegrees(fromDeg: Float, targetDeg: Float): Float {
        var delta = (targetDeg - fromDeg) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }

    /** Unsigned shortest angular difference between two compass headings in [0, 180]. */
    fun angleDiffDegrees(aDeg: Float, bDeg: Float): Float = abs(signedAngleDiffDegrees(aDeg, bDeg))

    fun cardinalDirection(bearingDeg: Float): String {
        val intl = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val norm = ((bearingDeg % 360f) + 360f) % 360f
        val idx = ((norm + 22.5f) / 45f).toInt() % 8
        return intl[idx]
    }

    /** Computes a smoothed forward look-ahead bearing at a fractional index along a track */
    fun trackHeadingAt(points: List<TrackPointEntity>, indexF: Float, windowPts: Int = 5): Float {
        if (points.size < 2) return 0f
        val cur = indexF.toInt().coerceIn(0, points.lastIndex)
        val backIdx = (cur - 1).coerceAtLeast(0)
        val aheadIdx = (cur + windowPts).coerceAtMost(points.lastIndex)
        val a = points[backIdx]
        val b = points[aheadIdx]
        if (haversineMeters(a.lat, a.lon, b.lat, b.lon) < 1.5 && aheadIdx < points.lastIndex) {
            val next = points[(aheadIdx + 3).coerceAtMost(points.lastIndex)]
            return bearingDegrees(a.lat, a.lon, next.lat, next.lon)
        }
        return bearingDegrees(a.lat, a.lon, b.lat, b.lon)
    }

    /**
     * Computes a smooth forward heading using a physical distance span (meters) along the track
     * rather than raw point counts, eliminating jitter on dense GPX switchbacks.
     */
    fun trackHeadingByDistance(
        points: List<TrackPointEntity>,
        indexF: Float,
        backMeters: Double = 45.0,
        aheadMeters: Double = 90.0
    ): Float {
        if (points.size < 2) return 0f
        val cur = indexF.toInt().coerceIn(0, points.lastIndex)
        var backIdx = cur
        var backDist = 0.0
        while (backIdx > 0 && backDist < backMeters) {
            val pPrev = points[backIdx - 1]
            val pCurr = points[backIdx]
            if (pPrev.segmentIndex != pCurr.segmentIndex) break
            backDist += haversineMeters(pPrev.lat, pPrev.lon, pCurr.lat, pCurr.lon)
            backIdx--
        }

        var aheadIdx = cur
        var aheadDist = 0.0
        while (aheadIdx < points.lastIndex && aheadDist < aheadMeters) {
            val pCurr = points[aheadIdx]
            val pNext = points[aheadIdx + 1]
            if (pCurr.segmentIndex != pNext.segmentIndex) break
            aheadDist += haversineMeters(pCurr.lat, pCurr.lon, pNext.lat, pNext.lon)
            aheadIdx++
        }

        val a = points[backIdx]
        val b = points[aheadIdx]
        if (haversineMeters(a.lat, a.lon, b.lat, b.lon) < 4.0) {
            return trackHeadingAt(points, indexF, windowPts = 6)
        }
        return bearingDegrees(a.lat, a.lon, b.lat, b.lon)
    }

    /** Normalized Web Mercator world coordinates in [0..1] */
    fun latLonToWorldNormalized(lat: Double, lon: Double): Pair<Double, Double> {
        val clampedLat = lat.coerceIn(-85.05112878, 85.05112878)
        val x = (lon + 180.0) / 360.0
        val latRad = Math.toRadians(clampedLat)
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0
        return x.coerceIn(0.0, 1.0) to y.coerceIn(0.0, 1.0)
    }

    fun worldNormalizedToLatLon(wx: Double, wy: Double): Pair<Double, Double> {
        val lon = wx.coerceIn(0.0, 1.0) * 360.0 - 180.0
        val n = PI - 2.0 * PI * wy.coerceIn(0.0, 1.0)
        val lat = Math.toDegrees(atan(sinh(n)))
        return lat.coerceIn(-85.05112878, 85.05112878) to lon
    }

    fun latLonToTileXY(lat: Double, lon: Double, zoom: Int): Pair<Int, Int> {
        val n = (1 shl zoom)
        val (wx, wy) = latLonToWorldNormalized(lat, lon)
        val tx = floor(wx * n).toInt().coerceIn(0, n - 1)
        val ty = floor(wy * n).toInt().coerceIn(0, n - 1)
        return tx to ty
    }

    /** Tile bounds in WGS84 (minLat, minLon, maxLat, maxLon) */
    fun tileToWgs84Bounds(z: Int, x: Int, y: Int): BoundingBox {
        val n = (1 shl z).toDouble()
        val minLon = x / n * 360.0 - 180.0
        val maxLon = (x + 1) / n * 360.0 - 180.0
        val maxLat = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * y / n))))
        val minLat = Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * (y + 1) / n))))
        return BoundingBox(minLat, minLon, maxLat, maxLon)
    }

    /** Formats WMS BBOX respecting WMS 1.3.0 EPSG:4326 axis order (lat,lon) vs lon,lat */
    fun formatWmsBbox(z: Int, x: Int, y: Int, version: WmsVersion, crs: WmsCrs): String {
        val b = tileToWgs84Bounds(z, x, y)
        return when (crs) {
            WmsCrs.EPSG_3857 -> {
                val (minX, minY) = latLonToEpsg3857(b.minLat, b.minLon)
                val (maxX, maxY) = latLonToEpsg3857(b.maxLat, b.maxLon)
                String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f", minX, minY, maxX, maxY)
            }
            WmsCrs.EPSG_4326 -> {
                if (version == WmsVersion.V1_3_0) {
                    // WMS 1.3.0 mandates latitude,longitude order for EPSG:4326
                    String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b.minLat, b.minLon, b.maxLat, b.maxLon)
                } else {
                    String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b.minLon, b.minLat, b.maxLon, b.maxLat)
                }
            }
        }
    }

    private fun latLonToEpsg3857(lat: Double, lon: Double): Pair<Double, Double> {
        val x = lon * ORIGIN_SHIFT / 180.0
        val clamped = lat.coerceIn(-85.05112878, 85.05112878)
        val y = ln(tan((90.0 + clamped) * PI / 360.0)) / (PI / 180.0) * ORIGIN_SHIFT / 180.0
        return x to y
    }

    fun estimateTileCount(bbox: BoundingBox, minZoom: Int, maxZoom: Int): Long {
        var total = 0L
        for (z in minZoom..maxZoom) {
            val (x1, y1) = latLonToTileXY(bbox.maxLat, bbox.minLon, z)
            val (x2, y2) = latLonToTileXY(bbox.minLat, bbox.maxLon, z)
            val cols = (max(x1, x2) - min(x1, x2) + 1).toLong()
            val rows = (max(y1, y2) - min(y1, y2) + 1).toLong()
            total += cols * rows
        }
        return total
    }

    const val CORRIDOR_MAX_TILES = 2500

    /**
     * Computes deduplicated XYZ tiles forming a corridor of +/- [bufferMeters] around [points]
     * from [minZoom] up to [maxZoom]. Low zooms are populated first so coarse overview coverage
     * stays complete even if a very long route hits [maxTiles].
     *
     * Returns (tiles, wasTruncated).
     */
    fun computeCorridorTiles(
        points: List<Pair<Double, Double>>,
        bufferMeters: Double,
        minZoom: Int,
        maxZoom: Int,
        maxTiles: Int = CORRIDOR_MAX_TILES
    ): Pair<List<Triple<Int, Int, Int>>, Boolean> {
        if (points.isEmpty() || minZoom > maxZoom || maxTiles <= 0) {
            return emptyList<Triple<Int, Int, Int>>() to false
        }
        val safeBufferM = bufferMeters.coerceIn(100.0, 3000.0)
        val dLat = safeBufferM / 111_320.0
        val out = LinkedHashSet<Triple<Int, Int, Int>>()
        var truncated = false

        fun addAroundPoint(lat: Double, lon: Double, z: Int): Boolean {
            val cosLat = abs(cos(Math.toRadians(lat.coerceIn(-80.0, 80.0)))).coerceAtLeast(0.15)
            val dLon = safeBufferM / (111_320.0 * cosLat)
            val (x1, y1) = latLonToTileXY(lat + dLat, lon - dLon, z)
            val (x2, y2) = latLonToTileXY(lat - dLat, lon + dLon, z)
            for (x in min(x1, x2)..max(x1, x2)) {
                for (y in min(y1, y2)..max(y1, y2)) {
                    if (out.size >= maxTiles) {
                        val candidate = Triple(z, x, y)
                        if (!out.contains(candidate)) {
                            truncated = true
                            return false
                        }
                    } else {
                        out.add(Triple(z, x, y))
                    }
                }
            }
            return true
        }

        zoomLoop@ for (z in minZoom..maxZoom) {
            if (points.size == 1) {
                if (!addAroundPoint(points[0].first, points[0].second, z)) break@zoomLoop
                continue
            }
            val approxTileM = (40_075_016.686 * cos(Math.toRadians(points[0].first.coerceIn(-80.0, 80.0))).coerceAtLeast(0.15)) / (1 shl z)
            val stepM = max(120.0, min(safeBufferM * 0.65, approxTileM * 0.45))

            for (i in 0 until points.lastIndex) {
                val (lat1, lon1) = points[i]
                val (lat2, lon2) = points[i + 1]
                val segDist = haversineMeters(lat1, lon1, lat2, lon2)
                // Avoid filling huge artificial jumps (e.g. broken GPX or multi-day gaps? Keep small steps up to 500 samples)
                val steps = max(1, ceil(segDist / stepM).toInt()).coerceAtMost(500)
                for (s in 0..steps) {
                    if (i > 0 && s == 0) continue
                    val t = s.toDouble() / steps.toDouble()
                    val lat = lat1 + (lat2 - lat1) * t
                    val lon = lon1 + (lon2 - lon1) * t
                    if (!addAroundPoint(lat, lon, z)) break@zoomLoop
                }
            }
        }
        return out.toList() to truncated
    }

    fun computeBoundingBox(points: List<TrackPointEntity>): BoundingBox? {
        if (points.isEmpty()) return null
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        for (p in points) {
            if (p.lat < minLat) minLat = p.lat
            if (p.lat > maxLat) maxLat = p.lat
            if (p.lon < minLon) minLon = p.lon
            if (p.lon > maxLon) maxLon = p.lon
        }
        return BoundingBox(minLat, minLon, maxLat, maxLon)
    }

    /**
     * Computes clean stats with anti-spike smoothing on speed and elevation hysteresis (>= 3.5 m)
     * and splits distance calculations cleanly across <trkseg> pauses.
     */
    fun computeStats(points: List<TrackPointEntity>): TrackStats {
        if (points.isEmpty()) return TrackStats()
        if (points.size == 1) {
            val p = points.first()
            return TrackStats(
                maxAltitudeM = p.ele,
                minAltitudeM = p.ele,
                peakIndex = 0,
                peakLat = p.lat,
                peakLon = p.lon
            )
        }

        // Smooth elevation with 3-point moving window to filter noisy GPS altitude spikes
        val smoothedEle = DoubleArray(points.size) { i ->
            when (i) {
                0 -> points[0].ele
                points.lastIndex -> points[i].ele
                else -> (points[i - 1].ele * 0.25 + points[i].ele * 0.5 + points[i + 1].ele * 0.25)
            }
        }

        var distM = 0.0
        var maxAlt = smoothedEle[0]
        var minAlt = smoothedEle[0]
        var peakIdx = 0
        var totalDurationMs = 0L
        val speedSamples = mutableListOf<Double>()

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val e = smoothedEle[i]

            if (e > maxAlt) {
                maxAlt = e
                peakIdx = i
            }
            if (e < minAlt) minAlt = e

            // Ignore jumps across pause segments
            if (curr.segmentIndex == prev.segmentIndex) {
                val segDist = haversineMeters(prev.lat, prev.lon, curr.lat, curr.lon)
                val dtMs = curr.timeMs - prev.timeMs
                if (segDist in 0.2..2500.0) {
                    distM += segDist
                }
                if (dtMs in 200L..120_000L) {
                    totalDurationMs += dtMs
                    val computedKmh = (segDist / (dtMs / 1000.0)) * 3.6
                    val reportedKmh = if (curr.speedMs > 0f) curr.speedMs * 3.6 else computedKmh
                    // Anti-spike filter: discard wild teleport jumps > 160 km/h
                    if (reportedKmh in 0.0..160.0) {
                        speedSamples.add(reportedKmh)
                    }
                }
            }
        }

        val (gainM, lossM) = computeElevationGainLoss(points, smoothedEle)

        val maxSpeed = if (speedSamples.isEmpty()) 0.0 else {
            val sorted = speedSamples.sorted()
            // 97th percentile caps single-point GPS spikes gracefully
            sorted[((sorted.size - 1) * 0.97).toInt()]
        }
        val durationSec = totalDurationMs / 1000.0
        val avgSpeed = if (durationSec > 1.0) (distM / durationSec) * 3.6 else 0.0
        val peak = points[peakIdx]

        return TrackStats(
            distanceMeters = distM,
            elevationGainM = gainM,
            elevationLossM = lossM,
            maxAltitudeM = maxAlt,
            minAltitudeM = minAlt,
            maxSpeedKmh = maxSpeed,
            avgSpeedKmh = avgSpeed,
            durationMs = totalDurationMs,
            peakIndex = peakIdx,
            peakLat = peak.lat,
            peakLon = peak.lon
        )
    }

    /**
     * OsmAnd-inspired 2-stage elevation gain/loss analyzer per <trkseg>:
     * 1. ElevationApproximator: keeps monotonic pivot points and drops vertical spikes > 70% slope.
     * 2. ElevationDiffsCalculator: Douglas-Peucker simplification with 7.0 m threshold in
     *    true cumulative (distanceM, elevationM) space (fixing OsmAnd's delta-distance quirk).
     * Falls back cleanly to smoothed hysteresis (>= 3.5 m) for very short segments.
     */
    internal fun computeElevationGainLoss(
        points: List<TrackPointEntity>,
        smoothedEle: DoubleArray? = null
    ): Pair<Double, Double> {
        if (points.size < 2) return 0.0 to 0.0
        val eleSrc = smoothedEle ?: DoubleArray(points.size) { i ->
            when (i) {
                0 -> points[0].ele
                points.lastIndex -> points[i].ele
                else -> (points[i - 1].ele * 0.25 + points[i].ele * 0.5 + points[i + 1].ele * 0.25)
            }
        }
        var totalGain = 0.0
        var totalLoss = 0.0

        var segStart = 0
        while (segStart < points.size) {
            val segId = points[segStart].segmentIndex
            var segEnd = segStart
            while (segEnd + 1 < points.size && points[segEnd + 1].segmentIndex == segId) {
                segEnd++
            }
            val (sg, sl) = computeSegmentGainLoss(points, eleSrc, segStart, segEnd)
            totalGain += sg
            totalLoss += sl
            segStart = segEnd + 1
        }
        return totalGain to totalLoss
    }

    private fun computeSegmentGainLoss(
        points: List<TrackPointEntity>,
        eleSrc: DoubleArray,
        startIdx: Int,
        endIdx: Int
    ): Pair<Double, Double> {
        val count = endIdx - startIdx + 1
        if (count < 2) return 0.0 to 0.0

        // Build cumulative distance along this segment
        val cumDist = DoubleArray(count)
        for (k in 1 until count) {
            val a = points[startIdx + k - 1]
            val b = points[startIdx + k]
            cumDist[k] = cumDist[k - 1] + haversineMeters(a.lat, a.lon, b.lat, b.lon)
        }

        // Stage 1: ElevationApproximator — keep monotonic pivots & reject > 70% vertical spikes
        val slopeThreshold = 70.0
        val eleThreshold = 7.0
        val survived = BooleanArray(count)
        var approxSuccess = false

        if (count >= 4) {
            var lastSurvived = 0
            var survivedCount = 0
            for (k in 1 until count - 1) {
                val prevEle = eleSrc[startIdx + lastSurvived]
                val ele = eleSrc[startIdx + k]
                val nextEle = eleSrc[startIdx + k + 1]
                if ((ele - prevEle) * (nextEle - ele) > 0.0) {
                    survived[k] = true
                    lastSurvived = k
                    survivedCount++
                }
            }
            if (survivedCount >= 2) {
                lastSurvived = 0
                survivedCount = 0
                for (k in 1 until count - 1) {
                    if (!survived[k]) continue
                    val dist = cumDist[k] - cumDist[lastSurvived]
                    val ele = eleSrc[startIdx + k]
                    val prevEle = eleSrc[startIdx + lastSurvived]
                    if (dist < 1.0 || abs((ele - prevEle) * 100.0 / dist) > slopeThreshold) {
                        survived[k] = false
                        continue
                    }
                    lastSurvived = k
                    survivedCount++
                }
                if (survivedCount >= 2) {
                    survived[0] = true
                    survived[count - 1] = true
                    approxSuccess = true
                }
            }
        }

        if (!approxSuccess) {
            // Fallback for short tracks (< 4 pts) or near-flat oscillating segments: use 7.0 m threshold for real segments
            val fallbackThresh = if (count >= 4) eleThreshold else 3.5
            var g = 0.0
            var l = 0.0
            var refEle = eleSrc[startIdx]
            for (k in 1 until count) {
                val e = eleSrc[startIdx + k]
                val diff = e - refEle
                if (abs(diff) >= fallbackThresh) {
                    if (diff > 0) g += diff else l += abs(diff)
                    refEle = e
                }
            }
            return g to l
        }

        // Collect surviving points in true cumulative (distanceM, elevationM) space
        val approxDistList = ArrayList<Double>(count)
        val approxEleList = ArrayList<Double>(count)
        for (k in 0 until count) {
            if (survived[k]) {
                approxDistList.add(cumDist[k])
                approxEleList.add(eleSrc[startIdx + k])
            }
        }
        val m = approxDistList.size
        if (m < 2) return 0.0 to 0.0

        // Stage 2: ElevationDiffsCalculator (iterative Douglas-Peucker stack to avoid recursion overflow on long tracks)
        val keep = BooleanArray(m)
        keep[0] = true
        keep[m - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to (m - 1))
        while (stack.isNotEmpty()) {
            val (s, e) = stack.removeLast()
            if (e - s <= 1) continue
            val sx = approxDistList[s]
            val sy = approxEleList[s]
            val ex = approxDistList[e]
            val ey = approxEleList[e]
            val dx = ex - sx
            val dy = ey - sy
            val lenSq = dx * dx + dy * dy

            var maxIdx = s
            var maxDiff = eleThreshold
            for (i in (s + 1) until e) {
                val px = approxDistList[i]
                val py = approxEleList[i]
                val distProj = if (lenSq < 1e-9) {
                    sqrt((px - sx) * (px - sx) + (py - sy) * (py - sy))
                } else {
                    val t = (((px - sx) * dx + (py - sy) * dy) / lenSq).coerceIn(0.0, 1.0)
                    val qx = sx + t * dx
                    val qy = sy + t * dy
                    sqrt((px - qx) * (px - qx) + (py - qy) * (py - qy))
                }
                if (distProj > maxDiff) {
                    maxDiff = distProj
                    maxIdx = i
                }
            }
            if (maxIdx != s) {
                keep[maxIdx] = true
                stack.addLast(s to maxIdx)
                stack.addLast(maxIdx to e)
            }
        }

        var gain = 0.0
        var loss = 0.0
        var prevKeepEle = approxEleList[0]
        for (i in 1 until m) {
            if (!keep[i]) continue
            val curEle = approxEleList[i]
            val delta = curEle - prevKeepEle
            if (delta > 0.0) gain += delta else loss -= delta
            prevKeepEle = curEle
        }
        return gain to loss
    }

    /** Hides start & end distance meters for privacy on both map preview and exported video */
    fun slicePrivacyTrim(points: List<TrackPointEntity>, trimMeters: Float): List<TrackPointEntity> {
        if (points.size < 4 || trimMeters <= 1f) return points
        val cumDist = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cumDist[i] = cumDist[i - 1] + if (points[i].segmentIndex == points[i - 1].segmentIndex) {
                haversineMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
            } else 0.0
        }
        val total = cumDist.last()
        if (total <= trimMeters * 2.2) return points // Don't erase an entire short track
        val startIdx = cumDist.indexOfFirst { it >= trimMeters }.coerceAtLeast(0)
        val endIdx = cumDist.indexOfLast { it <= total - trimMeters }.coerceAtLeast(startIdx + 1)
        return points.subList(startIdx, (endIdx + 1).coerceAtMost(points.size))
    }

    fun cumulativeDistances(points: List<TrackPointEntity>): DoubleArray {
        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cum[i] = cum[i - 1] + if (points[i].segmentIndex == points[i - 1].segmentIndex) {
                haversineMeters(points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon)
            } else 0.0
        }
        return cum
    }

    /** Wraps longitude into [-180, 180). */
    fun normalizeLng(lng: Double): Double {
        if (!lng.isFinite()) return 0.0
        return ((lng + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
    }

    /** Shortest signed longitude delta from [from] to [to] in [-180, 180). */
    fun shortestLngDelta(from: Double, to: Double): Double {
        return ((to - from + 540.0) % 360.0) - 180.0
    }

    /** Converts a track point index into a true distance-proportional fraction in 0..1. */
    fun distanceProgressForIndex(index: Int, cumDistances: DoubleArray, pointCount: Int): Float {
        if (pointCount <= 1) return 0f
        val clamped = index.coerceIn(0, pointCount - 1)
        val total = if (cumDistances.size == pointCount) cumDistances[pointCount - 1] else 0.0
        return if (total > 0.0) {
            (cumDistances[clamped] / total).toFloat().coerceIn(0f, 1f)
        } else {
            (clamped.toFloat() / (pointCount - 1).toFloat()).coerceIn(0f, 1f)
        }
    }

    data class ElevationBucketPoint(
        val xFrac: Float,
        val ele: Double,
        val sourceIndex: Int
    )

    /**
     * Downsamples an elevation profile proportionally by cumulative distance while keeping
     * both the local minimum and maximum of each bucket in chronological order so sharp
     * peaks and valleys are preserved on dense GPS tracks.
     */
    fun bucketElevationProfile(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray,
        maxBuckets: Int
    ): List<ElevationBucketPoint> {
        if (points.isEmpty()) return emptyList()
        if (points.size == 1) return listOf(ElevationBucketPoint(0f, points[0].ele, 0))
        val dists = if (cumDistances.size == points.size) cumDistances else cumulativeDistances(points)
        val total = dists.last()
        val lastIdx = points.lastIndex
        fun xOf(i: Int): Float = if (total > 0.0) {
            (dists[i] / total).toFloat().coerceIn(0f, 1f)
        } else {
            (i.toFloat() / lastIdx.toFloat()).coerceIn(0f, 1f)
        }

        val buckets = maxBuckets.coerceAtLeast(2)
        if (points.size <= buckets * 2) {
            return points.indices.map { i -> ElevationBucketPoint(xOf(i), points[i].ele, i) }
        }

        val out = ArrayList<ElevationBucketPoint>(buckets * 2 + 2)
        out.add(ElevationBucketPoint(xOf(0), points[0].ele, 0))

        var cursor = 0
        for (b in 0 until buckets) {
            val bucketEnd = if (total > 0.0) {
                total * (b + 1).toDouble() / buckets.toDouble()
            } else {
                lastIdx.toDouble() * (b + 1).toDouble() / buckets.toDouble()
            }
            var minIdx = -1
            var maxIdx = -1
            while (cursor < points.size) {
                val metric = if (total > 0.0) dists[cursor] else cursor.toDouble()
                if (metric > bucketEnd && b < buckets - 1) break
                if (minIdx == -1 || points[cursor].ele < points[minIdx].ele) minIdx = cursor
                if (maxIdx == -1 || points[cursor].ele > points[maxIdx].ele) maxIdx = cursor
                cursor++
            }
            if (minIdx == -1) continue
            val first = kotlin.math.min(minIdx, maxIdx)
            val second = kotlin.math.max(minIdx, maxIdx)
            if (first != out.last().sourceIndex) {
                out.add(ElevationBucketPoint(xOf(first), points[first].ele, first))
            }
            if (second != first && second != out.last().sourceIndex) {
                out.add(ElevationBucketPoint(xOf(second), points[second].ele, second))
            }
        }
        if (out.last().sourceIndex != lastIdx) {
            out.add(ElevationBucketPoint(xOf(lastIdx), points[lastIdx].ele, lastIdx))
        }
        return out
    }


    /** Computes smoothed per-point metric values (normalized 0..1) and min/max legend labels */
    fun computeRouteMetrics(points: List<TrackPointEntity>, mode: RouteColorMode): RouteMetricData {
        if (points.size < 2 || mode == RouteColorMode.SOLID) {
            return RouteMetricData(
                values = FloatArray(points.size) { 0.7f },
                minLabel = "",
                maxLabel = ""
            )
        }
        val raw = DoubleArray(points.size)
        when (mode) {
            RouteColorMode.ELEVATION -> {
                for (i in points.indices) raw[i] = points[i].ele
            }
            RouteColorMode.SPEED -> {
                for (i in 1 until points.size) {
                    val p0 = points[i - 1]
                    val p1 = points[i]
                    val dt = (p1.timeMs - p0.timeMs) / 1000.0
                    val kmh = when {
                        p1.speedMs > 0f -> (p1.speedMs * 3.6)
                        dt > 0.2 && p0.segmentIndex == p1.segmentIndex ->
                            (haversineMeters(p0.lat, p0.lon, p1.lat, p1.lon) / dt) * 3.6
                        else -> 0.0
                    }
                    raw[i] = kmh.coerceIn(0.0, 90.0)
                }
                raw[0] = raw[1]
            }
            RouteColorMode.GRADE -> {
                for (i in 1 until points.size) {
                    val p0 = points[i - 1]
                    val p1 = points[i]
                    val d = if (p0.segmentIndex == p1.segmentIndex) haversineMeters(p0.lat, p0.lon, p1.lat, p1.lon) else 0.0
                    raw[i] = if (d >= 2.0) (((p1.ele - p0.ele) / d) * 100.0).coerceIn(-25.0, 25.0) else raw[i - 1]
                }
                raw[0] = raw[1]
            }
            RouteColorMode.SOLID -> Unit
        }
        // Light 3-point smoothing so colors flow gracefully along the trail
        val smooth = DoubleArray(points.size) { i ->
            when (i) {
                0 -> raw[0]
                points.lastIndex -> raw[i]
                else -> (raw[i - 1] * 0.25 + raw[i] * 0.5 + raw[i + 1] * 0.25)
            }
        }
        val minV = smooth.minOrNull() ?: 0.0
        val maxV = smooth.maxOrNull() ?: 1.0
        val span = (maxV - minV).coerceAtLeast(if (mode == RouteColorMode.GRADE) 2.0 else 1.0)
        val norm = FloatArray(points.size) { i ->
            ((smooth[i] - minV) / span).toFloat().coerceIn(0f, 1f)
        }
        val (minLbl, maxLbl) = when (mode) {
            RouteColorMode.ELEVATION -> "${minV.toInt()} m" to "${maxV.toInt()} m"
            RouteColorMode.SPEED -> String.format(Locale.US, "%.1f km/h", minV) to String.format(Locale.US, "%.1f km/h", maxV)
            RouteColorMode.GRADE -> String.format(Locale.US, "%+.0f%%", minV) to String.format(Locale.US, "%+.0f%%", maxV)
            RouteColorMode.SOLID -> "" to ""
        }
        return RouteMetricData(norm, minLbl, maxLbl)
    }

    /** Crisp alpine telemetry color ramp (Teal -> Emerald -> Gold -> Orange -> Red) */
    fun metricColorArgb(t: Float, mode: RouteColorMode): Int {
        if (mode == RouteColorMode.SOLID) return android.graphics.Color.rgb(255, 107, 44)
        val c = t.coerceIn(0f, 1f)
        val stops = if (mode == RouteColorMode.GRADE) {
            listOf(
                0xFF3B82F6.toInt(), // Descent blue
                0xFF2ED3B7.toInt(), // Flat teal
                0xFFF5C451.toInt(), // Moderate climb gold
                0xFFFF6B2C.toInt(), // Steep orange
                0xFFFF3B5C.toInt()  // Very steep red
            )
        } else {
            listOf(
                0xFF2ED3B7.toInt(), // Low teal
                0xFF4ADE80.toInt(), // Green
                0xFFF5C451.toInt(), // Gold
                0xFFFF6B2C.toInt(), // Orange
                0xFFFF3B5C.toInt()  // Peak red
            )
        }
        val scaled = c * (stops.size - 1)
        val idx = scaled.toInt().coerceIn(0, stops.lastIndex - 1)
        val frac = scaled - idx
        val a = stops[idx]
        val b = stops[idx + 1]
        val r = (android.graphics.Color.red(a) + (android.graphics.Color.red(b) - android.graphics.Color.red(a)) * frac).toInt()
        val g = (android.graphics.Color.green(a) + (android.graphics.Color.green(b) - android.graphics.Color.green(a)) * frac).toInt()
        val bl = (android.graphics.Color.blue(a) + (android.graphics.Color.blue(b) - android.graphics.Color.blue(a)) * frac).toInt()
        return android.graphics.Color.rgb(r, g, bl)
    }

    data class RouteMetricData(
        val values: FloatArray,
        val minLabel: String,
        val maxLabel: String
    )

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatDistance(meters: Double): String {
        return if (meters >= 1000.0) {
            String.format(Locale.US, "%.2f km", meters / 1000.0)
        } else {
            String.format(Locale.US, "%d m", meters.toInt())
        }
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}

object GpxCodec {
    private val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    fun buildGpxXml(title: String, profile: String, points: List<TrackPointEntity>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"Cairn Android Local\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        sb.append("  <metadata>\n")
        sb.append("    <name>").append(escapeXml(title)).append("</name>\n")
        if (points.isNotEmpty()) {
            sb.append("    <time>").append(isoFormat.format(Date(points.first().timeMs))).append("</time>\n")
        }
        sb.append("  </metadata>\n")
        sb.append("  <trk>\n")
        sb.append("    <name>").append(escapeXml(title)).append("</name>\n")
        sb.append("    <type>").append(escapeXml(profile)).append("</type>\n")

        val grouped = points.groupBy { it.segmentIndex }.toSortedMap()
        for ((_, segPoints) in grouped) {
            sb.append("    <trkseg>\n")
            for (pt in segPoints) {
                sb.append(
                    String.format(
                        Locale.US,
                        "      <trkpt lat=\"%.7f\" lon=\"%.7f\">\n",
                        pt.lat,
                        pt.lon
                    )
                )
                sb.append(String.format(Locale.US, "        <ele>%.1f</ele>\n", pt.ele))
                sb.append("        <time>").append(isoFormat.format(Date(pt.timeMs))).append("</time>\n")
                sb.append("      </trkpt>\n")
            }
            sb.append("    </trkseg>\n")
        }
        sb.append("  </trk>\n")
        sb.append("</gpx>\n")
        return sb.toString()
    }

    fun parseGpx(inputStream: InputStream, fallbackName: String): Pair<String, List<TrackPointEntity>> {
        val parser = Xml.newPullParser()
        parser.setInput(inputStream, "UTF-8")

        var name = fallbackName
        var inTrk = false
        var inTrkPt = false
        var segIdx = -1
        var curLat = 0.0
        var curLon = 0.0
        var curEle = 0.0
        var curTime = System.currentTimeMillis()
        var currentTag = ""
        val points = mutableListOf<TrackPointEntity>()
        var syntheticTimeOffset = 0L

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name ?: ""
                    when (currentTag) {
                        "trk" -> inTrk = true
                        "trkseg" -> segIdx += 1
                        "trkpt" -> {
                            val latVal = parser.getAttributeValue(null, "lat")?.toDoubleOrNull()
                            val lonVal = parser.getAttributeValue(null, "lon")?.toDoubleOrNull()
                            val validCoord = latVal != null && lonVal != null &&
                                latVal.isFinite() && lonVal.isFinite() &&
                                latVal in -90.0..90.0 && lonVal in -180.0..180.0 &&
                                !(kotlin.math.abs(latVal) < 1e-6 && kotlin.math.abs(lonVal) < 1e-6)
                            if (validCoord) {
                                inTrkPt = true
                                curLat = latVal
                                curLon = lonVal
                                curEle = 0.0
                                curTime = System.currentTimeMillis() + syntheticTimeOffset
                                syntheticTimeOffset += 3000L
                            } else {
                                inTrkPt = false
                            }
                        }
                    }
                }
                XmlPullParser.TEXT -> {
                    val txt = parser.text?.trim().orEmpty()
                    if (txt.isNotEmpty()) {
                        when {
                            currentTag == "name" && (inTrk || name == fallbackName) -> name = txt
                            currentTag == "ele" && inTrkPt -> curEle = txt.toDoubleOrNull() ?: 0.0
                            currentTag == "time" && inTrkPt -> {
                                parseIsoTime(txt)?.let { curTime = it }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    val tag = parser.name ?: ""
                    if (tag == "trkpt") {
                        if (inTrkPt) {
                            points.add(
                                TrackPointEntity(
                                    trackId = 0L,
                                    segmentIndex = segIdx.coerceAtLeast(0),
                                    lat = curLat,
                                    lon = curLon,
                                    ele = curEle,
                                    timeMs = curTime,
                                    speedMs = 0f,
                                    accuracyM = 5f
                                )
                            )
                            inTrkPt = false
                        }
                    } else if (tag == "trk") {
                        inTrk = false
                    }
                    currentTag = ""
                }
            }
            event = parser.next()
        }
        return name to points
    }

    private fun parseIsoTime(value: String): Long? {
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss"
        )
        for (p in patterns) {
            try {
                val fmt = SimpleDateFormat(p, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                return fmt.parse(value)?.time
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
