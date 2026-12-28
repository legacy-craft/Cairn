package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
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
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ActivityProfile
import com.example.data.BoundingBox
import com.example.data.CameraOrientationMode
import com.example.data.MapOrientationMode
import com.example.data.GeoUtils
import com.example.data.L10n
import com.example.data.MeasuredPoint
import com.example.data.TileMode
import com.example.data.ViewpointEntity
import com.example.gps.BatteryOptimizationHelper
import com.example.gps.RecordingPhase
import com.example.maps.TileMapCanvas
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.MapOverlayGlass
import com.example.ui.theme.SignalRed
import com.example.ui.theme.SlatePineCard
import com.example.ui.theme.SlatePineElevated
import com.example.ui.theme.SlatePineOutline
import com.example.ui.theme.SummitGold
import com.example.ui.theme.TelemetryBigStyle
import com.example.ui.theme.TelemetryMediumStyle
import java.util.Locale
import kotlin.math.roundToInt

private enum class PendingPermAction {
    NONE,
    START_RECORDING,
    FOLLOW_GPS,
    WARM_STANDBY,
    REFRESH_GPS
}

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
    val isFollowingGps by viewModel.isFollowingGps.collectAsStateWithLifecycle()
    val viewpoints by viewModel.viewpoints.collectAsStateWithLifecycle()
    val measuredPoint by viewModel.measuredPoint.collectAsStateWithLifecycle()
    val navState by viewModel.navState.collectAsStateWithLifecycle()
    val activeProfile by viewModel.selectedProfile.collectAsStateWithLifecycle()
    val compassAzimuth by viewModel.compassAzimuthDeg.collectAsStateWithLifecycle()

    val baseSource = sources.find { it.id == prefs.baseSourceId } ?: sources.firstOrNull()
    val overlaySource = sources.find { it.id == prefs.overlaySourceId }

    val ghostTracks = remember(prefs.showGhostTracks, trackPointsCache, rec.activeTrackId) {
        if (!prefs.showGhostTracks) emptyList()
        else trackPointsCache.filterKeys { it != rec.activeTrackId }.values.filter { it.size >= 2 }
    }

    var showStopConfirm by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    var showBatteryDialog by remember { mutableStateOf(false) }
    var showDownloadSheet by remember { mutableStateOf(false) }
    var showCustomGpsDialog by remember { mutableStateOf(false) }
    var showFieldNoteDialog by remember { mutableStateOf(false) }
    var showActiveNotesDialog by remember { mutableStateOf(false) }
    var showPlannerCorridorDialog by remember { mutableStateOf(false) }
    var isDeckMinimized by rememberSaveable { mutableStateOf(true) }
    var showWarmStandbyDialog by remember { mutableStateOf(false) }
    var pendingQuickCameraUri by remember { mutableStateOf<Uri?>(null) }
    val quickCameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val captured = pendingQuickCameraUri
        pendingQuickCameraUri = null
        if (success && captured != null) {
            viewModel.saveFieldNote("", captured)
        }
    }
    fun launchQuickCamera() {
        runCatching {
            val dir = File(context.filesDir, "field_photos").apply { mkdirs() }
            val photoFile = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
            pendingQuickCameraUri = uri
            quickCameraLauncher.launch(uri)
        }.onFailure {
            pendingQuickCameraUri = null
            Toast.makeText(context, context.getString(R.string.msg_camera_unavailable), Toast.LENGTH_SHORT).show()
        }
    }
    var showViewpointsList by remember { mutableStateOf(false) }
    var showNavSearchDialog by remember { mutableStateOf(false) }
    var showOrientationDialog by remember { mutableStateOf(false) }
    var showAttributionDialog by remember { mutableStateOf(false) }
    var pendingLongPressLatLon by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var selectedViewpoint by remember { mutableStateOf<ViewpointEntity?>(null) }
    var editingViewpointTarget by remember { mutableStateOf<Triple<ViewpointEntity?, Double, Double>?>(null) }
    var pendingPermAction by remember { mutableStateOf(PendingPermAction.NONE) }
    var hasPermissionState by remember { mutableStateOf(viewModel.hasLocationPermission()) }
    var visibleBounds by remember { mutableStateOf(BoundingBox(46.50, 12.08, 46.58, 12.20)) }
    var dlMinZoom by remember { mutableFloatStateOf(11f) }
    var dlMaxZoom by remember { mutableFloatStateOf(15f) }

    val isBatteryExempt = remember(showBatteryDialog) {
        BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasPermissionState = granted || viewModel.hasLocationPermission()
        val action = pendingPermAction
        pendingPermAction = PendingPermAction.NONE
        if (hasPermissionState) {
            when (action) {
                PendingPermAction.START_RECORDING -> viewModel.startRecording()
                PendingPermAction.FOLLOW_GPS -> {
                    viewModel.refreshForegroundGps()
                    viewModel.toggleFollowGps()
                }
                PendingPermAction.WARM_STANDBY -> viewModel.setWarmGpsStandby(true)
                PendingPermAction.REFRESH_GPS, PendingPermAction.NONE -> viewModel.refreshForegroundGps()
            }
        } else if (action != PendingPermAction.NONE) {
            viewModel.showMessage(context.getString(R.string.msg_perm_location))
        }
    }

    fun launchLocationPermission(action: PendingPermAction) {
        pendingPermAction = action
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        permLauncher.launch(perms)
    }

    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        hasPermissionState = granted
        if (granted) {
            viewModel.refreshForegroundGps()
        } else {
            launchLocationPermission(PendingPermAction.REFRESH_GPS)
        }
    }

    fun requestStartRecording() {
        val hasLoc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (hasLoc) {
            viewModel.startRecording()
        } else {
            launchLocationPermission(PendingPermAction.START_RECORDING)
        }
    }

    fun requestFollowGps() {
        val hasLoc = viewModel.hasLocationPermission()
        if (hasLoc) {
            viewModel.toggleFollowGps()
        } else {
            launchLocationPermission(PendingPermAction.FOLLOW_GPS)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Full-bleed dual-layer slipped tile map
        TileMapCanvas(
            tileEngine = viewModel.tileEngine,
            baseSource = baseSource,
            overlaySource = overlaySource,
            overlayOpacity = prefs.overlayOpacity,
            tileMode = prefs.tileMode,
            centerLat = lat,
            centerLon = lon,
            zoom = zoom,
            onCameraChange = viewModel::onUserPanMap,
            trackPoints = rec.points,
            ghostTracks = ghostTracks,
            navRoutePoints = navState.route?.points.orEmpty(),
            navFollowTrackStartIndex = if (navState.route?.isFollowTrack == true) navState.route?.followTrackStartIndex ?: 0 else 0,
            plannedRoutePoints = navState.plannedRoute?.points.orEmpty(),
            plannedDirectRanges = navState.plannedRoute?.directPointRanges.orEmpty(),
            plannerWaypoints = navState.plannerWaypoints,
            selectedPlannerIndex = navState.selectedPlannerIndex,
            avoidPoints = navState.avoidPoints,
            fieldNotes = activeNotes,
            viewpoints = viewpoints,
            measuredPoint = measuredPoint,
            onMapTap = if (navState.isPlanning) { pLat, pLon -> viewModel.addPlannerWaypoint(pLat, pLon) } else null,
            onPlannerWaypointClick = if (navState.isPlanning) { idx -> viewModel.selectPlannerWaypoint(idx) } else null,
            onAvoidPointClick = { idx -> viewModel.removeAvoidPoint(idx) },
            onMapLongPress = { pLat, pLon -> pendingLongPressLatLon = pLat to pLon },
            onViewpointClick = { vp -> selectedViewpoint = vp },
            routeColorMode = prefs.routeColorMode,
            currentGpsLat = rec.lastLat,
            currentGpsLon = rec.lastLon,
            currentAccuracyM = rec.lastAccuracyM,
            bearingDeg = if (prefs.mapOrientationMode == MapOrientationMode.COMPASS_UP) compassAzimuth else rec.bearingDeg,
            isPovMode = prefs.mapOrientationMode == MapOrientationMode.POV_3D,
            rotateMapByBearing = prefs.mapOrientationMode == MapOrientationMode.COURSE_UP || prefs.mapOrientationMode == MapOrientationMode.COMPASS_UP,
            showDownloadBox = showDownloadSheet,
            onVisibleBoundsChanged = { visibleBounds = it },
            modifier = Modifier.fillMaxSize()
        )

        // Subtle top gradient scrim so translucent floating pills read cleanly over bright maps
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color(0x4D0A110E), Color.Transparent)
                    )
                )
        )

        // Top floating control bar: Auto/Offline, GPS/Standby, Battery on left; Orientation, Ghost Tracks, Area Download on right
        val orientMode = prefs.mapOrientationMode
        val isRotatedOr3d = orientMode != MapOrientationMode.NORTH_UP
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = topPadding.calculateTopPadding() + 10.dp, start = 10.dp, end = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Hybrid Auto / Solo Offline quick toggle
                Surface(
                    shape = CircleShape,
                    color = if (prefs.tileMode == TileMode.OFFLINE_ONLY) {
                        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.80f)
                    } else {
                        MapOverlayGlass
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
                        modifier = Modifier
                            .height(40.dp)
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (prefs.tileMode == TileMode.OFFLINE_ONLY) CairnIcons.CloudOff else CairnIcons.Wifi,
                            contentDescription = stringResource(R.string.cd_map_mode),
                            tint = if (prefs.tileMode == TileMode.OFFLINE_ONLY) SummitGold else GlacierTeal,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(L10n.tileModeLabelRes(prefs.tileMode)),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            color = if (prefs.tileMode == TileMode.OFFLINE_ONLY) SummitGold else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // Live GPS & Warm Standby status chip
                val gpsChipColor = when {
                    !hasPermissionState -> SignalRed
                    rec.isWarmStandby && rec.hasGpsLock -> GlacierTeal
                    rec.hasGpsLock -> GlacierTeal
                    rec.isWarmStandby || rec.isSearchingGps -> SummitGold
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val gpsChipLabel = when {
                    !hasPermissionState -> stringResource(R.string.gps_chip_off)
                    rec.isWarmStandby && rec.hasGpsLock -> stringResource(R.string.gps_chip_standby, rec.lastAccuracyM.roundToInt().coerceAtLeast(1))
                    rec.isWarmStandby -> stringResource(R.string.gps_chip_standby_searching)
                    rec.hasGpsLock -> stringResource(R.string.gps_chip_locked, rec.lastAccuracyM.roundToInt().coerceAtLeast(1))
                    else -> stringResource(R.string.gps_chip_searching)
                }
                Surface(
                    shape = CircleShape,
                    color = MapOverlayGlass,
                    border = BorderStroke(1.dp, gpsChipColor.copy(alpha = 0.72f)),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(CircleShape)
                        .clickable { showWarmStandbyDialog = true }
                        .testTag("gps_warm_standby_chip")
                ) {
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (rec.hasGpsLock) CairnIcons.FilledMyLocation else CairnIcons.MyLocation,
                            contentDescription = stringResource(R.string.cd_gps_status),
                            tint = gpsChipColor,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = gpsChipLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = gpsChipColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Battery optimization indicator chip
                Surface(
                    shape = CircleShape,
                    color = MapOverlayGlass,
                    border = BorderStroke(1.dp, if (isBatteryExempt) GlacierTeal.copy(alpha = 0.6f) else AlpineOrange.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showBatteryDialog = true }
                        .testTag("battery_status_chip")
                ) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isBatteryExempt) CairnIcons.BatterySaver else CairnIcons.BatteryAlert,
                            contentDescription = stringResource(R.string.cd_battery),
                            tint = if (isBatteryExempt) GlacierTeal else AlpineOrange,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Map orientation mode toggle (moved from right column)
                Surface(
                    shape = CircleShape,
                    color = when (orientMode) {
                        MapOrientationMode.POV_3D -> AlpineOrange.copy(alpha = 0.94f)
                        MapOrientationMode.COMPASS_UP -> SignalRed.copy(alpha = 0.92f)
                        MapOrientationMode.COURSE_UP -> Color(0xFF38BDF8).copy(alpha = 0.92f)
                        MapOrientationMode.NORTH_UP -> MapOverlayGlass
                    },
                    border = BorderStroke(1.dp, if (isRotatedOr3d) Color.Transparent else SlatePineOutline),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showOrientationDialog = true }
                        .testTag("record_camera_mode_toggle")
                ) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (orientMode == MapOrientationMode.NORTH_UP) CairnIcons.Explore else CairnIcons.Navigation,
                            contentDescription = stringResource(R.string.orient_dialog_title),
                            tint = if (isRotatedOr3d) Color(0xFF08100D) else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Secondary / ghost tracks toggle (moved from right column)
                Surface(
                    shape = CircleShape,
                    color = if (prefs.showGhostTracks) GlacierTeal.copy(alpha = 0.90f) else MapOverlayGlass,
                    border = BorderStroke(1.dp, if (prefs.showGhostTracks) GlacierTeal else SlatePineOutline),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { viewModel.toggleGhostTracks() }
                        .testTag("ghost_tracks_toggle")
                ) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = CairnIcons.AltRoute,
                            contentDescription = stringResource(if (prefs.showGhostTracks) R.string.cd_ghost_hide else R.string.cd_ghost_show),
                            tint = if (prefs.showGhostTracks) Color(0xFF021A15) else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // Offline Download Area toggle button (compact icon to match neighboring top-bar pills)
                Surface(
                    shape = CircleShape,
                    color = if (showDownloadSheet) GlacierTeal.copy(alpha = 0.88f) else MapOverlayGlass,
                    border = BorderStroke(1.dp, if (showDownloadSheet) GlacierTeal else SlatePineOutline),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { showDownloadSheet = !showDownloadSheet }
                        .testTag("download_area_button")
                ) {
                    Box(
                        modifier = Modifier.size(40.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = CairnIcons.CloudDownload,
                            contentDescription = stringResource(R.string.cd_download_area),
                            tint = if (showDownloadSheet) Color(0xFF021A15) else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        val hasOverlayLayer = overlaySource != null && overlaySource.id != baseSource?.id

        // Fixed slim vertical overlay opacity slider on the left edge, truly centered vertically in the map viewport
        if (hasOverlayLayer && !showDownloadSheet && !navState.isPlanning) {
            VerticalOverlaySlider(
                value = prefs.overlayOpacity,
                onValueChange = { viewModel.setOverlayOpacity(it) },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 10.dp, top = topPadding.calculateTopPadding())
            )
        }

        // Right-side map tools: Search, zoom, viewpoints, REC & follow GPS (truly centered vertically with left slider)
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 10.dp, top = topPadding.calculateTopPadding()),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (navState.isActive) Color(0xFF38BDF8).copy(alpha = 0.90f) else MapOverlayGlass,
                border = BorderStroke(1.dp, if (navState.isActive) Color(0xFF38BDF8) else SlatePineOutline)
            ) {
                IconButton(
                    onClick = { showNavSearchDialog = true },
                    modifier = Modifier.testTag("nav_search_open_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = stringResource(R.string.nav_dialog_title),
                        tint = if (navState.isActive) Color(0xFF031722) else Color(0xFF38BDF8),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Surface(
                shape = CircleShape,
                color = MapOverlayGlass,
                border = BorderStroke(1.dp, SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.adjustCameraZoom(+1f) },
                    modifier = Modifier.testTag("zoom_in_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.cd_zoom_in), modifier = Modifier.size(20.dp))
                }
            }
            Surface(
                shape = CircleShape,
                color = MapOverlayGlass,
                border = BorderStroke(1.dp, SlatePineOutline)
            ) {
                IconButton(
                    onClick = { viewModel.adjustCameraZoom(-1f) },
                    modifier = Modifier.testTag("zoom_out_button")
                ) {
                    Icon(CairnIcons.Remove, contentDescription = stringResource(R.string.cd_zoom_out), modifier = Modifier.size(20.dp))
                }
            }
            Surface(
                shape = CircleShape,
                color = MapOverlayGlass,
                border = BorderStroke(1.dp, if (viewpoints.isNotEmpty()) SummitGold.copy(alpha = 0.7f) else SlatePineOutline)
            ) {
                IconButton(
                    onClick = { showViewpointsList = true },
                    modifier = Modifier.testTag("viewpoints_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Place,
                        contentDescription = stringResource(R.string.cd_viewpoints),
                        tint = if (viewpoints.isNotEmpty()) SummitGold else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            // REC panel toggle placed directly above Recenter GPS (red rounded square icon)
            val recIsActive = rec.phase == RecordingPhase.RECORDING
            val recIsPaused = rec.phase == RecordingPhase.PAUSED
            val recAccent = when {
                recIsPaused -> SummitGold
                else -> SignalRed
            }
            val recCd = stringResource(if (isDeckMinimized) R.string.cd_expand_rec_panel else R.string.cd_collapse_rec_panel)
            Surface(
                shape = CircleShape,
                color = MapOverlayGlass,
                border = BorderStroke(
                    width = if (recIsActive || recIsPaused || !isDeckMinimized) 1.5.dp else 1.dp,
                    color = when {
                        !isDeckMinimized -> AlpineOrange
                        recIsActive -> SignalRed
                        recIsPaused -> SummitGold
                        else -> SlatePineOutline
                    }
                )
            ) {
                IconButton(
                    onClick = { isDeckMinimized = !isDeckMinimized },
                    modifier = Modifier
                        .semantics { contentDescription = recCd }
                        .testTag("expand_recording_panel_button")
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(recAccent.copy(alpha = if (recIsActive || recIsPaused) 0.28f else 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (recIsActive) 12.dp else 11.dp)
                                .clip(RoundedCornerShape(2.5.dp))
                                .background(recAccent)
                        )
                    }
                }
            }
            Surface(
                shape = CircleShape,
                color = if (isFollowingGps) GlacierTeal.copy(alpha = 0.90f) else MapOverlayGlass,
                border = BorderStroke(1.dp, if (isFollowingGps) GlacierTeal else SlatePineOutline)
            ) {
                IconButton(
                    onClick = { requestFollowGps() },
                    modifier = Modifier.testTag("recenter_gps_button")
                ) {
                    Icon(
                        imageVector = if (isFollowingGps) CairnIcons.FilledMyLocation else CairnIcons.MyLocation,
                        contentDescription = stringResource(
                            if (isFollowingGps) R.string.cd_follow_gps_on else R.string.cd_follow_gps_off
                        ),
                        tint = when {
                            isFollowingGps -> Color(0xFF021A15)
                            rec.hasGpsLock -> GlacierTeal
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Top-left Attribution + Turn-by-Turn HUD + optional Beeline measurement banner
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(top = topPadding.calculateTopPadding() + 58.dp, start = 12.dp, end = 66.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (navState.isPlanning) {
                RoutePlannerBar(
                    navState = navState,
                    activeProfile = activeProfile,
                    onSelectProfile = { viewModel.setActivityProfile(it) },
                    onSelectWaypoint = { idx -> viewModel.selectPlannerWaypoint(idx) },
                    onMoveWaypoint = { idx, delta -> viewModel.movePlannerWaypoint(idx, delta) },
                    onRemoveWaypoint = { idx -> viewModel.removePlannerWaypoint(idx) },
                    onToggleLegDirect = { legIdx -> viewModel.togglePlannerLegDirect(legIdx) },
                    onToggleDirectMode = { viewModel.togglePlannerDirectMode() },
                    onUndo = { viewModel.undoPlannerWaypoint() },
                    onClearAvoids = { viewModel.clearAvoidPoints() },
                    onSearchWaypoint = { showNavSearchDialog = true },
                    onUpdateRoutingOptions = { viewModel.updateNavRoutingOptions(it) },
                    onResetRoutingOptions = { viewModel.resetNavRoutingOptions(activeProfile) },
                    onDownloadCorridor = {
                        if (!dlProgress.isRunning) viewModel.dismissDownloadProgress()
                        showPlannerCorridorDialog = true
                    },
                    onSaveGpx = { viewModel.savePlannedRouteAsGpx() },
                    onNavigate = { viewModel.launchPlannedRoute() },
                    onClose = { viewModel.stopRoutePlanner() }
                )
            } else if (navState.isActive || navState.isLoading) {
                NavigationHudBanner(
                    navState = navState,
                    onRepeatVoice = { viewModel.repeatNavInstruction() },
                    onToggleVoice = { viewModel.toggleNavVoice() },
                    onStopNavigation = { viewModel.stopNavigation() },
                    onReverseTrack = { viewModel.reverseActiveFollowTrack() }
                )
            }
            val activeOverlayForAttr = overlaySource?.takeIf {
                prefs.overlayOpacity > 0.05f && it.id != baseSource?.id
            }
            val attrText = buildString {
                baseSource?.let {
                    append("© ")
                    append(shortAttributionName(it))
                }
                if (activeOverlayForAttr != null) {
                    if (isNotEmpty()) append(" + ")
                    append(shortAttributionName(activeOverlayForAttr))
                }
            }
            if (attrText.isNotBlank()) {
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showAttributionDialog = true }
                        .testTag("map_attribution_button")
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MapOverlayGlass
                    ) {
                        Text(
                            text = attrText,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = Color(0xFFD0DBD5),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            measuredPoint?.let { mp ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MapOverlayGlass,
                    border = BorderStroke(1.dp, SummitGold),
                    modifier = Modifier.testTag("beeline_hud_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = CairnIcons.Straighten,
                            contentDescription = null,
                            tint = SummitGold,
                            modifier = Modifier.size(16.dp)
                        )
                        Column(modifier = Modifier.weight(1f, fill = false)) {
                            if (mp.label.isNotBlank()) {
                                Text(
                                    text = mp.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val gpsLat = rec.lastLat
                            val gpsLon = rec.lastLon
                            val beelineText = if (gpsLat != null && gpsLon != null) {
                                val distM = GeoUtils.haversineMeters(gpsLat, gpsLon, mp.lat, mp.lon)
                                val brg = GeoUtils.bearingDegrees(gpsLat, gpsLon, mp.lat, mp.lon)
                                stringResource(
                                    R.string.beeline_badge_short,
                                    GeoUtils.formatDistance(distM),
                                    brg.roundToInt(),
                                    GeoUtils.cardinalDirection(brg)
                                )
                            } else {
                                stringResource(R.string.beeline_no_gps)
                            }
                            Text(
                                text = beelineText,
                                style = MaterialTheme.typography.labelMedium,
                                color = SummitGold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { viewModel.setMeasuredPoint(null) },
                            modifier = Modifier.testTag("close_beeline_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.action_close),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Bottom dock: Return alert, Route color strip, Layer compare (Dissolvenza/Tendina), Downloader OR Recording Deck
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Discreet return-to-start alert when stationary ~2 min within 65m of start
            AnimatedVisibility(visible = rec.returnToStartAlert && rec.phase != RecordingPhase.IDLE) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MapOverlayGlass,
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
                            imageVector = CairnIcons.Flag,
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

            val showExpandedDeck = !isDeckMinimized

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

            AnimatedVisibility(visible = !showDownloadSheet && showExpandedDeck) {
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
                    selectedProfile = activeProfile,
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
                    onRequestStop = { showStopConfirm = true },
                    onAddNote = { showFieldNoteDialog = true },
                    onTakePhoto = { launchQuickCamera() },
                    onCollapse = { isDeckMinimized = true }
                )
            }
        }
    }

    if (showStopConfirm) {
        var customTrackTitle by remember(rec.activeTrackId, showStopConfirm) {
            mutableStateOf(rec.trackTitle)
        }
        AlertDialog(
            onDismissRequest = { showStopConfirm = false },
            title = { Text(stringResource(R.string.dialog_stop_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = customTrackTitle,
                        onValueChange = { customTrackTitle = it },
                        label = { Text(stringResource(R.string.dialog_stop_name_label)) },
                        placeholder = { Text(stringResource(R.string.dialog_stop_name_hint)) },
                        singleLine = true,
                        trailingIcon = {
                            if (customTrackTitle.isNotEmpty()) {
                                IconButton(onClick = { customTrackTitle = "" }) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = stringResource(R.string.action_clear)
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("stop_track_name_input")
                    )
                    Text(
                        text = stringResource(R.string.dialog_stop_msg, rec.points.size, rec.segmentIndex + 1),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(
                        onClick = {
                            showStopConfirm = false
                            showDiscardConfirm = true
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = SignalRed),
                        modifier = Modifier
                            .align(Alignment.Start)
                            .testTag("request_discard_recording_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.action_discard), fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showStopConfirm = false
                        viewModel.stopRecording(customTrackTitle.trim().takeIf { it.isNotEmpty() })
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

    if (showDiscardConfirm) {
        AlertDialog(
            onDismissRequest = { showDiscardConfirm = false },
            title = { Text(stringResource(R.string.dialog_discard_title)) },
            text = {
                Text(
                    text = stringResource(R.string.dialog_discard_msg),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDiscardConfirm = false
                        isDeckMinimized = true
                        viewModel.discardRecording()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SignalRed, contentColor = Color.White),
                    modifier = Modifier.testTag("confirm_discard_recording_button")
                ) {
                    Text(stringResource(R.string.action_discard))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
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
                    if (activeNotes.isNotEmpty()) {
                        OutlinedButton(
                            onClick = {
                                showFieldNoteDialog = false
                                showActiveNotesDialog = true
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("view_active_notes_button")
                        ) {
                            Icon(
                                imageVector = CairnIcons.Comment,
                                contentDescription = null,
                                tint = SummitGold,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.dialog_note_view_all, activeNotes.size),
                                color = SummitGold
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.saveFieldNote(noteText, null)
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

    if (showActiveNotesDialog) {
        TrackNotesDialog(
            title = rec.trackTitle,
            notes = activeNotes,
            onDeleteNote = { noteId -> viewModel.deleteFieldNote(noteId) },
            onDismiss = { showActiveNotesDialog = false }
        )
    }

    if (showPlannerCorridorDialog) {
        val planned = navState.plannedRoute
        val bSrc = baseSource
        if (planned != null && bSrc != null) {
            val activeOverlay = overlaySource?.takeIf { prefs.overlayOpacity > 0.05f && it.id != bSrc.id }
            val corridorPts = remember(planned) { planned.points.map { it.lat to it.lon } }
            CorridorDownloadDialog(
                routeTitle = planned.destLabel,
                points = corridorPts,
                baseSource = bSrc,
                overlaySource = activeOverlay,
                progress = dlProgress,
                onStartDownload = { src, buf, minZ, maxZ ->
                    viewModel.startCorridorDownload(corridorPts, buf, minZ, maxZ, src)
                },
                onCancelDownload = { viewModel.cancelAreaDownload() },
                onDismiss = {
                    if (!dlProgress.isRunning) viewModel.dismissDownloadProgress()
                    showPlannerCorridorDialog = false
                }
            )
        } else {
            showPlannerCorridorDialog = false
        }
    }

    if (showWarmStandbyDialog) {
        WarmStandbyDialog(
            hasPermission = hasPermissionState,
            hasFix = rec.hasGpsLock,
            accuracyM = rec.lastAccuracyM,
            warmStandbyEnabled = prefs.warmGpsStandby,
            onToggleWarmStandby = { enabled ->
                if (enabled && !viewModel.hasLocationPermission()) {
                    launchLocationPermission(PendingPermAction.WARM_STANDBY)
                } else {
                    viewModel.setWarmGpsStandby(enabled)
                }
            },
            onRefreshGpsNow = { viewModel.refreshForegroundGps(showToastIfDenied = true) },
            onRequestPermission = { launchLocationPermission(PendingPermAction.REFRESH_GPS) },
            onDismiss = { showWarmStandbyDialog = false }
        )
    }

    LaunchedEffect(navState.errorMessage, showNavSearchDialog) {
        val err = navState.errorMessage
        if (!showNavSearchDialog && err != null) {
            viewModel.showMessage(err)
            com.example.nav.NavigationController.clearError()
        }
    }

    if (showOrientationDialog) {
        MapOrientationDialog(
            current = prefs.mapOrientationMode,
            onSelect = { viewModel.setMapOrientationMode(it) },
            onDismiss = { showOrientationDialog = false }
        )
    }

    if (showAttributionDialog) {
        val activeOverlay = overlaySource?.takeIf {
            prefs.overlayOpacity > 0.05f && it.id != baseSource?.id
        }
        AlertDialog(
            onDismissRequest = { showAttributionDialog = false },
            title = { Text(stringResource(R.string.maps_attribution_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    baseSource?.let { b ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${stringResource(R.string.maps_use_base)}: ${b.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = b.attribution.ifBlank { b.name },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    activeOverlay?.let { ov ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "${stringResource(R.string.maps_use_overlay)}: ${ov.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = ov.attribution.ifBlank { ov.name },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAttributionDialog = false }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    if (showNavSearchDialog) {
        NavigationSearchDialog(
            navState = navState,
            referenceLat = rec.lastLat ?: lat,
            referenceLon = rec.lastLon ?: lon,
            onSearch = { viewModel.searchPlaces(it) },
            onOpenPlanner = {
                showNavSearchDialog = false
                viewModel.clearPlaceSearch()
                viewModel.startRoutePlanner(useCurrentGpsAsStart = false)
            },
            onSelectResult = { res ->
                showNavSearchDialog = false
                viewModel.clearPlaceSearch()
                if (navState.isPlanning) {
                    viewModel.addPlannerWaypoint(res.lat, res.lon, res.name)
                } else {
                    viewModel.previewNavigationTo(res.lat, res.lon, res.name)
                }
            },
            onDismiss = {
                showNavSearchDialog = false
                viewModel.clearPlaceSearch()
            }
        )
    }

    pendingLongPressLatLon?.let { (pLat, pLon) ->
        MapLongPressDialog(
            targetLat = pLat,
            targetLon = pLon,
            gpsLat = rec.lastLat,
            gpsLon = rec.lastLon,
            onMeasureBeeline = {
                viewModel.setMeasuredPoint(MeasuredPoint(pLat, pLon))
                pendingLongPressLatLon = null
            },
            onNavigate = {
                pendingLongPressLatLon = null
                viewModel.previewNavigationTo(
                    pLat,
                    pLon,
                    String.format(Locale.US, "%.4f, %.4f", pLat, pLon)
                )
            },
            onAddPlannerPoint = {
                pendingLongPressLatLon = null
                if (!navState.isPlanning) viewModel.startRoutePlanner(useCurrentGpsAsStart = false)
                viewModel.addPlannerWaypoint(pLat, pLon)
            },
            onSaveViewpoint = {
                pendingLongPressLatLon = null
                editingViewpointTarget = Triple(null, pLat, pLon)
            },
            onDismiss = { pendingLongPressLatLon = null }
        )
    }

    if (showViewpointsList) {
        ViewpointsListDialog(
            viewpoints = viewpoints,
            gpsLat = rec.lastLat,
            gpsLon = rec.lastLon,
            onAddCurrentLocation = {
                showViewpointsList = false
                val targetLat = rec.lastLat ?: lat
                val targetLon = rec.lastLon ?: lon
                editingViewpointTarget = Triple(null, targetLat, targetLon)
            },
            onSelectViewpoint = { vp ->
                showViewpointsList = false
                viewModel.focusViewpoint(vp)
                selectedViewpoint = vp
            },
            onDismiss = { showViewpointsList = false }
        )
    }

    selectedViewpoint?.let { vp ->
        ViewpointDetailDialog(
            viewpoint = vp,
            gpsLat = rec.lastLat,
            gpsLon = rec.lastLon,
            onMeasureBeeline = {
                viewModel.setMeasuredPoint(MeasuredPoint(vp.lat, vp.lon, vp.name))
                selectedViewpoint = null
            },
            onNavigate = {
                selectedViewpoint = null
                viewModel.previewNavigationTo(vp.lat, vp.lon, vp.name)
            },
            onCenter = {
                viewModel.focusViewpoint(vp)
                selectedViewpoint = null
            },
            onEdit = {
                selectedViewpoint = null
                editingViewpointTarget = Triple(vp, vp.lat, vp.lon)
            },
            onDelete = {
                viewModel.deleteViewpoint(vp.id)
                selectedViewpoint = null
            },
            onDismiss = { selectedViewpoint = null }
        )
    }

    editingViewpointTarget?.let { (existing, tLat, tLon) ->
        ViewpointEditorDialog(
            initial = existing,
            targetLat = tLat,
            targetLon = tLon,
            onSave = { name, note, cat ->
                viewModel.saveViewpoint(
                    existingId = existing?.id,
                    name = name,
                    note = note,
                    category = cat,
                    lat = tLat,
                    lon = tLon,
                    ele = existing?.ele ?: rec.currentAltitudeM
                )
                editingViewpointTarget = null
            },
            onDismiss = { editingViewpointTarget = null }
        )
    }
}

@Composable
private fun VerticalOverlaySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val label = stringResource(R.string.cd_overlay_opacity)
    val clamped = value.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .width(48.dp)
            .height(156.dp)
            .semantics { contentDescription = label }
            .testTag("overlay_opacity_slider")
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val frac = 1f - (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                    onValueChange(frac)
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures { change, _ ->
                    change.consume()
                    val frac = 1f - (change.position.y / size.height.toFloat()).coerceIn(0f, 1f)
                    onValueChange(frac)
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .width(24.dp)
                .height(140.dp)
        ) {
            val trackW = 4.dp.toPx()
            val trackR = trackW / 2f
            val centerX = size.width / 2f
            val thumbR = 7.dp.toPx()
            val usableTop = thumbR
            val usableBottom = size.height - thumbR
            val usableH = (usableBottom - usableTop).coerceAtLeast(1f)
            val thumbY = usableBottom - clamped * usableH

            // Subtle dark backing for readability on light maps
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.36f),
                topLeft = Offset(centerX - trackW / 2f - 1.dp.toPx(), usableTop - 1.dp.toPx()),
                size = Size(trackW + 2.dp.toPx(), usableH + 2.dp.toPx()),
                cornerRadius = CornerRadius(trackR + 1.dp.toPx(), trackR + 1.dp.toPx())
            )
            // Inactive track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.50f),
                topLeft = Offset(centerX - trackW / 2f, usableTop),
                size = Size(trackW, usableH),
                cornerRadius = CornerRadius(trackR, trackR)
            )
            // Active fill from bottom to thumb
            if (clamped > 0.005f) {
                drawRoundRect(
                    color = AlpineOrange,
                    topLeft = Offset(centerX - trackW / 2f, thumbY),
                    size = Size(trackW, usableBottom - thumbY),
                    cornerRadius = CornerRadius(trackR, trackR)
                )
            }
            // Crisp circular thumb with subtle dark outline & white rim
            drawCircle(
                color = Color.Black.copy(alpha = 0.35f),
                radius = thumbR + 1.5.dp.toPx(),
                center = Offset(centerX, thumbY)
            )
            drawCircle(
                color = AlpineOrange,
                radius = thumbR,
                center = Offset(centerX, thumbY)
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.90f),
                radius = thumbR,
                center = Offset(centerX, thumbY),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.5.dp.toPx())
            )
        }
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
    onRequestStop: () -> Unit,
    onAddNote: () -> Unit,
    onTakePhoto: () -> Unit,
    onCollapse: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MapOverlayGlass,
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
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Activity Profile quick row + minimize button during active recording
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = PaddingValues(end = 6.dp)
                ) {
                    items(ActivityProfile.entries) { profile ->
                        val selected = profile == selectedProfile
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectProfile(profile) },
                            label = { Text(stringResource(L10n.activityShortRes(profile)), style = MaterialTheme.typography.labelLarge) },
                            leadingIcon = if (profile == ActivityProfile.CUSTOM) {
                                { Icon(CairnIcons.Tune, contentDescription = null, modifier = Modifier.size(15.dp)) }
                            } else null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = AlpineOrange.copy(alpha = 0.22f),
                                selectedLabelColor = AlpineOrange
                            )
                        )
                    }
                }
                IconButton(
                    onClick = onCollapse,
                    modifier = Modifier.testTag("collapse_recording_panel_button")
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MapOverlayGlass,
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.5.dp, AlpineOrange.copy(alpha = 0.85f))
                    ) {
                        Box(
                            modifier = Modifier.size(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = CairnIcons.ArrowDownward,
                                contentDescription = stringResource(R.string.cd_collapse_rec_panel),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            // Unified 3-column aligned Telemetry Grid (always visible so layout never jumps between IDLE and REC)
            val isIdle = recPhase == RecordingPhase.IDLE
            Row(modifier = Modifier.fillMaxWidth()) {
                TelemetryCell(
                    label = stringResource(R.string.hud_distance),
                    value = GeoUtils.formatDistance(distanceMeters),
                    valueColor = if (isIdle) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    big = true,
                    horizontalAlignment = Alignment.Start,
                    modifier = Modifier.weight(1f)
                )
                TelemetryCell(
                    label = stringResource(R.string.hud_duration),
                    value = GeoUtils.formatDuration(elapsedMs),
                    valueColor = if (isIdle) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    big = true,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                )
                TelemetryCell(
                    label = stringResource(R.string.hud_gain),
                    value = "+${elevationGainM.toInt()} m",
                    valueColor = if (isIdle) MaterialTheme.colorScheme.onSurfaceVariant else GlacierTeal,
                    big = true,
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(modifier = Modifier.fillMaxWidth()) {
                TelemetryCell(
                    label = stringResource(R.string.hud_elevation),
                    value = "${altitudeM.toInt()} m",
                    valueColor = if (isIdle) MaterialTheme.colorScheme.onSurfaceVariant else SummitGold,
                    big = false,
                    horizontalAlignment = Alignment.Start,
                    modifier = Modifier.weight(1f)
                )
                TelemetryCell(
                    label = stringResource(R.string.hud_speed_max),
                    value = String.format(Locale.US, "%.1f / %.1f", speedKmh, maxSpeedKmh),
                    valueColor = if (isIdle) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    big = false,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                )
                TelemetryCell(
                    label = stringResource(R.string.hud_fix_seg),
                    value = "$pointCount / $segmentCount",
                    valueColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    big = false,
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.weight(1f)
                )
            }

            // Quick Photo & Note row (enabled during active recording/pause)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onTakePhoto,
                    enabled = !isIdle,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, GlacierTeal.copy(alpha = if (isIdle) 0.25f else 0.7f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("rec_take_photo_button")
                ) {
                    Icon(
                        imageVector = CairnIcons.PhotoCamera,
                        contentDescription = null,
                        tint = GlacierTeal.copy(alpha = if (isIdle) 0.4f else 1f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.rec_btn_camera),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isIdle) 0.4f else 1f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
                OutlinedButton(
                    onClick = onAddNote,
                    enabled = !isIdle,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SummitGold.copy(alpha = if (isIdle) 0.25f else 0.75f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("quick_field_note_button")
                ) {
                    Icon(
                        imageVector = CairnIcons.AddComment,
                        contentDescription = null,
                        tint = SummitGold.copy(alpha = if (isIdle) 0.4f else 1f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.rec_btn_note),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isIdle) 0.4f else 1f),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            // Bottom control row: Pause/Resume on left + Start/Stop alternating in the same slot on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = if (recPhase == RecordingPhase.RECORDING) onPause else onResume,
                    enabled = !isIdle,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (recPhase == RecordingPhase.PAUSED) GlacierTeal else SummitGold,
                        contentColor = Color(0xFF0A1411),
                        disabledContainerColor = SlatePineElevated.copy(alpha = 0.75f),
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pause_resume_button")
                ) {
                    Icon(
                        if (recPhase == RecordingPhase.RECORDING) CairnIcons.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(if (recPhase == RecordingPhase.PAUSED) R.string.record_resume_btn else R.string.record_pause_btn),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Button(
                    onClick = if (isIdle) onStart else onRequestStop,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isIdle) AlpineOrange else SignalRed,
                        contentColor = if (isIdle) Color(0xFF190801) else Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag(if (isIdle) "start_recording_button" else "stop_recording_button")
                ) {
                    Icon(
                        if (isIdle) Icons.Outlined.PlayArrow else CairnIcons.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(if (isIdle) R.string.record_start_btn else R.string.record_stop_btn),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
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
    big: Boolean,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = horizontalAlignment
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = value,
            style = if (big) TelemetryBigStyle.copy(fontSize = 18.sp) else TelemetryMediumStyle.copy(fontSize = 13.sp),
            color = valueColor,
            fontFamily = JetBrainsMonoFontFamily,
            maxLines = 1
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
        color = MapOverlayGlass,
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
                    Icon(CairnIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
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

private fun shortAttributionName(source: com.example.data.MapSourceEntity): String = when (source.id) {
    "osm_standard" -> "OSM"
    "cyclosm" -> "CyclOSM"
    "esri_imagery" -> "Esri Imagery"
    "esri_topo" -> "Esri Topo"
    "esri_street" -> "Esri Street"
    "esri_hillshade" -> "Esri Hillshade"
    "waymarked_hiking" -> "Waymarked"
    else -> source.name.trim().ifBlank { "Map" }.take(18)
}

