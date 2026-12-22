package com.example.maps

import android.graphics.Camera
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.BoundingBox
import com.example.data.GeoUtils
import com.example.data.MapSourceEntity
import com.example.data.MeasuredPoint
import com.example.data.RouteColorMode
import com.example.data.TileMode
import com.example.data.TrackNoteEntity
import com.example.data.TrackPointEntity
import com.example.data.ViewpointCategory
import com.example.data.ViewpointEntity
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
 * Tilts the flat map around X for an authentic, comfortable 3D flyover feel with horizon haze.
 */
object Map3DCamera {
    const val MAX_POV_TILT_DEG = 46f
    const val MIN_CLIP_W = 0.14f

    data class HomogeneousPoint(val x: Float, val y: Float, val w: Float) {
        val isInFront: Boolean get() = w > MIN_CLIP_W
        fun toScreen(): Pair<Float, Float> = (x / w) to (y / w)
    }

    fun projectHomogeneous(matValues: FloatArray, x: Float, y: Float): HomogeneousPoint {
        val ox = matValues[Matrix.MSCALE_X] * x + matValues[Matrix.MSKEW_X] * y + matValues[Matrix.MTRANS_X]
        val oy = matValues[Matrix.MSKEW_Y] * x + matValues[Matrix.MSCALE_Y] * y + matValues[Matrix.MTRANS_Y]
        val ow = matValues[Matrix.MPERSP_0] * x + matValues[Matrix.MPERSP_1] * y + matValues[Matrix.MPERSP_2]
        return HomogeneousPoint(ox, oy, ow)
    }

    /**
     * Clips a segment in homogeneous coordinates against the camera near plane (w = minW)
     * BEFORE perspective divide so points behind the camera never flip across w = 0.
     */
    fun clipSegmentByW(
        a: HomogeneousPoint,
        b: HomogeneousPoint,
        minW: Float = MIN_CLIP_W
    ): Pair<Pair<Float, Float>, Pair<Float, Float>>? {
        val aIn = a.w > minW
        val bIn = b.w > minW
        if (!aIn && !bIn) return null
        val ax: Float
        val ay: Float
        val aw: Float
        val bx: Float
        val by: Float
        val bw: Float
        if (aIn && bIn) {
            ax = a.x; ay = a.y; aw = a.w
            bx = b.x; by = b.y; bw = b.w
        } else if (aIn) {
            val denom = (b.w - a.w).let { if (abs(it) < 1e-6f) 1e-6f else it }
            val t = ((minW - a.w) / denom).coerceIn(0f, 1f)
            ax = a.x; ay = a.y; aw = a.w
            bx = a.x + (b.x - a.x) * t
            by = a.y + (b.y - a.y) * t
            bw = minW
        } else {
            val denom = (b.w - a.w).let { if (abs(it) < 1e-6f) 1e-6f else it }
            val t = ((minW - a.w) / denom).coerceIn(0f, 1f)
            ax = a.x + (b.x - a.x) * t
            ay = a.y + (b.y - a.y) * t
            aw = minW
            bx = b.x; by = b.y; bw = b.w
        }
        return (ax / aw to ay / aw) to (bx / bw to by / bw)
    }

    fun buildPerspectiveMatrix(
        pivotX: Float,
        pivotY: Float,
        rotationDeg: Float,
        tiltDeg: Float,
        viewW: Float,
        viewH: Float,
        zoomBoost: Float = 1.0f,
        depthFactor: Float = 1.18f
    ): Matrix {
        val mat = Matrix()
        if (abs(tiltDeg) < 0.2f && abs(rotationDeg) < 0.2f && abs(zoomBoost - 1f) < 0.005f) {
            return mat
        }
        val cam = Camera()
        cam.save()
        val camDist = -(maxOf(viewW, viewH) / 72f) * depthFactor.coerceIn(0.62f, 2.0f)
        cam.setLocation(0f, 0f, camDist.coerceAtMost(-8f))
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
 * - Real-time cross-fade overlay opacity
 * - Smooth North-up (0° flat) and calm 3D Perspective POV Navigator mode (46° tilt + horizon haze)
 * - 3D-elevated track ribbon with soft ground shadow when elevation data exists
 * - Ghost tracks overlay for orienting across saved .gpx trails
 * - Quick field note pins & persistent MyTrail-style Viewpoints (tap to inspect, long-press to pin)
 * - Selectable route coloring (Solid, Elevation, Speed, Grade)
 * - Silent parent-tile overzoom when offline or while loading
 */
@Composable
fun TileMapCanvas(
    tileEngine: LocalTileEngine,
    baseSource: MapSourceEntity?,
    overlaySource: MapSourceEntity?,
    overlayOpacity: Float,
    tileMode: TileMode,
    centerLat: Double,
    centerLon: Double,
    zoom: Float,
    onCameraChange: (lat: Double, lon: Double, zoom: Float) -> Unit,
    trackPoints: List<TrackPointEntity> = emptyList(),
    ghostTracks: List<List<TrackPointEntity>> = emptyList(),
    navRoutePoints: List<com.example.nav.NavRoutePoint> = emptyList(),
    navFollowTrackStartIndex: Int = 0,
    plannedRoutePoints: List<com.example.nav.NavRoutePoint> = emptyList(),
    plannedDirectRanges: List<IntRange> = emptyList(),
    plannerWaypoints: List<com.example.nav.PlannerWaypoint> = emptyList(),
    selectedPlannerIndex: Int? = null,
    avoidPoints: List<com.example.nav.NavRoutePoint> = emptyList(),
    fieldNotes: List<TrackNoteEntity> = emptyList(),
    viewpoints: List<ViewpointEntity> = emptyList(),
    measuredPoint: MeasuredPoint? = null,
    onMapTap: ((lat: Double, lon: Double) -> Unit)? = null,
    onPlannerWaypointClick: ((Int) -> Unit)? = null,
    onAvoidPointClick: ((Int) -> Unit)? = null,
    onMapLongPress: ((lat: Double, lon: Double) -> Unit)? = null,
    onViewpointClick: ((ViewpointEntity) -> Unit)? = null,
    routeColorMode: RouteColorMode = RouteColorMode.SOLID,
    currentGpsLat: Double? = null,
    currentGpsLon: Double? = null,
    currentAccuracyM: Float = 0f,
    bearingDeg: Float = 0f,
    isPovMode: Boolean = false,
    rotateMapByBearing: Boolean = false,
    showDownloadBox: Boolean = false,
    onVisibleBoundsChanged: ((BoundingBox) -> Unit)? = null,
    peakPoint: Pair<Double, Double>? = null,
    modifier: Modifier = Modifier
) {
    val tileRevision by tileEngine.tileRevision.collectAsStateWithLifecycle()
    val shouldRotate = isPovMode || rotateMapByBearing

    // Track shortest-arc rotation continuously so 359° -> 1° never spins full-circle
    var continuousTargetRot by remember { mutableFloatStateOf(if (shouldRotate) -bearingDeg else 0f) }
    val rawTargetRot = if (shouldRotate) -bearingDeg else 0f
    LaunchedEffect(rawTargetRot) {
        var delta = (rawTargetRot - (continuousTargetRot % 360f))
        while (delta > 180f) delta -= 360f
        while (delta < -180f) delta += 360f
        continuousTargetRot += delta
    }

    val targetTilt = if (isPovMode) Map3DCamera.MAX_POV_TILT_DEG else 0f

    val smoothRotation by animateFloatAsState(
        targetValue = continuousTargetRot,
        animationSpec = tween(durationMillis = 650),
        label = "map_pov_rotation"
    )
    val smoothTilt by animateFloatAsState(
        targetValue = targetTilt,
        animationSpec = tween(durationMillis = 520),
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
    val vpLabelPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.parseColor("#F1F5F2")
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }
    val vpLabelBgPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(215, 16, 24, 20)
        }
    }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val hitRadiusPx = with(density) { 36.dp.toPx() }
    val plannerHitRadiusPx = with(density) { 24.dp.toPx() }
    val labelTextSizePx = with(density) { 11.dp.toPx() }
    val vpLabelPadX = with(density) { 6.dp.toPx() }
    val vpLabelPadY = with(density) { 3.dp.toPx() }
    val vpLabelOffsetY = with(density) { 16.dp.toPx() }

    val curLat by rememberUpdatedState(centerLat)
    val curLon by rememberUpdatedState(centerLon)
    val curZoom by rememberUpdatedState(zoom)
    val curRot by rememberUpdatedState(smoothRotation)
    val curTilt by rememberUpdatedState(smoothTilt)
    val curViewpoints by rememberUpdatedState(viewpoints)
    val curPlannerWaypoints by rememberUpdatedState(plannerWaypoints)
    val curAvoidPoints by rememberUpdatedState(avoidPoints)
    val curOnCameraChange by rememberUpdatedState(onCameraChange)
    val curOnMapTap by rememberUpdatedState(onMapTap)
    val curOnPlannerWaypointClick by rememberUpdatedState(onPlannerWaypointClick)
    val curOnAvoidPointClick by rememberUpdatedState(onAvoidPointClick)
    val curOnLongPress by rememberUpdatedState(onMapLongPress)
    val curOnViewpointClick by rememberUpdatedState(onViewpointClick)

    fun screenToLatLon(offset: Offset): Pair<Double, Double>? {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 1f || h <= 1f) return null

        val zInt = curZoom.roundToInt().coerceIn(2, 18)
        val scaleFactor = 2.0.pow((curZoom - zInt).toDouble()).toFloat()
        val tileSizePx = 256f * scaleFactor
        val worldPx = (1 shl zInt) * tileSizePx
        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized(curLat, curLon)
        val tiltFrac = (curTilt / Map3DCamera.MAX_POV_TILT_DEG).coerceIn(0f, 1f)
        val pivotX = w / 2f
        val pivotY = h * (0.50f + 0.14f * tiltFrac)
        val leftWorldPx = (cWx * worldPx).toFloat() - pivotX
        val topWorldPx = (cWy * worldPx).toFloat() - pivotY

        val pt = floatArrayOf(offset.x, offset.y)
        if (abs(curRot) > 0.3f || abs(curTilt) > 0.3f) {
            val mat = Map3DCamera.buildPerspectiveMatrix(
                pivotX = pivotX,
                pivotY = pivotY,
                rotationDeg = curRot,
                tiltDeg = curTilt,
                viewW = w,
                viewH = h,
                zoomBoost = 1f + 0.14f * tiltFrac
            )
            val inv = Matrix()
            if (mat.invert(inv)) {
                inv.mapPoints(pt)
            }
        }
        val wx = ((pt[0] + leftWorldPx) / worldPx).toDouble()
        val wy = ((pt[1] + topWorldPx) / worldPx).toDouble()
        return GeoUtils.worldNormalizedToLatLon(wx, wy)
    }

    fun latLonToScreenApprox(lat: Double, lon: Double): Offset? {
        val w = canvasSize.width.toFloat()
        val h = canvasSize.height.toFloat()
        if (w <= 1f || h <= 1f) return null

        val zInt = curZoom.roundToInt().coerceIn(2, 18)
        val scaleFactor = 2.0.pow((curZoom - zInt).toDouble()).toFloat()
        val tileSizePx = 256f * scaleFactor
        val worldPx = (1 shl zInt) * tileSizePx
        val (cWx, cWy) = GeoUtils.latLonToWorldNormalized(curLat, curLon)
        val tiltFrac = (curTilt / Map3DCamera.MAX_POV_TILT_DEG).coerceIn(0f, 1f)
        val pivotX = w / 2f
        val pivotY = h * (0.50f + 0.14f * tiltFrac)
        val leftWorldPx = (cWx * worldPx).toFloat() - pivotX
        val topWorldPx = (cWy * worldPx).toFloat() - pivotY

        val (wx, wy) = GeoUtils.latLonToWorldNormalized(lat, lon)
        val sx = (wx * worldPx).toFloat() - leftWorldPx
        val sy = (wy * worldPx).toFloat() - topWorldPx
        if (abs(curRot) > 0.3f || abs(curTilt) > 0.3f) {
            val mat = Map3DCamera.buildPerspectiveMatrix(
                pivotX = pivotX,
                pivotY = pivotY,
                rotationDeg = curRot,
                tiltDeg = curTilt,
                viewW = w,
                viewH = h,
                zoomBoost = 1f + 0.14f * tiltFrac
            )
            val matValues = FloatArray(9).also { mat.getValues(it) }
            val hPt = Map3DCamera.projectHomogeneous(matValues, sx, sy)
            if (!hPt.isInFront) return null
            return Offset(hPt.x / hPt.w, hPt.y / hPt.w)
        }
        return Offset(sx, sy)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF121C18))
            .onSizeChanged { canvasSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { tapOffset ->
                        val avoidClick = curOnAvoidPointClick
                        if (avoidClick != null && curAvoidPoints.isNotEmpty()) {
                            var bestAvoidIdx = -1
                            var bestAvoidDist = hitRadiusPx
                            for (idx in curAvoidPoints.indices) {
                                val ap = curAvoidPoints[idx]
                                val sp = latLonToScreenApprox(ap.lat, ap.lon) ?: continue
                                val d = hypot(tapOffset.x - sp.x, tapOffset.y - sp.y)
                                if (d <= bestAvoidDist) {
                                    bestAvoidDist = d
                                    bestAvoidIdx = idx
                                }
                            }
                            if (bestAvoidIdx >= 0) {
                                avoidClick(bestAvoidIdx)
                                return@detectTapGestures
                            }
                        }

                        val wpClick = curOnPlannerWaypointClick
                        if (wpClick != null && curPlannerWaypoints.isNotEmpty()) {
                            var bestWpIdx = -1
                            var bestWpDist = plannerHitRadiusPx
                            for (idx in curPlannerWaypoints.indices) {
                                val wp = curPlannerWaypoints[idx]
                                val sp = latLonToScreenApprox(wp.lat, wp.lon) ?: continue
                                val d = hypot(tapOffset.x - sp.x, tapOffset.y - sp.y)
                                if (d <= bestWpDist) {
                                    bestWpDist = d
                                    bestWpIdx = idx
                                }
                            }
                            if (bestWpIdx >= 0) {
                                wpClick(bestWpIdx)
                                return@detectTapGestures
                            }
                        }

                        val mapTap = curOnMapTap
                        if (mapTap != null) {
                            screenToLatLon(tapOffset)?.let { (la, lo) ->
                                mapTap(la, lo)
                            }
                            return@detectTapGestures
                        }

                        val vpClick = curOnViewpointClick ?: return@detectTapGestures
                        var bestVp: ViewpointEntity? = null
                        var bestDist = hitRadiusPx
                        for (vp in curViewpoints) {
                            val sp = latLonToScreenApprox(vp.lat, vp.lon) ?: continue
                            val d = hypot(tapOffset.x - sp.x, tapOffset.y - sp.y)
                            if (d <= bestDist) {
                                bestDist = d
                                bestVp = vp
                            }
                        }
                        if (bestVp != null) {
                            vpClick(bestVp)
                        }
                    },
                    onLongPress = { pressOffset ->
                        val lp = curOnLongPress ?: return@detectTapGestures
                        screenToLatLon(pressOffset)?.let { (la, lo) ->
                            lp(la, lo)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    val newZoom = (curZoom + ln(gestureZoom.toDouble()).toFloat() / ln(2.0).toFloat())
                        .coerceIn(3.0f, 18.0f)
                    val tiltRad = Math.toRadians(curTilt.toDouble())
                    val unTiltY = pan.y / cos(tiltRad).coerceAtLeast(0.45).toFloat()
                    val rad = Math.toRadians(-curRot.toDouble())
                    val worldPanX = (pan.x * cos(rad) - unTiltY * sin(rad)).toFloat()
                    val worldPanY = (pan.x * sin(rad) + unTiltY * cos(rad)).toFloat()
                    val worldSizePx = 256.0 * 2.0.pow(curZoom.toDouble())
                    val (wx, wy) = GeoUtils.latLonToWorldNormalized(curLat, curLon)
                    val newWx = (wx - worldPanX / worldSizePx).coerceIn(0.0, 1.0)
                    val newWy = (wy - worldPanY / worldSizePx).coerceIn(0.0, 1.0)
                    val (newLat, newLon) = GeoUtils.worldNormalizedToLatLon(newWx, newWy)
                    curOnCameraChange(newLat, newLon, newZoom)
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
            val perspValues = FloatArray(9).also { perspMatrix.getValues(it) }

            fun worldScreen(lat: Double, lon: Double): Offset {
                val (wx, wy) = GeoUtils.latLonToWorldNormalized(lat, lon)
                return Offset(
                    x = (wx * worldPx).toFloat() - leftWorldPx,
                    y = (wy * worldPx).toFloat() - topWorldPx
                )
            }

            fun projectedHomogeneous(lat: Double, lon: Double): Map3DCamera.HomogeneousPoint {
                val w = worldScreen(lat, lon)
                return if (isTransformed) {
                    Map3DCamera.projectHomogeneous(perspValues, w.x, w.y)
                } else {
                    Map3DCamera.HomogeneousPoint(w.x, w.y, 1f)
                }
            }

            fun projectedScreenOrNull(lat: Double, lon: Double): Offset? {
                val h = projectedHomogeneous(lat, lon)
                if (!h.isInFront) return null
                return Offset(h.x / h.w, h.y / h.w)
            }

            fun projectedScreen(lat: Double, lon: Double): Offset {
                val h = projectedHomogeneous(lat, lon)
                val safeW = if (h.w > Map3DCamera.MIN_CLIP_W) h.w else Map3DCamera.MIN_CLIP_W
                return Offset(h.x / safeW, h.y / safeW)
            }

            // 1. BASE raster layer in 2D or tilted 3D perspective
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                nc.save()
                if (isTransformed) nc.concat(perspMatrix)
                drawCartographicGridNative(nc, size.width, size.height, leftWorldPx, topWorldPx, tileSizePx, drawRadius)
                if (baseSource != null) {
                    basePaint.alpha = 255
                    drawRasterLayerNative(
                        nc, tileEngine, baseSource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                        leftWorldPx, topWorldPx, tileSizePx, tileMode, basePaint, snapToPixels = !isTransformed
                    )
                }
                nc.restore()
            }

            // 2. OVERLAY raster layer: direct pixel-snapped alpha in 2D (zero saveLayer flicker),
            //    single-pass saveLayer in 3D/rotated mode so bilinear seams don't double-darken.
            if (overlaySource != null && overlaySource.id != baseSource?.id && overlayOpacity > 0.005f) {
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    val alphaVal = (overlayOpacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                    if (!isTransformed) {
                        nc.save()
                        overlayPaint.alpha = alphaVal
                        drawRasterLayerNative(
                            nc, tileEngine, overlaySource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                            leftWorldPx, topWorldPx, tileSizePx, tileMode, overlayPaint, snapToPixels = true
                        )
                        nc.restore()
                    } else {
                        val layerSave = if (alphaVal < 254) {
                            overlayPaint.alpha = alphaVal
                            nc.saveLayer(0f, 0f, size.width, size.height, overlayPaint)
                        } else {
                            nc.save()
                        }
                        nc.concat(perspMatrix)
                        overlayPaint.alpha = 255
                        drawRasterLayerNative(
                            nc, tileEngine, overlaySource, zInt, minTileX, maxTileX, minTileY, maxTileY,
                            leftWorldPx, topWorldPx, tileSizePx, tileMode, overlayPaint, snapToPixels = false
                        )
                        nc.restoreToCount(layerSave)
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

            fun buildClippedPath(pts: List<Pair<Double, Double>>): Path {
                val path = Path()
                if (pts.size < 2) return path
                var prevH = projectedHomogeneous(pts[0].first, pts[0].second)
                var hasOpen = false
                for (i in 1 until pts.size) {
                    val curH = projectedHomogeneous(pts[i].first, pts[i].second)
                    val seg = Map3DCamera.clipSegmentByW(prevH, curH)
                    if (seg != null) {
                        if (!hasOpen || !prevH.isInFront) {
                            path.moveTo(seg.first.first, seg.first.second)
                        }
                        path.lineTo(seg.second.first, seg.second.second)
                        hasOpen = curH.isInFront
                    } else {
                        hasOpen = false
                    }
                    prevH = curH
                }
                return path
            }

            // 3. Projected Ghost tracks, 3D-elevated active route, notes, viewpoints, peak pin & GPS chevron
            if (ghostTracks.isNotEmpty()) {
                val dash = PathEffect.dashPathEffect(floatArrayOf(12f, 10f))
                for (ghost in ghostTracks) {
                    if (ghost.size < 2) continue
                    for ((_, seg) in ghost.groupBy { it.segmentIndex }) {
                        if (seg.size < 2) continue
                        val path = buildClippedPath(seg.map { it.lat to it.lon })
                        drawPath(
                            path = path,
                            color = Color(0x992ED3B7),
                            style = Stroke(width = 4.5f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash)
                        )
                    }
                }
            }

            if (plannedRoutePoints.size >= 2) {
                val sortedDirect = plannedDirectRanges
                    .mapNotNull { r ->
                        val a = r.first.coerceIn(0, plannedRoutePoints.lastIndex)
                        val b = r.last.coerceIn(0, plannedRoutePoints.lastIndex)
                        if (b > a) a..b else null
                    }
                    .sortedBy { it.first }
                if (sortedDirect.isEmpty()) {
                    val planPath = buildClippedPath(plannedRoutePoints.map { it.lat to it.lon })
                    drawPath(
                        path = planPath,
                        color = Color(0xCC061621),
                        style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = planPath,
                        color = Color(0xFFA78BFA),
                        style = Stroke(width = 8.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                } else {
                    val directDash = PathEffect.dashPathEffect(floatArrayOf(18f, 12f))
                    var cursor = 0
                    for (r in sortedDirect) {
                        if (r.first > cursor) {
                            val osmPath = buildClippedPath(
                                plannedRoutePoints.subList(cursor, r.first + 1).map { it.lat to it.lon }
                            )
                            drawPath(
                                path = osmPath,
                                color = Color(0xCC061621),
                                style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                            drawPath(
                                path = osmPath,
                                color = Color(0xFFA78BFA),
                                style = Stroke(width = 8.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                        val directPath = buildClippedPath(
                            plannedRoutePoints.subList(r.first, r.last + 1).map { it.lat to it.lon }
                        )
                        drawPath(
                            path = directPath,
                            color = Color(0xCC061621),
                            style = Stroke(width = 13f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = directDash)
                        )
                        drawPath(
                            path = directPath,
                            color = Color(0xFFFFB020),
                            style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = directDash)
                        )
                        cursor = maxOf(cursor, r.last)
                    }
                    if (plannedRoutePoints.lastIndex > cursor) {
                        val tailOsmPath = buildClippedPath(
                            plannedRoutePoints.subList(cursor, plannedRoutePoints.size).map { it.lat to it.lon }
                        )
                        drawPath(
                            path = tailOsmPath,
                            color = Color(0xCC061621),
                            style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        drawPath(
                            path = tailOsmPath,
                            color = Color(0xFFA78BFA),
                            style = Stroke(width = 8.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            } else if (plannerWaypoints.size >= 2) {
                val previewDash = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                for (i in 0 until plannerWaypoints.lastIndex) {
                    if (plannerWaypoints[i].directToNext) {
                        val segPath = buildClippedPath(
                            listOf(
                                plannerWaypoints[i].lat to plannerWaypoints[i].lon,
                                plannerWaypoints[i + 1].lat to plannerWaypoints[i + 1].lon
                            )
                        )
                        drawPath(
                            path = segPath,
                            color = Color(0xAAFFB020),
                            style = Stroke(width = 6f, cap = StrokeCap.Round, pathEffect = previewDash)
                        )
                    }
                }
            }

            if (navRoutePoints.size >= 2) {
                val splitIdx = navFollowTrackStartIndex.coerceIn(0, navRoutePoints.lastIndex)
                val hasDistinctApproach = splitIdx > 0 && splitIdx < navRoutePoints.lastIndex

                if (hasDistinctApproach) {
                    // Draw approach transfer leg as dashed teal line leading into the GPX route
                    val approachPath = buildClippedPath(
                        navRoutePoints.subList(0, splitIdx + 1).map { it.lat to it.lon }
                    )
                    val approachDash = PathEffect.dashPathEffect(floatArrayOf(16f, 12f))
                    drawPath(
                        path = approachPath,
                        color = Color(0xCC061621),
                        style = Stroke(width = 13f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = approachDash)
                    )
                    drawPath(
                        path = approachPath,
                        color = GlacierTeal,
                        style = Stroke(width = 8f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = approachDash)
                    )

                    // Draw actual GPX follow-track leg solid and bold
                    val trackPath = buildClippedPath(
                        navRoutePoints.subList(splitIdx, navRoutePoints.size).map { it.lat to it.lon }
                    )
                    drawPath(
                        path = trackPath,
                        color = Color(0xCC061621),
                        style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = trackPath,
                        color = Color(0xFF38BDF8),
                        style = Stroke(width = 8.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    // Junction marker dot where approach connects to GPX track
                    projectedScreenOrNull(navRoutePoints[splitIdx].lat, navRoutePoints[splitIdx].lon)?.let { joinPt ->
                        drawCircle(color = Color(0x552ED3B7), radius = 22f, center = joinPt)
                        drawCircle(color = Color(0xFF061621), radius = 12f, center = joinPt)
                        drawCircle(color = Color.White, radius = 9.5f, center = joinPt)
                        drawCircle(color = GlacierTeal, radius = 6f, center = joinPt)
                    }
                } else {
                    val navPath = buildClippedPath(navRoutePoints.map { it.lat to it.lon })
                    drawPath(
                        path = navPath,
                        color = Color(0xCC061621),
                        style = Stroke(width = 14f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = navPath,
                        color = Color(0xFF38BDF8),
                        style = Stroke(width = 8.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                projectedScreenOrNull(navRoutePoints.last().lat, navRoutePoints.last().lon)?.let { destPt ->
                    drawCircle(color = Color(0x4438BDF8), radius = 26f, center = destPt)
                    drawCircle(color = Color(0xFF061621), radius = 14f, center = destPt)
                    drawCircle(color = Color.White, radius = 11.5f, center = destPt)
                    drawCircle(color = Color(0xFF38BDF8), radius = 7.5f, center = destPt)
                }
            }

            // Planner waypoint pins (Start green, intermediates numbered purple/blue, End orange)
            if (plannerWaypoints.isNotEmpty()) {
                vpLabelPaint.textSize = labelTextSizePx * 0.95f
                plannerWaypoints.forEachIndexed { idx, wp ->
                    val sp = projectedScreen(wp.lat, wp.lon)
                    val pinColor = when {
                        idx == 0 -> GlacierTeal
                        idx == plannerWaypoints.lastIndex && plannerWaypoints.size >= 2 -> AlpineOrange
                        else -> Color(0xFFA78BFA)
                    }
                    if (idx == selectedPlannerIndex) {
                        drawCircle(color = Color(0x55D8B4FE), radius = 24f, center = sp)
                        drawCircle(color = Color.White, radius = 17.5f, center = sp)
                    }
                    drawCircle(color = Color(0xFF0B110E), radius = 15f, center = sp)
                    drawCircle(color = pinColor, radius = 12f, center = sp)
                    val txt = when {
                        idx == 0 -> "S"
                        idx == plannerWaypoints.lastIndex && plannerWaypoints.size >= 2 -> "F"
                        else -> idx.toString()
                    }
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawText(
                            txt,
                            sp.x,
                            sp.y + labelTextSizePx * 0.34f,
                            vpLabelPaint
                        )
                    }
                }
            }

            // OsmAnd-style "Evita strada" roadblock pins (tap to remove)
            if (avoidPoints.isNotEmpty()) {
                avoidPoints.forEach { ap ->
                    val sp = projectedScreen(ap.lat, ap.lon)
                    drawCircle(color = Color(0x55FF3B5C), radius = 20f, center = sp)
                    drawCircle(color = Color.White, radius = 12f, center = sp)
                    drawCircle(color = Color(0xFFDC2626), radius = 9.5f, center = sp)
                    drawLine(
                        color = Color.White,
                        start = Offset(sp.x - 5.5f, sp.y),
                        end = Offset(sp.x + 5.5f, sp.y),
                        strokeWidth = 3.2f,
                        cap = StrokeCap.Round
                    )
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

                fun elevatedPathForSegment(seg: List<TrackPointEntity>): Path {
                    val path = Path()
                    if (seg.size < 2) return path
                    var prevH = projectedHomogeneous(seg[0].lat, seg[0].lon)
                    var prevLift = (((seg[0].ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
                    var hasOpen = false
                    for (i in 1 until seg.size) {
                        val curH = projectedHomogeneous(seg[i].lat, seg[i].lon)
                        val curLift = (((seg[i].ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
                        val clipped = Map3DCamera.clipSegmentByW(prevH, curH)
                        if (clipped != null) {
                            val sx0 = clipped.first.first
                            val sy0 = clipped.first.second - prevLift
                            val sx1 = clipped.second.first
                            val sy1 = clipped.second.second - curLift
                            if (!hasOpen || !prevH.isInFront) {
                                path.moveTo(sx0, sy0)
                            }
                            path.lineTo(sx1, sy1)
                            hasOpen = curH.isInFront
                        } else {
                            hasOpen = false
                        }
                        prevH = curH
                        prevLift = curLift
                    }
                    return path
                }

                if (tiltFrac > 0.1f) {
                    val shadowPath = Path()
                    var prevH: Map3DCamera.HomogeneousPoint? = null
                    var lastSeg = -1
                    var hasOpen = false
                    for (i in trackPoints.indices) {
                        val pt = trackPoints[i]
                        val curH = projectedHomogeneous(pt.lat, pt.lon)
                        if (pt.segmentIndex != lastSeg || prevH == null) {
                            lastSeg = pt.segmentIndex
                            hasOpen = false
                        } else {
                            val seg = Map3DCamera.clipSegmentByW(prevH, curH)
                            if (seg != null) {
                                if (!hasOpen || !prevH.isInFront) {
                                    shadowPath.moveTo(seg.first.first, seg.first.second)
                                }
                                shadowPath.lineTo(seg.second.first, seg.second.second)
                                hasOpen = curH.isInFront
                            } else {
                                hasOpen = false
                            }
                        }
                        if (i % 2 == 0 && curH.isInFront) {
                            val g = Offset(curH.x / curH.w, curH.y / curH.w)
                            val lift = (((pt.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
                            drawLine(
                                color = AlpineOrange.copy(alpha = 0.24f * tiltFrac),
                                start = g,
                                end = Offset(g.x, g.y - lift),
                                strokeWidth = 2.5f
                            )
                        }
                        prevH = curH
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
                    val casing = elevatedPathForSegment(seg)
                    drawPath(
                        path = casing,
                        color = Color(0xCC0A110E),
                        style = Stroke(width = 11f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                if (routeColorMode == RouteColorMode.SOLID) {
                    for ((_, seg) in grouped) {
                        if (seg.size < 2) continue
                        val path = elevatedPathForSegment(seg)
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
                        val aH = projectedHomogeneous(a.lat, a.lon)
                        val bH = projectedHomogeneous(b.lat, b.lon)
                        val clipped = Map3DCamera.clipSegmentByW(aH, bH) ?: continue
                        val liftA = (((a.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
                        val liftB = (((b.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * maxLiftPx
                        val color = Color(GeoUtils.metricColorArgb(metricData.values[i], routeColorMode))
                        drawLine(
                            color = color,
                            start = Offset(clipped.first.first, clipped.first.second - liftA),
                            end = Offset(clipped.second.first, clipped.second.second - liftB),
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

            // Persistent MyTrail-style Viewpoints
            if (viewpoints.isNotEmpty()) {
                vpLabelPaint.textSize = labelTextSizePx
                viewpoints.forEach { vp ->
                    val sp = projectedScreen(vp.lat, vp.lon)
                    if (sp.x in -100f..(size.width + 100f) && sp.y in -100f..(size.height + 100f)) {
                        val pinColor = viewpointColor(ViewpointCategory.fromStored(vp.category))
                        drawCircle(color = pinColor.copy(alpha = 0.25f), radius = 24f, center = sp)
                        drawCircle(color = Color(0xFF0E1412), radius = 13f, center = sp)
                        drawCircle(color = Color.White, radius = 11f, center = sp)
                        drawCircle(color = pinColor, radius = 7.5f, center = sp)

                        if (zoom >= 10.5f && vp.name.isNotBlank()) {
                            val label = if (vp.name.length > 18) vp.name.take(17) + "…" else vp.name
                            val tw = vpLabelPaint.measureText(label)
                            val cx = sp.x
                            val topY = sp.y + vpLabelOffsetY
                            drawIntoCanvas { canvas ->
                                val nc = canvas.nativeCanvas
                                val bg = RectF(
                                    cx - tw / 2f - vpLabelPadX,
                                    topY,
                                    cx + tw / 2f + vpLabelPadX,
                                    topY + labelTextSizePx + vpLabelPadY * 2f
                                )
                                vpLabelBgPaint.color = android.graphics.Color.argb(215, 16, 24, 20)
                                nc.drawRoundRect(bg, 10f, 10f, vpLabelBgPaint)
                                vpLabelBgPaint.color = pinColor.toArgb()
                                val bar = RectF(bg.left, bg.top, bg.left + 4f, bg.bottom)
                                nc.drawRoundRect(bar, 4f, 4f, vpLabelBgPaint)
                                nc.drawText(label, cx + 2f, topY + labelTextSizePx + vpLabelPadY * 0.5f, vpLabelPaint)
                            }
                        }
                    }
                }
            }

            // Summit Peak marker
            if (peakPoint != null) {
                val pk = projectedScreen(peakPoint.first, peakPoint.second)
                drawCircle(color = Color(0x55F5C451), radius = 18f, center = pk)
                drawCircle(color = SummitGold, radius = 9f, center = pk)
                drawCircle(color = SlatePineBg, radius = 4f, center = pk)
            }

            // Straight-line beeline ruler from current GPS to selected/measured point
            if (measuredPoint != null) {
                val tp = projectedScreen(measuredPoint.lat, measuredPoint.lon)
                if (currentGpsLat != null && currentGpsLon != null) {
                    val gp = projectedScreen(currentGpsLat, currentGpsLon)
                    drawLine(
                        color = SummitGold.copy(alpha = 0.9f),
                        start = gp,
                        end = tp,
                        strokeWidth = 4.5f,
                        cap = StrokeCap.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f))
                    )
                    val distM = GeoUtils.haversineMeters(currentGpsLat, currentGpsLon, measuredPoint.lat, measuredPoint.lon)
                    val brg = GeoUtils.bearingDegrees(currentGpsLat, currentGpsLon, measuredPoint.lat, measuredPoint.lon)
                    val badge = "${GeoUtils.formatDistance(distM)} • ${brg.roundToInt()}° ${GeoUtils.cardinalDirection(brg)}"
                    val midX = (gp.x + tp.x) / 2f
                    val midY = (gp.y + tp.y) / 2f
                    vpLabelPaint.textSize = labelTextSizePx * 1.05f
                    val tw = vpLabelPaint.measureText(badge)
                    drawIntoCanvas { canvas ->
                        val nc = canvas.nativeCanvas
                        val bg = RectF(
                            midX - tw / 2f - vpLabelPadX * 1.3f,
                            midY - labelTextSizePx * 0.65f - vpLabelPadY,
                            midX + tw / 2f + vpLabelPadX * 1.3f,
                            midY + labelTextSizePx * 0.65f + vpLabelPadY
                        )
                        vpLabelBgPaint.color = android.graphics.Color.argb(232, 16, 24, 20)
                        nc.drawRoundRect(bg, 14f, 14f, vpLabelBgPaint)
                        nc.drawText(badge, midX, midY + labelTextSizePx * 0.36f, vpLabelPaint)
                    }
                }
                drawCircle(color = SummitGold.copy(alpha = 0.28f), radius = 22f, center = tp)
                drawCircle(color = Color.White, radius = 10f, center = tp)
                drawCircle(color = SummitGold, radius = 6.5f, center = tp)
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

fun viewpointColor(cat: ViewpointCategory): Color = when (cat) {
    ViewpointCategory.PANORAMA -> GlacierTeal
    ViewpointCategory.PEAK -> SummitGold
    ViewpointCategory.WATER -> Color(0xFF38BDF8)
    ViewpointCategory.SHELTER -> AlpineOrange
    ViewpointCategory.PARKING -> Color(0xFFA78BFA)
}

private fun drawCartographicGridNative(
    nc: android.graphics.Canvas,
    viewW: Float,
    viewH: Float,
    leftWorldPx: Float,
    topWorldPx: Float,
    tileSizePx: Float,
    pad: Float
) {
    val gridPaint = Paint().apply {
        color = android.graphics.Color.parseColor("#24352F")
        strokeWidth = 1.5f
    }
    val extra = pad * 0.35f
    var x = -(leftWorldPx % tileSizePx) - extra
    while (x < viewW + extra) {
        nc.drawLine(x, -extra, x, viewH + extra, gridPaint)
        x += tileSizePx
    }
    var y = -(topWorldPx % tileSizePx) - extra
    while (y < viewH + extra) {
        nc.drawLine(-extra, y, viewW + extra, y, gridPaint)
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
    paint: Paint,
    snapToPixels: Boolean
) {
    val dst = RectF()
    val src = Rect()
    val layerZ = if (zInt > source.maxZoom) source.maxZoom.coerceAtLeast(1) else zInt
    val zoomDiff = (zInt - layerZ).coerceAtLeast(0)
    val effTileSizePx = if (zoomDiff > 0) tileSizePx * (1 shl zoomDiff) else tileSizePx
    val layerMaxTile = (1 shl layerZ) - 1
    val effMinX = (minTileX shr zoomDiff).coerceIn(0, layerMaxTile)
    val effMaxX = (maxTileX shr zoomDiff).coerceIn(0, layerMaxTile)
    val effMinY = (minTileY shr zoomDiff).coerceIn(0, layerMaxTile)
    val effMaxY = (maxTileY shr zoomDiff).coerceIn(0, layerMaxTile)

    for (tx in effMinX..effMaxX) {
        for (ty in effMinY..effMaxY) {
            val left = tx * effTileSizePx - leftWorldPx
            val top = ty * effTileSizePx - topWorldPx
            val right = (tx + 1) * effTileSizePx - leftWorldPx
            val bottom = (ty + 1) * effTileSizePx - topWorldPx
            if (snapToPixels) {
                dst.set(
                    floor(left.toDouble()).toFloat(),
                    floor(top.toDouble()).toFloat(),
                    floor(right.toDouble()).toFloat(),
                    floor(bottom.toDouble()).toFloat()
                )
            } else {
                dst.set(left - 0.6f, top - 0.6f, right + 1.2f, bottom + 1.2f)
            }

            val exact = tileEngine.getMemoryTile(source.id, layerZ, tx, ty)
            if (exact != null && !exact.isRecycled) {
                nc.drawBitmap(exact, null, dst, paint)
            } else {
                val ancestor = tileEngine.findCachedAncestor(source.id, layerZ, tx, ty, maxLevelsUp = 4)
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
                tileEngine.requestTileAsync(source, layerZ, tx, ty, tileMode)
            }
        }
    }
}
