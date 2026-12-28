package com.example.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.audio.CustomAudioPreviewPlayer
import com.example.audio.CustomAudioProcessor
import com.example.audio.LiveSoundtrackPlayer
import com.example.data.CameraOrientationMode
import com.example.data.GeoUtils
import com.example.data.L10n
import com.example.data.PhotoAddMode
import com.example.data.PhotoPlacementFilter
import com.example.data.RouteColorMode
import com.example.data.VideoAspectFormat
import com.example.data.VideoExportConfig
import com.example.data.VideoResolution
import com.example.data.VideoSoundtrack
import com.example.video.ReliveFrameRenderer
import android.content.Intent
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun VideoEditorScreen(
    viewModel: SentieroViewModel,
    topPadding: PaddingValues
) {
    val track by viewModel.selectedVideoTrack.collectAsStateWithLifecycle()
    val rawPoints by viewModel.videoPoints.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val sources by viewModel.mapSources.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val config by viewModel.videoConfig.collectAsStateWithLifecycle()
    val photoPins by viewModel.photoPins.collectAsStateWithLifecycle()
    val photoFilter by viewModel.photoFilter.collectAsStateWithLifecycle()
    val photoAddMode by viewModel.photoAddMode.collectAsStateWithLifecycle()
    val previewPhotos by viewModel.previewPhotoBitmaps.collectAsStateWithLifecycle()
    val baseTiles by viewModel.previewBaseTiles.collectAsStateWithLifecycle()
    val overlayTiles by viewModel.previewOverlayTiles.collectAsStateWithLifecycle()
    val videoBaseId by viewModel.videoBaseSourceId.collectAsStateWithLifecycle()
    val videoOverlayId by viewModel.videoOverlaySourceId.collectAsStateWithLifecycle()
    val exportProgress by viewModel.exportProgress.collectAsStateWithLifecycle()
    val tileRevision by viewModel.tileEngine.tileRevision.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val videoLabels = remember(context) { L10n.videoLabels(context) }

    // Zero-permission Android Photo Picker (Play Policy compliant!)
    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) viewModel.addPhotosFromPicker(uris)
    }

    var customAudioError by remember { mutableStateOf<String?>(null) }

    // Zero-permission system file picker for imported audio tracks (MP3, M4A, WAV, OGG, FLAC)
    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            scope.launch {
                val meta = withContext(Dispatchers.IO) { CustomAudioProcessor.inspectAudio(context, uri) }
                if (meta != null && meta.durationMs > 500L) {
                    customAudioError = null
                    viewModel.updateVideoConfig {
                        it.copy(
                            soundtrack = VideoSoundtrack.CUSTOM,
                            customAudioUri = uri.toString(),
                            customAudioName = meta.displayName,
                            customAudioDurationMs = meta.durationMs,
                            customAudioStartMs = 0L
                        )
                    }
                } else {
                    customAudioError = context.getString(R.string.video_audio_import_error)
                }
            }
        }
    }

    var isPlaying by rememberSaveable { mutableStateOf(true) }
    var playheadT by rememberSaveable { mutableFloatStateOf(0.28f) }
    var isAppResumed by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val soundtrackPlayer = remember { LiveSoundtrackPlayer() }
    val customAudioPlayer = remember { CustomAudioPreviewPlayer() }

    DisposableEffect(lifecycleOwner) {
        isAppResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> isAppResumed = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    isAppResumed = false
                    soundtrackPlayer.stop()
                    customAudioPlayer.stop()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            soundtrackPlayer.stop()
            customAudioPlayer.stop()
        }
    }

    LaunchedEffect(config.soundtrackVolume) {
        soundtrackPlayer.updateVolume(config.soundtrackVolume)
        customAudioPlayer.updateVolume(config.soundtrackVolume)
    }

    LaunchedEffect(track?.id) {
        if (track != null) viewModel.preloadPreviewTiles()
    }

    var customAudioReady by remember { mutableStateOf(true) }
    val usesCustomAudioPreview = config.soundtrack == VideoSoundtrack.CUSTOM && !config.customAudioUri.isNullOrBlank()

    LaunchedEffect(
        isPlaying,
        isAppResumed,
        config.soundtrack,
        config.customAudioUri,
        config.customAudioStartMs,
        config.durationSeconds,
        track?.id,
        exportProgress.isExporting
    ) {
        val shouldPlay = isPlaying && isAppResumed && track != null && !exportProgress.isExporting
        val audioUriStr = config.customAudioUri
        if (shouldPlay && config.soundtrack == VideoSoundtrack.CUSTOM && !audioUriStr.isNullOrBlank()) {
            soundtrackPlayer.stop()
            customAudioReady = false
            val initialOffsetMs = (playheadT.coerceIn(0f, 1f) * config.durationSeconds * 1000f).toLong()
            customAudioPlayer.start(
                scope = this,
                context = context,
                uriString = audioUriStr,
                startMs = config.customAudioStartMs,
                clipDurationMs = config.durationSeconds * 1000L,
                volume = config.soundtrackVolume,
                initialVideoOffsetMs = initialOffsetMs,
                onStarted = { customAudioReady = true }
            )
        } else if (shouldPlay && config.soundtrack != VideoSoundtrack.NONE && config.soundtrack != VideoSoundtrack.CUSTOM) {
            customAudioReady = true
            customAudioPlayer.stop()
            soundtrackPlayer.start(this, config.soundtrack, config.soundtrackVolume)
        } else {
            customAudioReady = true
            soundtrackPlayer.stop()
            customAudioPlayer.stop()
        }
    }

    LaunchedEffect(isPlaying, isAppResumed, customAudioReady, usesCustomAudioPreview, track?.id, config.durationSeconds) {
        if (!isPlaying || !isAppResumed || track == null || (usesCustomAudioPreview && !customAudioReady)) return@LaunchedEffect
        var lastFrameNs = 0L
        while (isPlaying && isAppResumed && track != null) {
            withFrameNanos { nowNs ->
                if (lastFrameNs != 0L) {
                    val dtSec = ((nowNs - lastFrameNs) / 1_000_000_000f).coerceIn(0f, 0.25f)
                    val dur = config.durationSeconds.coerceIn(10, 120).toFloat()
                    var nextT = playheadT + (dtSec / dur)
                    if (nextT > 1f) {
                        nextT = 0f
                        if (usesCustomAudioPreview) customAudioPlayer.seekToVideoStart()
                    }
                    playheadT = nextT
                }
                lastFrameNs = nowNs
            }
        }
    }

    val trimmedPoints = remember(rawPoints, config.trimMeters) {
        GeoUtils.slicePrivacyTrim(rawPoints, config.trimMeters)
    }
    val stats = remember(trimmedPoints) { GeoUtils.computeStats(trimmedPoints) }
    val cumDist = remember(trimmedPoints) { GeoUtils.cumulativeDistances(trimmedPoints) }
    val metricData = remember(trimmedPoints, config.routeColorMode) {
        GeoUtils.computeRouteMetrics(trimmedPoints, config.routeColorMode)
    }
    val bbox = remember(trimmedPoints) { GeoUtils.computeBoundingBox(trimmedPoints) }
    val tileZoom = remember(bbox, trimmedPoints, config.format, config.mapZoomOffset, config.cameraMode) {
        if (bbox == null || trimmedPoints.isEmpty()) 13 else {
            val fmtW = config.format.width
            val fmtH = config.format.height
            val isPov = config.cameraMode == CameraOrientationMode.POV
            val ovTilt = if (isPov) 28f else 24f
            val ovPivotY = if (fmtW == fmtH || fmtW > fmtH) 0.545f else 0.525f
            val ovZoom = ReliveFrameRenderer.computeOverviewFitZoom(
                bbox = bbox,
                points = trimmedPoints,
                viewW = fmtW,
                viewH = fmtH,
                scale = 1f,
                overviewTiltDeg = ovTilt,
                overviewPivotY = ovPivotY
            )
            val extentBoost = ((13.5f - ovZoom) * 0.30f).coerceIn(0f, 1.65f)
            val followZoomBoost = (if (isPov) 0.62f else 0.50f) + extentBoost
            val clampedOff = config.mapZoomOffset.coerceIn(
                VideoExportConfig.MIN_MAP_ZOOM_OFFSET,
                VideoExportConfig.MAX_MAP_ZOOM_OFFSET
            )
            (ovZoom + followZoomBoost + clampedOff).toInt().coerceIn(5, 16)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            top = topPadding.calculateTopPadding() + 8.dp,
            bottom = 18.dp,
            start = 12.dp,
            end = 12.dp
        ),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    stringResource(R.string.video_title),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f)
                )
                if (track != null) {
                    Text(
                        track!!.title,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (track == null) {
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(165.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_video_studio_banner),
                                contentDescription = "Mappa topografica animata",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, MaterialTheme.colorScheme.surfaceVariant)
                                        )
                                    )
                            )
                        }
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(stringResource(R.string.video_empty_title), style = MaterialTheme.typography.headlineMedium)
                            Text(
                                stringResource(R.string.video_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (tracks.isEmpty()) {
                                Button(
                                    onClick = { viewModel.selectTab(AppTab.RECORD) },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = Color(0xFF190801)
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(CairnIcons.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.tab_record), fontWeight = FontWeight.Bold)
                                }
                            } else {
                                tracks.forEach { tr ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.openTrackInVideo(tr.id) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(tr.title, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "${GeoUtils.formatDistance(tr.distanceMeters)} • +${tr.elevationGainM.toInt()} m",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Icon(CairnIcons.MovieCreation, contentDescription = stringResource(R.string.action_open), tint = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val activeTrack = track!!

            // 1. Live Interactive Relive Preview Canvas
            item {
                val aspect = when (config.format) {
                    VideoAspectFormat.VERTICAL_9_16 -> 9f / 16f
                    VideoAspectFormat.SQUARE_1_1 -> 1f
                    VideoAspectFormat.LANDSCAPE_16_9 -> 16f / 9f
                }
                val maxPreviewWidth = when (config.format) {
                    VideoAspectFormat.VERTICAL_9_16 -> 250.dp
                    VideoAspectFormat.SQUARE_1_1 -> 284.dp
                    VideoAspectFormat.LANDSCAPE_16_9 -> 440.dp
                }
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color(0xFF0A0F0D),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .widthIn(max = maxPreviewWidth)
                            .fillMaxWidth()
                            .aspectRatio(aspect)
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val _rev = tileRevision
                            if (bbox != null && trimmedPoints.size >= 2) {
                                drawIntoCanvas { canvas ->
                                    ReliveFrameRenderer.renderFrame(
                                        canvas = canvas.nativeCanvas,
                                        width = size.width.roundToInt().coerceAtLeast(100),
                                        height = size.height.roundToInt().coerceAtLeast(100),
                                        rawT = playheadT,
                                        title = activeTrack.title,
                                        activityProfile = L10n.activityLabel(context, activeTrack.activityProfile),
                                        points = trimmedPoints,
                                        stats = stats,
                                        cumDistances = cumDist,
                                        bbox = bbox,
                                        tileZoom = tileZoom,
                                        baseTiles = baseTiles,
                                        overlayTiles = emptyMap(),
                                        photoPins = photoPins,
                                        photoBitmaps = previewPhotos,
                                        config = config,
                                        labels = videoLabels
                                    )
                                }
                            }
                        }
                    }

                    // Interactive Elevation Profile Scrubber synced with video playhead (distance-proportional)
                    val maxSpeedProgress = remember(trimmedPoints, cumDist) {
                        ReliveFrameRenderer.findMaxSpeedProgress(trimmedPoints, cumDist)
                    }
                    val peakP = remember(stats.peakIndex, cumDist, trimmedPoints.size) {
                        if (stats.peakIndex >= 0 && trimmedPoints.size > 1) {
                            GeoUtils.distanceProgressForIndex(stats.peakIndex, cumDist, trimmedPoints.size)
                        } else 0.5f
                    }
                    val sample = remember(playheadT, photoPins, peakP, maxSpeedProgress, config) {
                        ReliveFrameRenderer.sampleTimeline(playheadT, photoPins, peakP, maxSpeedProgress, config)
                    }
                    val scrubbedInterp = remember(trimmedPoints, cumDist, sample.routeProgress) {
                        ReliveFrameRenderer.interpolateAlongTrack(trimmedPoints, cumDist, sample.routeProgress)
                    }
                    val scrubbedIdx = scrubbedInterp.segmentIndex.coerceIn(0, (trimmedPoints.size - 1).coerceAtLeast(0))
                    val scrubbedPt = trimmedPoints.getOrNull(scrubbedIdx)
                    val scrubbedDist = scrubbedInterp.distanceTraveled
                    val scrubbedEle = scrubbedInterp.ele
                    val scrubbedSpeedKmh = scrubbedPt?.let { (it.speedMs * 3.6).coerceAtLeast(0.0) } ?: 0.0

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IconButton(
                                    onClick = { isPlaying = !isPlaying },
                                    modifier = Modifier.testTag("preview_play_pause_button")
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) CairnIcons.Pause else Icons.Outlined.PlayArrow,
                                        contentDescription = stringResource(if (isPlaying) R.string.record_pause_btn else R.string.record_resume_btn),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "${GeoUtils.formatDistance(scrubbedDist)} • ${scrubbedEle.toInt()} m • ${String.format(Locale.US, "%.1f km/h", scrubbedSpeedKmh)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${(playheadT * config.durationSeconds).roundToInt()}s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (trimmedPoints.size >= 2) {
                                val minEle = stats.minAltitudeM
                                val eleSpan = (stats.maxAltitudeM - stats.minAltitudeM).coerceAtLeast(10.0)
                                val bgFill = MaterialTheme.colorScheme.surfaceContainerHigh
                                val goldColor = MaterialTheme.colorScheme.tertiary
                                val tealColor = MaterialTheme.colorScheme.secondary
                                val accentColor = MaterialTheme.colorScheme.primary
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(bgFill)
                                        .pointerInput(Unit) {
                                            detectTapGestures { offset ->
                                                isPlaying = false
                                                playheadT = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            }
                                        }
                                        .pointerInput(Unit) {
                                            detectHorizontalDragGestures { change, _ ->
                                                change.consume()
                                                isPlaying = false
                                                playheadT = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                            }
                                        }
                                        .testTag("elevation_scrubber_canvas")
                                ) {
                                    val padY = 8f
                                    val h = size.height - padY * 2f
                                    val w = size.width
                                    val bucketed = GeoUtils.bucketElevationProfile(trimmedPoints, cumDist, 140)

                                    val areaPath = Path().apply {
                                        moveTo(0f, size.height)
                                        bucketed.forEach { bp ->
                                            val x = bp.xFrac * w
                                            val normY = ((bp.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)
                                            lineTo(x, size.height - padY - normY * h)
                                        }
                                        lineTo(w, size.height)
                                        close()
                                    }
                                    drawPath(
                                        path = areaPath,
                                        brush = Brush.verticalGradient(
                                            listOf(accentColor.copy(alpha = 0.28f), Color.Transparent)
                                        )
                                    )

                                    if (bucketed.isNotEmpty()) {
                                        var prevX = bucketed.first().xFrac * w
                                        var prevY = size.height - padY - (((bucketed.first().ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)) * h
                                        for (k in 1 until bucketed.size) {
                                            val bp = bucketed[k]
                                            val x = bp.xFrac * w
                                            val normY = ((bp.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)
                                            val y = size.height - padY - normY * h
                                            val segCol = Color(GeoUtils.metricColorArgb(metricData.values[bp.sourceIndex], config.routeColorMode))
                                            drawLine(segCol, Offset(prevX, prevY), Offset(x, y), strokeWidth = 4f, cap = StrokeCap.Round)
                                            prevX = x
                                            prevY = y
                                        }
                                    }

                                    // Peak dot
                                    val peakX = peakP * w
                                    val peakNorm = ((stats.maxAltitudeM - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)
                                    drawCircle(goldColor, radius = 6f, center = Offset(peakX, size.height - padY - peakNorm * h))

                                    // Photo & field note pins
                                    photoPins.forEach { pin ->
                                        val pinInterp = ReliveFrameRenderer.interpolateAlongTrack(trimmedPoints, cumDist, pin.progress)
                                        val pNorm = ((pinInterp.ele - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)
                                        val pCol = if (pin.matchSource.startsWith("EXIF")) tealColor else if (pin.noteText != null) goldColor else accentColor
                                        drawCircle(pCol, radius = 5.5f, center = Offset(pin.progress.coerceIn(0f, 1f) * w, size.height - padY - pNorm * h))
                                    }

                                    // Active playhead vertical line + knob
                                    val playX = sample.routeProgress * w
                                    val curNorm = ((scrubbedEle - minEle) / eleSpan).toFloat().coerceIn(0f, 1f)
                                    drawLine(Color.White.copy(alpha = 0.85f), Offset(playX, 0f), Offset(playX, size.height), strokeWidth = 2.5f)
                                    drawCircle(Color.White, radius = 7.5f, center = Offset(playX, size.height - padY - curNorm * h))
                                    drawCircle(accentColor, radius = 4.5f, center = Offset(playX, size.height - padY - curNorm * h))
                                }
                            }
                        }
                    }
                }
            }

            // 2. Compact Camera Mode + Interactive Map Zoom
            item {
                EditorSectionCard(stringResource(R.string.video_camera_section)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CameraOrientationMode.entries.forEach { mode ->
                            val selected = config.cameraMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.updateVideoConfig { it.copy(cameraMode = mode) } },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (mode == CameraOrientationMode.POV) CairnIcons.Navigation else CairnIcons.Explore,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = { Text(stringResource(L10n.cameraModeLabelRes(mode))) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("video_camera_${mode.name.lowercase()}")
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${stringResource(R.string.video_map_zoom)}: z$tileZoom",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                val next = (config.mapZoomOffset - 0.5f).coerceIn(
                                    VideoExportConfig.MIN_MAP_ZOOM_OFFSET,
                                    VideoExportConfig.MAX_MAP_ZOOM_OFFSET
                                )
                                viewModel.updateVideoConfig { it.copy(mapZoomOffset = next) }
                                viewModel.preloadPreviewTiles()
                            },
                            modifier = Modifier.testTag("video_zoom_out_button")
                        ) {
                            Icon(CairnIcons.Remove, contentDescription = stringResource(R.string.video_zoom_out))
                        }
                        IconButton(
                            onClick = {
                                viewModel.updateVideoConfig { it.copy(mapZoomOffset = VideoExportConfig.MIN_MAP_ZOOM_OFFSET) }
                                viewModel.preloadPreviewTiles()
                            },
                            modifier = Modifier.testTag("video_zoom_reset_button")
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = stringResource(R.string.video_zoom_reset), modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = {
                                val next = (config.mapZoomOffset + 0.5f).coerceIn(
                                    VideoExportConfig.MIN_MAP_ZOOM_OFFSET,
                                    VideoExportConfig.MAX_MAP_ZOOM_OFFSET
                                )
                                viewModel.updateVideoConfig { it.copy(mapZoomOffset = next) }
                                viewModel.preloadPreviewTiles()
                            },
                            modifier = Modifier.testTag("video_zoom_in_button")
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.video_zoom_in))
                        }
                    }
                    Slider(
                        value = config.mapZoomOffset.coerceIn(
                            VideoExportConfig.MIN_MAP_ZOOM_OFFSET,
                            VideoExportConfig.MAX_MAP_ZOOM_OFFSET
                        ),
                        onValueChange = { zOff -> viewModel.updateVideoConfig { it.copy(mapZoomOffset = zOff) } },
                        onValueChangeFinished = { viewModel.preloadPreviewTiles() },
                        valueRange = VideoExportConfig.MIN_MAP_ZOOM_OFFSET..VideoExportConfig.MAX_MAP_ZOOM_OFFSET,
                        modifier = Modifier.testTag("video_zoom_slider")
                    )
                }
            }

            // 3. Route Color Mode + Legend
            item {
                EditorSectionCard(stringResource(R.string.video_color_section)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(RouteColorMode.entries) { mode ->
                            FilterChip(
                                selected = config.routeColorMode == mode,
                                onClick = { viewModel.updateVideoConfig { it.copy(routeColorMode = mode) } },
                                label = { Text(stringResource(L10n.routeColorLabelRes(mode))) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary
                                ),
                                modifier = Modifier.testTag("video_color_${mode.name.lowercase()}")
                            )
                        }
                    }
                    if (config.routeColorMode != RouteColorMode.SOLID && trimmedPoints.size >= 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(metricData.minLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            if (config.routeColorMode == RouteColorMode.GRADE) {
                                                listOf(Color(0xFF3B82F6), Color(0xFF2ED3B7), Color(0xFFF5C451), Color(0xFFFF6B2C), Color(0xFFFF3B5C))
                                            } else {
                                                listOf(Color(0xFF2ED3B7), Color(0xFF4ADE80), Color(0xFFF5C451), Color(0xFFFF6B2C), Color(0xFFFF3B5C))
                                            }
                                        )
                                    )
                            )
                            Text(metricData.maxLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        StatBadge(stringResource(R.string.video_stat_dist), GeoUtils.formatDistance(stats.distanceMeters), MaterialTheme.colorScheme.onSurface)
                        StatBadge(stringResource(R.string.video_stat_gain_loss), "+${stats.elevationGainM.toInt()} / -${stats.elevationLossM.toInt()}", MaterialTheme.colorScheme.secondary)
                        StatBadge(stringResource(R.string.video_stat_peak), "${stats.maxAltitudeM.toInt()} m", MaterialTheme.colorScheme.tertiary)
                        StatBadge(stringResource(R.string.video_stat_max_spd), String.format(Locale.US, "%.1f km/h", stats.maxSpeedKmh), MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // 3. Privacy Trim
            item {
                EditorSectionCard(stringResource(R.string.video_privacy_section), CairnIcons.Shield) {
                    val presets = listOf(0f, 300f, 500f, 1000f)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presets) { meters ->
                            FilterChip(
                                selected = kotlin.math.abs(config.trimMeters - meters) < 10f,
                                onClick = {
                                    viewModel.updateVideoConfig { it.copy(trimMeters = meters) }
                                    viewModel.preloadPreviewTiles()
                                },
                                label = { Text(if (meters == 0f) "0 m" else "${meters.toInt()} m") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary
                                )
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.video_privacy_current, config.trimMeters.toInt()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Slider(
                        value = config.trimMeters,
                        onValueChange = { m -> viewModel.updateVideoConfig { it.copy(trimMeters = m) } },
                        valueRange = 0f..1500f
                    )
                }
            }

            // 4. Base Map Source (broken layer transparency/fade removed)
            item {
                val activeBaseId = videoBaseId ?: prefs.baseSourceId
                EditorSectionCard(stringResource(R.string.video_base_layer)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sources, key = { "vb_${it.id}" }) { s ->
                            FilterChip(
                                selected = s.id == activeBaseId,
                                onClick = { viewModel.selectVideoBaseSource(s.id) },
                                label = { Text(s.name, maxLines = 1) }
                            )
                        }
                    }
                }
            }

            // 5. EXIF & Manual Photo Pinning Section with Filter Chips & Timeline Placement
            item {
                val filteredPins = remember(photoPins, photoFilter) {
                    when (photoFilter) {
                        PhotoPlacementFilter.ALL -> photoPins
                        PhotoPlacementFilter.EXIF_GPS -> photoPins.filter { it.matchSource == "EXIF GPS" }
                        PhotoPlacementFilter.EXIF_TIME -> photoPins.filter { it.matchSource == "EXIF Ora" }
                        PhotoPlacementFilter.MANUAL -> photoPins.filter { it.matchSource == "Manuale" || it.matchSource == "Nota campo" || it.matchSource == "Foto campo" }
                    }
                }
                val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
                val peakProgress = if (stats.peakIndex >= 0 && trimmedPoints.size > 1) {
                    GeoUtils.distanceProgressForIndex(stats.peakIndex, cumDist, trimmedPoints.size)
                } else 0.5f

                EditorSectionCard(stringResource(R.string.video_photos_section)) {
                    Text(stringResource(R.string.video_photo_import_mode), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PhotoAddMode.entries.forEach { mode ->
                            FilterChip(
                                selected = photoAddMode == mode,
                                onClick = { viewModel.setPhotoAddMode(mode) },
                                label = { Text(stringResource(L10n.photoAddModeLabelRes(mode))) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary
                                ),
                                modifier = Modifier.testTag("photo_add_mode_${mode.name.lowercase()}")
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pick_photos_button")
                    ) {
                        Icon(CairnIcons.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (photoAddMode == PhotoAddMode.MANUAL) R.string.video_pick_photos_manual
                                else R.string.video_pick_photos_auto
                            )
                        )
                    }

                    if (photoPins.isEmpty()) {
                        Text(
                            stringResource(R.string.video_photos_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(PhotoPlacementFilter.entries) { filter ->
                                val count = when (filter) {
                                    PhotoPlacementFilter.ALL -> photoPins.size
                                    PhotoPlacementFilter.EXIF_GPS -> photoPins.count { it.matchSource == "EXIF GPS" }
                                    PhotoPlacementFilter.EXIF_TIME -> photoPins.count { it.matchSource == "EXIF Ora" }
                                    PhotoPlacementFilter.MANUAL -> photoPins.count { it.matchSource == "Manuale" || it.matchSource == "Nota campo" || it.matchSource == "Foto campo" }
                                }
                                FilterChip(
                                    selected = photoFilter == filter,
                                    onClick = { viewModel.setPhotoFilter(filter) },
                                    label = { Text("${stringResource(L10n.photoFilterLabelRes(filter))} ($count)") },
                                    modifier = Modifier.testTag("photo_filter_${filter.name.lowercase()}")
                                )
                            }
                        }

                        // Visual route timeline overview showing where every photo & peak sit
                        val accentColor = MaterialTheme.colorScheme.primary
                        val tealColor = MaterialTheme.colorScheme.secondary
                        val goldColor = MaterialTheme.colorScheme.tertiary
                        val railColor = MaterialTheme.colorScheme.outline
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(26.dp)
                                .padding(horizontal = 6.dp)
                        ) {
                            val cy = size.height / 2f
                            drawLine(
                                color = railColor,
                                start = androidx.compose.ui.geometry.Offset(0f, cy),
                                end = androidx.compose.ui.geometry.Offset(size.width, cy),
                                strokeWidth = 5f,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                            // Peak marker
                            drawCircle(
                                color = goldColor,
                                radius = 7f,
                                center = androidx.compose.ui.geometry.Offset(peakProgress * size.width, cy)
                            )
                            // Photo pin markers
                            photoPins.forEach { pin ->
                                val pinColor = if (pin.matchSource.startsWith("EXIF")) tealColor else accentColor
                                drawCircle(
                                    color = pinColor,
                                    radius = 8f,
                                    center = androidx.compose.ui.geometry.Offset(pin.progress.coerceIn(0f, 1f) * size.width, cy)
                                )
                            }
                        }
                        Text(
                            stringResource(R.string.video_photos_legend),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (filteredPins.isEmpty()) {
                            Text(
                                stringResource(R.string.video_photos_no_match, stringResource(L10n.photoFilterLabelRes(photoFilter))),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            filteredPins.forEach { pin ->
                                val realIdx = photoPins.indexOfFirst { it.id == pin.id }
                                val approxIdx = if (trimmedPoints.size > 1) {
                                    (pin.progress * trimmedPoints.lastIndex).roundToInt().coerceIn(0, trimmedPoints.lastIndex)
                                } else 0
                                val approxDist = if (cumDist.isNotEmpty()) cumDist[approxIdx] else 0.0
                                val approxPt = trimmedPoints.getOrNull(approxIdx)
                                val approxTime = approxPt?.let { timeFmt.format(Date(it.timeMs)) } ?: "--:--"
                                val approxEle = approxPt?.ele?.toInt() ?: 0

                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            val thumbBmp = previewPhotos[pin.id]
                                            if (thumbBmp != null) {
                                                Image(
                                                    bitmap = thumbBmp.asImageBitmap(),
                                                    contentDescription = pin.fileName,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .size(54.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                )
                                            } else if (pin.uriString.isNotBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                                    modifier = Modifier.size(54.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = CairnIcons.AddPhotoAlternate,
                                                            contentDescription = pin.fileName,
                                                            tint = MaterialTheme.colorScheme.secondary,
                                                            modifier = Modifier.size(22.dp)
                                                        )
                                                    }
                                                }
                                            } else {
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.tertiaryContainer,
                                                    modifier = Modifier.size(54.dp)
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(
                                                            imageVector = CairnIcons.Comment,
                                                            contentDescription = stringResource(R.string.source_match_field_note),
                                                            tint = MaterialTheme.colorScheme.tertiary,
                                                            modifier = Modifier.size(24.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(pin.noteText?.takeIf { it.isNotBlank() } ?: pin.fileName, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                                Text(
                                                    "${L10n.matchSourceLabel(context, pin.matchSource)} • ${(pin.progress * 100).roundToInt()}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (pin.matchSource.startsWith("EXIF")) MaterialTheme.colorScheme.secondary else if (pin.matchSource.endsWith("campo")) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
                                                )
                                                Text(
                                                    "${GeoUtils.formatDistance(approxDist)} • ${approxEle} m • ~$approxTime",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            IconButton(onClick = { viewModel.movePhotoPin(realIdx, -1) }) {
                                                Icon(CairnIcons.ArrowUpward, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { viewModel.movePhotoPin(realIdx, 1) }) {
                                                Icon(CairnIcons.ArrowDownward, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { viewModel.removePhotoPin(pin.id) }) {
                                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_delete), modifier = Modifier.size(18.dp))
                                            }
                                        }

                                        Slider(
                                            value = pin.progress,
                                            onValueChange = { viewModel.updatePhotoPinProgress(pin.id, it) },
                                            valueRange = 0.03f..0.96f
                                        )

                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            item {
                                                FilterChip(
                                                    selected = false,
                                                    onClick = { viewModel.nudgePhotoPin(pin.id, -0.05f) },
                                                    label = { Text("-5%") }
                                                )
                                            }
                                            item {
                                                FilterChip(
                                                    selected = false,
                                                    onClick = { viewModel.nudgePhotoPin(pin.id, 0.05f) },
                                                    label = { Text("+5%") }
                                                )
                                            }
                                            item {
                                                FilterChip(
                                                    selected = false,
                                                    onClick = { viewModel.pinPhotoToPeak(pin.id) },
                                                    leadingIcon = { Icon(CairnIcons.Landscape, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                                    label = { Text(stringResource(R.string.video_photo_peak_btn)) }
                                                )
                                            }
                                            if (pin.hasExifGps || pin.hasExifTime) {
                                                item {
                                                    FilterChip(
                                                        selected = false,
                                                        onClick = { viewModel.reapplyExifToPhoto(pin.id) },
                                                        leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp)) },
                                                        label = { Text("EXIF") }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 5.5. Background Soundtrack Selector (0 KB procedural synth)
            item {
                EditorSectionCard(stringResource(R.string.video_soundtrack_section), CairnIcons.MusicNote) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(VideoSoundtrack.entries) { st ->
                            val selected = config.soundtrack == st
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.updateVideoConfig { it.copy(soundtrack = st) } },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (st == VideoSoundtrack.NONE) CairnIcons.VolumeOff else CairnIcons.MusicNote,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                },
                                label = { Text(stringResource(L10n.soundtrackLabelRes(st))) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary,
                                    selectedLeadingIconColor = MaterialTheme.colorScheme.secondary
                                ),
                                modifier = Modifier.testTag("video_sound_${st.name.lowercase()}")
                            )
                        }
                    }
                    Text(
                        text = stringResource(L10n.soundtrackDescRes(config.soundtrack)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (config.soundtrack == VideoSoundtrack.CUSTOM) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { audioPicker.launch(arrayOf("audio/*")) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("video_pick_audio_button")
                            ) {
                                Icon(CairnIcons.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (config.customAudioUri.isNullOrBlank()) R.string.video_audio_pick
                                        else R.string.video_audio_change
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!config.customAudioUri.isNullOrBlank()) {
                                IconButton(
                                    onClick = {
                                        customAudioError = null
                                        viewModel.updateVideoConfig {
                                            it.copy(
                                                soundtrack = VideoSoundtrack.RIDGE_HORIZON,
                                                customAudioUri = null,
                                                customAudioName = null,
                                                customAudioDurationMs = 0L,
                                                customAudioStartMs = 0L
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("video_clear_audio_button")
                                ) {
                                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.video_audio_remove))
                                }
                            }
                        }
                        if (customAudioError != null) {
                            Text(
                                text = customAudioError!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (!config.customAudioUri.isNullOrBlank()) {
                            val totalMs = config.customAudioDurationMs.coerceAtLeast(0L)
                            val videoMs = config.durationSeconds * 1000L
                            val maxStartMs = (totalMs - videoMs).coerceAtLeast(0L)
                            val clampedStartMs = config.customAudioStartMs.coerceIn(0L, maxStartMs)
                            val clipEndMs = (clampedStartMs + videoMs).coerceAtMost(totalMs)
                            LaunchedEffect(maxStartMs, config.customAudioStartMs) {
                                if (config.customAudioStartMs > maxStartMs) {
                                    viewModel.updateVideoConfig { it.copy(customAudioStartMs = maxStartMs) }
                                }
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = config.customAudioName ?: stringResource(R.string.sound_custom),
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.video_audio_clip_range,
                                            CustomAudioProcessor.formatTimeMs(clampedStartMs),
                                            CustomAudioProcessor.formatTimeMs(clipEndMs),
                                            CustomAudioProcessor.formatTimeMs(totalMs)
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                    if (maxStartMs > 0L) {
                                        Slider(
                                            value = clampedStartMs.toFloat(),
                                            onValueChange = { startF ->
                                                viewModel.updateVideoConfig {
                                                    it.copy(customAudioStartMs = startF.toLong().coerceIn(0L, maxStartMs))
                                                }
                                            },
                                            valueRange = 0f..maxStartMs.toFloat(),
                                            modifier = Modifier.testTag("video_audio_trim_slider")
                                        )
                                    } else {
                                        Text(
                                            text = stringResource(R.string.video_audio_shorter_hint),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (config.hasActiveAudio) {
                        Text(
                            text = stringResource(R.string.video_soundtrack_volume, (config.soundtrackVolume * 100).roundToInt()),
                            style = MaterialTheme.typography.bodySmall
                        )
                        Slider(
                            value = config.soundtrackVolume,
                            onValueChange = { v -> viewModel.updateVideoConfig { it.copy(soundtrackVolume = v) } },
                            valueRange = 0.1f..1.0f,
                            modifier = Modifier.testTag("video_sound_volume_slider")
                        )
                        Text(
                            text = stringResource(R.string.video_soundtrack_mute_preview),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            }

            // 6. Export Settings, Playback Speed, Duration & Action
            item {
                EditorSectionCard(stringResource(R.string.video_export_section)) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(VideoAspectFormat.entries) { fmt ->
                            FilterChip(
                                selected = config.format == fmt,
                                onClick = {
                                    viewModel.updateVideoConfig { it.copy(format = fmt) }
                                    viewModel.preloadPreviewTiles()
                                },
                                label = { Text(stringResource(L10n.videoFormatLabelRes(fmt))) },
                                modifier = Modifier.testTag("video_fmt_${fmt.name.lowercase()}")
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResolution.entries.forEach { res ->
                            FilterChip(
                                selected = config.resolution == res,
                                onClick = {
                                    viewModel.updateVideoConfig {
                                        it.copy(
                                            resolution = res,
                                            bitrateKbps = res.recommendedBitrateKbps,
                                            bitrateMbps = (res.recommendedBitrateKbps / 1000).coerceAtLeast(1)
                                        )
                                    }
                                },
                                label = { Text(stringResource(L10n.videoResolutionLabelRes(res))) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.secondary
                                ),
                                modifier = Modifier.testTag("video_res_${res.shortPx}")
                            )
                        }
                    }

                    Text(
                        stringResource(R.string.video_speed_label, config.playbackSpeed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    val speedPresets = listOf(0.5f, 1.0f, 1.5f, 2.0f, 3.0f, 4.0f)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(speedPresets) { sp ->
                            val selected = kotlin.math.abs(config.playbackSpeed - sp) < 0.08f
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.setVideoPlaybackSpeed(sp) },
                                label = {
                                    Text(
                                        if (sp % 1f == 0f) "${sp.toInt()}×" else "${sp}×",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.primary
                                ),
                                modifier = Modifier.testTag("video_speed_${(sp * 10).toInt()}")
                            )
                        }
                    }
                    Slider(
                        value = config.playbackSpeed,
                        onValueChange = { v -> viewModel.setVideoPlaybackSpeed(v) },
                        valueRange = 0.25f..4.0f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("video_speed_slider")
                    )

                    Text(stringResource(R.string.video_duration_label, config.durationSeconds), style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = config.durationSeconds.toFloat(),
                        onValueChange = { v -> viewModel.setVideoDurationSeconds(v.roundToInt()) },
                        valueRange = 10f..120f,
                        modifier = Modifier.testTag("video_duration_slider")
                    )

                    Text(
                        stringResource(
                            R.string.video_bitrate_label,
                            config.bitrateKbps / 1000f,
                            config.estimatedSizeMb
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        value = config.bitrateKbps.toFloat().coerceIn(
                            config.resolution.minBitrateKbps.toFloat(),
                            config.resolution.maxBitrateKbps.toFloat()
                        ),
                        onValueChange = { v ->
                            val roundedKbps = ((v / 100f).roundToInt() * 100)
                                .coerceIn(config.resolution.minBitrateKbps, config.resolution.maxBitrateKbps)
                            viewModel.updateVideoConfig {
                                it.copy(bitrateKbps = roundedKbps, bitrateMbps = (roundedKbps / 1000).coerceAtLeast(1))
                            }
                        },
                        valueRange = config.resolution.minBitrateKbps.toFloat()..config.resolution.maxBitrateKbps.toFloat(),
                        modifier = Modifier.testTag("video_bitrate_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.video_slowmo_switch), style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = config.pauseAtPhotos && config.pauseAtPeak,
                            onCheckedChange = { c -> viewModel.updateVideoConfig { it.copy(pauseAtPhotos = c, pauseAtPeak = c) } }
                        )
                    }

                    Spacer(Modifier.height(4.dp))

                    if (exportProgress.isExporting) {
                        LinearProgressIndicator(
                            progress = { exportProgress.fraction },
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                        )
                        Text(
                            "${exportProgress.phaseLabel} (${(exportProgress.fraction * 100).roundToInt()}%)",
                            style = MaterialTheme.typography.labelMedium
                        )
                        OutlinedButton(onClick = { viewModel.cancelVideoExport() }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.video_cancel_export))
                        }
                    } else {
                        Button(
                            onClick = { viewModel.exportReliveVideo() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color(0xFF190801)
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("export_mp4_button")
                        ) {
                            Icon(CairnIcons.MovieCreation, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                stringResource(R.string.video_export_btn, config.exportWidth, config.exportHeight),
                                fontWeight = FontWeight.Bold
                            )
                        }

                        exportProgress.outputFilePath?.let { path ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            stringResource(R.string.video_export_done_title),
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        Text(
                                            stringResource(
                                                if (exportProgress.outputGalleryUri != null) R.string.video_export_done_gallery
                                                else R.string.video_export_done_private
                                            ),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                    Button(
                                        onClick = { viewModel.shareExportedVideo(path) },
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.secondary,
                                            contentColor = Color(0xFF021A15)
                                        )
                                    ) {
                                        Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.action_share), modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.action_share))
                                    }
                                }
                            }
                        }

                        exportProgress.errorMessage?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (icon != null) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(16.dp))
                }
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun StatBadge(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge, color = color)
    }
}
