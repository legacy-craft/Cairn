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

    private val bgPaint = Paint().apply { color = Color.parseColor("#141F1B") }
    private val lineHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(120, 255, 107, 44)
    }
    private val lineMainPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.parseColor("#FF6B2C")
    }
    private val lineDarkCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(185, 10, 17, 14)
    }
    private val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    private class SmoothedTrackCurve(
        val key: Int,
        val camLats: DoubleArray,
        val camLons: DoubleArray,
        val unwrappedBearingsDeg: FloatArray
    )

    @Volatile
    private var cachedCurve: SmoothedTrackCurve? = null

    private fun getOrBuildCurve(
        points: List<TrackPointEntity>,
        cumDistances: DoubleArray
    ): SmoothedTrackCurve {
        val key = points.size * 31 +
            (points.first().lat * 1e5).toInt() * 17 +
            (points.last().lon * 1e5).toInt()
        val existing = cachedCurve
        if (existing != null && existing.key == key && existing.camLats.size == points.size) {
            return existing
        }

        val n = points.size
        val dists = if (cumDistances.size == n) cumDistances else DoubleArray(n).also { arr ->
            for (i in 1 until n) {
                arr[i] = arr[i - 1] + GeoUtils.haversineMeters(
                    points[i - 1].lat, points[i - 1].lon, points[i].lat, points[i].lon
                )
            }
        }
        val totalDist = dists.lastOrNull()?.coerceAtLeast(1.0) ?: 1.0

        // 1. Gaussian-smoothed camera target coordinates (eliminates GPS micro-jitter)
        val posSigma = (totalDist * 0.022).coerceIn(18.0, 140.0)
        val camLats = DoubleArray(n)
        val camLons = DoubleArray(n)
        for (i in 0 until n) {
            val di = dists[i]
            var wSum = 0.0
            var latSum = 0.0
            var lonSum = 0.0
            // Walk outward within 3 sigma
            var j = i
            while (j >= 0 && di - dists[j] <= posSigma * 3.0) {
                val u = (di - dists[j]) / posSigma
                val w = kotlin.math.exp(-0.5 * u * u)
                latSum += points[j].lat * w
                lonSum += points[j].lon * w
                wSum += w
                j--
            }
            j = i + 1
            while (j < n && dists[j] - di <= posSigma * 3.0) {
                val u = (dists[j] - di) / posSigma
                val w = kotlin.math.exp(-0.5 * u * u)
                latSum += points[j].lat * w
                lonSum += points[j].lon * w
                wSum += w
                j++
            }
            camLats[i] = if (wSum > 0.0) latSum / wSum else points[i].lat
            camLons[i] = if (wSum > 0.0) lonSum / wSum else points[i].lon
        }

        // 2. Smooth look-ahead bearings computed from the smoothed curve, then unwrapped
        val lookAheadDist = (totalDist * 0.045).coerceIn(60.0, 260.0)
        val rawBrg = FloatArray(n)
        var aheadIdx = 0
        for (i in 0 until n) {
            if (aheadIdx < i) aheadIdx = i
            val targetD = (dists[i] + lookAheadDist).coerceAtMost(totalDist)
            while (aheadIdx < n - 1 && dists[aheadIdx] < targetD) {
                aheadIdx++
            }
            val backTarget = (dists[i] - lookAheadDist * 0.35).coerceAtLeast(0.0)
            var backIdx = i
            while (backIdx > 0 && dists[backIdx] > backTarget) {
                backIdx--
            }
            rawBrg[i] = if (aheadIdx > backIdx &&
                GeoUtils.haversineMeters(camLats[backIdx], camLons[backIdx], camLats[aheadIdx], camLons[aheadIdx]) >= 2.0
            ) {
                GeoUtils.bearingDegrees(camLats[backIdx], camLons[backIdx], camLats[aheadIdx], camLons[aheadIdx])
            } else if (i > 0) rawBrg[i - 1] else 0f
        }

        val unwrapped = FloatArray(n)
        unwrapped[0] = rawBrg[0]
        for (i in 1 until n) {
            var delta = (rawBrg[i] - rawBrg[i - 1]) % 360f
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            unwrapped[i] = unwrapped[i - 1] + delta
        }

        // 3. Wide physical-distance Gaussian smoothing over unwrapped bearing (silky gimbal drone)
        val brgSigma = (totalDist * 0.055).coerceIn(95.0, 420.0)
        val smoothBrg = FloatArray(n)
        for (i in 0 until n) {
            val di = dists[i]
            var wSum = 0.0
            var bSum = 0.0
            var j = i
            while (j >= 0 && di - dists[j] <= brgSigma * 3.0) {
                val u = (di - dists[j]) / brgSigma
                val w = kotlin.math.exp(-0.5 * u * u)
                bSum += unwrapped[j] * w
                wSum += w
                j--
            }
            j = i + 1
            while (j < n && dists[j] - di <= brgSigma * 3.0) {
                val u = (dists[j] - di) / brgSigma
                val w = kotlin.math.exp(-0.5 * u * u)
                bSum += unwrapped[j] * w
                wSum += w
                j++
            }
            smoothBrg[i] = if (wSum > 0.0) (bSum / wSum).toFloat() else unwrapped[i]
        }

        val built = SmoothedTrackCurve(key, camLats, camLons, smoothBrg)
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
        val isAtPeak: Boolean,
        val peakBump: Float,
        val isAtMaxSpeed: Boolean,
        val peakMilestoneAlpha: Float,
        val maxSpeedMilestoneAlpha: Float,
        val openingTitleAlpha: Float,
        val topBarAlpha: Float,
        val overviewWeight: Float,
        val overviewRibbonAlpha: Float,
        val summaryAlpha: Float,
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
        // Dedicated unobstructed full-track 3D zoom-out phase BEFORE summary card appears
        val routeEnd = if (config.showSummaryCard) 0.72f else 0.80f
        val overviewEnd = if (config.showSummaryCard) 0.88f else 1.0f
        val summaryStart = if (config.showSummaryCard) 0.88f else 1.0f

        val summaryAlpha = if (!config.showSummaryCard || t < summaryStart) {
            0f
        } else {
            smoothStep(summaryStart, (summaryStart + 0.055f).coerceAtMost(1f), t)
        }

        val overviewWeight = when {
            t <= routeEnd -> 0f
            t >= overviewEnd -> 1f
            else -> smoothStep(routeEnd, (routeEnd + 0.075f).coerceAtMost(overviewEnd), t)
        }

        val overviewRibbonAlpha = when {
            t < routeEnd + 0.015f -> 0f
            summaryAlpha > 0f -> (1f - summaryAlpha * 1.4f).coerceIn(0f, 1f)
            else -> smoothStep(routeEnd + 0.015f, routeEnd + 0.06f, t)
        }

        // 0:00 - 0:03 Opening title sequence (bottom-left hero title + yellow pill)
        val openingTitleAlpha = when {
            t < 0.06f -> 1f
            t < 0.10f -> 1f - smoothStep(0.06f, 0.10f, t)
            else -> 0f
        }

        // Compact top-left elevation strip fades in after title, fades out at overview zoom-out
        val topBarAlpha = when {
            t < 0.06f -> 0f
            t < 0.10f -> smoothStep(0.06f, 0.10f, t)
            t > routeEnd -> (1f - smoothStep(routeEnd, routeEnd + 0.04f, t)).coerceIn(0f, 1f)
            else -> 1f
        }

        // Smooth route progress from 0 to 1 during [0.04..routeEnd] so opening shows start & closing shows full loop
        val playStart = 0.04f
        val baseP = ((t - playStart) / (routeEnd - playStart).coerceAtLeast(0.1f)).coerceIn(0f, 1f)
        var routeP = baseP

        if (config.pauseAtPhotos && photoPins.isNotEmpty() && baseP in 0.01f..0.99f) {
            var nudge = 0f
            for (pin in photoPins) {
                val d = baseP - pin.progress
                val w = 0.055f
                if (abs(d) < w) {
                    val bell = 0.5f * (1f + cos((d / w) * Math.PI).toFloat())
                    nudge -= d * 0.34f * bell
                }
            }
            routeP = (routeP + nudge).coerceIn(0f, 1f)
        }

        var activePhoto: PhotoPinItem? = null
        var activePhotoAlpha = 0f
        for (pin in photoPins) {
            val d = abs(routeP - pin.progress)
            if (d < 0.068f && overviewWeight < 0.15f && openingTitleAlpha < 0.25f) {
                val a = (1f - d / 0.068f).coerceIn(0f, 1f)
                val eased = smoothStep(0f, 0.72f, a)
                if (eased > activePhotoAlpha) {
                    activePhotoAlpha = eased
                    activePhoto = pin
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
            routeProgress = routeP,
            activePhoto = activePhoto,
            activePhotoAlpha = activePhotoAlpha,
            isAtPeak = isAtPeak,
            peakBump = peakBump,
            isAtMaxSpeed = isAtMaxSpeed,
            peakMilestoneAlpha = peakMilestoneAlpha,
            maxSpeedMilestoneAlpha = maxSpeedMilestoneAlpha,
            openingTitleAlpha = openingTitleAlpha,
            topBarAlpha = topBarAlpha,
            overviewWeight = overviewWeight,
            overviewRibbonAlpha = overviewRibbonAlpha,
            summaryAlpha = summaryAlpha,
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

    fun findMaxSpeedProgress(points: List<TrackPointEntity>): Float {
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
        return (bestIdx.toFloat() / points.lastIndex.toFloat()).coerceIn(0f, 1f)
    }

    fun chooseBestZoom(bbox: BoundingBox, viewW: Int, viewH: Int): Int {
        val (wx1, wy1) = GeoUtils.latLonToWorldNormalized(bbox.maxLat, bbox.minLon)
        val (wx2, wy2) = GeoUtils.latLonToWorldNormalized(bbox.minLat, bbox.maxLon)
        val dx = max(abs(wx2 - wx1), 0.0001)
        val dy = max(abs(wy2 - wy1), 0.0001)
        val targetW = viewW * 0.72
        val targetH = viewH * 0.50
        val zX = ln(targetW / (dx * 256.0)) / ln(2.0)
        val zY = ln(targetH / (dy * 256.0)) / ln(2.0)
        return min(zX, zY).roundToInt().coerceIn(8, 16)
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
        val scale = width / 1080f
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        if (points.size < 2) return

        val peakProgress = if (stats.peakIndex >= 0) {
            (stats.peakIndex.toFloat() / points.lastIndex.toFloat()).coerceIn(0f, 1f)
        } else 0.5f

        val maxSpeedProgress = findMaxSpeedProgress(points)
        val sample = sampleTimeline(rawT, photoPins, peakProgress, maxSpeedProgress, config)

        val curIdxF = sample.routeProgress * points.lastIndex
        val curIdx = curIdxF.toInt().coerceIn(0, points.lastIndex)
        val nextIdx = (curIdx + 1).coerceAtMost(points.lastIndex)
        val frac = curIdxF - curIdx
        val tipLat = points[curIdx].lat + (points[nextIdx].lat - points[curIdx].lat) * frac
        val tipLon = points[curIdx].lon + (points[nextIdx].lon - points[curIdx].lon) * frac
        val curEle = points[curIdx].ele + (points[nextIdx].ele - points[curIdx].ele) * frac
        val curDist = if (cumDistances.size == points.size) {
            cumDistances[curIdx] + (cumDistances[nextIdx] - cumDistances[curIdx]) * frac
        } else stats.distanceMeters * sample.routeProgress

        // Precompute/reuse smoothed drone curve for silky camera tracking & zero switchback jitter
        val curve = getOrBuildCurve(points, cumDistances)
        val smoothCamLat = curve.camLats[curIdx] + (curve.camLats[nextIdx] - curve.camLats[curIdx]) * frac
        val smoothCamLon = curve.camLons[curIdx] + (curve.camLons[nextIdx] - curve.camLons[curIdx]) * frac
        val smoothUnwrappedHeading = curve.unwrappedBearingsDeg[curIdx] +
            (curve.unwrappedBearingsDeg[nextIdx] - curve.unwrappedBearingsDeg[curIdx]) * frac

        val closingOverviewWeight = sample.overviewWeight
        val isPov = config.cameraMode == CameraOrientationMode.POV
        val bboxCenterLat = (bbox.minLat + bbox.maxLat) / 2.0
        val bboxCenterLon = (bbox.minLon + bbox.maxLon) / 2.0

        // Gentle opening orbit & closing drone overview orbit around the route
        val openFrac = (1f - (rawT / 0.10f).coerceIn(0f, 1f))
        val overviewOrbitDeg = if (closingOverviewWeight > 0.01f) {
            sin(((rawT - 0.72f).coerceAtLeast(0f) / 0.28f) * Math.PI * 1.1).toFloat() * 14f * closingOverviewWeight
        } else 0f

        val camLat = when {
            closingOverviewWeight > 0f -> smoothCamLat + (bboxCenterLat - smoothCamLat) * closingOverviewWeight.toDouble()
            else -> smoothCamLat
        }
        val camLon = when {
            closingOverviewWeight > 0f -> smoothCamLon + (bboxCenterLon - smoothCamLon) * closingOverviewWeight.toDouble()
            else -> smoothCamLon
        }

        // Silky continuous drone yaw (no discontinuous angle snaps!)
        val normalizedHeading = ((smoothUnwrappedHeading % 360f) + 360f) % 360f
        val smoothBearing = if (isPov) {
            val blended = GeoUtils.lerpAngleDegrees(normalizedHeading, overviewOrbitDeg, closingOverviewWeight)
            blended + openFrac * -18f
        } else {
            // Subtle cinematic 3D drone drift even in North-up mode
            overviewOrbitDeg + openFrac * -10f
        }

        val userZoomOffset = config.mapZoomOffset.coerceIn(-2.0f, 3.0f)
        val baseZoomF = tileZoom.toFloat()
        // Follow camera is closer; full-track overview pulls back cleanly so the entire loop is visible
        val followZoomBoost = (if (isPov) 1.05f else 0.72f) * (1f - closingOverviewWeight)
        val overviewZoomFit = -0.22f * closingOverviewWeight
        val smoothPeakZoom = 0.24f * sample.peakBump
        val camZoom = (baseZoomF + followZoomBoost + overviewZoomFit + smoothPeakZoom + userZoomOffset).coerceIn(6f, 18.5f)
        val scaleFactor = 2.0.pow((camZoom - tileZoom).toDouble()).toFloat()
        val tileSizePx = 256f * scaleFactor
        val numTiles = 1 shl tileZoom
        val worldPx = numTiles * tileSizePx

        // Strong 3D drone tilt in BOTH modes (POV = 58° dramatic flyover, North-Up = 38° cinematic 3D relief)
        val isSquare = width == height
        val targetTiltDeg = if (isPov) 58f else 38f
        val overviewTiltDeg = if (isPov) 44f else 36f
        val tiltDeg = targetTiltDeg + (overviewTiltDeg - targetTiltDeg) * closingOverviewWeight
        val tiltFrac = (tiltDeg / 58f).coerceIn(0f, 1f)
        val depthFactor = if (isPov) 0.84f else 0.98f

        val pivotX = width / 2f
        val routePivotY = if (isPov) 0.57f else 0.52f
        val overviewPivotY = if (isSquare) 0.50f else 0.49f
        val pivotY = height * (routePivotY + (overviewPivotY - routePivotY) * closingOverviewWeight)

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
        val ptBuf = FloatArray(2)

        val eleSpan = max(stats.maxAltitudeM - stats.minAltitudeM, 15.0)
        val maxLiftPx = (if (isPov) 138f else 92f) * scale * (0.65f + 0.35f * (1f - closingOverviewWeight))

        fun projectGround(lat: Double, lon: Double): Pair<Float, Float> {
            ptBuf[0] = toScreenX(lat, lon)
            ptBuf[1] = toScreenY(lat, lon)
            if (isTransformed) perspMatrix.mapPoints(ptBuf)
            return ptBuf[0] to ptBuf[1]
        }

        fun projectElevated(lat: Double, lon: Double, ele: Double): Pair<Float, Float> {
            val (gx, gy) = projectGround(lat, lon)
            // Subtle perspective scale for elevation height so foreground peaks stand taller
            val depthScale = ((gy / height.toFloat()).coerceIn(0.18f, 1.35f)) * 0.5f + 0.58f
            val lift = (((ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx * depthScale
            return gx to (gy - lift)
        }

        fun depthPinScale(screenY: Float): Float {
            return (0.72f + 0.42f * (screenY / height.toFloat()).coerceIn(0f, 1.1f)) * (0.88f + 0.12f * (1f - closingOverviewWeight))
        }

        val drawRadius = hypot(width.toDouble(), height.toDouble()).toFloat() * (1.35f + 0.3f * tiltFrac)
        val metricData = GeoUtils.computeRouteMetrics(points, config.routeColorMode)

        // 1. BASE raster map layer in true 3D drone perspective
        canvas.save()
        if (isTransformed) canvas.concat(perspMatrix)
        drawGrid(canvas, width, height, leftWorldPx, topWorldPx, tileSizePx, drawRadius)
        val baseTilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = 255 }
        drawTilesWithFallback(canvas, width, height, tileZoom, leftWorldPx, topWorldPx, tileSizePx, baseTiles, drawRadius, pivotX, pivotY, baseTilePaint)
        canvas.restore()

        // Atmospheric horizon sky haze matching 3D drone perspective
        val horizonH = height * (0.28f + 0.14f * tiltFrac)
        val skyGrad = LinearGradient(
            0f, 0f, 0f, horizonH,
            intArrayOf(
                Color.argb((235 * tiltFrac).roundToInt(), 17, 29, 38),
                Color.argb((140 * tiltFrac).roundToInt(), 29, 49, 58),
                Color.argb((38 * tiltFrac).roundToInt(), 42, 66, 72),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = skyGrad
        canvas.drawRect(0f, 0f, width.toFloat(), horizonH, cardBgPaint)
        cardBgPaint.shader = null

        // 2. Faint planned route guide on ground
        val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(90, 241, 245, 242)
        }
        drawProjectedPath(canvas, points, points.lastIndex, { p -> projectElevated(p.lat, p.lon, p.ele) }, ghostPaint)

        // 3. Solid 3D elevation curtain wall + dark ground shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 12f * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb((125 * tiltFrac).roundToInt(), 4, 8, 7)
        }
        drawProjectedPath(canvas, points, curIdx, { p -> projectGround(p.lat, p.lon) }, shadowPaint, projectGround(tipLat, tipLon))

        val curtainFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb((68 * tiltFrac).roundToInt(), 255, 175, 42)
        }
        val curtainPath = Path()
        if (curIdx > 0) {
            val stride = (points.size / 110).coerceAtLeast(1)
            val sampledIndices = mutableListOf<Int>()
            var k = 0
            while (k < curIdx) {
                sampledIndices.add(k)
                k += stride
            }
            sampledIndices.add(curIdx)

            val gFirst = projectGround(points[sampledIndices.first()].lat, points[sampledIndices.first()].lon)
            curtainPath.moveTo(gFirst.first, gFirst.second)
            for (idx in sampledIndices) {
                val p = points[idx]
                val e = projectElevated(p.lat, p.lon, p.ele)
                curtainPath.lineTo(e.first, e.second)
            }
            val tipE = projectElevated(tipLat, tipLon, curEle)
            curtainPath.lineTo(tipE.first, tipE.second)
            val tipG = projectGround(tipLat, tipLon)
            curtainPath.lineTo(tipG.first, tipG.second)
            for (idx in sampledIndices.asReversed()) {
                val p = points[idx]
                val g = projectGround(p.lat, p.lon)
                curtainPath.lineTo(g.first, g.second)
            }
            curtainPath.close()
            canvas.drawPath(curtainPath, curtainFillPaint)
        }

        // 4. Glowing 3D elevated animated route
        val tipElev = projectElevated(tipLat, tipLon, curEle)
        lineDarkCasing.strokeWidth = 17f * scale
        drawProjectedPath(canvas, points, curIdx, { p -> projectElevated(p.lat, p.lon, p.ele) }, lineDarkCasing, tipElev)
        if (config.routeColorMode == RouteColorMode.SOLID) {
            lineHaloPaint.strokeWidth = 24f * scale
            lineMainPaint.strokeWidth = 10f * scale
            drawProjectedPath(canvas, points, curIdx, { p -> projectElevated(p.lat, p.lon, p.ele) }, lineHaloPaint, tipElev)
            drawProjectedPath(canvas, points, curIdx, { p -> projectElevated(p.lat, p.lon, p.ele) }, lineMainPaint, tipElev)
        } else {
            val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeWidth = 11f * scale
            }
            for (i in 1..curIdx) {
                val p0 = points[i - 1]
                val p1 = points[i]
                if (p0.segmentIndex != p1.segmentIndex) continue
                val (x0, y0) = projectElevated(p0.lat, p0.lon, p0.ele)
                val (x1, y1) = projectElevated(p1.lat, p1.lon, p1.ele)
                segPaint.color = GeoUtils.metricColorArgb(metricData.values[i], config.routeColorMode)
                canvas.drawLine(x0, y0, x1, y1, segPaint)
            }
            if (curIdx < points.size) {
                val pLast = points[curIdx]
                val (xl, yl) = projectElevated(pLast.lat, pLast.lon, pLast.ele)
                segPaint.color = GeoUtils.metricColorArgb(metricData.values[curIdx], config.routeColorMode)
                canvas.drawLine(xl, yl, tipElev.first, tipElev.second, segPaint)
            }
        }

        // 5. Leading Comet / 3D Navigator Cursor
        val tipX = tipElev.first
        val tipY = tipElev.second
        if (isPov && closingOverviewWeight < 0.7f) {
            cardBgPaint.color = Color.argb(85, 255, 107, 44)
            canvas.drawCircle(tipX, tipY, 32f * scale, cardBgPaint)
            val chev = Path().apply {
                moveTo(tipX, tipY - 26f * scale)
                lineTo(tipX + 19f * scale, tipY + 17f * scale)
                lineTo(tipX, tipY + 6f * scale)
                lineTo(tipX - 19f * scale, tipY + 17f * scale)
                close()
            }
            val chevStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 5f * scale
                strokeJoin = Paint.Join.ROUND
                color = Color.WHITE
            }
            cardBgPaint.color = Color.parseColor("#FF6B2C")
            canvas.drawPath(chev, chevStroke)
            canvas.drawPath(chev, cardBgPaint)
        } else {
            cardBgPaint.color = Color.argb(90, 255, 107, 44)
            canvas.drawCircle(tipX, tipY, 24f * scale, cardBgPaint)
            canvas.drawCircle(tipX, tipY, 13f * scale, whitePaint)
            cardBgPaint.color = Color.parseColor("#FF6B2C")
            canvas.drawCircle(tipX, tipY, 8.5f * scale, cardBgPaint)
        }

        // 6. 3D Standing Lollipop Billboard Pins with depth scaling + cyan start ribbon
        val startPt = points[0]
        val (startX, startY) = projectElevated(startPt.lat, startPt.lon, startPt.ele)
        val startDS = depthPinScale(startY)
        drawStartBannerPin(
            canvas = canvas,
            cx = startX,
            cy = startY,
            stemH = 54f * scale * startDS,
            label = labels.start,
            scale = scale * startDS
        )

        if (stats.peakIndex >= 0) {
            val (px, py) = projectElevated(stats.peakLat, stats.peakLon, stats.maxAltitudeM)
            val ds = depthPinScale(py)
            val peakVisited = sample.routeProgress >= peakProgress - 0.02f || closingOverviewWeight > 0.25f
            drawLollipopPin(
                canvas = canvas,
                cx = px,
                cy = py,
                stemH = 56f * scale * ds,
                radius = 22f * scale * ds,
                iconType = PinIconType.PEAK,
                label = "${stats.maxAltitudeM.toInt()} m",
                isVisited = peakVisited,
                isActive = sample.isAtPeak || sample.peakMilestoneAlpha > 0.2f,
                scale = scale * ds
            )
        }

        if (stats.maxSpeedKmh >= 15.0) {
            val spdIdx = (maxSpeedProgress * points.lastIndex).toInt().coerceIn(0, points.lastIndex)
            val spdPt = points[spdIdx]
            val (sx, sy) = projectElevated(spdPt.lat, spdPt.lon, spdPt.ele)
            val ds = depthPinScale(sy)
            val spdVisited = sample.routeProgress >= maxSpeedProgress - 0.02f || closingOverviewWeight > 0.25f
            drawLollipopPin(
                canvas = canvas,
                cx = sx,
                cy = sy,
                stemH = 48f * scale * ds,
                radius = 20f * scale * ds,
                iconType = PinIconType.ROCKET,
                label = "${stats.maxSpeedKmh.roundToInt()} km/h",
                isVisited = spdVisited,
                isActive = sample.isAtMaxSpeed || sample.maxSpeedMilestoneAlpha > 0.2f,
                scale = scale * ds
            )
        }

        for (pin in photoPins) {
            val pinIdx = (pin.progress * points.lastIndex).toInt().coerceIn(0, points.lastIndex)
            val pinPt = points[pinIdx]
            val (phX, phY) = projectElevated(pinPt.lat, pinPt.lon, pinPt.ele)
            val ds = depthPinScale(phY)
            val isVisited = sample.routeProgress >= pin.progress - 0.015f || closingOverviewWeight > 0.25f
            val isActive = sample.activePhoto == pin
            drawLollipopPin(
                canvas = canvas,
                cx = phX,
                cy = phY,
                stemH = 48f * scale * ds,
                radius = 21f * scale * ds,
                iconType = PinIconType.CAMERA,
                label = null,
                isVisited = isVisited,
                isActive = isActive,
                scale = scale * ds
            )
        }

        // Subtle dark top & bottom atmospheric gradient
        val topVignette = LinearGradient(
            0f, 0f, 0f, height * 0.22f,
            Color.argb(190, 10, 16, 14), Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = topVignette
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.22f, cardBgPaint)
        cardBgPaint.shader = null

        // Upright Compass badge in POV mode
        if (isPov && sample.summaryAlpha < 0.5f && sample.openingTitleAlpha < 0.3f) {
            drawCompassBadge(canvas, width - 82f * scale, 160f * scale, 30f * scale, -smoothBearing)
        }

        // Metric legend pill if active
        if (config.routeColorMode != RouteColorMode.SOLID && sample.summaryAlpha < 0.7f && sample.openingTitleAlpha < 0.3f) {
            drawMetricLegend(canvas, scale, 48f * scale, 148f * scale, config.routeColorMode, metricData.minLabel, metricData.maxLabel)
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
                    badge = sample.activePhoto.noteText?.takeIf { it.isNotBlank() } ?: labels.photo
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

        // 11. Relive Milestone Callout Pills (Bottom-Left)
        if (sample.peakMilestoneAlpha > 0.02f) {
            drawMilestoneCallout(
                canvas = canvas,
                scale = scale,
                x = 44f * scale,
                y = height - 88f * scale,
                iconType = PinIconType.PEAK,
                text = "${stats.maxAltitudeM.toInt()} m • ${labels.summit}",
                alpha = sample.peakMilestoneAlpha
            )
        } else if (sample.maxSpeedMilestoneAlpha > 0.02f) {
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

        // 12. Final Social Summary Card
        if (sample.summaryAlpha > 0.01f) {
            drawSummaryCard(
                canvas = canvas,
                width = width,
                height = height,
                scale = scale,
                title = title,
                activityProfile = activityProfile,
                stats = stats,
                alpha = sample.summaryAlpha,
                labels = labels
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
        scale: Float
    ) {
        // Ground contact shadow
        cardBgPaint.color = Color.argb(95, 0, 0, 0)
        canvas.drawOval(
            RectF(cx - 18f * scale, cy - 7f * scale, cx + 18f * scale, cy + 7f * scale),
            cardBgPaint
        )
        // Standing pole
        val polePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 4f * scale
            strokeCap = Paint.Cap.ROUND
            color = Color.parseColor("#E6F7FF")
        }
        canvas.drawLine(cx, cy, cx, cy - stemH - 28f * scale, polePaint)
        // Cyan flag banner
        monoPaint.textSize = 20f * scale
        monoPaint.textAlign = Paint.Align.LEFT
        val upper = label.uppercase(Locale.getDefault())
        val bannerW = monoPaint.measureText(upper) + 34f * scale
        val bannerH = 34f * scale
        val top = cy - stemH - 30f * scale
        val flagPath = Path().apply {
            moveTo(cx, top)
            lineTo(cx + bannerW, top)
            lineTo(cx + bannerW - 10f * scale, top + bannerH * 0.5f)
            lineTo(cx + bannerW, top + bannerH)
            lineTo(cx, top + bannerH)
            close()
        }
        cardBgPaint.color = Color.parseColor("#00BCD4")
        canvas.drawPath(flagPath, cardBgPaint)
        monoPaint.color = Color.parseColor("#071E24")
        canvas.drawText(upper, cx + 12f * scale, top + bannerH * 0.69f, monoPaint)
        // Base anchor dot
        canvas.drawCircle(cx, cy, 7f * scale, whitePaint)
        cardBgPaint.color = Color.parseColor("#00BCD4")
        canvas.drawCircle(cx, cy, 4.5f * scale, cardBgPaint)
    }

    /**
     * 3D standing billboard lollipop pin rising vertically from terrain with an upright circular badge.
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
        scale: Float
    ) {
        // Ground shadow
        cardBgPaint.color = Color.argb(85, 0, 0, 0)
        canvas.drawOval(
            RectF(cx - radius * 0.75f, cy - radius * 0.32f, cx + radius * 0.75f, cy + radius * 0.32f),
            cardBgPaint
        )

        // Vertical stem
        val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = (if (isActive) 3.5f else 2.5f) * scale
            strokeCap = Paint.Cap.ROUND
            color = if (isVisited) Color.parseColor("#FFDD00") else Color.argb(200, 240, 245, 242)
        }
        canvas.drawLine(cx, cy, cx, cy - stemH, stemPaint)

        // Upright circular badge
        val badgeScale = if (isActive) 1.32f else 1.0f
        val r = radius * badgeScale
        val by = cy - stemH - r * 0.15f

        // Active outer halo
        if (isActive) {
            cardBgPaint.color = Color.argb(85, 255, 221, 0)
            canvas.drawCircle(cx, by, r * 1.55f, cardBgPaint)
        }

        // Badge body
        if (isVisited) {
            cardBgPaint.color = Color.parseColor("#FFDD00") // Authentic Relive vibrant yellow
            canvas.drawCircle(cx, by, r, cardBgPaint)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f * scale
                color = Color.parseColor("#121815")
            }
            canvas.drawCircle(cx, by, r, border)
            drawPinIcon(canvas, cx, by, r * 0.52f, Color.parseColor("#121815"), iconType, scale)
        } else {
            cardBgPaint.color = Color.argb(215, 20, 28, 24)
            canvas.drawCircle(cx, by, r, cardBgPaint)
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f * scale
                color = Color.argb(180, 225, 235, 230)
            }
            canvas.drawCircle(cx, by, r, border)
            drawPinIcon(canvas, cx, by, r * 0.52f, Color.WHITE, iconType, scale)
        }

        // Optional billboard text banner above badge
        if (label != null && (isActive || isVisited)) {
            monoPaint.textSize = 20f * scale
            val tw = monoPaint.measureText(label)
            val pillW = tw + 24f * scale
            val pillH = 32f * scale
            val pillRect = RectF(cx - pillW / 2f, by - r - pillH - 6f * scale, cx + pillW / 2f, by - r - 6f * scale)
            cardBgPaint.color = Color.argb(225, 18, 25, 22)
            canvas.drawRoundRect(pillRect, 10f * scale, 10f * scale, cardBgPaint)
            monoPaint.color = Color.parseColor("#FFDD00")
            monoPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(label, pillRect.centerX(), pillRect.centerY() + 7f * scale, monoPaint)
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
        // Bottom gradient scrim for crisp legibility over bright maps
        val scrim = LinearGradient(
            0f, height * 0.58f, 0f, height.toFloat(),
            Color.TRANSPARENT,
            Color.argb((alpha * 205).roundToInt(), 10, 16, 14),
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = scrim
        canvas.drawRect(0f, height * 0.58f, width.toFloat(), height.toFloat(), cardBgPaint)
        cardBgPaint.shader = null

        val leftX = 52f * scale
        val slideY = (1f - alpha) * 28f * scale
        val titleY = height - 156f * scale + slideY

        val cleanTitle = if (title.length > 26) title.take(25) + "…" else title
        val upperTitle = cleanTitle.uppercase(Locale.getDefault())
        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = (if (upperTitle.length > 18) 46f else 54f) * scale
        textPaint.color = Color.argb((alpha * 175).roundToInt(), 0, 0, 0)
        canvas.drawText(upperTitle, leftX + 3f * scale, titleY + 4f * scale, textPaint)

        textPaint.color = Color.argb(aInt, 255, 255, 255)
        canvas.drawText(upperTitle, leftX, titleY, textPaint)

        // Bright yellow pill directly beneath title (Relive signature!)
        monoPaint.textSize = 23f * scale
        monoPaint.textAlign = Paint.Align.LEFT
        val subText = "${activityProfile.uppercase(Locale.getDefault())}  •  ${GeoUtils.formatDistance(stats.distanceMeters)}"
        val tw = monoPaint.measureText(subText)
        val pillW = tw + 38f * scale
        val pillH = 44f * scale
        val pillTop = titleY + 24f * scale
        val pillRect = RectF(leftX, pillTop, leftX + pillW, pillTop + pillH)

        cardBgPaint.color = Color.argb((alpha * 245).roundToInt(), 255, 221, 0)
        canvas.drawRoundRect(pillRect, 14f * scale, 14f * scale, cardBgPaint)

        monoPaint.color = Color.argb(aInt, 18, 24, 21)
        canvas.drawText(subText, pillRect.left + 19f * scale, pillRect.centerY() + 8f * scale, monoPaint)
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
        stats: TrackStats,
        photoPins: List<PhotoPinItem>,
        peakProgress: Float,
        curDistM: Double,
        curEleM: Double,
        progress: Float,
        alpha: Float
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        val topY = 44f * scale
        val height = 78f * scale
        val padX = 36f * scale
        val rect = RectF(padX, topY, width - padX, topY + height)

        // Capsule background
        cardBgPaint.color = Color.argb((alpha * 220).roundToInt(), 18, 25, 22)
        canvas.drawRoundRect(rect, 20f * scale, 20f * scale, cardBgPaint)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * scale
            color = Color.argb((alpha * 95).roundToInt(), 62, 85, 76)
        }
        canvas.drawRoundRect(rect, 20f * scale, 20f * scale, border)

        // Left activity badge
        val badgeCx = rect.left + 36f * scale
        val badgeCy = rect.centerY()
        cardBgPaint.color = Color.argb((alpha * 225).roundToInt(), 255, 107, 44)
        canvas.drawCircle(badgeCx, badgeCy, 20f * scale, cardBgPaint)
        drawPinIcon(canvas, badgeCx, badgeCy, 11f * scale, Color.WHITE, PinIconType.HIKER, scale)

        // Center Elevation Silhouette Sparkline
        val graphLeft = rect.left + 74f * scale
        val graphRight = rect.right - 210f * scale
        val graphTop = topY + 14f * scale
        val graphBottom = topY + height - 14f * scale
        val eleSpan = max(stats.maxAltitudeM - stats.minAltitudeM, 20.0)

        val fullPath = Path()
        val activePath = Path()
        val filledPath = Path()
        val activeEnd = (progress * points.lastIndex).toInt().coerceIn(1, points.lastIndex)

        for (i in points.indices) {
            val fx = i.toFloat() / points.lastIndex.toFloat()
            val fy = ((points[i].ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
            val px = graphLeft + fx * (graphRight - graphLeft)
            val py = graphBottom - fy * (graphBottom - graphTop)
            if (i == 0) {
                fullPath.moveTo(px, py)
                activePath.moveTo(px, py)
                filledPath.moveTo(px, graphBottom)
                filledPath.lineTo(px, py)
            } else {
                fullPath.lineTo(px, py)
                if (i <= activeEnd) activePath.lineTo(px, py)
                filledPath.lineTo(px, py)
            }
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

        // Mini milestone markers on sparkline (photo pins & summit)
        for (pin in photoPins) {
            val pinX = graphLeft + pin.progress * (graphRight - graphLeft)
            val pinIdx = (pin.progress * points.lastIndex).toInt().coerceIn(0, points.lastIndex)
            val pinFy = ((points[pinIdx].ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
            val pinY = graphBottom - pinFy * (graphBottom - graphTop)
            val isPassed = progress >= pin.progress
            cardBgPaint.color = if (isPassed) Color.parseColor("#FFDD00") else Color.WHITE
            canvas.drawCircle(pinX, pinY, 3.5f * scale, cardBgPaint)
        }

        if (stats.peakIndex >= 0) {
            val peakX = graphLeft + peakProgress * (graphRight - graphLeft)
            cardBgPaint.color = Color.parseColor("#FFDD00")
            canvas.drawCircle(peakX, graphTop + 2f * scale, 4f * scale, cardBgPaint)
        }

        // Live traveling marker dot
        val curFy = ((points[activeEnd].ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
        val dotX = graphLeft + progress * (graphRight - graphLeft)
        val dotY = graphBottom - curFy * (graphBottom - graphTop)

        cardBgPaint.color = Color.argb((alpha * 90).roundToInt(), 255, 221, 0)
        canvas.drawCircle(dotX, dotY, 9f * scale, cardBgPaint)
        canvas.drawCircle(dotX, dotY, 5f * scale, whitePaint)
        cardBgPaint.color = Color.argb(aInt, 255, 221, 0)
        canvas.drawCircle(dotX, dotY, 3f * scale, cardBgPaint)

        // Right Telemetry Block
        monoPaint.textAlign = Paint.Align.RIGHT
        monoPaint.textSize = 22f * scale
        monoPaint.color = Color.argb(aInt, 245, 248, 246)
        canvas.drawText(GeoUtils.formatDistance(curDistM), rect.right - 22f * scale, topY + 34f * scale, monoPaint)

        monoPaint.textSize = 19f * scale
        monoPaint.color = Color.argb(aInt, 255, 221, 0)
        canvas.drawText("${curEleM.toInt()} m", rect.right - 22f * scale, topY + 62f * scale, monoPaint)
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
        val topY = 44f * scale
        val height = 82f * scale
        val padX = 36f * scale
        val rect = RectF(padX, topY, width - padX, topY + height)

        cardBgPaint.color = Color.argb((alpha * 230).roundToInt(), 18, 25, 22)
        canvas.drawRoundRect(rect, 20f * scale, 20f * scale, cardBgPaint)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * scale
            color = Color.argb((alpha * 120).roundToInt(), 255, 221, 0)
        }
        canvas.drawRoundRect(rect, 20f * scale, 20f * scale, border)

        val colW = rect.width() / 4f
        val statY = topY + 54f * scale

        drawStatColumn(canvas, rect.left + colW * 0.5f, statY, scale * 0.72f, labels.distance, GeoUtils.formatDistance(stats.distanceMeters), Color.parseColor("#F1F5F2"), aInt)
        drawStatColumn(canvas, rect.left + colW * 1.5f, statY, scale * 0.72f, labels.time, GeoUtils.formatDuration(stats.durationMs), Color.parseColor("#2ED3B7"), aInt)
        drawStatColumn(canvas, rect.left + colW * 2.5f, statY, scale * 0.72f, labels.gain, "+${stats.elevationGainM.toInt()} m", Color.parseColor("#FFDD00"), aInt)
        drawStatColumn(canvas, rect.left + colW * 3.5f, statY, scale * 0.72f, labels.avgSpeed, String.format(Locale.US, "%.1f km/h", stats.avgSpeedKmh), Color.parseColor("#FF6B2C"), aInt)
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
        monoPaint.textSize = 21f * scale
        monoPaint.textAlign = Paint.Align.LEFT
        val tw = monoPaint.measureText(text)
        val pillW = tw + 70f * scale
        val pillH = 46f * scale
        val slideX = x + (1f - alpha) * -60f * scale
        val pillRect = RectF(slideX, y, slideX + pillW, y + pillH)

        // Yellow Relive pill body
        cardBgPaint.color = Color.argb((alpha * 240).roundToInt(), 255, 221, 0)
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, cardBgPaint)

        // Icon inside pill
        val iconCx = slideX + 26f * scale
        val iconCy = y + pillH / 2f
        drawPinIcon(canvas, iconCx, iconCy, 10f * scale, Color.parseColor("#121815"), iconType, scale)

        // Text
        monoPaint.color = Color.argb(aInt, 18, 24, 21)
        canvas.drawText(text, slideX + 48f * scale, y + pillH / 2f + 7f * scale, monoPaint)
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
        badge: String
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)

        // Cinematic dark letterbox backdrop (Relive-style full-width slide)
        cardBgPaint.color = Color.argb((alpha * 218).roundToInt(), 8, 12, 11)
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
        val top = (height - cardH) / 2f + (1f - alpha) * 24f * scale
        val imgRect = RectF(left, top, left + cardW, top + cardH)

        canvas.save()
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((alpha * 120).roundToInt(), 0, 0, 0)
        }
        val shadowRect = RectF(imgRect.left + 4f * scale, imgRect.top + 8f * scale, imgRect.right + 4f * scale, imgRect.bottom + 12f * scale)
        canvas.drawRoundRect(shadowRect, 18f * scale, 18f * scale, shadowPaint)

        val clipPath = Path().apply { addRoundRect(imgRect, 16f * scale, 16f * scale, Path.Direction.CW) }
        canvas.clipPath(clipPath)
        val srcRect = Rect(0, 0, bitmap.width, bitmap.height)
        val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { this.alpha = aInt }
        canvas.drawBitmap(bitmap, srcRect, imgRect, imgPaint)

        // Border around photo
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * scale
            color = Color.argb(aInt, 255, 255, 255)
        }
        canvas.drawRoundRect(imgRect, 20f * scale, 20f * scale, border)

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
            color = Color.parseColor("#1B2823")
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
                    while (curZ >= 1 && levelsUp <= 4 && !found) {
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

    private fun drawProjectedPath(
        canvas: Canvas,
        points: List<TrackPointEntity>,
        endIdx: Int,
        project: (TrackPointEntity) -> Pair<Float, Float>,
        paint: Paint,
        tipOverride: Pair<Float, Float>? = null
    ) {
        if (endIdx <= 0) return
        val path = Path()
        var lastSeg = -1
        for (i in 0..endIdx) {
            val pt = points[i]
            val (sx, sy) = project(pt)
            if (pt.segmentIndex != lastSeg) {
                if (lastSeg != -1) {
                    canvas.drawPath(path, paint)
                    path.reset()
                }
                path.moveTo(sx, sy)
                lastSeg = pt.segmentIndex
            } else {
                path.lineTo(sx, sy)
            }
        }
        if (tipOverride != null) {
            path.lineTo(tipOverride.first, tipOverride.second)
        }
        canvas.drawPath(path, paint)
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
        val cardW = width * 0.74f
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
        maxLabel: String
    ) {
        val barW = 190f * scale
        val barH = 12f * scale
        val bgRect = RectF(left, top, left + barW + 32f * scale, top + 66f * scale)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(200, 18, 26, 22) }
        canvas.drawRoundRect(bgRect, 14f * scale, 14f * scale, bg)
        val colors = if (mode == RouteColorMode.GRADE) {
            intArrayOf(0xFF3B82F6.toInt(), 0xFF2ED3B7.toInt(), 0xFFF5C451.toInt(), 0xFFFF6B2C.toInt(), 0xFFFF3B5C.toInt())
        } else {
            intArrayOf(0xFF2ED3B7.toInt(), 0xFF4ADE80.toInt(), 0xFFF5C451.toInt(), 0xFFFF6B2C.toInt(), 0xFFFF3B5C.toInt())
        }
        val grad = LinearGradient(left + 16f * scale, 0f, left + 16f * scale + barW, 0f, colors, null, Shader.TileMode.CLAMP)
        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = grad }
        canvas.drawRoundRect(RectF(left + 16f * scale, top + 20f * scale, left + 16f * scale + barW, top + 20f * scale + barH), 6f * scale, 6f * scale, barPaint)
        monoPaint.textSize = 16f * scale
        monoPaint.color = Color.argb(225, 220, 232, 226)
        monoPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(minLabel, left + 16f * scale, top + 52f * scale, monoPaint)
        monoPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(maxLabel, left + 16f * scale + barW, top + 52f * scale, monoPaint)
    }

    private fun drawSummaryCard(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        title: String,
        activityProfile: String,
        stats: TrackStats,
        alpha: Float,
        labels: VideoLabels
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        cardBgPaint.color = Color.argb((alpha * 195).roundToInt(), 10, 16, 14)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), cardBgPaint)

        val cardW = width - 112f * scale
        val cardH = 620f * scale
        val left = 56f * scale
        val top = (height - cardH) / 2f + (1f - alpha) * 45f * scale
        val rect = RectF(left, top, left + cardW, top + cardH)

        cardBgPaint.color = Color.argb((alpha * 245).roundToInt(), 20, 29, 25)
        canvas.drawRoundRect(rect, 40f * scale, 40f * scale, cardBgPaint)

        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f * scale
            color = Color.argb((alpha * 200).roundToInt(), 255, 221, 0)
        }
        canvas.drawRoundRect(rect, 40f * scale, 40f * scale, stroke)

        monoPaint.textAlign = Paint.Align.CENTER
        monoPaint.textSize = 24f * scale
        monoPaint.color = Color.argb(aInt, 255, 221, 0)
        canvas.drawText(activityProfile.uppercase(Locale.getDefault()), rect.centerX(), top + 82f * scale, monoPaint)

        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 46f * scale
        textPaint.color = Color.argb(aInt, 241, 245, 242)
        val clean = if (title.length > 24) title.take(23) + "…" else title
        canvas.drawText(clean.uppercase(Locale.getDefault()), rect.centerX(), top + 146f * scale, textPaint)

        // Hero stats grid
        val cx1 = left + cardW * 0.27f
        val cx2 = left + cardW * 0.73f
        drawStatColumn(canvas, cx1, top + 275f * scale, scale * 1.15f, labels.distance, GeoUtils.formatDistance(stats.distanceMeters), Color.parseColor("#F1F5F2"), aInt)
        drawStatColumn(canvas, cx2, top + 275f * scale, scale * 1.15f, labels.gain, "+${stats.elevationGainM.toInt()} m", Color.parseColor("#FFDD00"), aInt)
        drawStatColumn(canvas, cx1, top + 415f * scale, scale * 1.1f, labels.maxAlt, "${stats.maxAltitudeM.toInt()} m", Color.parseColor("#2ED3B7"), aInt)
        drawStatColumn(canvas, cx2, top + 415f * scale, scale * 1.1f, labels.maxSpeed, String.format(Locale.US, "%.1f km/h", stats.maxSpeedKmh), Color.parseColor("#FF6B2C"), aInt)

        monoPaint.textSize = 28f * scale
        monoPaint.color = Color.argb(aInt, 159, 176, 168)
        canvas.drawText(String.format(Locale.getDefault(), labels.durationFmt, GeoUtils.formatDuration(stats.durationMs)), rect.centerX(), top + 540f * scale, monoPaint)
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
        monoPaint.color = Color.argb((alphaInt * 0.75f).roundToInt(), 159, 176, 168)
        canvas.drawText(label, cx, baselineY - 38f * scale, monoPaint)

        monoPaint.textSize = 40f * scale
        monoPaint.color = Color.argb(alphaInt, Color.red(valueColor), Color.green(valueColor), Color.blue(valueColor))
        canvas.drawText(value, cx, baselineY + 8f * scale, monoPaint)
    }
}
