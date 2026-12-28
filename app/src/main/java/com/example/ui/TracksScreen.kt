package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.GeoUtils
import com.example.data.TrackEntity
import com.example.data.TrackPointEntity
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.SlatePineCard
import com.example.ui.theme.SlatePineElevated
import com.example.ui.theme.SlatePineOutline
import com.example.ui.theme.SummitGold
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

@Composable
fun TracksScreen(
    viewModel: SentieroViewModel,
    topPadding: PaddingValues
) {
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val ptsCache by viewModel.trackPointsCache.collectAsStateWithLifecycle()
    val notesCache by viewModel.trackNotesCache.collectAsStateWithLifecycle()
    val sources by viewModel.mapSources.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val dlProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
    val recState by viewModel.recordingState.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<TrackEntity?>(null) }
    var pendingRenameTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var pendingShareTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var pendingFollowTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var viewingNotesTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var corridorDownloadTrack by remember { mutableStateOf<TrackEntity?>(null) }
    var showBackupDialog by remember { mutableStateOf(false) }

    // Zero-permission SAF GPX picker
    val gpxPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importGpxUri(uri)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            top = topPadding.calculateTopPadding() + 16.dp,
            bottom = 24.dp,
            start = 16.dp,
            end = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.tracks_title),
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = stringResource(R.string.tracks_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { showBackupDialog = true },
                    modifier = Modifier.testTag("tracks_backup_button")
                ) {
                    Icon(
                        imageVector = CairnIcons.CloudSync,
                        contentDescription = stringResource(R.string.backup_title),
                        tint = GlacierTeal
                    )
                }
                Button(
                    onClick = { gpxPicker.launch(arrayOf("*/*")) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AlpineOrange,
                        contentColor = Color(0xFF190801)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.testTag("import_gpx_button")
                ) {
                    Icon(CairnIcons.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.tracks_import_gpx), fontWeight = FontWeight.Bold)
                }
            }
        }

        if (tracks.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = SlatePineCard,
                    border = BorderStroke(1.dp, SlatePineOutline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.img_empty_tracks_hero),
                                contentDescription = "Cresta alpina delle Dolomiti",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(Color.Transparent, SlatePineCard)
                                        )
                                    )
                            )
                        }
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.tracks_empty_title),
                                style = MaterialTheme.typography.headlineMedium
                            )
                            Text(
                                text = stringResource(R.string.tracks_empty_body),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { gpxPicker.launch(arrayOf("*/*")) },
                                    colors = ButtonDefaults.buttonColors(containerColor = AlpineOrange, contentColor = Color(0xFF190801)),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(CairnIcons.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.tracks_open_gpx_btn), fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = { showBackupDialog = true },
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("restore_backup_empty_button")
                                ) {
                                    Icon(CairnIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.backup_empty_restore_btn))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            items(tracks, key = { it.id }) { track ->
                TrackCard(
                    track = track,
                    points = ptsCache[track.id].orEmpty(),
                    noteCount = notesCache[track.id]?.size ?: 0,
                    onViewNotes = { viewingNotesTrack = track },
                    onDownloadCorridor = {
                        if (!dlProgress.isRunning) viewModel.dismissDownloadProgress()
                        corridorDownloadTrack = track
                    },
                    onFollowTrack = { pendingFollowTrack = track },
                    onOpenVideo = { viewModel.openTrackInVideo(track.id) },
                    onRename = { pendingRenameTrack = track },
                    onShareGpx = { pendingShareTrack = track },
                    onDelete = { pendingDelete = track }
                )
            }
        }
    }

    if (showBackupDialog) {
        BackupRestoreDialog(
            viewModel = viewModel,
            onDismiss = { showBackupDialog = false }
        )
    }

    viewingNotesTrack?.let { tr ->
        TrackNotesDialog(
            title = tr.title,
            notes = notesCache[tr.id].orEmpty(),
            onDeleteNote = { noteId -> viewModel.deleteFieldNote(noteId) },
            onDismiss = { viewingNotesTrack = null }
        )
    }

    corridorDownloadTrack?.let { tr ->
        val baseSource = sources.find { it.id == prefs.baseSourceId } ?: sources.firstOrNull()
        val overlaySource = sources.find { it.id == prefs.overlaySourceId }
            ?.takeIf { prefs.overlayOpacity > 0.05f && it.id != baseSource?.id }
        val trPts = remember(tr.id, ptsCache) { ptsCache[tr.id].orEmpty().map { it.lat to it.lon } }
        if (baseSource != null && trPts.isNotEmpty()) {
            CorridorDownloadDialog(
                routeTitle = tr.title,
                points = trPts,
                baseSource = baseSource,
                overlaySource = overlaySource,
                progress = dlProgress,
                onStartDownload = { src, buf, minZ, maxZ ->
                    viewModel.startCorridorDownload(trPts, buf, minZ, maxZ, src)
                },
                onCancelDownload = { viewModel.cancelAreaDownload() },
                onDismiss = {
                    if (!dlProgress.isRunning) viewModel.dismissDownloadProgress()
                    corridorDownloadTrack = null
                }
            )
        } else {
            corridorDownloadTrack = null
        }
    }

    pendingDelete?.let { tr ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.tracks_delete_title, tr.title)) },
            text = { Text(stringResource(R.string.tracks_delete_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteTrack(tr.id)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }

    pendingShareTrack?.let { tr ->
        AlertDialog(
            onDismissRequest = { pendingShareTrack = null },
            title = { Text(stringResource(R.string.dialog_share_gpx_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_share_gpx_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            viewModel.shareTrackGpx(tr, 0f)
                            pendingShareTrack = null
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("share_gpx_original_button")
                    ) {
                        Text(stringResource(R.string.dialog_share_gpx_original), fontWeight = FontWeight.Bold)
                    }
                    listOf(300, 500, 1000).forEach { meters ->
                        OutlinedButton(
                            onClick = {
                                viewModel.shareTrackGpx(tr, meters.toFloat())
                                pendingShareTrack = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("share_gpx_trim_${meters}m")
                        ) {
                            Icon(CairnIcons.Shield, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.dialog_share_gpx_trimmed, meters))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingShareTrack = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    pendingFollowTrack?.let { tr ->
        FollowTrackDialog(
            track = tr,
            points = ptsCache[tr.id].orEmpty(),
            gpsLat = recState.lastLat,
            gpsLon = recState.lastLon,
            onStart = { reverse, startFromNearest, navigateToStart ->
                viewModel.followTrackOffline(
                    track = tr,
                    reverse = reverse,
                    startFromNearest = startFromNearest,
                    navigateToStart = navigateToStart
                )
                pendingFollowTrack = null
            },
            onDismiss = { pendingFollowTrack = null }
        )
    }
    pendingRenameTrack?.let { tr ->
        var newName by remember(tr.id) { mutableStateOf(tr.title) }
        AlertDialog(
            onDismissRequest = { pendingRenameTrack = null },
            title = { Text(stringResource(R.string.dialog_rename_track_title)) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text(stringResource(R.string.dialog_stop_name_label)) },
                    singleLine = true,
                    trailingIcon = {
                        if (newName.isNotEmpty()) {
                            IconButton(onClick = { newName = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_clear))
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_track_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = newName.trim()
                        if (trimmed.isNotEmpty()) {
                            viewModel.renameTrack(tr.id, trimmed)
                        }
                        pendingRenameTrack = null
                    },
                    enabled = newName.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = AlpineOrange, contentColor = Color(0xFF190801)),
                    modifier = Modifier.testTag("confirm_rename_track_button")
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRenameTrack = null }) { Text(stringResource(R.string.action_cancel)) }
            }
        )
    }
}

@Composable
private fun TrackCard(
    track: TrackEntity,
    points: List<TrackPointEntity>,
    noteCount: Int,
    onViewNotes: () -> Unit,
    onDownloadCorridor: () -> Unit,
    onFollowTrack: () -> Unit,
    onOpenVideo: () -> Unit,
    onRename: () -> Unit,
    onShareGpx: () -> Unit,
    onDelete: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val dateStr = remember(track.startedAtMs) {
        SimpleDateFormat("dd MMM yyyy • HH:mm", Locale.getDefault()).format(Date(track.startedAtMs))
    }
    val profileLabel = remember(track.activityProfile, context) {
        com.example.data.L10n.activityLabel(context, track.activityProfile)
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = SlatePineCard,
        border = BorderStroke(1.dp, SlatePineOutline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                // Mini route & elevation sparkline tile
                RouteSparklineBox(
                    points = points,
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SlatePineElevated)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = track.title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onRename,
                            modifier = Modifier.testTag("rename_track_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = stringResource(R.string.cd_rename_track),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Text(
                        text = "$dateStr • $profileLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${track.segmentCount} seg",
                            style = MaterialTheme.typography.labelSmall,
                            color = GlacierTeal
                        )
                        Text(
                            text = "•",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                        Text(
                            text = "${track.pointCount} pt",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (noteCount > 0) {
                            Surface(
                                onClick = onViewNotes,
                                shape = RoundedCornerShape(8.dp),
                                color = SummitGold.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, SummitGold.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("track_notes_chip_${track.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = CairnIcons.Comment,
                                        contentDescription = null,
                                        tint = SummitGold,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.tracks_notes_chip, noteCount),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SummitGold,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        if (points.isNotEmpty()) {
                            Surface(
                                onClick = onDownloadCorridor,
                                shape = RoundedCornerShape(8.dp),
                                color = GlacierTeal.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, GlacierTeal.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("track_corridor_dl_chip_${track.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = CairnIcons.CloudDownload,
                                        contentDescription = stringResource(R.string.cd_corridor_dl),
                                        tint = GlacierTeal,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.corridor_dl_chip),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = GlacierTeal,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Stats Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MiniStat(stringResource(R.string.tracks_stat_distance), GeoUtils.formatDistance(track.distanceMeters), MaterialTheme.colorScheme.onSurface)
                MiniStat(stringResource(R.string.tracks_stat_gain), "+${track.elevationGainM.toInt()} m", GlacierTeal)
                MiniStat(stringResource(R.string.tracks_stat_max_alt), "${track.maxAltitudeM.toInt()} m", SummitGold)
                MiniStat(stringResource(R.string.tracks_stat_duration), GeoUtils.formatDuration(track.durationMs), MaterialTheme.colorScheme.onSurface)
            }

            // Action row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onFollowTrack,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF031722)),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("follow_track_button")
                ) {
                    Icon(CairnIcons.Navigation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.tracks_follow_btn), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onOpenVideo,
                    colors = ButtonDefaults.buttonColors(containerColor = AlpineOrange, contentColor = Color(0xFF190801)),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_video_button")
                ) {
                    Icon(CairnIcons.MovieCreation, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.tracks_create_video), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = onShareGpx) {
                    Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.action_share), tint = GlacierTeal)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

@Composable
private fun RouteSparklineBox(points: List<TrackPointEntity>, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.padding(10.dp)) {
        if (points.size < 2) return@Canvas
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val minLon = points.minOf { it.lon }
        val maxLon = points.maxOf { it.lon }
        val dLat = max(maxLat - minLat, 0.0005)
        val dLon = max(maxLon - minLon, 0.0005)
        val scale = minOf(size.width / dLon.toFloat(), size.height / dLat.toFloat())
        val offX = (size.width - dLon.toFloat() * scale) / 2f
        val offY = (size.height - dLat.toFloat() * scale) / 2f

        val grouped = points.groupBy { it.segmentIndex }
        for ((_, seg) in grouped) {
            if (seg.size < 2) continue
            val path = Path()
            seg.forEachIndexed { idx, p ->
                val x = offX + ((p.lon - minLon).toFloat() * scale)
                val y = size.height - offY - ((p.lat - minLat).toFloat() * scale)
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color = AlpineOrange, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val first = points.first()
        drawCircle(
            color = GlacierTeal,
            radius = 4f,
            center = Offset(
                offX + ((first.lon - minLon).toFloat() * scale),
                size.height - offY - ((first.lat - minLat).toFloat() * scale)
            )
        )
    }
}
