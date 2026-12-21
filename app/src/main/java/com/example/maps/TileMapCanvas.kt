package com.example.maps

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * High-performance Compose dual-layer raster tile map with:
 * - Real-time cross-fade opacity OR vertical split-curtain ("Prima / Dopo") compare
 * - Smooth Nord-in-alto (0°) and POV Navigatore (heading-up rotation) modes
 * - Ghost tracks overlay for orienting across saved .gpx trails
 * - Quick field notes pins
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
    val smoothRotation by animateFloatAsState(
        targetValue = targetRotation,
        animationSpec = tween(durationMillis = 360),
        label = "map_pov_rotation"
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
            .pointerInput(centerLat, centerLon, zoom, smoothRotation) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val newZoom = (zoom + ln(gestureZoom.toDouble()).toFloat() / ln(2.0).toFloat())
                        .coerceIn(3.0f, 18.0f)
                    val rad = Math.toRadians(-smoothRotation.toDouble())
                    val worldPanX = (pan.x * cos(rad) - pan.y * sin(rad)).toFloat()
                    val worldPanY = (pan.x * sin(rad) + pan.y * cos(rad)).toFloat()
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

            val pivotX = size.width / 2f
            val pivotY = if (isPovMode) size.height * 0.54f else size.height / 2f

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

            val drawRadius = if (kotlin.math.abs(smoothRotation) > 0.5f) {
                hypot(size.width.toDouble(), size.height.toDouble()).toFloat() * 0.65f
            } else {
                maxOf(size.width, size.height) * 0.55f
            }
            val minTileX = floor((centerPxX - drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)
            val maxTileX = floor((centerPxX + drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)
            val minTileY = floor((centerPxY - drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)
            val maxTileY = floor((centerPxY + drawRadius) / tileSizePx).toInt().coerceIn(0, numTiles - 1)

            fun latLonToScreen(lat: Double, lon: Double): Offset {
                val (wx, wy) = GeoUtils.latLonToWorldNormalized(lat, lon)
                return Offset(
                    x = (wx * worldPx).toFloat() - leftWorldPx,
                    y = (wy * worldPx).toFloat() - topWorldPx
                )
            }

            val hasOverlay = overlaySource != null && overlaySource.id != baseSource?.id

            // 1. BASE raster layer (full canvas)
            rotate(degrees = smoothRotation, pivot = Offset(pivotX, pivotY)) {
                drawCartographicGrid(leftWorldPx, topWorldPx, tileSizePx, drawRadius)
                if (baseSource != null) {
                    basePaint.alpha = 255
                    drawRasterLayer(
                        tileEngine, baseSource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                        leftWorldPx, topWorldPx, tileSizePx, tileMode, basePaint
                    )
                }
            }

            // 2. OVERLAY raster layer: either Cross-Fade OR upright Vertical Split-Curtain ("Prima / Dopo")
            if (hasOverlay && overlaySource != null) {
                if (blendMode == LayerBlendMode.CURTAIN) {
                    val splitX = (size.width * curtainPosition.coerceIn(0.02f, 0.98f))
                    clipRect(left = splitX, top = 0f, right = size.width, bottom = size.height) {
                        rotate(degrees = smoothRotation, pivot = Offset(pivotX, pivotY)) {
                            overlayPaint.alpha = 255
                            drawRasterLayer(
                                tileEngine, overlaySource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                                leftWorldPx, topWorldPx, tileSizePx, tileMode, overlayPaint
                            )
                        }
                    }
                    // Crisp vertical split divider line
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
                    rotate(degrees = smoothRotation, pivot = Offset(pivotX, pivotY)) {
                        overlayPaint.alpha = (overlayOpacity.coerceIn(0f, 1f) * 255f).roundToInt()
                        drawRasterLayer(
                            tileEngine, overlaySource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                            leftWorldPx, topWorldPx, tileSizePx, tileMode, overlayPaint
                        )
                    }
                }
            }

            // 3. Ghost tracks, active colored track, notes, peak pin & live GPS
            rotate(degrees = smoothRotation, pivot = Offset(pivotX, pivotY)) {
                // Subtle ghost tracks for saved .gpx routes
                if (ghostTracks.isNotEmpty()) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                    for (ghost in ghostTracks) {
                        if (ghost.size < 2) continue
                        for ((_, seg) in ghost.groupBy { it.segmentIndex }) {
                            if (seg.size < 2) continue
                            val path = Path()
                            val f = latLonToScreen(seg.first().lat, seg.first().lon)
                            path.moveTo(f.x, f.y)
                            for (i in 1 until seg.size) {
                                val p = latLonToScreen(seg[i].lat, seg[i].lon)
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

                // Active GPX track (solid OR metric gradient: Elevation / Speed / Grade)
                if (trackPoints.size >= 2) {
                    val grouped = trackPoints.groupBy { it.segmentIndex }
                    for ((_, seg) in grouped) {
                        if (seg.size < 2) continue
                        val casing = Path()
                        val first = latLonToScreen(seg.first().lat, seg.first().lon)
                        casing.moveTo(first.x, first.y)
                        for (i in 1 until seg.size) {
                            val pt = latLonToScreen(seg[i].lat, seg[i].lon)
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
                            val first = latLonToScreen(seg.first().lat, seg.first().lon)
                            path.moveTo(first.x, first.y)
                            for (i in 1 until seg.size) {
                                val pt = latLonToScreen(seg[i].lat, seg[i].lon)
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
                                start = latLonToScreen(a.lat, a.lon),
                                end = latLonToScreen(b.lat, b.lon),
                                strokeWidth = 6.5f,
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    val startPt = latLonToScreen(trackPoints.first().lat, trackPoints.first().lon)
                    val endPt = latLonToScreen(trackPoints.last().lat, trackPoints.last().lon)
                    drawCircle(color = Color.White, radius = 9f, center = startPt)
                    drawCircle(color = GlacierTeal, radius = 6f, center = startPt)
                    drawCircle(color = Color.White, radius = 9f, center = endPt)
                    drawCircle(color = AlpineOrange, radius = 6f, center = endPt)
                }

                // Quick field note pins
                fieldNotes.forEach { note ->
                    val np = latLonToScreen(note.lat, note.lon)
                    drawCircle(color = Color.White, radius = 9f, center = np)
                    drawCircle(color = SummitGold, radius = 6f, center = np)
                }

                // Summit Peak marker
                if (peakPoint != null) {
                    val pk = latLonToScreen(peakPoint.first, peakPoint.second)
                    drawCircle(color = Color(0x55F5C451), radius = 18f, center = pk)
                    drawCircle(color = SummitGold, radius = 9f, center = pk)
                    drawCircle(color = SlatePineBg, radius = 4f, center = pk)
                }

                // Live GPS puck / directional navigator chevron
                if (currentGpsLat != null && currentGpsLon != null) {
                    val gpsPt = latLonToScreen(currentGpsLat, currentGpsLon)
                    val metersPerPx = 156543.03392 * cos(Math.toRadians(currentGpsLat)) / 2.0.pow(zoom.toDouble())
                    val accRadius = (currentAccuracyM / metersPerPx).toFloat().coerceIn(14f, 90f)
                    drawCircle(color = Color(0x282ED3B7), radius = accRadius, center = gpsPt)

                    if (isPovMode) {
                        rotate(degrees = bearingDeg, pivot = gpsPt) {
                            val chev = Path().apply {
                                moveTo(gpsPt.x, gpsPt.y - 20f)
                                lineTo(gpsPt.x + 14f, gpsPt.y + 13f)
                                lineTo(gpsPt.x, gpsPt.y + 5f)
                                lineTo(gpsPt.x - 14f, gpsPt.y + 13f)
                                close()
                            }
                            drawPath(chev, color = Color.White, style = Stroke(width = 5f, join = StrokeJoin.Round))
                            drawPath(chev, color = GlacierTeal)
                        }
                    } else {
                        drawCircle(color = Color.White, radius = 12f, center = gpsPt)
                        drawCircle(color = GlacierTeal, radius = 8f, center = gpsPt)
                    }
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
    val startX = -(leftWorldPx % tileSizePx) - pad * 0.3f
    val startY = -(topWorldPx % tileSizePx) - pad * 0.3f
    var x = startX
    while (x < size.width + pad * 0.3f) {
        drawLine(SlatePineOutlineSubtle, Offset(x, -pad * 0.3f), Offset(x, size.height + pad * 0.3f), strokeWidth = 1f)
        x += tileSizePx
    }
    var y = startY
    while (y < size.height + pad * 0.3f) {
        drawLine(SlatePineOutlineSubtle, Offset(-pad * 0.3f, y), Offset(size.width + pad * 0.3f, y), strokeWidth = 1f)
        y += tileSizePx
    }
}

private fun DrawScope.drawRasterLayer(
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
    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        for (tx in minTileX..maxTileX) {
            for (ty in minTileY..maxTileY) {
                val left = tx * tileSizePx - leftWorldPx
                val top = ty * tileSizePx - topWorldPx
                dst.set(left - 0.6f, top - 0.6f, left + tileSizePx + 1.4f, top + tileSizePx + 1.4f)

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
}
