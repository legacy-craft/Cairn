package com.example.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.example.data.BoundingBox
import com.example.data.CameraOrientationMode
import com.example.data.GeoUtils
import com.example.data.PhotoPinItem
import com.example.data.RouteColorMode
import com.example.data.TrackStats
import com.example.data.TrackPointEntity
import com.example.data.VideoExportConfig
import com.example.data.VideoLabels
import com.example.maps.Map3DCamera
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Authentic Relive-style deterministic frame renderer shared between live preview Canvas and
 * MediaCodec H.264 MP4 exporter.
 *
 * Structure inspired by authentic Relive videos:
 *  1. 0:00 - 0:03 Opening Title Sequence: 3D perspective looking at the start point,
 *     hero uppercase title, yellow subtitle pill, and 3D "PARTENZA" lollipop billboard.
 *  2. 0:03 - 0:30 Follow Camera & Top Elevation Strip: Sleek top-bar capsule containing
 *     the mountain elevation silhouette, traveling glowing dot, milestone markers, and live telemetry,
 *     leaving the 3D map canvas completely open (cursor is 100% centered and never obscured!).
 *  3. 3D Standing Lollipop Billboard Pins on terrain: Vertical stems with circular badges
 *     (photos, summit peak, max speed) that pop up with vibrant Relive yellow (#FFDD00) when reached.
 *  4. Cinematic Photo Stop: Full-screen letterboxed photo slide with dark vignette and camera pill.
 *  5. Milestone Callout Pills: Sliding yellow pills at bottom-left for Summit and Max Speed.
 *  6. 0:31 - 0:37 Closing Overview & Top Stats Ribbon: High 3D overview loop of the complete route
 *     with top elevation strip transitioning into a 4-stat ribbon (Distance, Duration, Gain, Speed).
 *  7. Outro Social Summary Card (zero GPS coordinates written!).
 */
object ReliveFrameRenderer {

    enum class PinIconType {
        START,
        CAMERA,
        PEAK,
        ROCKET,
        HIKER
    }

    private const val HUD_TOP_Y = 38f
    private const val HUD_BAR_HEIGHT = 80f
    private const val HUD_BG_R = 26
    private const val HUD_BG_G = 35
    private const val HUD_BG_B = 31
    private const val HUD_BG_ALPHA = 172
    private const val HUD_BORDER_ALPHA = 84

    private fun drawHudGlassSurface(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        strokeWidth: Float,
        alpha: Float
    ) {
        val clamped = alpha.coerceIn(0f, 1f)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb((clamped * HUD_BG_ALPHA).roundToInt(), HUD_BG_R, HUD_BG_G, HUD_BG_B)
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, fillPaint)
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            color = Color.argb((clamped * HUD_BORDER_ALPHA).roundToInt(), 255, 255, 255)
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderPaint)
    }

    private val bgPaint = Paint().apply { color = Color.parseColor("#141F1B") }
    private val lineHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(95, 255, 214, 0)
    }
    private val lineMainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FFD600")
    }
    private val lineDarkCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(190, 10, 15, 13)
    }
    private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private const val MAX_SEGMENT_JUMP_METERS = 2500.0

    data class TrackInterpolation(
        val lat: Double,
        val lon: Double,
        val ele: Double,
        val bearingDeg: Float,
        val segmentIndex: Int,
        val frac: Float,
        val distanceTraveled: Double,
        val totalDist: Double
    )

    private fun isSameContiguousSegment(a: TrackPointEntity, b: TrackPointEntity): Boolean {
        if (a.segmentIndex != b.segmentIndex) return false
        return GeoUtils.haversineMeters(a.lat, a.lon, b.lat, b.lon) <= MAX_SEGMENT_JUMP_METERS
    }

    /**
     * Resolves the inclusive index range of the contiguous segment containing [pointIndex],
     * splitting on both `segmentIndex` transitions and implausible GPS jumps (> 2500 m).
     */
    internal fun findSegmentBounds(
        points: List<TrackPointEntity>,
        pointIndex: Int,
        segmentStarts: IntArray? = null
    ): IntRange {
        if (points.isEmpty()) return 0..0
        val lastIdx = points.lastIndex
        val idx = pointIndex.coerceIn(0, lastIdx)
        val starts = segmentStarts ?: computeSegmentStarts(points)
        var lo = 0
        var hi = starts.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (starts[mid] <= idx) lo = mid + 1 else hi = mid
        }
        val start = if (lo > 0) starts[lo - 1] else 0
        val end = if (lo < starts.size) starts[lo] - 1 else lastIdx
        return start..end
    }

    private fun computeSegmentStarts(points: List<TrackPointEntity>): IntArray {
        val list = ArrayList<Int>()
        for (i in 1 until points.size) {
            if (!isSameContiguousSegment(points[i - 1], points[i])) {
                list.add(i)
            }
        }
        return list.toIntArray()
    }

    private fun findFirstDistanceGreaterThan(
        cumDistances: DoubleArray,
        targetDistance: Double,
        startIndex: Int,
        endIndex: Int
    ): Int {
        var lo = startIndex.coerceAtLeast(0)
        var hi = endIndex.coerceAtMost(cumDistances.lastIndex) + 1
        val boundedEnd = hi - 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cumDistances[mid] > targetDistance) hi = mid else lo = mid + 1
        }
        return if (lo <= boundedEnd) lo else -1
    }

    private fun findLastDistanceLessThan(
        cumDistances: DoubleArray,
        targetDistance: Double,
        startIndex: Int,
        endIndex: Int
    ): Int {
        val boundedStart = startIndex.coerceAtLeast(0)
        var lo = boundedStart
        var hi = endIndex.coerceAtMost(cumDistances.lastIndex) + 1
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cumDistances[mid] < targetDistance) lo = mid + 1 else hi = mid
        }
        val res = lo - 1
        return if (res >= boundedStart) res else -1
    }

    private fun indexedSegmentBearing(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray,
        pointIndex: Int,
        bounds: IntRange,
        preferForward: Boolean
    ): Float {
        val pt = points[pointIndex]
        val ptDist = cumDistances[pointIndex]
        fun forward(): Float? {
            val candIdx = findFirstDistanceGreaterThan(cumDistances, ptDist, pointIndex + 1, bounds.last)
            if (candIdx < 0) return null
            val cand = points[candIdx]
            if (cand.lat == pt.lat && cand.lon == pt.lon) return null
            return GeoUtils.bearingDegrees(pt.lat, pt.lon, cand.lat, cand.lon)
        }
        fun backward(): Float? {
            val candIdx = findLastDistanceLessThan(cumDistances, ptDist, bounds.first, pointIndex - 1)
            if (candIdx < 0) return null
            val cand = points[candIdx]
            if (cand.lat == pt.lat && cand.lon == pt.lon) return null
            return GeoUtils.bearingDegrees(cand.lat, cand.lon, pt.lat, pt.lon)
        }
        return (if (preferForward) forward() ?: backward() else backward() ?: forward()) ?: 0f
    }

    /**
     * Distance-proportional interpolation along the track using binary search over
     * cumulative distances. Guards against segment breaks, > 2500 m jumps, duplicate-point
     * plateaus, and antimeridian longitude crossings.
     */
    fun interpolateAlongTrack(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray,
        progress: Float,
        segmentStarts: IntArray? = null
    ): TrackInterpolation {
        if (points.isEmpty()) {
            return TrackInterpolation(0.0, 0.0, 0.0, 0f, 0, 0f, 0.0, 0.0)
        }
        if (points.size == 1) {
            val p = points[0]
            return TrackInterpolation(p.lat, p.lon, p.ele, 0f, 0, 0f, 0.0, 0.0)
        }

        val dists = if (cumDistances.size == points.size) cumDistances else GeoUtils.cumulativeDistances(points)
        val clamped = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 0f
        val total = dists[dists.lastIndex].coerceAtLeast(0.0)
        val starts = segmentStarts ?: computeSegmentStarts(points)

        if (total <= 0.0) {
            val idx = if (clamped >= 1f) points.lastIndex
            else (clamped * points.size).toInt().coerceIn(0, points.lastIndex)
            val p = points[idx]
            return TrackInterpolation(p.lat, p.lon, p.ele, 0f, idx, 0f, 0.0, 0.0)
        }

        if (clamped <= 0f) {
            val p = points[0]
            val bounds = findSegmentBounds(points, 0, starts)
            return TrackInterpolation(
                lat = p.lat, lon = p.lon, ele = p.ele,
                bearingDeg = indexedSegmentBearing(points, dists, 0, bounds, preferForward = true),
                segmentIndex = 0, frac = 0f, distanceTraveled = dists[0], totalDist = total
            )
        }
        if (clamped >= 1f) {
            val last = points.lastIndex
            val p = points[last]
            val bounds = findSegmentBounds(points, last, starts)
            return TrackInterpolation(
                lat = p.lat, lon = p.lon, ele = p.ele,
                bearingDeg = indexedSegmentBearing(points, dists, last, bounds, preferForward = false),
                segmentIndex = last, frac = 0f, distanceTraveled = total, totalDist = total
            )
        }

        val targetDist = clamped.toDouble() * total
        var lo = 0
        var hi = dists.lastIndex
        while (lo < hi - 1) {
            val mid = (lo + hi) ushr 1
            if (dists[mid] <= targetDist) lo = mid else hi = mid
        }
        val segIdx = lo
        val nextIdx = (segIdx + 1).coerceAtMost(points.lastIndex)
        val a = points[segIdx]
        val b = points[nextIdx]
        val sameSeg = isSameContiguousSegment(a, b)
        val segStart = dists[segIdx]
        val segEnd = dists[nextIdx]
        val segLen = segEnd - segStart
        val t = if (sameSeg && segLen > 0.0) {
            ((targetDist - segStart) / segLen).coerceIn(0.0, 1.0)
        } else {
            0.0
        }

        val lat = a.lat + (b.lat - a.lat) * t
        val lon = GeoUtils.normalizeLng(a.lon + GeoUtils.shortestLngDelta(a.lon, b.lon) * t)
        val ele = a.ele + (b.ele - a.ele) * t
        val bearing = if (sameSeg && (a.lat != b.lat || a.lon != b.lon)) {
            GeoUtils.bearingDegrees(a.lat, a.lon, b.lat, b.lon)
        } else {
            val bounds = findSegmentBounds(points, segIdx, starts)
            indexedSegmentBearing(points, dists, segIdx, bounds, preferForward = false)
        }

        return TrackInterpolation(
            lat = lat,
            lon = lon,
            ele = ele,
            bearingDeg = bearing,
            segmentIndex = segIdx,
            frac = t.toFloat(),
            distanceTraveled = targetDist,
            totalDist = total
        )
    }

    private class SmoothedTrackCurve(
        val key: Int,
        val camLats: DoubleArray,
        val camLons: DoubleArray,
        val unwrappedBearingsDeg: FloatArray,
        val segmentStarts: IntArray
    )

    @Volatile
    private var cachedCurve: SmoothedTrackCurve? = null

    private fun getOrBuildCurve(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray
    ): SmoothedTrackCurve {
        val n = points.size
        val dists = if (cumDistances.size == n) cumDistances else GeoUtils.cumulativeDistances(points)
        val totalDist = dists.lastOrNull()?.coerceAtLeast(1.0) ?: 1.0
        val mid = points[n / 2]
        val key = listOf(
            n,
            (totalDist * 10.0).toInt(),
            (points.first().lat * 1e5).toInt(),
            (points.first().lon * 1e5).toInt(),
            (mid.lat * 1e5).toInt(),
            (mid.lon * 1e5).toInt(),
            (points.last().lat * 1e5).toInt(),
            (points.last().lon * 1e5).toInt(),
            points.first().segmentIndex,
            points.last().segmentIndex
        ).hashCode()
        val existing = cachedCurve
        if (existing != null && existing.key == key && existing.camLats.size == n) {
            return existing
        }

        val segmentStarts = computeSegmentStarts(points)

        // Scale smoothing windows gently so short walks aren't frozen and long rides don't lag hairpins
        val posSigma = (totalDist * 0.020).coerceIn(8.0, 120.0)
        val lookAheadDist = (totalDist * 0.045).coerceIn(25.0, 260.0)
        val brgSigma = (totalDist * 0.10).coerceIn(35.0, 650.0)

        val camLats = DoubleArray(n)
        val camLons = DoubleArray(n)
        val rawBrg = FloatArray(n)
        val unwrapped = FloatArray(n)
        val smoothBrg = FloatArray(n)

        var segCursor = 0
        while (segCursor <= segmentStarts.size) {
            val segStart = if (segCursor == 0) 0 else segmentStarts[segCursor - 1]
            val segEnd = if (segCursor < segmentStarts.size) segmentStarts[segCursor] - 1 else n - 1
            segCursor++
            if (segStart > segEnd) continue

            // 1. Segment-local Gaussian-smoothed camera target (uses shortest lng delta around anchor)
            val anchorLon = points[segStart].lon
            for (i in segStart..segEnd) {
                val di = dists[i]
                var wSum = 0.0
                var latSum = 0.0
                var lonDeltaSum = 0.0
                var j = i
                while (j >= segStart && di - dists[j] <= posSigma * 3.0) {
                    val u = (di - dists[j]) / posSigma
                    val w = kotlin.math.exp(-0.5 * u * u)
                    latSum += points[j].lat * w
                    lonDeltaSum += GeoUtils.shortestLngDelta(anchorLon, points[j].lon) * w
                    wSum += w
                    j--
                }
                j = i + 1
                while (j <= segEnd && dists[j] - di <= posSigma * 3.0) {
                    val u = (dists[j] - di) / posSigma
                    val w = kotlin.math.exp(-0.5 * u * u)
                    latSum += points[j].lat * w
                    lonDeltaSum += GeoUtils.shortestLngDelta(anchorLon, points[j].lon) * w
                    wSum += w
                    j++
                }
                camLats[i] = if (wSum > 0.0) latSum / wSum else points[i].lat
                camLons[i] = if (wSum > 0.0) GeoUtils.normalizeLng(anchorLon + lonDeltaSum / wSum) else points[i].lon
            }

            // 2. Segment-local look-ahead bearings clamped inside [segStart, segEnd]
            val segEndDist = dists[segEnd]
            val segStartDist = dists[segStart]
            var aheadIdx = segStart
            for (i in segStart..segEnd) {
                if (aheadIdx < i) aheadIdx = i
                val targetD = (dists[i] + lookAheadDist).coerceAtMost(segEndDist)
                while (aheadIdx < segEnd && dists[aheadIdx] < targetD) {
                    aheadIdx++
                }
                val backTarget = (dists[i] - lookAheadDist * 0.35).coerceAtLeast(segStartDist)
                var backIdx = i
                while (backIdx > segStart && dists[backIdx] > backTarget) {
                    backIdx--
                }
                rawBrg[i] = if (aheadIdx > backIdx &&
                    GeoUtils.haversineMeters(camLats[backIdx], camLons[backIdx], camLats[aheadIdx], camLons[aheadIdx]) >= 2.0
                ) {
                    GeoUtils.bearingDegrees(camLats[backIdx], camLons[backIdx], camLats[aheadIdx], camLons[aheadIdx])
                } else if (i > segStart) {
                    rawBrg[i - 1]
                } else {
                    indexedSegmentBearing(points, dists, i, segStart..segEnd, preferForward = true)
                }
            }

            // 3. Unwrap bearings strictly inside the segment so breaks never wind 360°
            unwrapped[segStart] = rawBrg[segStart]
            for (i in (segStart + 1)..segEnd) {
                var delta = (rawBrg[i] - rawBrg[i - 1]) % 360f
                if (delta > 180f) delta -= 360f
                if (delta < -180f) delta += 360f
                unwrapped[i] = unwrapped[i - 1] + delta
            }

            // 4. Segment-local Gaussian bearing smoothing
            for (i in segStart..segEnd) {
                val di = dists[i]
                var wSum = 0.0
                var bSum = 0.0
                var j = i
                while (j >= segStart && di - dists[j] <= brgSigma * 3.0) {
                    val u = (di - dists[j]) / brgSigma
                    val w = kotlin.math.exp(-0.5 * u * u)
                    bSum += unwrapped[j] * w
                    wSum += w
                    j--
                }
                j = i + 1
                while (j <= segEnd && dists[j] - di <= brgSigma * 3.0) {
                    val u = (dists[j] - di) / brgSigma
                    val w = kotlin.math.exp(-0.5 * u * u)
                    bSum += unwrapped[j] * w
                    wSum += w
                    j++
                }
                smoothBrg[i] = if (wSum > 0.0) (bSum / wSum).toFloat() else unwrapped[i]
            }
        }

        val built = SmoothedTrackCurve(key, camLats, camLons, smoothBrg, segmentStarts)
        cachedCurve = built
        return built
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    data class FrameSample(
        val routeProgress: Float, // 0..1 along trimmed points
        val activePhoto: PhotoPinItem?,
        val activePhotoAlpha: Float,
        val activePhotoProgress: Float = 0f,
        val isAtPeak: Boolean,
        val peakBump: Float,
        val isAtMaxSpeed: Boolean,
        val peakMilestoneAlpha: Float,
        val maxSpeedMilestoneAlpha: Float,
        val openingTitleAlpha: Float,
        val topBarAlpha: Float,
        val overviewWeight: Float,
        val overviewRibbonAlpha: Float,
        val overlayOpacity: Float
    )

    fun sampleTimeline(
        rawT: Float,
        photoPins: List<PhotoPinItem>,
        peakProgress: Float,
        maxSpeedProgress: Float = 0.5f,
        config: VideoExportConfig
    ): FrameSample {
        val t = rawT.coerceIn(0f, 1f)
        // Dedicated unobstructed full-track 3D zoom-out phase ending cleanly with the top stats ribbon
        val routeEnd = 0.80f
        val overviewEnd = 1.0f

        val overviewWeight = when {
            t <= routeEnd -> 0f
            t >= overviewEnd -> 1f
            else -> smoothStep(routeEnd, (routeEnd + 0.075f).coerceAtMost(overviewEnd), t)
        }

        val overviewRibbonAlpha = if (t < routeEnd + 0.020f) {
            0f
        } else {
            smoothStep(routeEnd + 0.020f, routeEnd + 0.045f, t)
        }

        // Snappy opening title sequence (~1.3-2.0s hold before fading cleanly into route play)
        val openingTitleAlpha = when {
            t < 0.045f -> 1f
            t < 0.080f -> 1f - smoothStep(0.045f, 0.080f, t)
            else -> 0f
        }

        // Compact top elevation strip fades in as title exits, exits quickly before stats ribbon enters
        val topBarAlpha = when {
            t < 0.045f -> 0f
            t < 0.080f -> smoothStep(0.045f, 0.080f, t)
            t > routeEnd -> (1f - smoothStep(routeEnd, routeEnd + 0.022f, t)).coerceIn(0f, 1f)
            else -> 1f
        }

        // Smooth route progress from 0 to 1 during [0.042..routeEnd] with C1 ease-in from standstill
        val playStart = 0.042f
        val linearBaseP = ((t - playStart) / (routeEnd - playStart).coerceAtLeast(0.1f)).coerceIn(0f, 1f)
        val easeWidth = 0.06f
        val baseP = (if (linearBaseP < easeWidth) {
            (linearBaseP * linearBaseP) / (2f * easeWidth)
        } else {
            linearBaseP - easeWidth * 0.5f
        }) / (1f - easeWidth * 0.5f)
        var routeP = baseP.coerceIn(0f, 1f)
        var activePhoto: PhotoPinItem? = null
        var activePhotoAlpha = 0f
        var activePhotoProgress = 0f

        if (config.pauseAtPhotos && photoPins.isNotEmpty()) {
            val sortedPins = photoPins.sortedBy { it.progress }
            val pauseSpan = minOf(0.11f, 0.42f / sortedPins.size.coerceAtLeast(1))
            val travelBudget = (1f - pauseSpan * sortedPins.size).coerceAtLeast(0.45f)

            var prevP = 0f
            var cursorT = 0f
            var matched = false
            for (pin in sortedPins) {
                val pinP = pin.progress.coerceIn(0f, 1f)
                val deltaP = (pinP - prevP).coerceAtLeast(0f)
                val travelSegT = deltaP * travelBudget
                val stopStart = cursorT + travelSegT
                val stopEnd = stopStart + pauseSpan

                if (baseP <= stopStart) {
                    val segFrac = if (travelSegT > 1e-6f) ((baseP - cursorT) / travelSegT).coerceIn(0f, 1f) else 1f
                    routeP = prevP + deltaP * segFrac
                    matched = true
                    break
                } else if (baseP <= stopEnd) {
                    // TRUE FREEZE: track tip, cursor, camera, distance & elevation stay 100% stopped here
                    routeP = pinP
                    val localFrac = ((baseP - stopStart) / pauseSpan.coerceAtLeast(1e-6f)).coerceIn(0f, 1f)
                    if (overviewWeight < 0.12f && openingTitleAlpha < 0.05f && t >= 0.080f) {
                        activePhoto = pin
                        activePhotoProgress = localFrac
                        activePhotoAlpha = when {
                            localFrac < 0.16f -> smoothStep(0f, 0.16f, localFrac)
                            localFrac > 0.84f -> 1f - smoothStep(0.84f, 1f, localFrac)
                            else -> 1f
                        }
                    }
                    matched = true
                    break
                }
                cursorT = stopEnd
                prevP = pinP
            }

            if (!matched) {
                val tailT = (1f - cursorT).coerceAtLeast(1e-6f)
                val tailFrac = ((baseP - cursorT) / tailT).coerceIn(0f, 1f)
                routeP = prevP + (1f - prevP) * tailFrac
            }
        } else {
            for (pin in photoPins) {
                val d = abs(routeP - pin.progress)
                if (d < 0.068f && overviewWeight < 0.12f && openingTitleAlpha < 0.05f && t >= 0.095f) {
                    val a = (1f - d / 0.068f).coerceIn(0f, 1f)
                    val eased = smoothStep(0f, 0.72f, a)
                    if (eased > activePhotoAlpha) {
                        activePhotoAlpha = eased
                        activePhoto = pin
                        activePhotoProgress = ((routeP - (pin.progress - 0.068f)) / 0.136f).coerceIn(0f, 1f)
                    }
                }
            }
        }

        val peakDist = abs(routeP - peakProgress)
        val peakBump = if (config.pauseAtPeak && peakDist < 0.075f && overviewWeight < 0.2f) {
            0.5f * (1f + cos((peakDist / 0.075f) * Math.PI).toFloat())
        } else 0f
        val isAtPeak = peakBump > 0.35f
        val isAtMaxSpeed = abs(routeP - maxSpeedProgress) < 0.045f && overviewWeight < 0.2f

        val peakMilestoneAlpha = if (peakDist < 0.06f && overviewWeight < 0.15f && openingTitleAlpha < 0.3f) {
            smoothStep(0f, 0.55f, 1f - peakDist / 0.06f)
        } else 0f

        val spdDiff = abs(routeP - maxSpeedProgress)
        val maxSpeedMilestoneAlpha = if (spdDiff < 0.058f && overviewWeight < 0.15f && openingTitleAlpha < 0.3f && peakMilestoneAlpha < 0.2f) {
            smoothStep(0f, 0.55f, 1f - spdDiff / 0.058f)
        } else 0f

        return FrameSample(
            routeProgress = routeP.coerceIn(0f, 1f),
            activePhoto = activePhoto,
            activePhotoAlpha = activePhotoAlpha,
            activePhotoProgress = activePhotoProgress,
            isAtPeak = isAtPeak,
            peakBump = peakBump,
            isAtMaxSpeed = isAtMaxSpeed,
            peakMilestoneAlpha = peakMilestoneAlpha,
            maxSpeedMilestoneAlpha = maxSpeedMilestoneAlpha,
            openingTitleAlpha = openingTitleAlpha,
            topBarAlpha = topBarAlpha,
            overviewWeight = overviewWeight,
            overviewRibbonAlpha = overviewRibbonAlpha,
            overlayOpacity = 0f
        )
    }

    // Overload for backward-compatibility with 4-arg callers
    fun sampleTimeline(
        rawT: Float,
        photoPins: List<PhotoPinItem>,
        peakProgress: Float,
        config: VideoExportConfig
    ): FrameSample = sampleTimeline(rawT, photoPins, peakProgress, 0.5f, config)

    fun findMaxSpeedProgress(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray = DoubleArray(0)
    ): Float {
        if (points.size < 2) return 0.5f
        var maxSpd = 0f
        var bestIdx = points.size / 2
        for (i in points.indices) {
            val spd = points[i].speedMs
            if (spd > maxSpd && spd < 70f) {
                maxSpd = spd
                bestIdx = i
            }
        }
        val dists = if (cumDistances.size == points.size) cumDistances else GeoUtils.cumulativeDistances(points)
        return GeoUtils.distanceProgressForIndex(bestIdx, dists, points.size)
    }

    fun exactFitZoom(bbox: BoundingBox, viewW: Int, viewH: Int): Float {
        val (wx1, wy1) = GeoUtils.latLonToWorldNormalized(bbox.maxLat, bbox.minLon)
        val (wx2, wy2) = GeoUtils.latLonToWorldNormalized(bbox.minLat, bbox.maxLon)
        val dx = max(abs(wx2 - wx1), 0.0001)
        val dy = max(abs(wy2 - wy1), 0.0001)
        val targetW = viewW * 0.80
        val targetH = viewH * 0.66
        val zX = ln(targetW / (dx * 256.0)) / ln(2.0)
        val zY = ln(targetH / (dy * 256.0)) / ln(2.0)
        return min(zX, zY).toFloat().coerceIn(3.5f, 16.5f)
    }

    fun chooseBestZoom(bbox: BoundingBox, viewW: Int, viewH: Int): Int {
        return exactFitZoom(bbox, viewW, viewH).roundToInt().coerceIn(5, 16)
    }

    fun computeOverviewFitZoom(
        bbox: BoundingBox,
        points: List<TrackPointEntity>,
        viewW: Int,
        viewH: Int,
        scale: Float,
        overviewTiltDeg: Float,
        overviewPivotY: Float,
        depthFactor: Float = 1.24f
    ): Float {
        val safeScale = scale.coerceAtLeast(0.05f)
        if (viewW <= 0 || viewH <= 0) return 12.0f
        // Normalize into canonical 1080p reference space so Preview, 720p, and 1080p match identically
        val refW = (viewW / safeScale).roundToInt().coerceAtLeast(100)
        val refH = (viewH / safeScale).roundToInt().coerceAtLeast(100)
        val roughZoom = exactFitZoom(bbox, refW, refH)
        if (points.isEmpty()) return roughZoom.coerceIn(3.5f, 16.2f)

        val centerLat = (bbox.minLat + bbox.maxLat) / 2.0
        val centerLon = (bbox.minLon + bbox.maxLon) / 2.0
        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized(centerLat, centerLon)

        // Sample up to ~80 track points plus explicit extrema & start/end so every real point fits tightly
        val deltas = ArrayList<Pair<Double, Double>>(92)
        val stride = (points.size / 76).coerceAtLeast(1)
        var idx = 0
        var minLatPt = points.first()
        var maxLatPt = points.first()
        var minLonPt = points.first()
        var maxLonPt = points.first()
        while (idx < points.size) {
            val pt = points[idx]
            val (wx, wy) = GeoUtils.latLonToWorldNormalized(pt.lat, pt.lon)
            deltas.add((wx - cWx) to (wy - cWy))
            if (idx == points.lastIndex) break
            idx = (idx + stride).coerceAtMost(points.lastIndex)
        }
        for (pt in points) {
            if (pt.lat < minLatPt.lat) minLatPt = pt
            if (pt.lat > maxLatPt.lat) maxLatPt = pt
            if (pt.lon < minLonPt.lon) minLonPt = pt
            if (pt.lon > maxLonPt.lon) maxLonPt = pt
        }
        for (pt in arrayOf(points.first(), points.last(), minLatPt, maxLatPt, minLonPt, maxLonPt)) {
            val (wx, wy) = GeoUtils.latLonToWorldNormalized(pt.lat, pt.lon)
            deltas.add((wx - cWx) to (wy - cWy))
        }

        val pivotX = viewW / 2f
        val pivotY = viewH * overviewPivotY
        val safeLeft = viewW * 0.085f
        val safeRight = viewW * 0.915f
        // Keep generous clearance below the top stats ribbon (38..122*scale) for the PARTENZA flag
        val safeTop = max(172f * safeScale, viewH * 0.16f)
        val safeBottom = viewH * 0.88f

        val tiltFrac = (overviewTiltDeg / 46f).coerceIn(0f, 1f)
        val zoomBoost = 1f + 0.14f * tiltFrac
        val orbitMats = floatArrayOf(-8f, 0f, 8f).map { deg ->
            val m = Map3DCamera.buildPerspectiveMatrix(
                pivotX = pivotX,
                pivotY = pivotY,
                rotationDeg = deg,
                tiltDeg = overviewTiltDeg,
                viewW = viewW.toFloat(),
                viewH = viewH.toFloat(),
                zoomBoost = zoomBoost,
                depthFactor = depthFactor
            )
            FloatArray(9).also { m.getValues(it) }
        }

        fun fits(candZoom: Float): Boolean {
            val worldPx = (256.0 * 2.0.pow(candZoom.toDouble()) * safeScale).toFloat()
            for (d in deltas) {
                val sx0 = pivotX + (d.first * worldPx).toFloat()
                val sy0 = pivotY + (d.second * worldPx).toFloat()
                for (mv in orbitMats) {
                    val h = Map3DCamera.projectHomogeneous(mv, sx0, sy0)
                    if (!h.isInFront) return false
                    val sx = h.x / h.w
                    val sy = h.y / h.w
                    if (sx < safeLeft || sx > safeRight || sy < safeTop || sy > safeBottom) {
                        return false
                    }
                }
            }
            return true
        }

        // Bidirectional binary search finds the exact tightest zoom where the entire track fits
        var lo = 3.5f
        var hi = 16.5f
        for (iter in 0 until 18) {
            val mid = (lo + hi) * 0.5f
            if (fits(mid)) lo = mid else hi = mid
        }
        return (lo - 0.06f).coerceIn(3.5f, 16.2f)
    }

    fun computeCameraBearing(
        smoothUnwrappedHeading: Float,
        rawT: Float,
        closingOverviewWeight: Float,
        isPov: Boolean
    ): Float {
        val openFrac = smoothStep(0f, 1f, 1f - (rawT / 0.115f).coerceIn(0f, 1f))
        val overviewOrbitDeg = if (closingOverviewWeight > 0.01f) {
            sin(((rawT - 0.72f).coerceAtLeast(0f) / 0.28f) * Math.PI).toFloat() * 8f * closingOverviewWeight
        } else 0f
        val normalizedHeading = ((smoothUnwrappedHeading % 360f) + 360f) % 360f
        return if (isPov) {
            val targetHeading = if (closingOverviewWeight > 0f) {
                GeoUtils.lerpAngleDegrees(normalizedHeading, overviewOrbitDeg, closingOverviewWeight)
            } else {
                normalizedHeading
            }
            targetHeading + openFrac * -10f
        } else {
            overviewOrbitDeg + openFrac * -6f
        }
    }

    fun sampleCameraBearing(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray,
        rawT: Float,
        stats: TrackStats,
        photoPins: List<PhotoPinItem>,
        config: VideoExportConfig
    ): Float {
        val dists = if (cumDistances.size == points.size) cumDistances else GeoUtils.cumulativeDistances(points)
        val peakProgress = if (stats.peakIndex >= 0) {
            GeoUtils.distanceProgressForIndex(stats.peakIndex, dists, points.size)
        } else 0.5f
        val sample = sampleTimeline(rawT, photoPins, peakProgress, findMaxSpeedProgress(points, dists), config)
        val curve = getOrBuildCurve(points, dists)
        val interp = interpolateAlongTrack(points, dists, sample.routeProgress, curve.segmentStarts)
        val curIdx = interp.segmentIndex
        val nextIdx = (curIdx + 1).coerceAtMost(points.lastIndex)
        val smoothUnwrappedHeading = curve.unwrappedBearingsDeg[curIdx] +
            (curve.unwrappedBearingsDeg[nextIdx] - curve.unwrappedBearingsDeg[curIdx]) * interp.frac
        return computeCameraBearing(
            smoothUnwrappedHeading = smoothUnwrappedHeading,
            rawT = rawT,
            closingOverviewWeight = sample.overviewWeight,
            isPov = config.cameraMode == CameraOrientationMode.POV
        )
    }

    fun renderFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        rawT: Float,
        title: String,
        activityProfile: String,
        points: List<TrackPointEntity>,
        stats: TrackStats,
        cumDistances: DoubleArray,
        bbox: BoundingBox,
        tileZoom: Int,
        baseTiles: Map<String, Bitmap>,
        overlayTiles: Map<String, Bitmap>,
        photoPins: List<PhotoPinItem>,
        photoBitmaps: Map<String, Bitmap>,
        config: VideoExportConfig,
        labels: VideoLabels = VideoLabels()
    ) {
        val scale = min(width, height) / 1080f
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        if (points.size < 2) return

        val dists = if (cumDistances.size == points.size) cumDistances else GeoUtils.cumulativeDistances(points)
        val peakProgress = if (stats.peakIndex >= 0) {
            GeoUtils.distanceProgressForIndex(stats.peakIndex, dists, points.size)
        } else 0.5f

        val maxSpeedProgress = findMaxSpeedProgress(points, dists)
        val sample = sampleTimeline(rawT, photoPins, peakProgress, maxSpeedProgress, config)

        // Precompute/reuse segment-local smoothed drone curve & distance-based interpolation
        val curve = getOrBuildCurve(points, dists)
        val interp = interpolateAlongTrack(points, dists, sample.routeProgress, curve.segmentStarts)
        val curIdx = interp.segmentIndex
        val nextIdx = (curIdx + 1).coerceAtMost(points.lastIndex)
        val frac = interp.frac
        val tipLat = interp.lat
        val tipLon = interp.lon
        val curEle = interp.ele
        val curDist = interp.distanceTraveled

        val smoothCamLat = curve.camLats[curIdx] + (curve.camLats[nextIdx] - curve.camLats[curIdx]) * frac
        val smoothCamLon = GeoUtils.normalizeLng(
            curve.camLons[curIdx] + GeoUtils.shortestLngDelta(curve.camLons[curIdx], curve.camLons[nextIdx]) * frac
        )
        val smoothUnwrappedHeading = curve.unwrappedBearingsDeg[curIdx] +
            (curve.unwrappedBearingsDeg[nextIdx] - curve.unwrappedBearingsDeg[curIdx]) * frac

        val closingOverviewWeight = sample.overviewWeight
        val isPov = config.cameraMode == CameraOrientationMode.POV
        val bboxCenterLat = (bbox.minLat + bbox.maxLat) / 2.0
        val bboxCenterLon = (bbox.minLon + bbox.maxLon) / 2.0

        val camLat = when {
            closingOverviewWeight > 0f -> smoothCamLat + (bboxCenterLat - smoothCamLat) * closingOverviewWeight.toDouble()
            else -> smoothCamLat
        }
        val camLon = when {
            closingOverviewWeight > 0f -> GeoUtils.normalizeLng(
                smoothCamLon + GeoUtils.shortestLngDelta(smoothCamLon, bboxCenterLon) * closingOverviewWeight.toDouble()
            )
            else -> smoothCamLon
        }

        val smoothBearing = computeCameraBearing(
            smoothUnwrappedHeading = smoothUnwrappedHeading,
            rawT = rawT,
            closingOverviewWeight = closingOverviewWeight,
            isPov = isPov
        )

        // Comfortable cinematic tilt that keeps the ENTIRE frame filled with crisp imagery (no dark horizon void)
        val isSquare = width == height
        val isLandscape = width > height
        val targetTiltDeg = if (isPov) 36f else 28f
        val overviewTiltDeg = if (isPov) 28f else 24f
        val tiltDeg = targetTiltDeg + (overviewTiltDeg - targetTiltDeg) * closingOverviewWeight
        val tiltFrac = (tiltDeg / 46f).coerceIn(0f, 1f)
        val depthFactor = 1.24f

        val pivotX = width / 2f
        val routePivotY = if (isPov) 0.56f else 0.53f
        val overviewPivotY = when {
            isSquare -> 0.545f
            isLandscape -> 0.545f
            else -> 0.525f
        }
        val pivotY = height * (routePivotY + (overviewPivotY - routePivotY) * closingOverviewWeight)

        val userZoomOffset = config.mapZoomOffset.coerceIn(
            VideoExportConfig.MIN_MAP_ZOOM_OFFSET,
            VideoExportConfig.MAX_MAP_ZOOM_OFFSET
        )
        val overviewZoom = computeOverviewFitZoom(
            bbox = bbox,
            points = points,
            viewW = width,
            viewH = height,
            scale = scale,
            overviewTiltDeg = overviewTiltDeg,
            overviewPivotY = overviewPivotY,
            depthFactor = depthFactor
        )
        // Adaptive panoramic follow camera anchored to overviewZoom: scales gently closer on extended tours
        // while always zooming all the way out to full-track overviewZoom at the end regardless of userZoomOffset.
        val extentBoost = ((13.5f - overviewZoom) * 0.30f).coerceIn(0f, 1.65f)
        val followZoomBoost = (if (isPov) 0.62f else 0.50f) + extentBoost
        val smoothPeakZoom = 0.18f * sample.peakBump
        val followZoom = (overviewZoom + followZoomBoost + smoothPeakZoom + userZoomOffset).coerceIn(4.5f, 18.0f)
        val camZoom = (followZoom + (overviewZoom - followZoom) * closingOverviewWeight).coerceIn(3.5f, 18.0f)
        val scaleFactor = 2.0.pow((camZoom - tileZoom).toDouble()).toFloat()
        val tileSizePx = 256f * scaleFactor * scale
        val numTiles = 1 shl tileZoom
        val worldPx = numTiles * tileSizePx

        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized(camLat, camLon)
        val leftWorldPx = (cWx * worldPx).toFloat() - pivotX
        val topWorldPx = (cWy * worldPx).toFloat() - pivotY

        fun toScreenX(lat: Double, lon: Double): Float {
            val (wx, _) = GeoUtils.latLonToWorldNormalized(lat, lon)
            return (wx * worldPx).toFloat() - leftWorldPx
        }

        fun toScreenY(lat: Double, lon: Double): Float {
            val (_, wy) = GeoUtils.latLonToWorldNormalized(lat, lon)
            return (wy * worldPx).toFloat() - topWorldPx
        }

        val rotDeg = -smoothBearing
        val perspMatrix = Map3DCamera.buildPerspectiveMatrix(
            pivotX = pivotX,
            pivotY = pivotY,
            rotationDeg = rotDeg,
            tiltDeg = tiltDeg,
            viewW = width.toFloat(),
            viewH = height.toFloat(),
            zoomBoost = 1f + 0.14f * tiltFrac,
            depthFactor = depthFactor
        )
        val isTransformed = abs(rotDeg) > 0.15f || abs(tiltDeg) > 0.15f
        val perspValues = FloatArray(9).also { perspMatrix.getValues(it) }

        // Crisp dynamic tile zoom selection: track camZoom accurately across both close follow-cam
        // and wide closing overview without forcing tiny high-zoom tiles during overview zoom-out.
        val renderTileZoom = camZoom.roundToInt().coerceIn(4, 16)
        val renderScaleFactor = 2.0.pow((camZoom - renderTileZoom).toDouble()).toFloat()
        val renderTileSizePx = 256f * renderScaleFactor * scale
        val renderNumTiles = 1 shl renderTileZoom
        val renderWorldPx = renderNumTiles * renderTileSizePx
        val renderLeftWorldPx = (cWx * renderWorldPx).toFloat() - pivotX
        val renderTopWorldPx = (cWy * renderWorldPx).toFloat() - pivotY

        fun isValidCoord(lat: Double, lon: Double): Boolean {
            return lat.isFinite() && lon.isFinite() &&
                lat in -90.0..90.0 && lon in -180.0..180.0 &&
                !(abs(lat) < 1e-6 && abs(lon) < 1e-6)
        }

        fun projectGroundH(lat: Double, lon: Double): Map3DCamera.HomogeneousPoint {
            val sx = toScreenX(lat, lon)
            val sy = toScreenY(lat, lon)
            return if (isTransformed) {
                Map3DCamera.projectHomogeneous(perspValues, sx, sy)
            } else {
                Map3DCamera.HomogeneousPoint(sx, sy, 1f)
            }
        }

        fun projectGroundOrNull(lat: Double, lon: Double): Pair<Float, Float>? {
            if (!isValidCoord(lat, lon)) return null
            val h = projectGroundH(lat, lon)
            if (!h.isInFront) return null
            return (h.x / h.w) to (h.y / h.w)
        }

        fun depthPinScale(screenY: Float): Float {
            return (0.90f + 0.25f * (screenY / height.toFloat()).coerceIn(0f, 1.0f))
                .coerceIn(0.90f, 1.15f)
        }

        fun drawClippedRoutePath(
            endIdx: Int,
            paint: Paint,
            tipLatOpt: Double? = null,
            tipLonOpt: Double? = null
        ) {
            if (endIdx <= 0) return
            val path = Path()
            var hasOpen = false
            for (i in 1..endIdx) {
                val p0 = points[i - 1]
                val p1 = points[i]
                if (p0.segmentIndex != p1.segmentIndex || !isValidCoord(p0.lat, p0.lon) || !isValidCoord(p1.lat, p1.lon)) {
                    hasOpen = false
                    continue
                }
                if (GeoUtils.haversineMeters(p0.lat, p0.lon, p1.lat, p1.lon) > 2500.0) {
                    hasOpen = false
                    continue
                }
                val h0 = projectGroundH(p0.lat, p0.lon)
                val h1 = projectGroundH(p1.lat, p1.lon)
                val clipped = Map3DCamera.clipSegmentByW(h0, h1)
                if (clipped != null) {
                    val y0 = clipped.first.second
                    val y1 = clipped.second.second
                    if (!hasOpen || !h0.isInFront) {
                        path.moveTo(clipped.first.first, y0)
                    }
                    path.lineTo(clipped.second.first, y1)
                    hasOpen = h1.isInFront
                } else {
                    hasOpen = false
                }
            }
            if (tipLatOpt != null && tipLonOpt != null && isValidCoord(tipLatOpt, tipLonOpt)) {
                val pLast = points[endIdx]
                if (isValidCoord(pLast.lat, pLast.lon) &&
                    GeoUtils.haversineMeters(pLast.lat, pLast.lon, tipLatOpt, tipLonOpt) <= 2500.0
                ) {
                    val h0 = projectGroundH(pLast.lat, pLast.lon)
                    val h1 = projectGroundH(tipLatOpt, tipLonOpt)
                    val clipped = Map3DCamera.clipSegmentByW(h0, h1)
                    if (clipped != null) {
                        if (!hasOpen || !h0.isInFront) path.moveTo(clipped.first.first, clipped.first.second)
                        path.lineTo(clipped.second.first, clipped.second.second)
                    }
                }
            }
            canvas.drawPath(path, paint)
        }

        val drawRadius = hypot(width.toDouble(), height.toDouble()).toFloat() * (1.35f + 0.3f * tiltFrac)
        val metricData = GeoUtils.computeRouteMetrics(points, config.routeColorMode)

        // 1. BASE raster map layer in true 3D drone perspective
        canvas.save()
        if (isTransformed) canvas.concat(perspMatrix)
        drawGrid(canvas, width, height, renderLeftWorldPx, renderTopWorldPx, renderTileSizePx, drawRadius)
        val baseTilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = 255 }
        drawTilesWithFallback(
            canvas,
            width,
            height,
            renderTileZoom,
            renderLeftWorldPx,
            renderTopWorldPx,
            renderTileSizePx,
            baseTiles,
            drawRadius,
            pivotX,
            pivotY,
            baseTilePaint
        )
        canvas.restore()

        // Keep the entire frame bright & crisp edge-to-edge (no dark sky fog swallowing the top of the satellite map!)

        // 2. Whisper-subtle planned route guide flush on the flat map plane (never clutters the map)
        val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(80, 255, 255, 255)
        }
        drawClippedRoutePath(points.lastIndex, paint = ghostPaint)

        // 3. Sleek Relive-style map-hugging animated route
        val outerGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 17f * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = if (config.routeColorMode == RouteColorMode.SOLID) {
                Color.argb(52, 255, 214, 0)
            } else {
                Color.argb(46, 6, 10, 9)
            }
        }
        drawClippedRoutePath(curIdx, paint = outerGlowPaint, tipLatOpt = tipLat, tipLonOpt = tipLon)

        lineDarkCasing.strokeWidth = 11.8f * scale
        lineDarkCasing.color = Color.argb(195, 10, 15, 13)
        drawClippedRoutePath(curIdx, paint = lineDarkCasing, tipLatOpt = tipLat, tipLonOpt = tipLon)

        if (config.routeColorMode == RouteColorMode.SOLID) {
            lineMainPaint.strokeWidth = 7.4f * scale
            drawClippedRoutePath(curIdx, paint = lineMainPaint, tipLatOpt = tipLat, tipLonOpt = tipLon)
        } else {
            val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 7.6f * scale
            }
            for (i in 1..curIdx) {
                val p0 = points[i - 1]
                val p1 = points[i]
                if (p0.segmentIndex != p1.segmentIndex) continue
                if (!isValidCoord(p0.lat, p0.lon) || !isValidCoord(p1.lat, p1.lon)) continue
                if (GeoUtils.haversineMeters(p0.lat, p0.lon, p1.lat, p1.lon) > 2500.0) continue
                val clipped = Map3DCamera.clipSegmentByW(projectGroundH(p0.lat, p0.lon), projectGroundH(p1.lat, p1.lon)) ?: continue
                segPaint.color = GeoUtils.metricColorArgb(metricData.values[i], config.routeColorMode)
                canvas.drawLine(clipped.first.first, clipped.first.second, clipped.second.first, clipped.second.second, segPaint)
            }
            if (curIdx < points.size && isValidCoord(tipLat, tipLon)) {
                val pLast = points[curIdx]
                if (isValidCoord(pLast.lat, pLast.lon) &&
                    GeoUtils.haversineMeters(pLast.lat, pLast.lon, tipLat, tipLon) <= 2500.0
                ) {
                    val clipped = Map3DCamera.clipSegmentByW(projectGroundH(pLast.lat, pLast.lon), projectGroundH(tipLat, tipLon))
                    if (clipped != null) {
                        segPaint.color = GeoUtils.metricColorArgb(metricData.values[curIdx], config.routeColorMode)
                        canvas.drawLine(clipped.first.first, clipped.first.second, clipped.second.first, clipped.second.second, segPaint)
                    }
                }
            }
        }

        // 4. Clean Leading Route Bead / Compact POV Chevron (never obscures tight curves)
        val tipGround = projectGroundOrNull(tipLat, tipLon)
        if (tipGround != null) {
            val tipX = tipGround.first
            val tipY = tipGround.second
            val headAccent = if (config.routeColorMode == RouteColorMode.SOLID) {
                Color.parseColor("#FFD600")
            } else {
                Color.parseColor("#FF6B2C")
            }
            if (isPov && closingOverviewWeight < 0.7f) {
                val aheadIdx = (curIdx + 3).coerceAtMost(points.lastIndex)
                val backIdx = (curIdx - 2).coerceAtLeast(0)
                val aheadPt = points[aheadIdx]
                val backPt = points[backIdx]
                val aheadProj = projectGroundOrNull(aheadPt.lat, aheadPt.lon)
                val backProj = projectGroundOrNull(backPt.lat, backPt.lon)
                val dirDx: Float
                val dirDy: Float
                if (aheadProj != null && hypot((aheadProj.first - tipX).toDouble(), (aheadProj.second - tipY).toDouble()) > 2.5) {
                    dirDx = aheadProj.first - tipX
                    dirDy = aheadProj.second - tipY
                } else if (backProj != null && hypot((tipX - backProj.first).toDouble(), (tipY - backProj.second).toDouble()) > 2.5) {
                    dirDx = tipX - backProj.first
                    dirDy = tipY - backProj.second
                } else {
                    dirDx = 0f
                    dirDy = -1f
                }
                val chevronAngleDeg = (Math.toDegrees(atan2(dirDy.toDouble(), dirDx.toDouble())) + 90.0).toFloat()

                cardBgPaint.color = Color.argb(80, Color.red(headAccent), Color.green(headAccent), Color.blue(headAccent))
                canvas.drawCircle(tipX, tipY, 22f * scale, cardBgPaint)
                canvas.save()
                canvas.rotate(chevronAngleDeg, tipX, tipY)
                val chev = Path().apply {
                    moveTo(tipX, tipY - 17f * scale)
                    lineTo(tipX + 13f * scale, tipY + 11f * scale)
                    lineTo(tipX, tipY + 4f * scale)
                    lineTo(tipX - 13f * scale, tipY + 11f * scale)
                    close()
                }
                val chevStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3.6f * scale
                    strokeJoin = Paint.Join.ROUND
                    color = Color.argb(230, 12, 18, 15)
                }
                cardBgPaint.color = Color.WHITE
                canvas.drawPath(chev, chevStroke)
                canvas.drawPath(chev, cardBgPaint)
                canvas.restore()
            } else {
                cardBgPaint.color = Color.argb(75, Color.red(headAccent), Color.green(headAccent), Color.blue(headAccent))
                canvas.drawCircle(tipX, tipY, 19f * scale, cardBgPaint)
                cardBgPaint.color = Color.argb(195, 10, 15, 13)
                canvas.drawCircle(tipX, tipY, 10.5f * scale, cardBgPaint)
                canvas.drawCircle(tipX, tipY, 7.8f * scale, whitePaint)
            }
        }

        // 5. Map-Anchored Lollipop Billboard Pins with collision avoidance & active pin drawn on top
        val occupiedLabelRects = mutableListOf<RectF>()
        val pinMargin = 90f * scale

        fun isPinOnScreen(px: Float, py: Float): Boolean {
            return px in -pinMargin..(width + pinMargin) && py in -pinMargin..(height + pinMargin)
        }

        val startPt = points[0]
        projectGroundOrNull(startPt.lat, startPt.lon)?.let { (startX, startY) ->
            if (isPinOnScreen(startX, startY)) {
                val startDS = depthPinScale(startY)
                drawStartBannerPin(
                    canvas = canvas,
                    cx = startX,
                    cy = startY,
                    stemH = 54f * scale * startDS,
                    label = labels.start,
                    scale = scale * startDS,
                    occupiedRects = occupiedLabelRects,
                    viewW = width.toFloat(),
                    viewH = height.toFloat()
                )
            }
        }

        data class QueuedPin(
            val cx: Float,
            val cy: Float,
            val stemH: Float,
            val radius: Float,
            val iconType: PinIconType,
            val label: String?,
            val isVisited: Boolean,
            val isActive: Boolean,
            val pinScale: Float
        )

        val queuedPins = mutableListOf<QueuedPin>()
        if (stats.peakIndex >= 0) {
            projectGroundOrNull(stats.peakLat, stats.peakLon)?.let { (px, py) ->
                if (isPinOnScreen(px, py)) {
                    val ds = depthPinScale(py)
                    val peakVisited = sample.routeProgress >= peakProgress - 0.02f || closingOverviewWeight > 0.25f
                    queuedPins.add(
                        QueuedPin(
                            cx = px, cy = py,
                            stemH = 56f * scale * ds, radius = 23f * scale * ds,
                            iconType = PinIconType.PEAK,
                            label = "${stats.maxAltitudeM.toInt()} m",
                            isVisited = peakVisited,
                            isActive = sample.isAtPeak || sample.peakMilestoneAlpha > 0.2f,
                            pinScale = scale * ds
                        )
                    )
                }
            }
        }

        if (stats.maxSpeedKmh >= 15.0) {
            val spdPos = interpolateAlongTrack(points, dists, maxSpeedProgress, curve.segmentStarts)
            projectGroundOrNull(spdPos.lat, spdPos.lon)?.let { (sx, sy) ->
                if (isPinOnScreen(sx, sy)) {
                    val ds = depthPinScale(sy)
                    val spdVisited = sample.routeProgress >= maxSpeedProgress - 0.02f || closingOverviewWeight > 0.25f
                    queuedPins.add(
                        QueuedPin(
                            cx = sx, cy = sy,
                            stemH = 50f * scale * ds, radius = 21f * scale * ds,
                            iconType = PinIconType.ROCKET,
                            label = "${stats.maxSpeedKmh.roundToInt()} km/h",
                            isVisited = spdVisited,
                            isActive = sample.isAtMaxSpeed || sample.maxSpeedMilestoneAlpha > 0.2f,
                            pinScale = scale * ds
                        )
                    )
                }
            }
        }

        for (pin in photoPins) {
            val pinPos = interpolateAlongTrack(points, dists, pin.progress, curve.segmentStarts)
            projectGroundOrNull(pinPos.lat, pinPos.lon)?.let { (phX, phY) ->
                if (isPinOnScreen(phX, phY)) {
                    val ds = depthPinScale(phY)
                    val isVisited = sample.routeProgress >= pin.progress - 0.015f || closingOverviewWeight > 0.25f
                    val isActive = sample.activePhoto == pin
                    queuedPins.add(
                        QueuedPin(
                            cx = phX, cy = phY,
                            stemH = 48f * scale * ds, radius = 22f * scale * ds,
                            iconType = PinIconType.CAMERA,
                            label = null,
                            isVisited = isVisited,
                            isActive = isActive,
                            pinScale = scale * ds
                        )
                    )
                }
            }
        }

        // Draw inactive pins first, active milestone pin last (skip pins underneath an almost-opaque photo slide)
        if (sample.activePhotoAlpha < 0.65f) {
            queuedPins.sortedBy { if (it.isActive) 1 else 0 }.forEach { qp ->
                drawLollipopPin(
                    canvas = canvas,
                    cx = qp.cx,
                    cy = qp.cy,
                    stemH = qp.stemH,
                    radius = qp.radius,
                    iconType = qp.iconType,
                    label = qp.label,
                    isVisited = qp.isVisited,
                    isActive = qp.isActive,
                    scale = qp.pinScale,
                    occupiedRects = occupiedLabelRects,
                    viewW = width.toFloat(),
                    viewH = height.toFloat()
                )
            }
        }

        // Whisper-soft top shadow ONLY so HUD text pops without muddying the satellite map
        val topVignette = LinearGradient(
            0f, 0f, 0f, height * 0.11f,
            Color.argb(82, 8, 12, 10), Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = topVignette
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.11f, cardBgPaint)
        cardBgPaint.shader = null

        // Upright Compass badge in POV mode
        if (isPov && sample.openingTitleAlpha < 0.3f && sample.activePhotoAlpha < 0.25f) {
            drawCompassBadge(canvas, width - 82f * scale, 160f * scale, 28f * scale, -smoothBearing)
        }

        // Metric legend pill ONLY while actively tracing a metric-colored route (hidden during photos, title & closing overview)
        if (config.routeColorMode != RouteColorMode.SOLID &&
            sample.topBarAlpha > 0.05f &&
            sample.activePhotoAlpha < 0.1f &&
            sample.overviewRibbonAlpha < 0.05f
        ) {
            drawMetricLegend(
                canvas = canvas,
                scale = scale,
                left = 40f * scale,
                top = (HUD_TOP_Y + HUD_BAR_HEIGHT + 18f) * scale,
                mode = config.routeColorMode,
                minLabel = metricData.minLabel,
                maxLabel = metricData.maxLabel,
                alpha = sample.topBarAlpha * (1f - sample.activePhotoAlpha * 2f).coerceIn(0f, 1f)
            )
        }

        // 7. Cinematic Photo Stop / Slide
        if (sample.activePhoto != null && sample.activePhotoAlpha > 0.02f) {
            val bmp = photoBitmaps[sample.activePhoto.id]
            if (bmp != null && !bmp.isRecycled) {
                drawCinematicPhotoSlide(
                    canvas = canvas,
                    width = width,
                    height = height,
                    scale = scale,
                    bitmap = bmp,
                    alpha = sample.activePhotoAlpha,
                    badge = sample.activePhoto.noteText?.takeIf { it.isNotBlank() } ?: labels.photo,
                    kenBurnsProgress = sample.activePhotoProgress
                )
            } else if (!sample.activePhoto.noteText.isNullOrBlank()) {
                drawFieldNoteCard(
                    canvas = canvas,
                    width = width,
                    height = height,
                    scale = scale,
                    header = labels.fieldNote,
                    text = sample.activePhoto.noteText,
                    alpha = sample.activePhotoAlpha
                )
            }
        }

        // 8. Relive Opening Title Sequence (0:00 - 0:03)
        if (sample.openingTitleAlpha > 0.01f) {
            drawOpeningTitleCard(
                canvas = canvas,
                width = width,
                height = height,
                scale = scale,
                title = title,
                activityProfile = activityProfile,
                stats = stats,
                alpha = sample.openingTitleAlpha
            )
        }

        // 9. Relive Compact Top-Left Frosted Elevation Silhouette Strip
        if (sample.topBarAlpha > 0.01f) {
            drawTopElevationStrip(
                canvas = canvas,
                width = width,
                scale = scale,
                points = points,
                cumDistances = dists,
                segmentStarts = curve.segmentStarts,
                stats = stats,
                photoPins = photoPins,
                peakProgress = peakProgress,
                curDistM = curDist,
                curEleM = curEle,
                progress = sample.routeProgress,
                alpha = sample.topBarAlpha
            )
        }

        // 10. Unobstructed Full-Track 3D Overview Top Stats Ribbon (plays BEFORE summary card!)
        if (sample.overviewRibbonAlpha > 0.02f) {
            drawTopStatsRibbon(
                canvas = canvas,
                width = width,
                scale = scale,
                stats = stats,
                alpha = sample.overviewRibbonAlpha,
                labels = labels
            )
        }

        // 11. Relive Milestone Callout Pills (Bottom-Left) — only show max speed when meaningful (>= 15 km/h)
        if (sample.peakMilestoneAlpha > 0.02f && sample.activePhotoAlpha < 0.2f) {
            drawMilestoneCallout(
                canvas = canvas,
                scale = scale,
                x = 44f * scale,
                y = height - 88f * scale,
                iconType = PinIconType.PEAK,
                text = "${stats.maxAltitudeM.toInt()} m • ${labels.summit}",
                alpha = sample.peakMilestoneAlpha
            )
        } else if (sample.maxSpeedMilestoneAlpha > 0.02f && stats.maxSpeedKmh >= 15.0 && sample.activePhotoAlpha < 0.2f) {
            drawMilestoneCallout(
                canvas = canvas,
                scale = scale,
                x = 44f * scale,
                y = height - 88f * scale,
                iconType = PinIconType.ROCKET,
                text = String.format(Locale.US, "%.1f km/h • %s", stats.maxSpeedKmh, labels.maxSpeed),
                alpha = sample.maxSpeedMilestoneAlpha
            )
        }
    }

    /**
     * Standing 3D cyan/teal start ribbon anchored on the terrain (Relive-style opening marker).
     */
    private fun drawStartBannerPin(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        stemH: Float,
        label: String,
        scale: Float,
        occupiedRects: MutableList<RectF>,
        viewW: Float,
        viewH: Float
    ) {
        // Ground contact shadow
        cardBgPaint.color = Color.argb(110, 0, 0, 0)
        canvas.drawOval(
            RectF(cx - 20f * scale, cy - 8f * scale, cx + 20f * scale, cy + 8f * scale),
            cardBgPaint
        )
        // Standing pole + cyan flag clamped below top HUD bar so it never gets cut off
        val minBannerTop = 140f * scale
        labelPaint.textSize = 26f * scale
        labelPaint.textAlign = Paint.Align.LEFT
        val upper = label.uppercase(Locale.getDefault())
        val bannerW = labelPaint.measureText(upper) + 40f * scale
        val bannerH = 42f * scale
        val rawLeft = cx.coerceIn(14f * scale, (viewW - bannerW - 14f * scale).coerceAtLeast(14f * scale))
        val top = (cy - stemH - 42f * scale).coerceIn(minBannerTop, (viewH - bannerH - 18f * scale).coerceAtLeast(minBannerTop))

        val polePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 4.5f * scale
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#E6F7FF")
        }
        canvas.drawLine(cx, cy, cx, top + bannerH, polePaint)
        val flagPath = Path().apply {
            moveTo(rawLeft, top)
            lineTo(rawLeft + bannerW, top)
            lineTo(rawLeft + bannerW - 11f * scale, top + bannerH * 0.5f)
            lineTo(rawLeft + bannerW, top + bannerH)
            lineTo(rawLeft, top + bannerH)
            close()
        }
        val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.6f * scale
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(215, 6, 20, 24)
        }
        cardBgPaint.color = Color.parseColor("#00BCD4")
        canvas.drawPath(flagPath, cardBgPaint)
        canvas.drawPath(flagPath, outlinePaint)
        labelPaint.color = Color.parseColor("#061B20")
        val fm = labelPaint.fontMetrics
        val baseline = top + bannerH * 0.5f - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(upper, rawLeft + 14f * scale, baseline, labelPaint)
        // Reserve banner rect AND pole corridor so nearby peak/photo pins dodge cleanly to the side
        occupiedRects.add(RectF(rawLeft - 8f * scale, top - 8f * scale, rawLeft + bannerW + 8f * scale, top + bannerH + 8f * scale))
        occupiedRects.add(RectF(cx - 24f * scale, top, cx + 24f * scale, cy + 12f * scale))
        // Base anchor dot
        canvas.drawCircle(cx, cy, 8f * scale, whitePaint)
        cardBgPaint.color = Color.parseColor("#00BCD4")
        canvas.drawCircle(cx, cy, 5f * scale, cardBgPaint)
    }

    /**
     * 3D standing billboard lollipop pin rising from map anchor with an upright circular badge
     * and diagonal collision avoidance so nearby markers (e.g. PARTENZA + Vetta) never overlap.
     */
    private fun drawLollipopPin(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        stemH: Float,
        radius: Float,
        iconType: PinIconType,
        label: String?,
        isVisited: Boolean,
        isActive: Boolean,
        scale: Float,
        occupiedRects: MutableList<RectF>,
        viewW: Float,
        viewH: Float
    ) {
        // Ground contact dot shadow
        cardBgPaint.color = Color.argb(95, 0, 0, 0)
        canvas.drawOval(
            RectF(cx - radius * 0.65f, cy - radius * 0.28f, cx + radius * 0.65f, cy + radius * 0.28f),
            cardBgPaint
        )

        val badgeScale = if (isActive) 1.32f else 1.0f
        val r = radius * badgeScale
        val minY = 148f * scale + r
        val maxY = (viewH - r - 20f * scale).coerceAtLeast(minY)
        var bx = cx.coerceIn(r + 12f * scale, (viewW - r - 12f * scale).coerceAtLeast(r + 12f * scale))
        var by = (cy - stemH - r * 0.15f).coerceIn(minY, maxY)

        // Try vertical nudge first, then clean diagonal left/right escape if still colliding with PARTENZA/other pins
        val candidates = listOf(
            bx to by,
            bx to (by - r * 2.5f),
            (bx - r * 3.1f) to (by - r * 0.4f),
            (bx + r * 3.1f) to (by - r * 0.4f),
            (bx - r * 3.6f) to (by - r * 2.2f),
            (bx + r * 3.6f) to (by - r * 2.2f)
        )
        for ((tx, ty) in candidates) {
            val clampedX = tx.coerceIn(r + 14f * scale, (viewW - r - 14f * scale).coerceAtLeast(r + 14f * scale))
            val clampedY = ty.coerceIn(minY, maxY)
            val testRect = RectF(clampedX - r - 4f * scale, clampedY - r - 4f * scale, clampedX + r + 4f * scale, clampedY + r + 4f * scale)
            if (occupiedRects.none { RectF.intersects(it, testRect) }) {
                bx = clampedX
                by = clampedY
                break
            }
        }

        // Crisp leader stem from exact map anchor up to separated badge
        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = (if (isActive) 4.0f else 2.8f) * scale
            strokeCap = Paint.Cap.ROUND
            color = if (isVisited) Color.parseColor("#FFDD00") else Color.argb(215, 240, 245, 242)
        }
        canvas.drawLine(cx, cy, bx, by, stemPaint)
        canvas.drawCircle(cx, cy, 4.5f * scale, whitePaint)
        occupiedRects.add(RectF(bx - r - 4f * scale, by - r - 4f * scale, bx + r + 4f * scale, by + r + 4f * scale))

        // Active outer halo
        if (isActive) {
            cardBgPaint.color = Color.argb(95, 255, 221, 0)
            canvas.drawCircle(bx, by, r * 1.55f, cardBgPaint)
        }

        // Badge body
        if (isVisited) {
            cardBgPaint.color = Color.parseColor("#FFDD00")
            canvas.drawCircle(bx, by, r, cardBgPaint)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.8f * scale
                color = Color.parseColor("#0D1310")
            }
            canvas.drawCircle(bx, by, r, border)
            drawPinIcon(canvas, bx, by, r * 0.54f, Color.parseColor("#0D1310"), iconType, scale)
        } else {
            cardBgPaint.color = Color.argb(235, 16, 24, 20)
            canvas.drawCircle(bx, by, r, cardBgPaint)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.6f * scale
                color = Color.argb(215, 235, 242, 238)
            }
            canvas.drawCircle(bx, by, r, border)
            drawPinIcon(canvas, bx, by, r * 0.54f, Color.WHITE, iconType, scale)
        }

        // High-contrast bold sans-serif label pill with overlap avoidance
        if (label != null && (isActive || isVisited)) {
            labelPaint.textSize = 25f * scale
            labelPaint.textAlign = Paint.Align.CENTER
            val tw = labelPaint.measureText(label)
            val pillW = tw + 28f * scale
            val pillH = 38f * scale
            val clampedLeft = (bx - pillW / 2f).coerceIn(10f * scale, (viewW - pillW - 10f * scale).coerceAtLeast(10f * scale))
            val baseBottom = (by - r - 8f * scale).coerceIn(pillH + 140f * scale, (viewH - 12f * scale).coerceAtLeast(pillH + 140f * scale))
            var pillRect = RectF(clampedLeft, baseBottom - pillH, clampedLeft + pillW, baseBottom)
            if (occupiedRects.any { RectF.intersects(it, pillRect) }) {
                val nudged = RectF(pillRect.left, pillRect.top - pillH - 6f * scale, pillRect.right, pillRect.bottom - pillH - 6f * scale)
                if (nudged.top >= 136f * scale && occupiedRects.none { RectF.intersects(it, nudged) }) {
                    pillRect = nudged
                } else if (!isActive) {
                    return
                }
            }
            // Drop shadow
            cardBgPaint.color = Color.argb(145, 0, 0, 0)
            canvas.drawRoundRect(
                RectF(pillRect.left, pillRect.top + 3f * scale, pillRect.right, pillRect.bottom + 3f * scale),
                12f * scale, 12f * scale, cardBgPaint
            )
            // Solid pill fill + dark/gold border
            cardBgPaint.color = Color.argb(245, 14, 21, 18)
            canvas.drawRoundRect(pillRect, 12f * scale, 12f * scale, cardBgPaint)
            val pillBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.5f * scale
                color = if (isActive) Color.parseColor("#FFDD00") else Color.argb(210, 255, 221, 0)
            }
            canvas.drawRoundRect(pillRect, 12f * scale, 12f * scale, pillBorder)
            labelPaint.color = Color.parseColor("#FFDD00")
            val fm = labelPaint.fontMetrics
            val baseline = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(label, pillRect.centerX(), baseline, labelPaint)
            occupiedRects.add(RectF(pillRect.left - 4f * scale, pillRect.top - 4f * scale, pillRect.right + 4f * scale, pillRect.bottom + 4f * scale))
        }
    }

    private fun drawPinIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        sz: Float,
        color: Int,
        type: PinIconType,
        scale: Float
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }
        when (type) {
            PinIconType.START -> {
                // Pennant start flag
                val pole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    strokeWidth = 2f * scale
                    strokeCap = Paint.Cap.ROUND
                }
                canvas.drawLine(cx - sz * 0.5f, cy + sz * 0.85f, cx - sz * 0.5f, cy - sz * 0.85f, pole)
                val flag = Path().apply {
                    moveTo(cx - sz * 0.5f, cy - sz * 0.85f)
                    lineTo(cx + sz * 0.75f, cy - sz * 0.35f)
                    lineTo(cx - sz * 0.5f, cy + sz * 0.15f)
                    close()
                }
                canvas.drawPath(flag, paint)
            }
            PinIconType.CAMERA -> {
                // Camera body & lens
                val r = RectF(cx - sz * 0.8f, cy - sz * 0.45f, cx + sz * 0.8f, cy + sz * 0.7f)
                canvas.drawRoundRect(r, 4f * scale, 4f * scale, paint)
                val topBump = RectF(cx - sz * 0.35f, cy - sz * 0.75f, cx + sz * 0.15f, cy - sz * 0.45f)
                canvas.drawRoundRect(topBump, 2f * scale, 2f * scale, paint)
                val lensCutout = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = if (color == Color.WHITE) Color.parseColor("#141F1B") else Color.parseColor("#FFDD00")
                    style = Paint.Style.FILL
                }
                canvas.drawCircle(cx, cy + sz * 0.12f, sz * 0.34f, lensCutout)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.8f * scale
                canvas.drawCircle(cx, cy + sz * 0.12f, sz * 0.34f, paint)
            }
            PinIconType.PEAK -> {
                // Mountain triangle
                val m = Path().apply {
                    moveTo(cx, cy - sz * 0.85f)
                    lineTo(cx + sz * 0.9f, cy + sz * 0.75f)
                    lineTo(cx - sz * 0.9f, cy + sz * 0.75f)
                    close()
                }
                canvas.drawPath(m, paint)
            }
            PinIconType.ROCKET -> {
                // Rocket
                val rk = Path().apply {
                    moveTo(cx, cy - sz * 0.9f)
                    lineTo(cx + sz * 0.45f, cy + sz * 0.2f)
                    lineTo(cx + sz * 0.75f, cy + sz * 0.75f)
                    lineTo(cx + sz * 0.3f, cy + sz * 0.55f)
                    lineTo(cx, cy + sz * 0.75f)
                    lineTo(cx - sz * 0.3f, cy + sz * 0.55f)
                    lineTo(cx - sz * 0.75f, cy + sz * 0.75f)
                    lineTo(cx - sz * 0.45f, cy + sz * 0.2f)
                    close()
                }
                canvas.drawPath(rk, paint)
            }
            PinIconType.HIKER -> {
                // Compass / Hiker needle
                canvas.drawCircle(cx, cy - sz * 0.5f, sz * 0.35f, paint)
                val body = Path().apply {
                    moveTo(cx - sz * 0.5f, cy + sz * 0.85f)
                    lineTo(cx, cy - sz * 0.1f)
                    lineTo(cx + sz * 0.5f, cy + sz * 0.85f)
                    close()
                }
                canvas.drawPath(body, paint)
            }
        }
    }

    /**
     * Authentic Relive Opening Title Sequence (0:00 - 0:03).
     * Bold white uppercase track title positioned bottom-left with a vibrant yellow subtitle pill beneath.
     */
    private fun drawOpeningTitleCard(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        title: String,
        activityProfile: String,
        stats: TrackStats,
        alpha: Float
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        // Clean bottom gradient scrim ONLY behind opening title (keeps upper map bright!)
        val scrim = LinearGradient(
            0f, height * 0.62f, 0f, height.toFloat(),
            Color.TRANSPARENT,
            Color.argb((alpha * 175).roundToInt(), 10, 14, 12),
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = scrim
        canvas.drawRect(0f, height * 0.62f, width.toFloat(), height.toFloat(), cardBgPaint)
        cardBgPaint.shader = null

        val leftX = 52f * scale
        val slideY = (1f - alpha) * 26f * scale
        val prettyTitle = title.replace('_', ' ').replace(Regex("\\s+"), " ").trim()
        val upperTitle = (if (prettyTitle.length > 38) prettyTitle.take(37) + "…" else prettyTitle)
            .uppercase(Locale.getDefault())

        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.LEFT
        val titleSize = (if (upperTitle.length > 20) 44f else 54f) * scale
        textPaint.textSize = titleSize
        val maxTitleW = width - leftX * 2f
        val titleLines = mutableListOf<String>()
        var curLine = ""
        for (word in upperTitle.split(" ")) {
            val cand = if (curLine.isEmpty()) word else "$curLine $word"
            if (textPaint.measureText(cand) <= maxTitleW || curLine.isEmpty()) {
                curLine = cand
            } else {
                titleLines.add(curLine)
                curLine = word
                if (titleLines.size == 1 && curLine.length > 20) break
            }
        }
        if (curLine.isNotEmpty() && titleLines.size < 2) titleLines.add(curLine)

        val lineH = titleSize * 1.12f
        val firstLineY = height - 148f * scale - (titleLines.size - 1) * lineH + slideY
        titleLines.forEachIndexed { idx, ln ->
            val ly = firstLineY + idx * lineH
            textPaint.color = Color.argb((alpha * 165).roundToInt(), 0, 0, 0)
            canvas.drawText(ln, leftX + 3f * scale, ly + 4f * scale, textPaint)
            textPaint.color = Color.argb(aInt, 255, 255, 255)
            canvas.drawText(ln, leftX, ly, textPaint)
        }
        val lastLineY = firstLineY + (titleLines.size - 1) * lineH

        // Bright yellow pill directly beneath title (Relive signature!)
        monoPaint.textSize = 22f * scale
        monoPaint.textAlign = Paint.Align.LEFT
        val subText = "${activityProfile.uppercase(Locale.getDefault())}  •  ${GeoUtils.formatDistance(stats.distanceMeters)}"
        val tw = monoPaint.measureText(subText)
        val pillW = tw + 36f * scale
        val pillH = 42f * scale
        val pillTop = lastLineY + 24f * scale
        val pillRect = RectF(leftX, pillTop, leftX + pillW, pillTop + pillH)

        cardBgPaint.color = Color.argb((alpha * 245).roundToInt(), 255, 221, 0)
        canvas.drawRoundRect(pillRect, 12f * scale, 12f * scale, cardBgPaint)

        monoPaint.color = Color.argb(aInt, 18, 24, 21)
        canvas.drawText(subText, pillRect.left + 18f * scale, pillRect.centerY() + 8f * scale, monoPaint)
    }

    /**
     * Sleek Top-Bar Elevation Strip (Relive signature top layout).
     * Houses mountain elevation silhouette, traveling glowing dot, photo/summit icons, and live distance/altitude.
     * Completely frees the bottom canvas so the 3D moving route cursor is NEVER obscured!
     */
    private fun drawTopElevationStrip(
        canvas: Canvas,
        width: Int,
        scale: Float,
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray,
        segmentStarts: IntArray,
        stats: TrackStats,
        photoPins: List<PhotoPinItem>,
        peakProgress: Float,
        curDistM: Double,
        curEleM: Double,
        progress: Float,
        alpha: Float
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        val topY = HUD_TOP_Y * scale
        val height = HUD_BAR_HEIGHT * scale
        val barW = min(width - 64f * scale, 1016f * scale)
        val padX = (width - barW) / 2f
        val rect = RectF(padX, topY, padX + barW, topY + height)

        // Unified mid-tone translucent glass capsule (matches closing stats ribbon & metric legend)
        drawHudGlassSurface(canvas, rect, 20f * scale, 1.6f * scale, alpha)

        // Left Cairn brand badge (matches refreshed launcher icon: stacked pebbles + GPS arrow on dark pine #1E3E29)
        val badgeCx = rect.left + 36f * scale
        val badgeCy = rect.centerY()
        val badgeR = 21f * scale
        cardBgPaint.color = Color.argb((alpha * 246).roundToInt(), 30, 62, 41)
        canvas.drawCircle(badgeCx, badgeCy, badgeR, cardBgPaint)

        canvas.save()
        val badgeClip = Path().apply { addCircle(badgeCx, badgeCy, badgeR - 1f * scale, Path.Direction.CW) }
        canvas.clipPath(badgeClip)

        val terracottaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(aInt, 217, 91, 38) // #D95B26
        }
        val creamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(aInt, 243, 237, 224) // #F3EDE0
        }

        // Subtle curved ground swish beneath the bottom stone
        val swishCream = Path().apply {
            moveTo(badgeCx - 13.5f * scale, badgeCy + 12.2f * scale)
            cubicTo(
                badgeCx - 5f * scale, badgeCy + 8.8f * scale,
                badgeCx + 3f * scale, badgeCy + 14.0f * scale,
                badgeCx + 13.5f * scale, badgeCy + 10.6f * scale
            )
            cubicTo(
                badgeCx + 3.5f * scale, badgeCy + 15.8f * scale,
                badgeCx - 5f * scale, badgeCy + 10.6f * scale,
                badgeCx - 13.5f * scale, badgeCy + 12.2f * scale
            )
            close()
        }
        canvas.drawPath(swishCream, creamPaint)

        // Bottom wide smooth terracotta pebble
        val bottomStone = RectF(
            badgeCx - 9.8f * scale, badgeCy + 4.0f * scale,
            badgeCx + 9.8f * scale, badgeCy + 11.4f * scale
        )
        canvas.drawOval(bottomStone, terracottaPaint)

        // Middle smooth cream pebble (slightly tilted)
        canvas.save()
        canvas.rotate(-5f, badgeCx, badgeCy + 0.6f * scale)
        val midStone = RectF(
            badgeCx - 7.8f * scale, badgeCy - 2.6f * scale,
            badgeCx + 7.8f * scale, badgeCy + 3.8f * scale
        )
        canvas.drawOval(midStone, creamPaint)
        canvas.restore()

        // Top GPS navigation arrow (terracotta body + cream left facet)
        val arrowOuter = Path().apply {
            moveTo(badgeCx, badgeCy - 14.2f * scale)
            lineTo(badgeCx + 6.4f * scale, badgeCy - 2.2f * scale)
            lineTo(badgeCx, badgeCy - 4.7f * scale)
            lineTo(badgeCx - 6.4f * scale, badgeCy - 2.2f * scale)
            close()
        }
        val arrowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 1.6f * scale
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(aInt, 217, 91, 38)
        }
        canvas.drawPath(arrowOuter, arrowStroke)

        val arrowLeftFacet = Path().apply {
            moveTo(badgeCx - 0.3f * scale, badgeCy - 11.6f * scale)
            lineTo(badgeCx - 0.3f * scale, badgeCy - 5.9f * scale)
            lineTo(badgeCx - 4.2f * scale, badgeCy - 4.0f * scale)
            close()
        }
        canvas.drawPath(arrowLeftFacet, creamPaint)
        canvas.restore()

        val badgeRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * scale
            color = Color.argb((alpha * 140).roundToInt(), 243, 237, 224)
        }
        canvas.drawCircle(badgeCx, badgeCy, badgeR, badgeRing)

        // Center Elevation Silhouette Sparkline (distance-proportional X + min/max bucket peak preservation)
        val graphLeft = rect.left + 74f * scale
        val graphRight = rect.right - 210f * scale
        val graphTop = topY + 14f * scale
        val graphBottom = topY + height - 14f * scale
        val graphW = (graphRight - graphLeft).coerceAtLeast(1f)
        val graphH = (graphBottom - graphTop).coerceAtLeast(1f)
        val eleSpan = max(stats.maxAltitudeM - stats.minAltitudeM, 20.0)
        val maxBuckets = (graphW / (2.5f * scale)).roundToInt().coerceIn(48, 320)
        val profile = GeoUtils.bucketElevationProfile(points, cumDistances, maxBuckets)

        val fullPath = Path()
        val activePath = Path()
        val filledPath = Path()
        val dotFy = ((curEleM - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
        val dotX = graphLeft + progress * graphW
        val dotY = graphBottom - dotFy * graphH
        var hasActivePoint = false

        profile.forEachIndexed { idx, samplePt ->
            val fy = ((samplePt.ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
            val px = graphLeft + samplePt.xFrac * graphW
            val py = graphBottom - fy * graphH
            if (idx == 0) {
                fullPath.moveTo(px, py)
                activePath.moveTo(px, py)
                filledPath.moveTo(px, graphBottom)
                filledPath.lineTo(px, py)
                hasActivePoint = true
            } else {
                fullPath.lineTo(px, py)
                filledPath.lineTo(px, py)
                if (samplePt.xFrac <= progress) {
                    activePath.lineTo(px, py)
                }
            }
        }
        if (hasActivePoint) {
            activePath.lineTo(dotX, dotY)
        }
        filledPath.lineTo(graphRight, graphBottom)
        filledPath.close()

        // Soft gradient fill under silhouette
        val grad = LinearGradient(
            0f, graphTop, 0f, graphBottom,
            Color.argb((alpha * 70).roundToInt(), 255, 255, 255),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = grad
        canvas.drawPath(filledPath, cardBgPaint)
        cardBgPaint.shader = null

        // Full silhouette line in silver
        val pFull = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * scale
            color = Color.argb((alpha * 120).roundToInt(), 220, 230, 225)
        }
        canvas.drawPath(fullPath, pFull)

        // Active path in bright yellow
        val pAct = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f * scale
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(aInt, 255, 221, 0)
        }
        canvas.drawPath(activePath, pAct)

        // Mini milestone markers on sparkline (photo pins & summit) at exact interpolated distance/elevation
        for (pin in photoPins) {
            val pinPos = interpolateAlongTrack(points, cumDistances, pin.progress, segmentStarts)
            val pinX = graphLeft + pin.progress.coerceIn(0f, 1f) * graphW
            val pinFy = ((pinPos.ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
            val pinY = graphBottom - pinFy * graphH
            val isPassed = progress >= pin.progress
            cardBgPaint.color = if (isPassed) Color.parseColor("#FFDD00") else Color.WHITE
            canvas.drawCircle(pinX, pinY, 3.5f * scale, cardBgPaint)
        }

        if (stats.peakIndex >= 0) {
            val peakX = graphLeft + peakProgress * graphW
            cardBgPaint.color = Color.parseColor("#FFDD00")
            canvas.drawCircle(peakX, graphTop + 2f * scale, 4f * scale, cardBgPaint)
        }

        // Live traveling marker dot
        cardBgPaint.color = Color.argb((alpha * 90).roundToInt(), 255, 221, 0)
        canvas.drawCircle(dotX, dotY, 9f * scale, cardBgPaint)
        canvas.drawCircle(dotX, dotY, 5f * scale, whitePaint)
        cardBgPaint.color = Color.argb(aInt, 255, 221, 0)
        canvas.drawCircle(dotX, dotY, 3f * scale, cardBgPaint)

        // Right Telemetry Block
        labelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.textSize = 26f * scale
        labelPaint.color = Color.argb(aInt, 245, 248, 246)
        canvas.drawText(GeoUtils.formatDistance(curDistM), rect.right - 22f * scale, topY + 34f * scale, labelPaint)

        labelPaint.textSize = 22f * scale
        labelPaint.color = Color.argb(aInt, 255, 221, 0)
        canvas.drawText("${curEleM.toInt()} m", rect.right - 22f * scale, topY + 64f * scale, labelPaint)
    }

    /**
     * Relive Closing Top Stats Ribbon (0:31 - 0:37 Overview Loop).
     * 4 stats side by side: Distance, Duration, Elev. Gain, Avg Speed.
     */
    private fun drawTopStatsRibbon(
        canvas: Canvas,
        width: Int,
        scale: Float,
        stats: TrackStats,
        alpha: Float,
        labels: VideoLabels
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        val topY = HUD_TOP_Y * scale
        val height = HUD_BAR_HEIGHT * scale
        val barW = min(width - 64f * scale, 1016f * scale)
        val padX = (width - barW) / 2f
        val rect = RectF(padX, topY, padX + barW, topY + height)

        // Exact same mid-tone translucent glass capsule as the top elevation strip
        drawHudGlassSurface(canvas, rect, 20f * scale, 1.6f * scale, alpha)

        val colW = rect.width() / 4f
        val statY = topY + 56f * scale

        drawStatColumn(canvas, rect.left + colW * 0.5f, statY, scale * 0.78f, labels.distance, GeoUtils.formatDistance(stats.distanceMeters), Color.WHITE, aInt)
        drawStatColumn(canvas, rect.left + colW * 1.5f, statY, scale * 0.78f, labels.time, GeoUtils.formatDuration(stats.durationMs), Color.parseColor("#E6F4F0"), aInt)
        drawStatColumn(canvas, rect.left + colW * 2.5f, statY, scale * 0.78f, labels.gain, "+${stats.elevationGainM.toInt()} m", Color.parseColor("#FFD600"), aInt)
        drawStatColumn(canvas, rect.left + colW * 3.5f, statY, scale * 0.78f, labels.avgSpeed, String.format(Locale.US, "%.1f km/h", stats.avgSpeedKmh), Color.WHITE, aInt)
    }

    /**
     * Sliding yellow pill callout at bottom-left corner for Summit & Max Speed milestones.
     */
    private fun drawMilestoneCallout(
        canvas: Canvas,
        scale: Float,
        x: Float,
        y: Float,
        iconType: PinIconType,
        text: String,
        alpha: Float
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        labelPaint.textSize = 26f * scale
        labelPaint.textAlign = Paint.Align.LEFT
        val tw = labelPaint.measureText(text)
        val pillW = tw + 78f * scale
        val pillH = 54f * scale
        val slideX = x + (1f - alpha) * -60f * scale
        val pillRect = RectF(slideX, y - 8f * scale, slideX + pillW, y - 8f * scale + pillH)

        // Yellow Relive pill body + crisp dark outline
        cardBgPaint.color = Color.argb((alpha * 245).roundToInt(), 255, 221, 0)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, cardBgPaint)
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * scale
            color = Color.argb((alpha * 220).roundToInt(), 12, 18, 15)
        }
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, outline)

        // Icon inside pill
        val iconCx = slideX + 28f * scale
        val iconCy = pillRect.centerY()
        drawPinIcon(canvas, iconCx, iconCy, 11f * scale, Color.parseColor("#121815"), iconType, scale)

        // Text
        labelPaint.color = Color.argb(aInt, 14, 20, 17)
        val fm = labelPaint.fontMetrics
        val baseline = pillRect.centerY() - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(text, slideX + 52f * scale, baseline, labelPaint)
    }

    /**
     * Full-screen cinematic photo slide with camera pill badge.
     */
    private fun drawCinematicPhotoSlide(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        bitmap: Bitmap,
        alpha: Float,
        badge: String,
        kenBurnsProgress: Float = alpha
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)

        // Clean subtle backdrop + gentle Ken Burns push-in inside the photo card
        cardBgPaint.color = Color.argb((alpha * 168).roundToInt(), 8, 12, 11)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), cardBgPaint)

        val maxW = width * 0.92f
        val maxH = height * 0.72f
        val bmpAspect = bitmap.width.toFloat() / bitmap.height.toFloat().coerceAtLeast(1f)
        var cardW = maxW
        var cardH = cardW / bmpAspect
        if (cardH > maxH) {
            cardH = maxH
            cardW = cardH * bmpAspect
        }
        val left = (width - cardW) / 2f
        val top = (height - cardH) / 2f + (1f - alpha) * 18f * scale
        val imgRect = RectF(left, top, left + cardW, top + cardH)

        canvas.save()
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((alpha * 115).roundToInt(), 0, 0, 0)
        }
        val shadowRect = RectF(imgRect.left + 4f * scale, imgRect.top + 8f * scale, imgRect.right + 4f * scale, imgRect.bottom + 12f * scale)
        canvas.drawRoundRect(shadowRect, 18f * scale, 18f * scale, shadowPaint)

        val clipPath = Path().apply { addRoundRect(imgRect, 16f * scale, 16f * scale, Path.Direction.CW) }
        canvas.clipPath(clipPath)
        val zoomK = 1f + kenBurnsProgress.coerceIn(0f, 1f) * 0.045f
        val drawW = cardW * zoomK
        val drawH = cardH * zoomK
        val zoomDst = RectF(
            imgRect.centerX() - drawW / 2f,
            imgRect.centerY() - drawH / 2f,
            imgRect.centerX() + drawW / 2f,
            imgRect.centerY() + drawH / 2f
        )
        val srcRect = Rect(0, 0, bitmap.width, bitmap.height)
        val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { this.alpha = aInt }
        canvas.drawBitmap(bitmap, srcRect, zoomDst, imgPaint)

        // Subtle crisp border around photo
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * scale
            color = Color.argb((alpha * 220).roundToInt(), 255, 255, 255)
        }
        canvas.drawRoundRect(imgRect, 16f * scale, 16f * scale, border)

        // Bottom-left camera badge inside photo
        monoPaint.textSize = 20f * scale
        val cleanBadge = if (badge.length > 24) badge.take(23) + "…" else badge
        val tw = monoPaint.measureText(cleanBadge)
        val badgeW = tw + 52f * scale
        val badgeH = 38f * scale
        val badgeRect = RectF(imgRect.left + 16f * scale, imgRect.bottom - badgeH - 16f * scale, imgRect.left + 16f * scale + badgeW, imgRect.bottom - 16f * scale)
        cardBgPaint.color = Color.argb((alpha * 205).roundToInt(), 14, 20, 18)
        canvas.drawRoundRect(badgeRect, 10f * scale, 10f * scale, cardBgPaint)

        drawPinIcon(canvas, badgeRect.left + 20f * scale, badgeRect.centerY(), 8f * scale, Color.parseColor("#FFDD00"), PinIconType.CAMERA, scale)
        monoPaint.color = Color.argb(aInt, 245, 248, 246)
        monoPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(cleanBadge, badgeRect.left + 36f * scale, badgeRect.centerY() + 7f * scale, monoPaint)

        canvas.restore()
    }

    private fun drawCompassBadge(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        northAngleDeg: Float
    ) {
        cardBgPaint.color = Color.argb(215, 18, 26, 22)
        canvas.drawCircle(cx, cy, radius, cardBgPaint)
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = radius * 0.08f
            color = Color.argb(140, 88, 114, 102)
        }
        canvas.drawCircle(cx, cy, radius, border)
        canvas.save()
        canvas.rotate(northAngleDeg, cx, cy)
        val northNeedle = Path().apply {
            moveTo(cx, cy - radius * 0.72f)
            lineTo(cx + radius * 0.22f, cy + radius * 0.05f)
            lineTo(cx - radius * 0.22f, cy + radius * 0.05f)
            close()
        }
        cardBgPaint.color = Color.parseColor("#FF6B2C")
        canvas.drawPath(northNeedle, cardBgPaint)
        val southNeedle = Path().apply {
            moveTo(cx, cy + radius * 0.72f)
            lineTo(cx + radius * 0.22f, cy + radius * 0.05f)
            lineTo(cx - radius * 0.22f, cy + radius * 0.05f)
            close()
        }
        cardBgPaint.color = Color.argb(180, 220, 232, 226)
        canvas.drawPath(southNeedle, cardBgPaint)
        canvas.restore()
    }

    private fun drawGrid(
        canvas: Canvas,
        width: Int,
        height: Int,
        leftWorldPx: Float,
        topWorldPx: Float,
        tileSizePx: Float,
        pad: Float
    ) {
        val gridPaint = Paint().apply {
            color = Color.parseColor("#24352F")
            strokeWidth = 1.5f
        }
        val extra = pad * 0.35f
        var x = -(leftWorldPx % tileSizePx) - extra
        while (x < width + extra) {
            canvas.drawLine(x, -extra, x, height + extra, gridPaint)
            x += tileSizePx
        }
        var y = -(topWorldPx % tileSizePx) - extra
        while (y < height + extra) {
            canvas.drawLine(-extra, y, width + extra, y, gridPaint)
            y += tileSizePx
        }
    }

    private fun drawTilesWithFallback(
        canvas: Canvas,
        width: Int,
        height: Int,
        tileZoom: Int,
        leftWorldPx: Float,
        topWorldPx: Float,
        tileSizePx: Float,
        tiles: Map<String, Bitmap>,
        drawRadius: Float,
        pivotX: Float,
        pivotY: Float,
        paint: Paint
    ) {
        val numTiles = 1 shl tileZoom
        val minWorldX = if (drawRadius > 0f) leftWorldPx + pivotX - drawRadius else leftWorldPx
        val maxWorldX = if (drawRadius > 0f) leftWorldPx + pivotX + drawRadius else leftWorldPx + width
        val minWorldY = if (drawRadius > 0f) topWorldPx + pivotY - drawRadius else topWorldPx
        val maxWorldY = if (drawRadius > 0f) topWorldPx + pivotY + drawRadius else topWorldPx + height

        val minX = kotlin.math.floor(minWorldX / tileSizePx).toInt().coerceIn(0, numTiles - 1)
        val maxX = kotlin.math.floor(maxWorldX / tileSizePx).toInt().coerceIn(0, numTiles - 1)
        val minY = kotlin.math.floor(minWorldY / tileSizePx).toInt().coerceIn(0, numTiles - 1)
        val maxY = kotlin.math.floor(maxWorldY / tileSizePx).toInt().coerceIn(0, numTiles - 1)
        val dst = RectF()
        val src = Rect()
        for (x in minX..maxX) {
            for (y in minY..maxY) {
                val l = x * tileSizePx - leftWorldPx
                val t = y * tileSizePx - topWorldPx
                dst.set(l - 0.5f, t - 0.5f, l + tileSizePx + 1.5f, t + tileSizePx + 1.5f)

                val exact = tiles["$tileZoom/$x/$y"]
                if (exact != null && !exact.isRecycled) {
                    canvas.drawBitmap(exact, null, dst, paint)
                } else {
                    var found = false
                    var curZ = tileZoom - 1
                    var curX = x / 2
                    var curY = y / 2
                    var levelsUp = 1
                    while (curZ >= 1 && levelsUp <= 6 && !found) {
                        val ancestor = tiles["$curZ/$curX/$curY"]
                        if (ancestor != null && !ancestor.isRecycled) {
                            val divisor = 1 shl levelsUp
                            val subW = ancestor.width / divisor
                            val subH = ancestor.height / divisor
                            val subX = (x % divisor) * subW
                            val subY = (y % divisor) * subH
                            src.set(subX, subY, (subX + subW).coerceAtMost(ancestor.width), (subY + subH).coerceAtMost(ancestor.height))
                            canvas.drawBitmap(ancestor, src, dst, paint)
                            found = true
                        } else {
                            curZ -= 1
                            curX /= 2
                            curY /= 2
                            levelsUp += 1
                        }
                    }
                }
            }
        }
    }


    private fun drawFieldNoteCard(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        header: String,
        text: String,
        alpha: Float
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        val cardW = min(width * 0.74f, 820f * scale)
        val left = (width - cardW) / 2f
        val top = height * 0.27f + (1f - alpha) * 30f * scale
        val rect = RectF(left, top, left + cardW, top + 128f * scale)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb((alpha * 235).roundToInt(), 24, 34, 29) }
        canvas.drawRoundRect(rect, 24f * scale, 24f * scale, bg)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * scale
            color = Color.argb(aInt, 255, 221, 0)
        }
        canvas.drawRoundRect(rect, 24f * scale, 24f * scale, stroke)
        monoPaint.textAlign = Paint.Align.CENTER
        monoPaint.textSize = 20f * scale
        monoPaint.color = Color.argb(aInt, 255, 221, 0)
        canvas.drawText(header, rect.centerX(), top + 44f * scale, monoPaint)
        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 29f * scale
        textPaint.color = Color.argb(aInt, 241, 245, 242)
        val clean = if (text.length > 34) text.take(33) + "…" else text
        canvas.drawText(clean, rect.centerX(), top + 92f * scale, textPaint)
    }

    private fun drawMetricLegend(
        canvas: Canvas,
        scale: Float,
        left: Float,
        top: Float,
        mode: RouteColorMode,
        minLabel: String,
        maxLabel: String,
        alpha: Float = 1f
    ) {
        val aInt = (alpha.coerceIn(0f, 1f) * 255).roundToInt()
        val barW = 210f * scale
        val barH = 12f * scale
        val bgRect = RectF(left, top, left + barW + 34f * scale, top + 72f * scale)
        drawHudGlassSurface(canvas, bgRect, 14f * scale, 1.4f * scale, alpha)
        val colors = if (mode == RouteColorMode.GRADE) {
            intArrayOf(0xFF3B82F6.toInt(), 0xFF2ED3B7.toInt(), 0xFFF5C451.toInt(), 0xFFFF6B2C.toInt(), 0xFFFF3B5C.toInt())
        } else {
            intArrayOf(0xFF2ED3B7.toInt(), 0xFF4ADE80.toInt(), 0xFFF5C451.toInt(), 0xFFFF6B2C.toInt(), 0xFFFF3B5C.toInt())
        }
        val grad = LinearGradient(left + 17f * scale, 0f, left + 17f * scale + barW, 0f, colors, null, Shader.TileMode.CLAMP)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = grad
            this.alpha = aInt
        }
        canvas.drawRoundRect(RectF(left + 17f * scale, top + 18f * scale, left + 17f * scale + barW, top + 18f * scale + barH), 6f * scale, 6f * scale, barPaint)
        labelPaint.textSize = 20f * scale
        labelPaint.color = Color.argb((aInt * 0.96f).roundToInt(), 240, 246, 242)
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(minLabel, left + 17f * scale, top + 56f * scale, labelPaint)
        labelPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(maxLabel, left + 17f * scale + barW, top + 56f * scale, labelPaint)
    }

    private fun drawStatColumn(
        canvas: Canvas,
        cx: Float,
        baselineY: Float,
        scale: Float,
        label: String,
        value: String,
        valueColor: Int,
        alphaInt: Int
    ) {
        monoPaint.textAlign = Paint.Align.CENTER
        monoPaint.textSize = 19f * scale
        monoPaint.color = Color.argb((alphaInt * 0.90f).roundToInt(), 214, 224, 219)
        canvas.drawText(label, cx, baselineY - 38f * scale, monoPaint)

        monoPaint.textSize = 40f * scale
        monoPaint.color = Color.argb(alphaInt, Color.red(valueColor), Color.green(valueColor), Color.blue(valueColor))
        canvas.drawText(value, cx, baselineY + 8f * scale, monoPaint)
    }
}
