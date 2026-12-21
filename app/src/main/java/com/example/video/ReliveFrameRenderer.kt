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

    data class FrameSample(
        val routeProgress: Float, // 0..1 along trimmed points
        val activePhoto: PhotoPinItem?,
        val activePhotoAlpha: Float,
        val isAtPeak: Boolean,
        val isAtMaxSpeed: Boolean,
        val peakMilestoneAlpha: Float,
        val maxSpeedMilestoneAlpha: Float,
        val openingTitleAlpha: Float,
        val topBarAlpha: Float,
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
        val summaryStart = if (config.showSummaryCard) 0.84f else 1.0f
        val routeEnd = if (config.showSummaryCard) 0.83f else 0.96f

        val summaryAlpha = if (!config.showSummaryCard || t < summaryStart) {
            0f
        } else {
            ((t - summaryStart) / 0.08f).coerceIn(0f, 1f)
        }

        // 0:00 - 0:03 Opening title sequence (fade out between 0.05f and 0.08f)
        val openingTitleAlpha = when {
            t < 0.05f -> 1f
            t < 0.08f -> 1f - ((t - 0.05f) / 0.03f).coerceIn(0f, 1f)
            else -> 0f
        }

        // Top elevation strip fades in right after title sequence
        val topBarAlpha = when {
            t < 0.05f -> 0f
            t < 0.08f -> ((t - 0.05f) / 0.03f).coerceIn(0f, 1f)
            summaryAlpha > 0f -> (1f - summaryAlpha).coerceIn(0f, 1f)
            else -> 1f
        }

        // Smooth animated route progress with gentle slow-motion near photos & summit peak
        val baseP = (t / routeEnd).coerceIn(0f, 1f)
        var routeP = baseP

        if (config.pauseAtPhotos && photoPins.isNotEmpty() && baseP in 0.01f..0.99f) {
            var nudge = 0f
            for (pin in photoPins) {
                val d = baseP - pin.progress
                if (abs(d) < 0.055f) {
                    nudge -= d * 0.35f
                }
            }
            routeP = (routeP + nudge).coerceIn(0f, 1f)
        }

        var activePhoto: PhotoPinItem? = null
        var activePhotoAlpha = 0f
        for (pin in photoPins) {
            val d = abs(routeP - pin.progress)
            if (d < 0.065f && summaryAlpha < 0.2f && openingTitleAlpha < 0.2f) {
                val a = (1f - d / 0.065f).coerceIn(0f, 1f)
                val eased = (a * 1.45f).coerceIn(0f, 1f)
                if (eased > activePhotoAlpha) {
                    activePhotoAlpha = eased
                    activePhoto = pin
                }
            }
        }

        val isAtPeak = config.pauseAtPeak && abs(routeP - peakProgress) < 0.05f && summaryAlpha < 0.2f
        val isAtMaxSpeed = abs(routeP - maxSpeedProgress) < 0.045f && summaryAlpha < 0.2f

        // Milestone callout pills (pop in from bottom-left for ~0.08 progress window)
        val peakDiff = routeP - peakProgress
        val peakMilestoneAlpha = if (abs(peakDiff) < 0.055f && summaryAlpha < 0.2f && openingTitleAlpha < 0.3f) {
            (1f - abs(peakDiff) / 0.055f).coerceIn(0f, 1f)
        } else 0f

        val spdDiff = routeP - maxSpeedProgress
        val maxSpeedMilestoneAlpha = if (abs(spdDiff) < 0.055f && summaryAlpha < 0.2f && openingTitleAlpha < 0.3f && peakMilestoneAlpha < 0.2f) {
            (1f - abs(spdDiff) / 0.055f).coerceIn(0f, 1f)
        } else 0f

        val overlayOp = if (config.animateOverlayOpacity) {
            config.overlayOpacityStart + (config.overlayOpacityEnd - config.overlayOpacityStart) * t
        } else {
            config.staticOverlayOpacity
        }.coerceIn(0f, 1f)

        return FrameSample(
            routeProgress = routeP,
            activePhoto = activePhoto,
            activePhotoAlpha = activePhotoAlpha,
            isAtPeak = isAtPeak,
            isAtMaxSpeed = isAtMaxSpeed,
            peakMilestoneAlpha = peakMilestoneAlpha,
            maxSpeedMilestoneAlpha = maxSpeedMilestoneAlpha,
            openingTitleAlpha = openingTitleAlpha,
            topBarAlpha = topBarAlpha,
            summaryAlpha = summaryAlpha,
            overlayOpacity = overlayOp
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

        // Overview / Closing loop weight
        val closingOverviewWeight = when {
            rawT >= 0.83f && sample.summaryAlpha < 0.9f -> ((rawT - 0.83f) / 0.08f).coerceIn(0f, 1f)
            sample.summaryAlpha >= 0.9f -> 1f
            else -> 0f
        }

        val isPov = config.cameraMode == CameraOrientationMode.POV
        val bboxCenterLat = (bbox.minLat + bbox.maxLat) / 2.0
        val bboxCenterLon = (bbox.minLon + bbox.maxLon) / 2.0

        // In Relive, the opening camera focuses on the start point; during playback it is 100% centered on cursor;
        // at the closing overview it pulls back to show the entire completed loop.
        val camLat = when {
            rawT < 0.08f -> {
                val w = (rawT / 0.08f).coerceIn(0f, 1f)
                points[0].lat + (tipLat - points[0].lat) * w
            }
            closingOverviewWeight > 0f -> tipLat + (bboxCenterLat - tipLat) * closingOverviewWeight.toDouble()
            else -> tipLat
        }
        val camLon = when {
            rawT < 0.08f -> {
                val w = (rawT / 0.08f).coerceIn(0f, 1f)
                points[0].lon + (tipLon - points[0].lon) * w
            }
            closingOverviewWeight > 0f -> tipLon + (bboxCenterLon - tipLon) * closingOverviewWeight.toDouble()
            else -> tipLon
        }

        // Ultra-smooth circular look-ahead heading for POV mode
        val smoothBearing = if (isPov) {
            val offsets = floatArrayOf(-0.036f, -0.018f, 0f, 0.018f, 0.036f)
            val weights = floatArrayOf(0.15f, 0.22f, 0.26f, 0.22f, 0.15f)
            var sumSin = 0.0
            var sumCos = 0.0
            for (k in offsets.indices) {
                val pSample = (sample.routeProgress + offsets[k]).coerceIn(0f, 1f)
                val idxSample = pSample * points.lastIndex
                val deg = GeoUtils.trackHeadingByDistance(points, idxSample, backMeters = 45.0, aheadMeters = 90.0)
                val rad = Math.toRadians(deg.toDouble())
                sumSin += sin(rad) * weights[k]
                sumCos += cos(rad) * weights[k]
            }
            val rawHeading = (((Math.toDegrees(kotlin.math.atan2(sumSin, sumCos)) + 360.0) % 360.0)).toFloat()
            GeoUtils.lerpAngleDegrees(rawHeading, 0f, closingOverviewWeight)
        } else 0f

        val baseZoomF = tileZoom.toFloat()
        val povZoomBoost = if (isPov) 0.55f * (1f - closingOverviewWeight) else 0f
        val camZoom = baseZoomF + (0.65f * (1f - closingOverviewWeight)) + povZoomBoost + (if (sample.isAtPeak) 0.22f else 0f)
        val scaleFactor = 2.0.pow((camZoom - tileZoom).toDouble()).toFloat()
        val tileSizePx = 256f * scaleFactor
        val numTiles = 1 shl tileZoom
        val worldPx = numTiles * tileSizePx

        // Because the elevation profile is now housed in the sleek TOP BAR (not covering the bottom),
        // the cursor is centered vertically in the viewport with generous clear space ahead and behind!
        val isSquare = width == height
        val tiltDeg = if (isPov) Map3DCamera.MAX_POV_TILT_DEG * (1f - closingOverviewWeight) else 0f
        val tiltFrac = (tiltDeg / Map3DCamera.MAX_POV_TILT_DEG).coerceIn(0f, 1f)
        val pivotX = width / 2f
        val routePivotY = if (isPov) 0.52f else 0.50f
        val overviewPivotY = if (isSquare) 0.48f else 0.46f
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
            zoomBoost = 1f + 0.16f * tiltFrac
        )
        val isTransformed = abs(rotDeg) > 0.2f || abs(tiltDeg) > 0.2f
        val ptBuf = FloatArray(2)

        val eleSpan = max(stats.maxAltitudeM - stats.minAltitudeM, 15.0)
        val maxLiftPx = 110f * scale * tiltFrac

        fun projectGround(lat: Double, lon: Double): Pair<Float, Float> {
            ptBuf[0] = toScreenX(lat, lon)
            ptBuf[1] = toScreenY(lat, lon)
            if (isTransformed) perspMatrix.mapPoints(ptBuf)
            return ptBuf[0] to ptBuf[1]
        }

        fun projectElevated(lat: Double, lon: Double, ele: Double): Pair<Float, Float> {
            val (gx, gy) = projectGround(lat, lon)
            val lift = (((ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
            return gx to (gy - lift)
        }

        val drawRadius = when {
            tiltFrac > 0.15f -> hypot(width.toDouble(), height.toDouble()).toFloat() * 1.18f
            abs(rotDeg) > 0.5f -> hypot(width.toDouble(), height.toDouble()).toFloat() * 0.72f
            else -> 0f
        }
        val metricData = GeoUtils.computeRouteMetrics(points, config.routeColorMode)

        // 1. BASE raster map layer (2D or 3D perspective in POV)
        canvas.save()
        if (isTransformed) canvas.concat(perspMatrix)
        drawGrid(canvas, width, height, leftWorldPx, topWorldPx, tileSizePx, drawRadius)
        val baseTilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = 255 }
        drawTilesWithFallback(canvas, width, height, tileZoom, leftWorldPx, topWorldPx, tileSizePx, baseTiles, drawRadius, pivotX, pivotY, baseTilePaint)
        canvas.restore()

        // 2. OVERLAY raster map layer
        if (overlayTiles.isNotEmpty() && sample.overlayOpacity > 0.01f) {
            canvas.save()
            if (isTransformed) canvas.concat(perspMatrix)
            val ovTilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
                alpha = (sample.overlayOpacity * 255f).roundToInt().coerceIn(0, 255)
            }
            drawTilesWithFallback(canvas, width, height, tileZoom, leftWorldPx, topWorldPx, tileSizePx, overlayTiles, drawRadius, pivotX, pivotY, ovTilePaint)
            canvas.restore()
        }

        // Alpine atmospheric sky haze band in 3D POV mode
        if (tiltFrac > 0.05f) {
            val skyGrad = LinearGradient(
                0f, 0f, 0f, height * 0.36f,
                intArrayOf(
                    Color.argb((225 * tiltFrac).roundToInt(), 24, 39, 49),
                    Color.argb((125 * tiltFrac).roundToInt(), 36, 56, 62),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            cardBgPaint.shader = skyGrad
            canvas.drawRect(0f, 0f, width.toFloat(), height * 0.36f, cardBgPaint)
            cardBgPaint.shader = null
        }

        // 3. Faint ghost route & 3D ground shadow curtain
        val ghostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Color.argb(95, 241, 245, 242)
        }
        drawProjectedPath(canvas, points, points.lastIndex, { p -> projectElevated(p.lat, p.lon, p.ele) }, ghostPaint)

        if (tiltFrac > 0.08f) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 11f * scale
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                color = Color.argb((115 * tiltFrac).roundToInt(), 6, 11, 9)
            }
            val curtainLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 3f * scale
                color = Color.argb((68 * tiltFrac).roundToInt(), 255, 107, 44)
            }
            drawProjectedPath(canvas, points, curIdx, { p -> projectGround(p.lat, p.lon) }, shadowPaint, projectGround(tipLat, tipLon))
            val stride = (points.size / 90).coerceAtLeast(1)
            var i = 0
            while (i <= curIdx) {
                val p = points[i]
                val (gx, gy) = projectGround(p.lat, p.lon)
                val (ex, ey) = projectElevated(p.lat, p.lon, p.ele)
                if (config.routeColorMode != RouteColorMode.SOLID) {
                    val col = GeoUtils.metricColorArgb(metricData.values[i], config.routeColorMode)
                    curtainLinePaint.color = Color.argb((72 * tiltFrac).roundToInt(), Color.red(col), Color.green(col), Color.blue(col))
                }
                canvas.drawLine(gx, gy, ex, ey, curtainLinePaint)
                i += stride
            }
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

        // 6. 3D Standing Lollipop Billboard Pins on Terrain (Relive signature feature!)
        // A. Start point billboard pin
        val startPt = points[0]
        val (startX, startY) = projectElevated(startPt.lat, startPt.lon, startPt.ele)
        drawLollipopPin(
            canvas = canvas,
            cx = startX,
            cy = startY,
            stemH = 46f * scale,
            radius = 20f * scale,
            iconType = PinIconType.START,
            label = labels.start,
            isVisited = true,
            isActive = sample.openingTitleAlpha > 0.05f,
            scale = scale
        )

        // B. Summit Peak lollipop pin
        if (stats.peakIndex >= 0) {
            val (px, py) = projectElevated(stats.peakLat, stats.peakLon, stats.maxAltitudeM)
            val peakVisited = sample.routeProgress >= peakProgress - 0.02f || sample.summaryAlpha > 0f
            drawLollipopPin(
                canvas = canvas,
                cx = px,
                cy = py,
                stemH = 52f * scale,
                radius = 22f * scale,
                iconType = PinIconType.PEAK,
                label = "${stats.maxAltitudeM.toInt()} m",
                isVisited = peakVisited,
                isActive = sample.isAtPeak || sample.peakMilestoneAlpha > 0.2f,
                scale = scale
            )
        }

        // C. Max Speed lollipop pin (if fast enough to be a notable milestone)
        if (stats.maxSpeedKmh >= 15.0) {
            val spdIdx = (maxSpeedProgress * points.lastIndex).toInt().coerceIn(0, points.lastIndex)
            val spdPt = points[spdIdx]
            val (sx, sy) = projectElevated(spdPt.lat, spdPt.lon, spdPt.ele)
            val spdVisited = sample.routeProgress >= maxSpeedProgress - 0.02f || sample.summaryAlpha > 0f
            drawLollipopPin(
                canvas = canvas,
                cx = sx,
                cy = sy,
                stemH = 46f * scale,
                radius = 20f * scale,
                iconType = PinIconType.ROCKET,
                label = "${stats.maxSpeedKmh.roundToInt()} km/h",
                isVisited = spdVisited,
                isActive = sample.isAtMaxSpeed || sample.maxSpeedMilestoneAlpha > 0.2f,
                scale = scale
            )
        }

        // D. Photo pins along route
        for (pin in photoPins) {
            val pinIdx = (pin.progress * points.lastIndex).toInt().coerceIn(0, points.lastIndex)
            val pinPt = points[pinIdx]
            val (phX, phY) = projectElevated(pinPt.lat, pinPt.lon, pinPt.ele)
            val isVisited = sample.routeProgress >= pin.progress - 0.015f || sample.summaryAlpha > 0f
            val isActive = sample.activePhoto == pin
            drawLollipopPin(
                canvas = canvas,
                cx = phX,
                cy = phY,
                stemH = 48f * scale,
                radius = 21f * scale,
                iconType = PinIconType.CAMERA,
                label = null,
                isVisited = isVisited,
                isActive = isActive,
                scale = scale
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

        // 9. Relive Sleek Top-Bar Elevation Strip (Route Playback)
        if (sample.topBarAlpha > 0.01f && rawT < 0.83f) {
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

        // 10. Relive Closing Top Stats Ribbon (0:31 - 0:37 Overview Loop)
        if (rawT >= 0.83f && sample.summaryAlpha < 0.75f) {
            val ribbonAlpha = ((rawT - 0.83f) / 0.04f).coerceIn(0f, 1f) * (1f - sample.summaryAlpha)
            if (ribbonAlpha > 0.02f) {
                drawTopStatsRibbon(
                    canvas = canvas,
                    width = width,
                    scale = scale,
                    stats = stats,
                    alpha = ribbonAlpha,
                    labels = labels
                )
            }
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
     * Hero bold uppercase track title centered on screen with yellow subtitle pill.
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
        val centerY = height * 0.40f

        // Drop shadow for hero title
        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 58f * scale
        textPaint.color = Color.argb((alpha * 160).roundToInt(), 0, 0, 0)
        val cleanTitle = if (title.length > 24) title.take(23) + "…" else title
        val upperTitle = cleanTitle.uppercase(Locale.getDefault())
        canvas.drawText(upperTitle, width / 2f + 3f * scale, centerY + 4f * scale, textPaint)

        // Main white hero title
        textPaint.color = Color.argb(aInt, 255, 255, 255)
        canvas.drawText(upperTitle, width / 2f, centerY, textPaint)

        // Yellow subtitle pill (Activity • Distance)
        monoPaint.textSize = 24f * scale
        monoPaint.textAlign = Paint.Align.CENTER
        val subText = "${activityProfile.uppercase(Locale.getDefault())} • ${GeoUtils.formatDistance(stats.distanceMeters)}"
        val tw = monoPaint.measureText(subText)
        val pillW = tw + 44f * scale
        val pillH = 46f * scale
        val pillRect = RectF(width / 2f - pillW / 2f, centerY + 34f * scale, width / 2f + pillW / 2f, centerY + 34f * scale + pillH)

        cardBgPaint.color = Color.argb((alpha * 240).roundToInt(), 255, 221, 0) // Relive yellow
        canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, cardBgPaint)

        monoPaint.color = Color.argb(aInt, 18, 24, 21)
        canvas.drawText(subText, width / 2f, pillRect.centerY() + 8f * scale, monoPaint)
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

        // Cinematic backdrop dim overlay
        cardBgPaint.color = Color.argb((alpha * 125).roundToInt(), 8, 14, 11)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), cardBgPaint)

        val cardW = width * 0.78f
        val aspect = (bitmap.height.toFloat() / bitmap.width.toFloat()).coerceIn(0.65f, 1.25f)
        val cardH = cardW * aspect
        val left = (width - cardW) / 2f
        val top = (height - cardH) / 2f + (1f - alpha) * 30f * scale
        val imgRect = RectF(left, top, left + cardW, top + cardH)

        canvas.save()
        // Soft drop shadow
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((alpha * 110).roundToInt(), 0, 0, 0)
        }
        val shadowRect = RectF(imgRect.left + 4f * scale, imgRect.top + 8f * scale, imgRect.right + 4f * scale, imgRect.bottom + 12f * scale)
        canvas.drawRoundRect(shadowRect, 22f * scale, 22f * scale, shadowPaint)

        val clipPath = Path().apply { addRoundRect(imgRect, 20f * scale, 20f * scale, Path.Direction.CW) }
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
