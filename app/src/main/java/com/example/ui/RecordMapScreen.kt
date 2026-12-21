package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ActivityProfile
import com.example.data.BoundingBox
import com.example.data.CameraOrientationMode
import com.example.data.GeoUtils
import com.example.data.L10n
import com.example.data.LayerBlendMode
import com.example.data.RouteColorMode
import com.example.data.TileMode
import com.example.gps.BatteryOptimizationHelper
import com.example.gps.RecordingPhase
import com.example.maps.TileMapCanvas
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SignalRed
import com.example.ui.theme.SlatePineCard
import com.example.ui.theme.SlatePineElevated
import com.example.ui.theme.SlatePineOutline
import com.example.ui.theme.SummitGold
import com.example.ui.theme.TelemetryBigStyle
import com.example.ui.theme.TelemetryMediumStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun RecordMapScreen(
    viewModel: SentieroViewModel,
    topPadding: PaddingValues
) {
    val context = LocalContext.current
    val sources by viewModel.mapSources.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val rec by viewModel.recordingState.collectAsStateWithLifecycle()
    val lat by viewModel.cameraLat.collectAsStateWithLifecycle()
    val lon by viewModel.cameraLon.collectAsStateWithLifecycle()
    val zoom by viewModel.cameraZoom.collectAsStateWithLifecycle()
    val dlProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val activeNotes by viewModel.activeNotes.collectAsStateWithLifecycle()
    val trackPointsCache by viewModel.trackPointsCache.collectAsStateWithLifecycle()

    val baseSource = sources.find { it.id == prefs.baseSourceId } ?: sources.firstOrNull()
    val overlaySource = sources.find { it.id == prefs.overlaySourceId }

    val ghostTracks = remember(prefs.showGhostTracks, trackPointsCache, rec.activeTrackId) {
        if (!prefs.showGhostTracks) emptyList()
        else trackPointsCache.filterKeys { it != rec.activeTrackId }.values.filter { it.size >= 2 }
    }
    val metricData = remember(rec.points, prefs.routeColorMode) {
        GeoUtils.computeRouteMetrics(rec.points, prefs.routeColorMode)
    }

    var showStopConfirm by remember { mutableStateOf(false) }
    var showBatteryDialog by remember { mutableStateOf(false) }
    var showDownloadSheet by remember { mutableStateOf(false) }
    var showCustomGpsDialog by remember { mutableStateOf(false) }
    var showFieldNoteDialog by remember { mutableStateOf(false) }
    var visibleBounds by remember { mutableStateOf(BoundingBox(46.50, 12.08, 46.58, 12.20)) }
    var dlMinZoom by remember { mutableFloatStateOf(11f) }
    var dlMaxZoom by remember { mutableFloatStateOf(15f) }

    val isBatteryExempt = remember(showBatteryDialog) {
        BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val hasFine = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (hasFine) {
            viewModel.startRecording()
        } else {
            viewModel.showMessage(context.getString(R.string.msg_perm_location))
        }
    }

    fun requestStartRecording() {
        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasFine) {
            viewModel.startRecording()
        } else {
            val perms = buildList {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }.toTypedArray()
            permLauncher.launch(perms)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed dual-layer slipped tile map
        TileMapCanvas(
            tileEngine = viewModel.tileEngine,
            baseSource = baseSource,
            overlaySource = overlaySource,
            overlayOpacity = prefs.overlayOpacity,
            blendMode = prefs.blendMode,
            curtainPosition = prefs.curtainPosition,
            tileMode = prefs.tileMode,
            centerLat = lat,
            centerLon = lon,
            zoom = zoom,
            onCameraChange = viewModel::updateCamera,
            trackPoints = rec.points,
            ghostTracks = ghostTracks,
            fieldNotes = activeNotes,
            routeColorMode = prefs.routeColorMode,
            currentGpsLat = rec.lastLat,
            currentGpsLon = rec.lastLon,
            currentAccuracyM = rec.lastAccuracyM,
            bearingDeg = rec.bearingDeg,
            isPovMode = prefs.recordCameraMode == CameraOrientationMode.POV,
            showDownloadBox = showDownloadSheet,
            onVisibleBoundsChanged = { visibleBounds = it },
            modifier = Modifier.fillMaxSize()
        )

        // Direct vertical drag handle on the split-curtain divider (48dp touch strip, zero pan conflict elsewhere)
        if (prefs.blendMode == LayerBlendMode.CURTAIN && !showDownloadSheet) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val density = LocalDensity.current
                val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val halfHandlePx = with(density) { 24.dp.toPx() }
                val handleOffsetX = (widthPx * prefs.curtainPosition - halfHandlePx).roundToInt()
                val dragState = rememberDraggableState { delta ->
                    val next = (prefs.curtainPosition + delta / widthPx).coerceIn(0.05f, 0.95f)
                    viewModel.setCurtainPosition(next)
                }
                Box(
                    modifier = Modifier
                        .offset { IntOffset(handleOffsetX, 0) }
                        .width(48.dp)
                        .fillMaxHeight()
                        .draggable(
                            state = dragState,
                            orientation = Orientation.Horizontal
                        )
                        .testTag("curtain_drag_handle")
                )
            }
        }

        // Subtle top gradient scrim for legible floating pills
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0xC80C1210), Color.Transparent)
                    )
                )
        )

        // Top floating control bar: Auto/Offline toggle, Battery status, Download Area
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topPadding.calculateTopPadding() + 10.dp, start = 14.dp, end = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Hybrid Auto / Solo Offline quick toggle
            Surface(
                shape = CircleShape,
                color = if (prefs.tileMode == TileMode.OFFLINE_ONLY) {
                    MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.94f)
                } else {
                    SlatePineCard.copy(alpha = 0.92f)
                },
                border = BorderStroke(
                    1.dp,
                    if (prefs.tileMode == TileMode.OFFLINE_ONLY) SummitGold else SlatePineOutline
                ),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { viewModel.toggleTileMode() }
                    .testTag("tile_mode_toggle")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (prefs.tileMode == TileMode.OFFLINE_ONLY) Icons.Outlined.CloudOff else Icons.Outlined.Wifi,
                        contentDescription = stringResource(R.string.cd_map_mode),
                        tint = if (prefs.tileMode == TileMode.OFFLINE_ONLY) SummitGold else GlacierTeal,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(L10n.tileModeLabelRes(prefs.tileMode)),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (prefs.tileMode == TileMode.OFFLINE_ONLY) SummitGold else MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Battery optimization indicator chip
            Surface(
                shape = CircleShape,
                color = SlatePineCard.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, if (isBatteryExempt) GlacierTeal.copy(alpha = 0.6f) else AlpineOrange.copy(alpha = 0.7f)),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { showBatteryDialog = true }
                    .testTag("battery_status_chip")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (isBatteryExempt) Icons.Outlined.BatterySaver else Icons.Outlined.BatteryAlert,
                        contentDescription = stringResource(R.string.cd_battery),
                        tint = if (isBatteryExempt) GlacierTeal else AlpineOrange,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(if (isBatteryExempt) R.string.record_battery_ok else R.string.record_battery_warn),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isBatteryExempt) GlacierTeal else AlpineOrange
                    )
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            // Offline Download Area toggle button
            Surface(
                shape = CircleShape,
                color = if (showDownloadSheet) GlacierTeal else SlatePineCard.copy(alpha = 0.92f),
                border = BorderStroke(1.dp, if (showDownloadSheet) GlacierTeal else SlatePineOutline),
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { showDownloadSheet = !showDownloadSheet }
                    .testTag("download_area_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudDownload,
                        contentDescription = stringResource(R.string.cd_download_area),
                        tint = if (showDownloadSheet) Color(0xFF021A15) else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.record_area_btn),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (showDownloadSheet) Color(0xFF021A15) else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Right-side map camera mode (Nord / POV), zoom & recenter floating buttons
        val isPov = prefs.recordCameraMode == CameraOrientationMode.POV
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp, bottom = 180.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (isPov) AlpineOrange.copy(alpha = 0.94f) else SlatePineCard.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, if (isPov) AlpineOrange else SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.toggleRecordCameraMode() },
                    modifier = Modifier.testTag("record_camera_mode_toggle")
                ) {
                    Icon(
                        imageVector = if (isPov) Icons.Outlined.Navigation else Icons.Outlined.Explore,
                        contentDescription = stringResource(if (isPov) R.string.cd_pov_active else R.string.cd_north_active),
                        tint = if (isPov) Color(0xFF190801) else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = SlatePineCard.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.updateCamera(lat, lon, zoom + 1f) },
                    modifier = Modifier.testTag("zoom_in_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.cd_zoom_in), modifier = Modifier.size(20.dp))
                }
            }
            Surface(
                shape = CircleShape,
                color = SlatePineCard.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.updateCamera(lat, lon, zoom - 1f) },
                    modifier = Modifier.testTag("zoom_out_button")
                ) {
                    Icon(Icons.Outlined.Remove, contentDescription = stringResource(R.string.cd_zoom_out), modifier = Modifier.size(20.dp))
                }
            }
            Surface(
                shape = CircleShape,
                color = if (prefs.showGhostTracks) GlacierTeal.copy(alpha = 0.92f) else SlatePineCard.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, if (prefs.showGhostTracks) GlacierTeal else SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.toggleGhostTracks() },
                    modifier = Modifier.testTag("ghost_tracks_toggle")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AltRoute,
                        contentDescription = stringResource(if (prefs.showGhostTracks) R.string.cd_ghost_hide else R.string.cd_ghost_show),
                        tint = if (prefs.showGhostTracks) Color(0xFF021A15) else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (rec.phase != RecordingPhase.IDLE) {
                Surface(
                    shape = CircleShape,
                    color = SummitGold.copy(alpha = 0.94f),
                    border = BorderStroke(1.dp, SummitGold)
                ) {
                    IconButton(
                        onClick = { showFieldNoteDialog = true },
                        modifier = Modifier.testTag("quick_field_note_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AddComment,
                            contentDescription = stringResource(R.string.cd_quick_note),
                            tint = Color(0xFF1A1302),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
            Surface(
                shape = CircleShape,
                color = SlatePineCard.copy(alpha = 0.90f),
                border = BorderStroke(1.dp, SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.centerOnGps() },
                    modifier = Modifier.testTag("recenter_gps_button")
                ) {
                    Icon(
                        Icons.Outlined.MyLocation,
                        contentDescription = stringResource(R.string.cd_recenter_gps),
                        tint = if (rec.hasGpsLock) GlacierTeal else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Attribution pill (always visible as required by OSM/OpenTopoMap/CyclOSM/Esri)
        val attrText = buildString {
            baseSource?.let { append(it.attribution) }
            val overlayActive = prefs.blendMode == LayerBlendMode.CURTAIN || prefs.overlayOpacity > 0.05f
            if (overlayActive && overlaySource != null && overlaySource.id != baseSource?.id) {
                append(" + ")
                append(overlaySource.name)
            }
        }
        if (attrText.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xA60A110E),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(top = topPadding.calculateTopPadding() + 62.dp, start = 14.dp, end = 90.dp)
            ) {
                Text(
                    text = attrText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                    color = Color(0xFFD0DBD5),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }

        // Bottom dock: Return alert, Route color strip, Layer compare (Dissolvenza/Tendina), Downloader OR Recording Deck
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Discreet return-to-start alert when stationary ~2 min within 65m of start
            AnimatedVisibility(visible = rec.returnToStartAlert && rec.phase != RecordingPhase.IDLE) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = SlatePineElevated.copy(alpha = 0.96f),
                    border = BorderStroke(1.dp, SummitGold),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("return_to_start_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Flag,
                            contentDescription = null,
                            tint = SummitGold,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.record_return_title, rec.distanceFromStartM.toInt()),
                                style = MaterialTheme.typography.labelLarge,
                                color = SummitGold
                            )
                            Text(
                                text = stringResource(R.string.record_return_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { viewModel.dismissReturnAlert() }) {
                            Text(stringResource(R.string.action_ignore))
                        }
                        Button(
                            onClick = { showStopConfirm = true },
                            colors = ButtonDefaults.buttonColors(containerColor = AlpineOrange, contentColor = Color(0xFF190801)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.testTag("return_banner_stop_button")
                        ) {
                            Text(stringResource(R.string.action_save), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Compact route coloring selector + min/max legend strip while recording
            if (rec.phase != RecordingPhase.IDLE && !showDownloadSheet) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SlatePineCard.copy(alpha = 0.90f),
                    border = BorderStroke(1.dp, SlatePineOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            items(RouteColorMode.entries) { mode ->
                                FilterChip(
                                    selected = prefs.routeColorMode == mode,
                                    onClick = { viewModel.setRouteColorMode(mode) },
                                    label = { Text(stringResource(L10n.routeColorLabelRes(mode)), style = MaterialTheme.typography.labelSmall) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = GlacierTeal.copy(alpha = 0.22f),
                                        selectedLabelColor = GlacierTeal
                                    ),
                                    modifier = Modifier.testTag("record_color_${mode.name.lowercase()}")
                                )
                            }
                        }
                        if (prefs.routeColorMode != RouteColorMode.SOLID && rec.points.size >= 2) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(metricData.minLabel, style = MaterialTheme.typography.labelSmall, color = GlacierTeal)
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.horizontalGradient(
                                                if (prefs.routeColorMode == RouteColorMode.GRADE) {
                                                    listOf(Color(0xFF3B82F6), Color(0xFF2ED3B7), Color(0xFFF5C451), Color(0xFFFF6B2C), Color(0xFFFF3B5C))
                                                } else {
                                                    listOf(Color(0xFF2ED3B7), Color(0xFF4ADE80), Color(0xFFF5C451), Color(0xFFFF6B2C), Color(0xFFFF3B5C))
                                                }
                                            )
                                        )
                                )
                                Text(metricData.maxLabel, style = MaterialTheme.typography.labelSmall, color = SignalRed)
                            }
                        }
                    }
                }
            }

            // Persistent real-time Overlay Compare Control (Fade vs Vertical Curtain)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = SlatePineCard.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, SlatePineOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LayerBlendMode.entries.forEach { mode ->
                            val active = prefs.blendMode == mode
                            FilterChip(
                                selected = active,
                                onClick = { viewModel.setBlendMode(mode) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mode == LayerBlendMode.CURTAIN) Icons.Outlined.Compare else Icons.Outlined.Layers,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                label = { Text(stringResource(L10n.blendModeLabelRes(mode)), style = MaterialTheme.typography.labelSmall) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AlpineOrange.copy(alpha = 0.22f),
                                    selectedLabelColor = AlpineOrange,
                                    selectedLeadingIconColor = AlpineOrange
                                ),
                                modifier = Modifier.testTag("record_blend_${mode.name.lowercase()}")
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = overlaySource?.name ?: stringResource(R.string.record_overlay_fallback),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val isCurtain = prefs.blendMode == LayerBlendMode.CURTAIN
                        Text(
                            text = if (isCurtain) {
                                stringResource(R.string.record_curtain_pct, (prefs.curtainPosition * 100).roundToInt())
                            } else {
                                "${(prefs.overlayOpacity * 100).roundToInt()}%"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = AlpineOrange,
                            modifier = Modifier.width(82.dp)
                        )
                        if (isCurtain) {
                            Slider(
                                value = prefs.curtainPosition,
                                onValueChange = { viewModel.setCurtainPosition(it) },
                                valueRange = 0.05f..0.95f,
                                colors = SliderDefaults.colors(
                                    thumbColor = AlpineOrange,
                                    activeTrackColor = AlpineOrange
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("curtain_position_slider")
                            )
                        } else {
                            Slider(
                                value = prefs.overlayOpacity,
                                onValueChange = { viewModel.setOverlayOpacity(it) },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = AlpineOrange,
                                    activeTrackColor = AlpineOrange
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("overlay_opacity_slider")
                            )
                        }
                    }
                }
            }

            // Offline Download Area Sheet OR Recording Control Deck
            AnimatedVisibility(visible = showDownloadSheet) {
                DownloadAreaCard(
                    sourceName = baseSource?.name ?: "Mappa",
                    bbox = visibleBounds,
                    minZoom = dlMinZoom,
                    maxZoom = dlMaxZoom,
                    onMinZoomChange = { dlMinZoom = it.coerceAtMost(dlMaxZoom) },
                    onMaxZoomChange = { dlMaxZoom = it.coerceAtLeast(dlMinZoom) },
                    progress = dlProgress,
                    onStartDownload = {
                        baseSource?.let { src ->
                            viewModel.startAreaDownload(visibleBounds, dlMinZoom.roundToInt(), dlMaxZoom.roundToInt(), src)
                        }
                    },
                    onCancelDownload = { viewModel.cancelAreaDownload() },
                    onClose = {
                        showDownloadSheet = false
                        if (!dlProgress.isRunning) viewModel.dismissDownloadProgress()
                    }
                )
            }

            AnimatedVisibility(visible = !showDownloadSheet) {
                RecordingControlDeck(
                    recPhase = rec.phase,
                    distanceMeters = rec.distanceMeters,
                    elapsedMs = rec.elapsedMs,
                    altitudeM = rec.currentAltitudeM,
                    elevationGainM = rec.elevationGainM,
                    speedKmh = rec.currentSpeedKmh,
                    maxSpeedKmh = rec.maxSpeedKmh,
                    pointCount = rec.points.size,
                    segmentCount = rec.segmentIndex + 1,
                    selectedProfile = prefs.activityProfile,
                    onSelectProfile = { profile ->
                        if (profile == ActivityProfile.CUSTOM) {
                            showCustomGpsDialog = true
                        } else {
                            viewModel.setActivityProfile(profile)
                        }
                    },
                    onStart = { requestStartRecording() },
                    onPause = { viewModel.pauseRecording() },
                    onResume = { viewModel.resumeRecording() },
                    onRequestStop = { showStopConfirm = true }
                )
            }
        }
    }

    if (showStopConfirm) {
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            title = { Text(stringResource(R.string.dialog_stop_title)) },
            text = {
                Text(stringResource(R.string.dialog_stop_msg, rec.points.size, rec.segmentIndex + 1))
            },
            confirmButton = {
                Button(
                    onClick = {
                        showStopConfirm = false
                        viewModel.stopRecording()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AlpineOrange),
                    modifier = Modifier.testTag("confirm_stop_button")
                ) {
                    Text(stringResource(R.string.dialog_stop_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showStopConfirm = false }) { Text(stringResource(R.string.action_continue)) }
            }
        )
    }

    if (showBatteryDialog) {
        AlertDialog(
            onDismissRequest = { showBatteryDialog = false },
            title = { Text(stringResource(if (isBatteryExempt) R.string.dialog_battery_title_ok else R.string.dialog_battery_title_warn)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        stringResource(if (isBatteryExempt) R.string.dialog_battery_msg_ok else R.string.dialog_battery_msg_warn),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SlatePineElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = BatteryOptimizationHelper.detectedManufacturerHint(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showBatteryDialog = false
                        BatteryOptimizationHelper.requestIgnoreBatteryOptimizations(context)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15))
                ) {
                    Text(stringResource(if (isBatteryExempt) R.string.dialog_battery_btn_ok else R.string.dialog_battery_btn_warn))
                }
            },
            dismissButton = {
                TextButton(onClick = { showBatteryDialog = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }

    if (showCustomGpsDialog) {
        var intervalVal by remember { mutableFloatStateOf(prefs.customIntervalSec.toFloat()) }
        var distVal by remember { mutableFloatStateOf(prefs.customMinDistanceM.toFloat()) }
        AlertDialog(
            onDismissRequest = { showCustomGpsDialog = false },
            title = { Text(stringResource(R.string.dialog_custom_gps_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.dialog_custom_gps_interval, intervalVal.roundToInt()), style = MaterialTheme.typography.titleSmall)
                    Slider(value = intervalVal, onValueChange = { intervalVal = it }, valueRange = 1f..30f)
                    Text(stringResource(R.string.dialog_custom_gps_dist, distVal.roundToInt()), style = MaterialTheme.typography.titleSmall)
                    Slider(value = distVal, onValueChange = { distVal = it }, valueRange = 1f..50f)
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.setActivityProfile(
                        ActivityProfile.CUSTOM,
                        customInterval = intervalVal.roundToInt(),
                        customMinDist = distVal.roundToInt()
                    )
                    showCustomGpsDialog = false
                }) {
                    Text(stringResource(R.string.action_apply))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomGpsDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    if (showFieldNoteDialog) {
        var noteText by remember { mutableStateOf("") }
        var pickedPhotoUri by remember { mutableStateOf<Uri?>(null) }
        val notePhotoPicker = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri -> pickedPhotoUri = uri }

        AlertDialog(
            onDismissRequest = { showFieldNoteDialog = false },
            title = { Text(stringResource(R.string.dialog_note_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_note_desc, rec.currentAltitudeM.toInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        label = { Text(stringResource(R.string.dialog_note_label)) },
                        maxLines = 3,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("field_note_input")
                    )
                    OutlinedButton(
                        onClick = {
                            notePhotoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("field_note_pick_photo_button")
                    ) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(if (pickedPhotoUri != null) R.string.dialog_note_change_photo else R.string.dialog_note_pick_photo))
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveFieldNote(noteText, pickedPhotoUri)
                        showFieldNoteDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SummitGold, contentColor = Color(0xFF1A1302)),
                    modifier = Modifier.testTag("save_field_note_button")
                ) {
                    Text(stringResource(R.string.dialog_note_save), fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showFieldNoteDialog = false }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun RecordingControlDeck(
    recPhase: RecordingPhase,
    distanceMeters: Double,
    elapsedMs: Long,
    altitudeM: Double,
    elevationGainM: Double,
    speedKmh: Double,
    maxSpeedKmh: Double,
    pointCount: Int,
    segmentCount: Int,
    selectedProfile: ActivityProfile,
    onSelectProfile: (ActivityProfile) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRequestStop: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = SlatePineCard.copy(alpha = 0.96f),
        border = BorderStroke(
            1.dp,
            when (recPhase) {
                RecordingPhase.RECORDING -> AlpineOrange.copy(alpha = 0.65f)
                RecordingPhase.PAUSED -> SummitGold.copy(alpha = 0.65f)
                RecordingPhase.IDLE -> SlatePineOutline
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Activity Profile quick row
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ActivityProfile.entries) { profile ->
                    val selected = profile == selectedProfile
                    FilterChip(
                        selected = selected,
                        onClick = { onSelectProfile(profile) },
                        label = { Text(stringResource(L10n.activityShortRes(profile)), style = MaterialTheme.typography.labelLarge) },
                        leadingIcon = if (profile == ActivityProfile.CUSTOM) {
                            { Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(15.dp)) }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = AlpineOrange.copy(alpha = 0.22f),
                            selectedLabelColor = AlpineOrange
                        )
                    )
                }
            }

            // Live Telemetry Grid
            if (recPhase != RecordingPhase.IDLE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TelemetryCell(stringResource(R.string.hud_distance), GeoUtils.formatDistance(distanceMeters), MaterialTheme.colorScheme.onSurface, big = true)
                    TelemetryCell(stringResource(R.string.hud_duration), GeoUtils.formatDuration(elapsedMs), MaterialTheme.colorScheme.onSurface, big = true)
                    TelemetryCell(stringResource(R.string.hud_gain), "+${elevationGainM.toInt()} m", GlacierTeal, big = true)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TelemetryCell(stringResource(R.string.hud_elevation), "${altitudeM.toInt()} m", SummitGold, big = false)
                    TelemetryCell(stringResource(R.string.hud_speed_max), String.format(Locale.US, "%.1f / %.1f", speedKmh, maxSpeedKmh), MaterialTheme.colorScheme.onSurface, big = false)
                    TelemetryCell(stringResource(R.string.hud_fix_seg), "$pointCount / $segmentCount", MaterialTheme.colorScheme.onSurfaceVariant, big = false)
                }
            }

            // High-Contrast Outdoor Controls
            when (recPhase) {
                RecordingPhase.IDLE -> {
                    Button(
                        onClick = onStart,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AlpineOrange,
                            contentColor = Color(0xFF190801)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("start_recording_button")
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.record_start_btn),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                RecordingPhase.RECORDING, RecordingPhase.PAUSED -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = if (recPhase == RecordingPhase.RECORDING) onPause else onResume,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (recPhase == RecordingPhase.RECORDING) SummitGold else GlacierTeal,
                                contentColor = Color(0xFF0A1411)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("pause_resume_button")
                        ) {
                            Icon(
                                if (recPhase == RecordingPhase.RECORDING) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(if (recPhase == RecordingPhase.RECORDING) R.string.record_pause_btn else R.string.record_resume_btn),
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Button(
                            onClick = onRequestStop,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SignalRed,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp)
                                .testTag("stop_recording_button")
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.record_stop_btn), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryCell(
    label: String,
    value: String,
    valueColor: Color,
    big: Boolean
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = if (big) TelemetryBigStyle.copy(fontSize = 21.sp) else TelemetryMediumStyle.copy(fontSize = 15.sp),
            color = valueColor,
            fontFamily = JetBrainsMonoFontFamily
        )
    }
}

@Composable
private fun DownloadAreaCard(
    sourceName: String,
    bbox: BoundingBox,
    minZoom: Float,
    maxZoom: Float,
    onMinZoomChange: (Float) -> Unit,
    onMaxZoomChange: (Float) -> Unit,
    progress: com.example.data.DownloadAreaProgress,
    onStartDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onClose: () -> Unit
) {
    val estimatedTiles = remember(bbox, minZoom, maxZoom) {
        GeoUtils.estimateTileCount(bbox, minZoom.roundToInt(), maxZoom.roundToInt())
    }
    val estimatedMb = (estimatedTiles * 28L) / 1024.0

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = SlatePineCard.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, GlacierTeal.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.dl_title, sourceName),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onClose) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close))
                }
            }

            if (progress.isRunning) {
                val frac = if (progress.totalTiles > 0) progress.doneTiles.toFloat() / progress.totalTiles else 0f
                LinearProgressIndicator(
                    progress = { frac },
                    color = GlacierTeal,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "${progress.doneTiles} / ${progress.totalTiles} tile",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        GeoUtils.formatBytes(progress.downloadedBytes),
                        style = MaterialTheme.typography.labelMedium,
                        color = GlacierTeal
                    )
                }
                OutlinedButton(
                    onClick = onCancelDownload,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.dl_cancel))
                }
            } else {
                Text(
                    text = stringResource(R.string.dl_summary, minZoom.roundToInt(), maxZoom.roundToInt(), estimatedTiles, estimatedMb),
                    style = MaterialTheme.typography.labelMedium,
                    color = GlacierTeal
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.dl_min_zoom, minZoom.roundToInt()), style = MaterialTheme.typography.bodySmall)
                        Slider(value = minZoom, onValueChange = onMinZoomChange, valueRange = 8f..15f, steps = 6)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.dl_max_zoom, maxZoom.roundToInt()), style = MaterialTheme.typography.bodySmall)
                        Slider(value = maxZoom, onValueChange = onMaxZoomChange, valueRange = 11f..17f, steps = 5)
                    }
                }
                if (progress.completed) {
                    Text(
                        stringResource(R.string.dl_completed, progress.doneTiles, GeoUtils.formatBytes(progress.downloadedBytes)),
                        style = MaterialTheme.typography.bodySmall,
                        color = GlacierTeal
                    )
                }
                Button(
                    onClick = onStartDownload,
                    enabled = estimatedTiles in 1..4000,
                    colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(if (estimatedTiles > 4000) R.string.dl_too_many else R.string.dl_start),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
