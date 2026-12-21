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
import com.example.data.LayerBlendMode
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
 * Deterministic frame renderer shared between live preview Canvas and MediaCodec H.264 MP4 exporter.
 * Composites:
 *  - Base map raster tiles
 *  - Cross-faded overlay raster tiles (static or animated opacity over time)
 *  - Glowing animated GPX route (respecting <trkseg> gaps & privacy trim)
 *  - Highest peak golden pin
 *  - Smooth animated photo cards at EXIF/manual pins
 *  - Live telemetry HUD & elevation sparkline
 *  - Final social-ready summary card (no GPS coordinates written or shown!)
 */
object ReliveFrameRenderer {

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
        val summaryAlpha: Float,
        val overlayOpacity: Float,
        val curtainPosition: Float
    )

    fun sampleTimeline(
        rawT: Float,
        photoPins: List<PhotoPinItem>,
        peakProgress: Float,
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

        // Smooth animated route progress with gentle slow-motion near photos & summit peak
        val baseP = (t / routeEnd).coerceIn(0f, 1f)
        var routeP = baseP

        if (config.pauseAtPhotos && photoPins.isNotEmpty() && baseP in 0.01f..0.99f) {
            var nudge = 0f
            for (pin in photoPins) {
                val d = baseP - pin.progress
                if (abs(d) < 0.055f) {
                    // Gently slows forward motion around each photo moment
                    nudge -= d * 0.35f
                }
            }
            routeP = (routeP + nudge).coerceIn(0f, 1f)
        }

        var activePhoto: PhotoPinItem? = null
        var activePhotoAlpha = 0f
        for (pin in photoPins) {
            val d = abs(routeP - pin.progress)
            if (d < 0.065f && summaryAlpha < 0.2f) {
                val a = (1f - d / 0.065f).coerceIn(0f, 1f)
                val eased = (a * 1.45f).coerceIn(0f, 1f)
                if (eased > activePhotoAlpha) {
                    activePhotoAlpha = eased
                    activePhoto = pin
                }
            }
        }

        val isAtPeak = config.pauseAtPeak && abs(routeP - peakProgress) < 0.05f && summaryAlpha < 0.2f
        val overlayOp = if (config.animateOverlayOpacity) {
            config.overlayOpacityStart + (config.overlayOpacityEnd - config.overlayOpacityStart) * t
        } else {
            config.staticOverlayOpacity
        }.coerceIn(0f, 1f)

        val curtainPos = if (config.animateCurtain) {
            config.curtainStart + (config.curtainEnd - config.curtainStart) * t
        } else {
            config.curtainPosition
        }.coerceIn(0.05f, 0.95f)

        return FrameSample(
            routeProgress = routeP,
            activePhoto = activePhoto,
            activePhotoAlpha = activePhotoAlpha,
            isAtPeak = isAtPeak,
            summaryAlpha = summaryAlpha,
            overlayOpacity = overlayOp,
            curtainPosition = curtainPos
        )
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

        val sample = sampleTimeline(rawT, photoPins, peakProgress, config)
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

        // Dynamic camera: gentle zoom-in while tracing route, zoomed-out overview at start & summary
        val overviewWeight = when {
            rawT < 0.08f -> 1f - (rawT / 0.08f)
            sample.summaryAlpha > 0f -> sample.summaryAlpha
            else -> 0f
        }.coerceIn(0f, 1f)

        val isPov = config.cameraMode == CameraOrientationMode.POV
        val bboxCenterLat = (bbox.minLat + bbox.maxLat) / 2.0
        val bboxCenterLon = (bbox.minLon + bbox.maxLon) / 2.0
        val followWeight = if (isPov) (0.14 + 0.86 * overviewWeight) else (0.42 + 0.58 * overviewWeight)
        val camLat = tipLat + (bboxCenterLat - tipLat) * followWeight
        val camLon = tipLon + (bboxCenterLon - tipLon) * followWeight

        // Smooth circular look-ahead heading for POV navigator camera
        val smoothBearing = if (isPov) {
            val bPrev = GeoUtils.trackHeadingAt(points, (curIdxF - 2f).coerceAtLeast(0f), windowPts = 6)
            val bCurr = GeoUtils.trackHeadingAt(points, curIdxF, windowPts = 6)
            val bNext = GeoUtils.trackHeadingAt(points, (curIdxF + 2f).coerceAtMost(points.lastIndex.toFloat()), windowPts = 6)
            val bMid = GeoUtils.lerpAngleDegrees(bPrev, bCurr, 0.5f)
            val rawHeading = GeoUtils.lerpAngleDegrees(bMid, bNext, 0.35f)
            // Ease smoothly to north-up on opening/summary overview shots
            GeoUtils.lerpAngleDegrees(rawHeading, 0f, overviewWeight)
        } else 0f

        val baseZoomF = tileZoom.toFloat()
        val povZoomBoost = if (isPov) 0.55f * (1f - overviewWeight) else 0f
        val camZoom = baseZoomF + (0.65f * (1f - overviewWeight)) + povZoomBoost + (if (sample.isAtPeak) 0.22f else 0f)
        val scaleFactor = 2.0.pow((camZoom - tileZoom).toDouble()).toFloat()
        val tileSizePx = 256f * scaleFactor
        val numTiles = 1 shl tileZoom
        val worldPx = numTiles * tileSizePx

        // In 3D POV mode anchor camera pivot in lower third & tilt perspective toward a horizon
        val tiltDeg = if (isPov) Map3DCamera.MAX_POV_TILT_DEG * (1f - overviewWeight) else 0f
        val tiltFrac = (tiltDeg / Map3DCamera.MAX_POV_TILT_DEG).coerceIn(0f, 1f)
        val pivotX = width / 2f
        val pivotY = if (isPov) height * (0.64f - 0.18f * overviewWeight) else height * 0.46f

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

        // 1. BASE raster layer (2D or 3D tilted perspective in POV mode)
        canvas.save()
        if (isTransformed) canvas.concat(perspMatrix)
        drawGrid(canvas, width, height, leftWorldPx, topWorldPx, tileSizePx, drawRadius)
        val baseTilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = 255 }
        drawTilesWithFallback(canvas, width, height, tileZoom, leftWorldPx, topWorldPx, tileSizePx, baseTiles, drawRadius, pivotX, pivotY, baseTilePaint)
        canvas.restore()

        // 2. OVERLAY raster layer: either FADE (cross-fade) OR CURTAIN (vertical split Before/After!)
        if (overlayTiles.isNotEmpty()) {
            if (config.blendMode == LayerBlendMode.CURTAIN) {
                val splitX = width * sample.curtainPosition
                canvas.save()
                canvas.clipRect(splitX, 0f, width.toFloat(), height.toFloat())
                if (isTransformed) canvas.concat(perspMatrix)
                val ovCurtainPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = 255 }
                drawTilesWithFallback(canvas, width, height, tileZoom, leftWorldPx, topWorldPx, tileSizePx, overlayTiles, drawRadius, pivotX, pivotY, ovCurtainPaint)
                canvas.restore()

                val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(235, 255, 255, 255)
                    strokeWidth = 4f * scale
                }
                canvas.drawLine(splitX, 0f, splitX, height.toFloat(), divPaint)
                cardBgPaint.color = Color.argb(235, 255, 107, 44)
                canvas.drawCircle(splitX, height * 0.44f, 16f * scale, whitePaint)
                canvas.drawCircle(splitX, height * 0.44f, 8f * scale, cardBgPaint)
            } else if (sample.overlayOpacity > 0.01f) {
                canvas.save()
                if (isTransformed) canvas.concat(perspMatrix)
                val ovTilePaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
                    alpha = (sample.overlayOpacity * 255f).roundToInt().coerceIn(0, 255)
                }
                drawTilesWithFallback(canvas, width, height, tileZoom, leftWorldPx, topWorldPx, tileSizePx, overlayTiles, drawRadius, pivotX, pivotY, ovTilePaint)
                canvas.restore()
            }
        }

        // Alpine atmospheric sky & horizon haze band when in 3D POV mode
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

        // 3. Draw faint full ghost route & 3D ground shadow curtain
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

        // 4. Draw glowing 3D-elevated animated route up to curIdx (Solid OR Elevation/Speed/Grade!)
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

        // Leading comet marker (or upright 3D navigator chevron in POV mode!)
        val tipX = tipElev.first
        val tipY = tipElev.second
        if (isPov && overviewWeight < 0.7f) {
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

        // Peak marker circle on 3D elevated route
        val showPeak = stats.peakIndex >= 0 && (sample.routeProgress >= peakProgress - 0.04f || sample.summaryAlpha > 0f)
        val peakProjected = if (showPeak) projectElevated(stats.peakLat, stats.peakLon, stats.maxAltitudeM) else null
        if (showPeak && peakProjected != null) {
            val (px, py) = peakProjected
            cardBgPaint.color = Color.argb(110, 245, 196, 81)
            canvas.drawCircle(px, py, (if (sample.isAtPeak) 28f else 18f) * scale, cardBgPaint)
            cardBgPaint.color = Color.parseColor("#F5C451")
            canvas.drawCircle(px, py, 10f * scale, cardBgPaint)
            cardBgPaint.color = Color.parseColor("#0E1412")
            canvas.drawCircle(px, py, 4f * scale, cardBgPaint)
        }

        // Subtle dark atmospheric vignette (upright!) so HUD & glowing trail pop crisply
        val topVignette = LinearGradient(
            0f, 0f, 0f, height * 0.24f,
            Color.argb(200, 10, 16, 14), Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = topVignette
        canvas.drawRect(0f, 0f, width.toFloat(), height * 0.24f, cardBgPaint)

        val bottomVignette = LinearGradient(
            0f, height * 0.62f, 0f, height.toFloat(),
            Color.TRANSPARENT, Color.argb(235, 10, 16, 14),
            Shader.TileMode.CLAMP
        )
        cardBgPaint.shader = bottomVignette
        canvas.drawRect(0f, height * 0.62f, width.toFloat(), height.toFloat(), cardBgPaint)
        cardBgPaint.shader = null

        // Upright Peak Label Pill
        if (showPeak && peakProjected != null) {
            val (upx, upy) = peakProjected
            val peakLabel = String.format(Locale.getDefault(), labels.peakFmt, stats.maxAltitudeM.toInt())
            monoPaint.textSize = 23f * scale
            val tw = monoPaint.measureText(peakLabel)
            val pr = RectF(upx - tw / 2f - 16f * scale, upy - 58f * scale, upx + tw / 2f + 16f * scale, upy - 18f * scale)
            cardBgPaint.color = Color.argb(225, 22, 29, 25)
            canvas.drawRoundRect(pr, 14f * scale, 14f * scale, cardBgPaint)
            monoPaint.color = Color.parseColor("#F5C451")
            monoPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(peakLabel, pr.centerX(), pr.centerY() + 8f * scale, monoPaint)
        }

        // Upright Compass badge showing North direction when in POV mode
        if (isPov && sample.summaryAlpha < 0.5f) {
            drawCompassBadge(canvas, width - 86f * scale, 222f * scale, 34f * scale, -smoothBearing)
        }

        // 6. Floating Polaroid Photo Card or Quick Field Note Card at pinned moments
        if (sample.activePhoto != null && sample.activePhotoAlpha > 0.02f) {
            val bmp = photoBitmaps[sample.activePhoto.id]
            if (bmp != null && !bmp.isRecycled) {
                drawPhotoCard(
                    canvas = canvas,
                    width = width,
                    height = height,
                    scale = scale,
                    bitmap = bmp,
                    alpha = sample.activePhotoAlpha,
                    badge = sample.activePhoto.noteText?.takeIf { it.isNotBlank() } ?: sample.activePhoto.matchSource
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

        // 7. Top Branding & Title Header
        drawTopHeader(canvas, width, scale, title, activityProfile, config.trimMeters, labels)

        // Compact color legend pill when using Elevation / Speed / Grade route coloring
        if (config.routeColorMode != RouteColorMode.SOLID && sample.summaryAlpha < 0.7f) {
            drawMetricLegend(canvas, scale, 56f * scale, 198f * scale, config.routeColorMode, metricData.minLabel, metricData.maxLabel)
        }

        // 8. Bottom Telemetry Dock & Elevation Profile Sparkline
        if (sample.summaryAlpha < 0.99f) {
            drawBottomTelemetry(
                canvas = canvas,
                width = width,
                height = height,
                scale = scale,
                points = points,
                stats = stats,
                curDistM = curDist,
                curEleM = curEle,
                progress = sample.routeProgress,
                alpha = (1f - sample.summaryAlpha).coerceIn(0f, 1f),
                labels = labels
            )
        }

        // 9. Final Summary Card (social-ready, zero GPS coords)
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
                // Overlap slightly (+1.5f) so POV rotation never shows dark hairline seams
                dst.set(l - 0.5f, t - 0.5f, l + tileSizePx + 1.5f, t + tileSizePx + 1.5f)

                val exact = tiles["$tileZoom/$x/$y"]
                if (exact != null && !exact.isRecycled) {
                    canvas.drawBitmap(exact, null, dst, paint)
                } else {
                    // Graceful overzoom fallback from preloaded ancestor zoom levels (z-1, z-2, z-3, z-4)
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

    private fun drawPhotoCard(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        bitmap: Bitmap,
        alpha: Float,
        badge: String
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        val cardW = width * 0.62f
        val aspect = (bitmap.height.toFloat() / bitmap.width.toFloat()).coerceIn(0.65f, 1.25f)
        val cardH = cardW * aspect
        val left = (width - cardW) / 2f
        val top = height * 0.23f + (1f - alpha) * 40f * scale
        val pad = 16f * scale

        canvas.save()
        val frame = RectF(left - pad, top - pad, left + cardW + pad, top + cardH + pad + 44f * scale)
        // Draw soft rounded shadow rect directly (avoids HWUI setShadowLayer black-square glitches!)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb((alpha * 110).roundToInt(), 0, 0, 0)
        }
        val shadowRect = RectF(frame.left + 4f * scale, frame.top + 10f * scale, frame.right + 4f * scale, frame.bottom + 12f * scale)
        canvas.drawRoundRect(shadowRect, 26f * scale, 26f * scale, shadowPaint)

        val frameBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(aInt, 244, 247, 245)
        }
        canvas.drawRoundRect(frame, 24f * scale, 24f * scale, frameBg)

        val imgRect = RectF(left, top, left + cardW, top + cardH)
        val srcRect = Rect(0, 0, bitmap.width, bitmap.height)
        val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { this.alpha = aInt }
        val clipPath = Path().apply { addRoundRect(imgRect, 14f * scale, 14f * scale, Path.Direction.CW) }
        canvas.clipPath(clipPath)
        canvas.drawBitmap(bitmap, srcRect, imgRect, imgPaint)
        canvas.restore()

        monoPaint.color = Color.argb(aInt, 20, 30, 25)
        monoPaint.textSize = 22f * scale
        monoPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(badge.uppercase(Locale.ITALIAN), width / 2f, top + cardH + 34f * scale, monoPaint)
    }

    private fun drawTopHeader(
        canvas: Canvas,
        width: Int,
        scale: Float,
        title: String,
        activityProfile: String,
        trimMeters: Float,
        labels: VideoLabels
    ) {
        val padX = 56f * scale
        val topY = 92f * scale

        // Activity badge pill
        monoPaint.textSize = 22f * scale
        monoPaint.textAlign = Paint.Align.LEFT
        val badgeText = if (trimMeters >= 50f) {
            "$activityProfile • ${String.format(Locale.getDefault(), labels.privacyFmt, trimMeters.toInt())}".uppercase(Locale.getDefault())
        } else {
            activityProfile.uppercase(Locale.getDefault())
        }
        val bw = monoPaint.measureText(badgeText)
        val br = RectF(padX, topY - 34f * scale, padX + bw + 34f * scale, topY + 12f * scale)
        cardBgPaint.color = Color.argb(200, 255, 107, 44)
        canvas.drawRoundRect(br, 18f * scale, 18f * scale, cardBgPaint)
        monoPaint.color = Color.parseColor("#180902")
        canvas.drawText(badgeText, padX + 17f * scale, topY - 2f * scale, monoPaint)

        // Track Title
        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.color = Color.parseColor("#F1F5F2")
        textPaint.textSize = 48f * scale
        textPaint.textAlign = Paint.Align.LEFT
        val cleanTitle = if (title.length > 26) title.take(25) + "…" else title
        canvas.drawText(cleanTitle, padX, topY + 74f * scale, textPaint)

        // Minimal corner watermark brand
        monoPaint.color = Color.argb(195, 241, 245, 242)
        monoPaint.textSize = 21f * scale
        monoPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("CAIRN", width - padX, topY - 4f * scale, monoPaint)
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
            color = Color.argb(aInt, 245, 196, 81)
        }
        canvas.drawRoundRect(rect, 24f * scale, 24f * scale, stroke)
        monoPaint.textAlign = Paint.Align.CENTER
        monoPaint.textSize = 20f * scale
        monoPaint.color = Color.argb(aInt, 245, 196, 81)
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

    private fun drawBottomTelemetry(
        canvas: Canvas,
        width: Int,
        height: Int,
        scale: Float,
        points: List<TrackPointEntity>,
        stats: TrackStats,
        curDistM: Double,
        curEleM: Double,
        progress: Float,
        alpha: Float,
        labels: VideoLabels
    ) {
        val aInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        val padX = 48f * scale
        val cardH = 270f * scale
        val top = height - cardH - 86f * scale
        val rect = RectF(padX, top, width - padX, top + cardH)

        cardBgPaint.color = Color.argb((alpha * 220).roundToInt(), 18, 25, 22)
        canvas.drawRoundRect(rect, 32f * scale, 32f * scale, cardBgPaint)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * scale
            color = Color.argb((alpha * 110).roundToInt(), 62, 85, 76)
        }
        canvas.drawRoundRect(rect, 32f * scale, 32f * scale, border)

        val colW = rect.width() / 3f
        drawStatColumn(canvas, rect.left + colW * 0.5f, top + 72f * scale, scale, labels.distance, GeoUtils.formatDistance(curDistM), Color.parseColor("#F1F5F2"), aInt)
        drawStatColumn(canvas, rect.left + colW * 1.5f, top + 72f * scale, scale, labels.gain, "+${stats.elevationGainM.toInt()} m", Color.parseColor("#2ED3B7"), aInt)
        drawStatColumn(canvas, rect.left + colW * 2.5f, top + 72f * scale, scale, labels.elevation, "${curEleM.toInt()} m", Color.parseColor("#F5C451"), aInt)

        // Elevation Sparkline
        val chartLeft = rect.left + 38f * scale
        val chartRight = rect.right - 38f * scale
        val chartTop = top + 146f * scale
        val chartBottom = top + 228f * scale
        val eleSpan = max(stats.maxAltitudeM - stats.minAltitudeM, 20.0)

        val fullPath = Path()
        val activePath = Path()
        val activeEnd = (progress * points.lastIndex).toInt().coerceIn(1, points.lastIndex)

        for (i in points.indices) {
            val fx = i.toFloat() / points.lastIndex.toFloat()
            val fy = ((points[i].ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
            val px = chartLeft + fx * (chartRight - chartLeft)
            val py = chartBottom - fy * (chartBottom - chartTop)
            if (i == 0) {
                fullPath.moveTo(px, py)
                activePath.moveTo(px, py)
            } else {
                fullPath.lineTo(px, py)
                if (i <= activeEnd) activePath.lineTo(px, py)
            }
        }

        val pFull = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f * scale
            color = Color.argb((alpha * 85).roundToInt(), 159, 176, 168)
        }
        val pAct = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 6f * scale
            strokeCap = Paint.Cap.ROUND
            color = Color.argb(aInt, 255, 107, 44)
        }
        canvas.drawPath(fullPath, pFull)
        canvas.drawPath(activePath, pAct)

        // Dot at current progress
        val curFy = ((points[activeEnd].ele - stats.minAltitudeM) / eleSpan).toFloat().coerceIn(0f, 1f)
        val dx = chartLeft + progress * (chartRight - chartLeft)
        val dy = chartBottom - curFy * (chartBottom - chartTop)
        cardBgPaint.color = Color.argb(aInt, 255, 255, 255)
        canvas.drawCircle(dx, dy, 10f * scale, cardBgPaint)
        cardBgPaint.color = Color.argb(aInt, 255, 107, 44)
        canvas.drawCircle(dx, dy, 6f * scale, cardBgPaint)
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
            color = Color.argb((alpha * 180).roundToInt(), 255, 107, 44)
        }
        canvas.drawRoundRect(rect, 40f * scale, 40f * scale, stroke)

        monoPaint.textAlign = Paint.Align.CENTER
        monoPaint.textSize = 24f * scale
        monoPaint.color = Color.argb(aInt, 255, 107, 44)
        canvas.drawText(activityProfile.uppercase(Locale.getDefault()), rect.centerX(), top + 82f * scale, monoPaint)

        textPaint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.textSize = 46f * scale
        textPaint.color = Color.argb(aInt, 241, 245, 242)
        val clean = if (title.length > 24) title.take(23) + "…" else title
        canvas.drawText(clean, rect.centerX(), top + 146f * scale, textPaint)

        // Hero stats grid
        val cx1 = left + cardW * 0.27f
        val cx2 = left + cardW * 0.73f
        drawStatColumn(canvas, cx1, top + 275f * scale, scale * 1.15f, labels.distance, GeoUtils.formatDistance(stats.distanceMeters), Color.parseColor("#F1F5F2"), aInt)
        drawStatColumn(canvas, cx2, top + 275f * scale, scale * 1.15f, labels.gain, "+${stats.elevationGainM.toInt()} m", Color.parseColor("#2ED3B7"), aInt)
        drawStatColumn(canvas, cx1, top + 415f * scale, scale * 1.1f, labels.maxAlt, "${stats.maxAltitudeM.toInt()} m", Color.parseColor("#F5C451"), aInt)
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
