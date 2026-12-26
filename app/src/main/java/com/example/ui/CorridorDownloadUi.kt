package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DownloadAreaProgress
import com.example.data.GeoUtils
import com.example.data.MapSourceEntity
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.SlatePineCard
import com.example.ui.theme.SlatePineElevated
import com.example.ui.theme.SlatePineOutline
import com.example.ui.theme.SummitGold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

private val CORRIDOR_BUFFER_OPTIONS_M = listOf(300.0, 500.0, 1000.0)

@Composable
fun CorridorDownloadDialog(
    routeTitle: String,
    points: List<Pair<Double, Double>>,
    baseSource: MapSourceEntity,
    overlaySource: MapSourceEntity?,
    progress: DownloadAreaProgress,
    onStartDownload: (source: MapSourceEntity, bufferMeters: Double, minZoom: Int, maxZoom: Int) -> Unit,
    onCancelDownload: () -> Unit,
    onDismiss: () -> Unit
) {
    val availableSources = remember(baseSource, overlaySource) {
        if (overlaySource != null && overlaySource.id != baseSource.id) {
            listOf(baseSource, overlaySource)
        } else {
            listOf(baseSource)
        }
    }
    var selectedSourceId by remember(baseSource.id) { mutableStateOf(baseSource.id) }
    val selectedSource = availableSources.find { it.id == selectedSourceId } ?: baseSource

    var bufferMeters by remember { mutableStateOf(500.0) }
    var minZoom by remember(selectedSource.id) {
        mutableFloatStateOf(12.coerceIn(selectedSource.minZoom, selectedSource.maxZoom).toFloat())
    }
    var maxZoom by remember(selectedSource.id) {
        mutableFloatStateOf(15.coerceIn(minZoom.roundToInt(), selectedSource.maxZoom).toFloat())
    }

    val estimate by produceState(
        initialValue = 0 to false,
        points,
        bufferMeters,
        minZoom,
        maxZoom
    ) {
        value = withContext(Dispatchers.Default) {
            val (tiles, truncated) = GeoUtils.computeCorridorTiles(
                points = points,
                bufferMeters = bufferMeters,
                minZoom = minZoom.roundToInt(),
                maxZoom = maxZoom.roundToInt()
            )
            tiles.size to truncated
        }
    }
    val estTiles = estimate.first
    val isTruncated = estimate.second
    val estMb = (estTiles * 28L) / 1024.0

    AlertDialog(
        onDismissRequest = {
            if (!progress.isRunning) onDismiss()
        },
        containerColor = SlatePineCard,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = CairnIcons.CloudDownload,
                    contentDescription = null,
                    tint = GlacierTeal,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.corridor_dl_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    if (routeTitle.isNotBlank()) {
                        Text(
                            text = routeTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (progress.isRunning) {
                    val frac = if (progress.totalTiles > 0) {
                        (progress.doneTiles.toFloat() / progress.totalTiles).coerceIn(0f, 1f)
                    } else 0f
                    Text(
                        text = progress.sourceName,
                        style = MaterialTheme.typography.labelLarge,
                        color = GlacierTeal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    LinearProgressIndicator(
                        progress = { frac },
                        color = GlacierTeal,
                        trackColor = SlatePineOutline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = stringResource(
                            R.string.corridor_dl_progress,
                            progress.doneTiles,
                            progress.totalTiles,
                            GeoUtils.formatBytes(progress.downloadedBytes)
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (progress.completed || progress.cancelled) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SlatePineElevated,
                        border = BorderStroke(
                            1.dp,
                            if (progress.completed) GlacierTeal.copy(alpha = 0.6f) else SlatePineOutline
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (progress.completed) {
                                stringResource(
                                    R.string.corridor_dl_completed,
                                    progress.doneTiles,
                                    GeoUtils.formatBytes(progress.downloadedBytes),
                                    progress.failedTiles
                                )
                            } else {
                                stringResource(R.string.corridor_dl_cancelled, progress.doneTiles, progress.totalTiles)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (progress.completed) GlacierTeal else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.corridor_dl_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (availableSources.size > 1) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            availableSources.forEach { src ->
                                val selected = src.id == selectedSource.id
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { selectedSourceId = src.id }
                                        .testTag("corridor_source_${src.id}")
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (selected) GlacierTeal.copy(alpha = 0.2f) else SlatePineElevated,
                                        border = BorderStroke(
                                            if (selected) 1.5.dp else 1.dp,
                                            if (selected) GlacierTeal else SlatePineOutline
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = src.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) GlacierTeal else MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.corridor_dl_width_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CORRIDOR_BUFFER_OPTIONS_M.forEach { opt ->
                            val selected = opt == bufferMeters
                            val label = if (opt >= 1000.0) "±${(opt / 1000.0).toInt()} km" else "±${opt.toInt()} m"
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { bufferMeters = opt }
                                    .testTag("corridor_buffer_${opt.toInt()}")
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) AlpineOrange.copy(alpha = 0.22f) else SlatePineElevated,
                                    border = BorderStroke(
                                        if (selected) 1.5.dp else 1.dp,
                                        if (selected) AlpineOrange else SlatePineOutline
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) AlpineOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.dl_min_zoom, minZoom.roundToInt()),
                                style = MaterialTheme.typography.labelSmall
                            )
                            Text(
                                text = stringResource(R.string.dl_max_zoom, maxZoom.roundToInt()),
                                style = MaterialTheme.typography.labelSmall,
                                color = GlacierTeal
                            )
                        }
                        Slider(
                            value = minZoom,
                            onValueChange = {
                                minZoom = it.roundToInt().toFloat()
                                if (maxZoom < minZoom) maxZoom = minZoom
                            },
                            valueRange = selectedSource.minZoom.toFloat()..selectedSource.maxZoom.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = GlacierTeal, activeTrackColor = GlacierTeal),
                            modifier = Modifier.testTag("corridor_min_zoom_slider")
                        )
                        Slider(
                            value = maxZoom,
                            onValueChange = {
                                maxZoom = it.roundToInt().toFloat()
                                if (minZoom > maxZoom) minZoom = maxZoom
                            },
                            valueRange = selectedSource.minZoom.toFloat()..selectedSource.maxZoom.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = AlpineOrange, activeTrackColor = AlpineOrange),
                            modifier = Modifier.testTag("corridor_max_zoom_slider")
                        )
                    }

                    Text(
                        text = stringResource(
                            R.string.corridor_dl_estimate,
                            estTiles,
                            String.format(Locale.US, "%.1f", estMb)
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isTruncated) SummitGold else GlacierTeal
                    )
                    if (isTruncated) {
                        Text(
                            text = stringResource(R.string.corridor_dl_truncated, GeoUtils.CORRIDOR_MAX_TILES),
                            style = MaterialTheme.typography.labelSmall,
                            color = SummitGold
                        )
                    }
                }
            }
        },
        confirmButton = {
            when {
                progress.isRunning -> {
                    OutlinedButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.testTag("corridor_cancel_button")
                    ) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
                progress.completed || progress.cancelled -> {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15)),
                        modifier = Modifier.testTag("corridor_done_button")
                    ) {
                        Text(stringResource(R.string.action_close), fontWeight = FontWeight.Bold)
                    }
                }
                else -> {
                    Button(
                        onClick = {
                            onStartDownload(
                                selectedSource,
                                bufferMeters,
                                minZoom.roundToInt(),
                                maxZoom.roundToInt()
                            )
                        },
                        enabled = estTiles > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15)),
                        modifier = Modifier.testTag("corridor_start_button")
                    ) {
                        Icon(CairnIcons.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.corridor_dl_start_btn), fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        dismissButton = {
            if (!progress.isRunning && !progress.completed && !progress.cancelled) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        }
    )
}
