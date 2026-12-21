package com.example.maps

import android.graphics.Camera
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BoundingBox
import com.example.data.GeoUtils
import com.example.data.LayerBlendMode
import com.example.data.MapSourceEntity
import com.example.data.RouteColorMode
import com.example.data.TileMode
import com.example.data.TrackNoteEntity
import com.example.data.TrackPointEntity
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.SlatePineBg
import com.example.ui.theme.SlatePineOutlineSubtle
import com.example.ui.theme.SummitGold
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared 3D perspective camera transform helper used by both TileMapCanvas and ReliveFrameRenderer.
 * Tilts the flat map around X for an authentic sat-nav / Relive 3D flyover feel with horizon haze.
 */
object Map3DCamera {
    const val MAX_POV_TILT_DEG = 56f

    fun buildPerspectiveMatrix(
        pivotX: Float,
        pivotY: Float,
        rotationDeg: Float,
        tiltDeg: Float,
        viewW: Float,
        viewH: Float,
        zoomBoost: Float = 1.0f
    ): Matrix {
        val mat = Matrix()
        if (abs(tiltDeg) < 0.2f && abs(rotationDeg) < 0.2f && abs(zoomBoost - 1f) < 0.005f) {
            return mat
        }
        val cam = Camera()
        cam.save()
        val camDist = -(maxOf(viewW, viewH) / 72f) * 1.18f
        cam.setLocation(0f, 0f, camDist.coerceAtMost(-10f))
        if (abs(tiltDeg) >= 0.2f) {
            cam.rotateX(tiltDeg)
        }
        if (abs(rotationDeg) >= 0.2f) {
            cam.rotateZ(-rotationDeg)
        }
        cam.getMatrix(mat)
        cam.restore()
        if (abs(zoomBoost - 1f) >= 0.005f) {
            mat.preScale(zoomBoost, zoomBoost)
        }
        mat.preTranslate(-pivotX, -pivotY)
        mat.postTranslate(pivotX, pivotY)
        return mat
    }
}

/**
 * High-performance Compose dual-layer raster tile map with:
 * - Real-time cross-fade opacity OR vertical split-curtain ("Before / After") compare
 * - Smooth North-up (0° flat) and true 3D Perspective POV Navigator mode (56° tilt + horizon haze)
 * - 3D-elevated track ribbon with soft ground shadow when elevation data exists
 * - Ghost tracks overlay for orienting across saved .gpx trails
 * - Quick field note pins
 * - Selectable route coloring (Solid, Elevation, Speed, Grade)
 * - Silent parent-tile overzoom when offline or while loading
 */
@Composable
fun TileMapCanvas(
    tileEngine: LocalTileEngine,
    baseSource: MapSourceEntity?,
    overlaySource: MapSourceEntity?,
    overlayOpacity: Float,
    blendMode: LayerBlendMode = LayerBlendMode.FADE,
    curtainPosition: Float = 0.5f,
    tileMode: TileMode,
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    onCameraChange: (lat: Double, lon: Double, zoom: Float) -> Unit,
    trackPoints: List<TrackPointEntity> = emptyList(),
    ghostTracks: List<List<TrackPointEntity>> = emptyList(),
    fieldNotes: List<TrackNoteEntity> = emptyList(),
    routeColorMode: RouteColorMode = RouteColorMode.SOLID,
    currentGpsLat: Double? = null,
    currentGpsLon: Double? = null,
    currentAccuracyM: Float = 0f,
    bearingDeg: Float = 0f,
    isPovMode: Boolean = false,
    showDownloadBox: Boolean = false,
    onVisibleBoundsChanged: ((BoundingBox) -> Unit)? = null,
    peakPoint: Pair<Double, Double>? = null,
    modifier: Modifier = Modifier
) {
    val tileRevision by tileEngine.tileRevision.collectAsStateWithLifecycle()
    val targetRotation = if (isPovMode) -bearingDeg else 0f
    val targetTilt = if (isPovMode) Map3DCamera.MAX_POV_TILT_DEG else 0f

    val smoothRotation by animateFloatAsState(
        targetValue = targetRotation,
        animationSpec = tween(durationMillis = 360),
        label = "map_pov_rotation"
    )
    val smoothTilt by animateFloatAsState(
        targetValue = targetTilt,
        animationSpec = tween(durationMillis = 420),
        label = "map_pov_tilt"
    )

    val metricData = remember(trackPoints, routeColorMode) {
        GeoUtils.computeRouteMetrics(trackPoints, routeColorMode)
    }

    val basePaint = remember {
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = 255 }
    }
    val overlayPaint = remember {
        Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SlatePineBg)
            .pointerInput(centerLat, centerLon, zoom, smoothRotation, smoothTilt) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val newZoom = (zoom + ln(gestureZoom.toDouble()).toFloat() / ln(2.0).toFloat())
                        .coerceIn(3.0f, 18.0f)
                    val tiltRad = Math.toRadians(smoothTilt.toDouble())
                    val unTiltY = pan.y / cos(tiltRad).coerceAtLeast(0.45).toFloat()
                    val rad = Math.toRadians(-smoothRotation.toDouble())
                    val worldPanX = (pan.x * cos(rad) - unTiltY * sin(rad)).toFloat()
                    val worldPanY = (pan.x * sin(rad) + unTiltY * cos(rad)).toFloat()
                    val worldSizePx = 256.0 * 2.0.pow(zoom.toDouble())
                    val (wx, wy) = GeoUtils.latLonToWorldNormalized(centerLat, centerLon)
                    val newWx = (wx - worldPanX / worldSizePx).coerceIn(0.0, 1.0)
                    val newWy = (wy - worldPanY / worldSizePx).coerceIn(0.0, 1.0)
                    val (newLat, newLon) = GeoUtils.worldNormalizedToLatLon(newWx, newWy)
                    onCameraChange(newLat, newLon, newZoom)
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val _rev = tileRevision

            val zInt = zoom.roundToInt().coerceIn(2, 18)
            val scaleFactor = 2.0.pow((zoom - zInt).toDouble()).toFloat()
            val tileSizePx = 256f * scaleFactor
            val numTiles = 1 shl zInt

            val (centerWx, centerWy) = GeoUtils.latLonToWorldNormalized(centerLat, centerLon)
            val worldPx = numTiles * tileSizePx
            val centerPxX = (centerWx * worldPx).toFloat()
            val centerPxY = (centerWy * worldPx).toFloat()

            val tiltFrac = (smoothTilt / Map3DCamera.MAX_POV_TILT_DEG).coerceIn(0f, 1f)
            val pivotX = size.width / 2f
            val pivotY = size.height * (0.50f + 0.14f * tiltFrac)

            val leftWorldPx = centerPxX - pivotX
            val topWorldPx = centerPxY - pivotY

            if (onVisibleBoundsChanged != null) {
                val tl = GeoUtils.worldNormalizedToLatLon(
                    ((centerPxX - size.width / 2f) / worldPx).toDouble(),
                    ((centerPxY - size.height / 2f) / worldPx).toDouble()
                )
                val br = GeoUtils.worldNormalizedToLatLon(
                    ((centerPxX + size.width / 2f) / worldPx).toDouble(),
                    ((centerPxY + size.height / 2f) / worldPx).toDouble()
                )
                onVisibleBoundsChanged(BoundingBox(br.first, tl.second, tl.first, br.second))
            }

            val isTransformed = abs(smoothRotation) > 0.3f || abs(smoothTilt) > 0.3f
            val drawRadius = when {
                tiltFrac > 0.15f -> hypot(size.width.toDouble(), size.height.toDouble()).toFloat() * 1.15f
                isTransformed -> hypot(size.width.toDouble(), size.height.toDouble()).toFloat() * 0.65f
                else -> maxOf(size.width, size.height) * 0.55f
            }
            val minTileX = floor((centerPxX - drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)
            val maxTileX = floor((centerPxX + drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)
            val minTileY = floor((centerPxY - drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)
            val maxTileY = floor((centerPxY + drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)

            val perspMatrix = Map3DCamera.buildPerspectiveMatrix(
                pivotX = pivotX,
                pivotY = pivotY,
                rotationDeg = smoothRotation,
                tiltDeg = smoothTilt,
                viewW = size.width,
                viewH = size.height,
                zoomBoost = 1f + 0.14f * tiltFrac
            )
            val ptBuf = FloatArray(2)

            fun worldScreen(lat: Double, lon: Double): Offset {
                val (wx, wy) = GeoUtils.latLonToWorldNormalized(lat, lon)
                return Offset(
                    x = (wx * worldPx).toFloat() - leftWorldPx,
                    y = (wy * worldPx).toFloat() - topWorldPx
                )
            }

            fun projectedScreen(lat: Double, lon: Double): Offset {
                val w = worldScreen(lat, lon)
                ptBuf[0] = w.x
                ptBuf[1] = w.y
                perspMatrix.mapPoints(ptBuf)
                return Offset(ptBuf[0], ptBuf[1])
            }

            val hasOverlay = overlaySource != null && overlaySource.id != baseSource?.id

            // 1. BASE raster layer in 2D or true 3D tilted perspective
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.save()
                if (isTransformed) nc.concat(perspMatrix)
                drawCartographicGrid(leftWorldPx, topWorldPx, tileSizePx, drawRadius)
                if (baseSource != null) {
                    basePaint.alpha = 255
                    drawRasterLayerNative(
                        nc, tileEngine, baseSource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                        leftWorldPx, topWorldPx, tileSizePx, tileMode, basePaint
                    )
                }
                nc.restore()
            }

            // 2. OVERLAY raster layer: Cross-Fade OR upright Vertical Split-Curtain ("Before / After")
            if (hasOverlay && overlaySource != null) {
                if (blendMode == LayerBlendMode.CURTAIN) {
                    val splitX = (size.width * curtainPosition.coerceIn(0.02f, 0.98f))
                    clipRect(left = splitX, top = 0f, right = size.width, bottom = size.height) {
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            if (isTransformed) nc.concat(perspMatrix)
                            overlayPaint.alpha = 255
                            drawRasterLayerNative(
                                nc, tileEngine, overlaySource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                                leftWorldPx, topWorldPx, tileSizePx, tileMode, overlayPaint
                            )
                            nc.restore()
                        }
                    }
                    // Crisp upright vertical split divider line & handle
                    drawLine(
                        color = Color(0xEEFFFFFF),
                        start = Offset(splitX, 0f),
                        end = Offset(splitX, size.height),
                        strokeWidth = 3.5f
                    )
                    drawCircle(color = Color(0xDD101915), radius = 16f, center = Offset(splitX, size.height * 0.44f))
                    drawCircle(color = Color.White, radius = 14f, center = Offset(splitX, size.height * 0.44f), style = Stroke(width = 3f))
                    drawCircle(color = AlpineOrange, radius = 5f, center = Offset(splitX, size.height * 0.44f))
                } else if (overlayOpacity > 0.01f) {
                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        nc.save()
                        if (isTransformed) nc.concat(perspMatrix)
                        overlayPaint.alpha = (overlayOpacity.coerceIn(0f, 1f) * 255f).roundToInt()
                        drawRasterLayerNative(
                            nc, tileEngine, overlaySource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                            leftWorldPx, topWorldPx, tileSizePx, tileMode, overlayPaint
                        )
                        nc.restore()
                    }
                }
            }

            // Soft alpine horizon atmospheric fade when in 3D POV mode
            if (tiltFrac > 0.05f) {
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF1A2932).copy(alpha = 0.88f * tiltFrac),
                        0.18f to Color(0xFF23383B).copy(alpha = 0.46f * tiltFrac),
                        0.36f to Color.Transparent
                    ),
                    size = Size(size.width, size.height * 0.36f)
                )
            }

            // 3. Projected Ghost tracks, 3D-elevated active route, notes, peak pin & GPS chevron
            if (ghostTracks.isNotEmpty()) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                for (ghost in ghostTracks) {
                    if (ghost.size < 2) continue
                    for ((_, seg) in ghost.groupBy { it.segmentIndex }) {
                        if (seg.size < 2) continue
                        val path = Path()
                        val f = projectedScreen(seg.first().lat, seg.first().lon)
                        path.moveTo(f.x, f.y)
                        for (i in 1 until seg.size) {
                            val p = projectedScreen(seg[i].lat, seg[i].lon)
                            path.lineTo(p.x, p.y)
                        }
                        drawPath(
                            path = path,
                            color = Color(0x992ED3B7),
                            style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash)
                        )
                    }
                }
            }

            if (trackPoints.size >= 2) {
                val minEle = trackPoints.minOf { it.ele }
                val maxEle = trackPoints.maxOf { it.ele }
                val eleSpan = (maxEle - minEle).coerceAtLeast(15.0)
                val maxLiftPx = 56f * tiltFrac

                fun elevatedScreen(pt: TrackPointEntity): Offset {
                    val base = projectedScreen(pt.lat, pt.lon)
                    val lift = (((pt.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
                    return Offset(base.x, base.y - lift)
                }

                // Draw subtle ground shadow & vertical elevation curtain in 3D POV mode
                if (tiltFrac > 0.1f) {
                    val shadowPath = Path()
                    var lastSeg = -1
                    for (i in trackPoints.indices) {
                        val pt = trackPoints[i]
                        val g = projectedScreen(pt.lat, pt.lon)
                        if (pt.segmentIndex != lastSeg) {
                            shadowPath.moveTo(g.x, g.y)
                            lastSeg = pt.segmentIndex
                        } else {
                            shadowPath.lineTo(g.x, g.y)
                        }
                        val e = elevatedScreen(pt)
                        if (i % 2 == 0) {
                            drawLine(
                                color = AlpineOrange.copy(alpha = 0.24f * tiltFrac),
                                start = g,
                                end = e,
                                strokeWidth = 2.5f
                            )
                        }
                    }
                    drawPath(
                        path = shadowPath,
                        color = Color(0x66060B09),
                        style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                val grouped = trackPoints.groupBy { it.segmentIndex }
                for ((_, seg) in grouped) {
                    if (seg.size < 2) continue
                    val casing = Path()
                    val first = elevatedScreen(seg.first())
                    casing.moveTo(first.x, first.y)
                    for (i in 1 until seg.size) {
                        val pt = elevatedScreen(seg[i])
                        casing.lineTo(pt.x, pt.y)
                    }
                    drawPath(
                        path = casing,
                        color = Color(0xCC0A110E),
                        style = Stroke(width = 11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                if (routeColorMode == RouteColorMode.SOLID) {
                    for ((_, seg) in grouped) {
                        if (seg.size < 2) continue
                        val path = Path()
                        val first = elevatedScreen(seg.first())
                        path.moveTo(first.x, first.y)
                        for (i in 1 until seg.size) {
                            val pt = elevatedScreen(seg[i])
                            path.lineTo(pt.x, pt.y)
                        }
                        drawPath(
                            path = path,
                            color = AlpineOrange,
                            style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                } else {
                    for (i in 1 until trackPoints.size) {
                        val a = trackPoints[i - 1]
                        val b = trackPoints[i]
                        if (a.segmentIndex != b.segmentIndex) continue
                        val color = Color(GeoUtils.metricColorArgb(metricData.values[i], routeColorMode))
                        drawLine(
                            color = color,
                            start = elevatedScreen(a),
                            end = elevatedScreen(b),
                            strokeWidth = 6.5f,
                            cap = StrokeCap.Round
                        )
                    }
                }

                val startPt = elevatedScreen(trackPoints.first())
                val endPt = elevatedScreen(trackPoints.last())
                drawCircle(color = Color.White, radius = 9f, center = startPt)
                drawCircle(color = GlacierTeal, radius = 6f, center = startPt)
                drawCircle(color = Color.White, radius = 9f, center = endPt)
                drawCircle(color = AlpineOrange, radius = 6f, center = endPt)
            }

            // Quick field note pins
            fieldNotes.forEach { note ->
                val np = projectedScreen(note.lat, note.lon)
                drawCircle(color = Color.White, radius = 9f, center = np)
                drawCircle(color = SummitGold, radius = 6f, center = np)
            }

            // Summit Peak marker
            if (peakPoint != null) {
                val pk = projectedScreen(peakPoint.first, peakPoint.second)
                drawCircle(color = Color(0x55F5C451), radius = 18f, center = pk)
                drawCircle(color = SummitGold, radius = 9f, center = pk)
                drawCircle(color = SlatePineBg, radius = 4f, center = pk)
            }

            // Live GPS puck / upright 3D navigator chevron
            if (currentGpsLat != null && currentGpsLon != null) {
                val gpsPt = projectedScreen(currentGpsLat, currentGpsLon)
                val metersPerPx = 156543.03392 * cos(Math.toRadians(currentGpsLat)) / 2.0.pow(zoom.toDouble())
                val accRadius = (currentAccuracyM / metersPerPx).toFloat().coerceIn(14f, 90f)
                drawCircle(
                    color = Color(0x282ED3B7),
                    radius = accRadius * (1f - 0.25f * tiltFrac),
                    center = gpsPt
                )

                if (isPovMode) {
                    val chev = Path().apply {
                        moveTo(gpsPt.x, gpsPt.y - 22f)
                        lineTo(gpsPt.x + 15f, gpsPt.y + 13f)
                        lineTo(gpsPt.x, gpsPt.y + 5f)
                        lineTo(gpsPt.x - 15f, gpsPt.y + 13f)
                        close()
                    }
                    drawPath(chev, color = Color.White, style = Stroke(width = 5f, join = StrokeJoin.Round))
                    drawPath(chev, color = GlacierTeal)
                } else {
                    drawCircle(color = Color.White, radius = 12f, center = gpsPt)
                    drawCircle(color = GlacierTeal, radius = 8f, center = gpsPt)
                }
            }

            // 4. Optional Offline Download Area framing guide
            if (showDownloadBox) {
                val marginX = size.width * 0.12f
                val marginY = size.height * 0.20f
                val boxW = size.width - marginX * 2f
                val boxH = size.height - marginY * 2f
                drawRect(
                    color = Color(0x182ED3B7),
                    topLeft = Offset(marginX, marginY),
                    size = Size(boxW, boxH)
                )
                drawRect(
                    color = GlacierTeal,
                    topLeft = Offset(marginX, marginY),
                    size = Size(boxW, boxH),
                    style = Stroke(
                        width = 4f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f))
                    )
                )
            }
        }
    }
}

private fun DrawScope.drawCartographicGrid(
    leftWorldPx: Float,
    topWorldPx: Float,
    tileSizePx: Float,
    pad: Float
) {
    val startX = -(leftWorldPx % tileSizePx) - pad * 0.35f
    val startY = -(topWorldPx % tileSizePx) - pad * 0.35f
    var x = startX
    while (x < size.width + pad * 0.35f) {
        drawLine(SlatePineOutlineSubtle, Offset(x, -pad * 0.35f), Offset(x, size.height + pad * 0.35f), strokeWidth = 1f)
        x += tileSizePx
    }
    var y = startY
    while (y < size.height + pad * 0.35f) {
        drawLine(SlatePineOutlineSubtle, Offset(-pad * 0.35f, y), Offset(size.width + pad * 0.35f, y), strokeWidth = 1f)
        y += tileSizePx
    }
}

private fun drawRasterLayerNative(
    nc: android.graphics.Canvas,
    tileEngine: LocalTileEngine,
    source: MapSourceEntity,
    zInt: Int,
    minTileX: Int,
    maxTileX: Int,
    minTileY: Int,
    maxTileY: Int,
    leftWorldPx: Float,
    topWorldPx: Float,
    tileSizePx: Float,
    tileMode: TileMode,
    paint: Paint
) {
    val dst = RectF()
    val src = Rect()
    for (tx in minTileX..maxTileX) {
        for (ty in minTileY..maxTileY) {
            val left = tx * tileSizePx - leftWorldPx
            val top = ty * tileSizePx - topWorldPx
            dst.set(left - 0.6f, top - 0.6f, left + tileSizePx + 1.5f, top + tileSizePx + 1.5f)

            val exact = tileEngine.getMemoryTile(source.id, zInt, tx, ty)
            if (exact != null && !exact.isRecycled) {
                nc.drawBitmap(exact, null, dst, paint)
            } else {
                val ancestor = tileEngine.findCachedAncestor(source.id, zInt, tx, ty, maxLevelsUp = 4)
                if (ancestor != null) {
                    val (bmp, levelsUp) = ancestor
                    val divisor = 1 shl levelsUp
                    val subW = bmp.width / divisor
                    val subH = bmp.height / divisor
                    val subX = (tx % divisor) * subW
                    val subY = (ty % divisor) * subH
                    src.set(subX, subY, subX + subW, subY + subH)
                    nc.drawBitmap(bmp, src, dst, paint)
                }
                tileEngine.requestTileAsync(source, zInt, tx, ty, tileMode)
            }
        }
    }
}
