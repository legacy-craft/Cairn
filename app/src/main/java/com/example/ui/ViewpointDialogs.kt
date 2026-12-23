package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.GeoUtils
import com.example.data.L10n
import com.example.data.ViewpointCategory
import com.example.data.ViewpointEntity
import com.example.maps.viewpointColor
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.SignalRed
import com.example.ui.theme.SlatePineElevated
import com.example.ui.theme.SummitGold
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun WarmStandbyDialog(
    hasPermission: Boolean,
    hasFix: Boolean,
    accuracyM: Float,
    warmStandbyEnabled: Boolean,
    onToggleWarmStandby: (Boolean) -> Unit,
    onRefreshGpsNow: () -> Unit,
    onRequestPermission: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_warm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.dialog_warm_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SlatePineElevated,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = when {
                            !hasPermission -> stringResource(R.string.msg_perm_location)
                            hasFix && accuracyM > 0f -> stringResource(R.string.dialog_warm_accuracy, accuracyM.roundToInt())
                            else -> stringResource(R.string.dialog_warm_no_fix)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (hasFix) GlacierTeal else SummitGold,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.dialog_warm_switch),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Switch(
                        checked = warmStandbyEnabled,
                        onCheckedChange = onToggleWarmStandby,
                        modifier = Modifier.testTag("warm_standby_switch")
                    )
                }
                OutlinedButton(
                    onClick = {
                        if (hasPermission) onRefreshGpsNow() else onRequestPermission()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("warm_recheck_gps_button")
                ) {
                    Icon(CairnIcons.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (hasPermission) R.string.dialog_warm_recheck else R.string.action_apply
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
fun MapLongPressDialog(
    targetLat: Double,
    targetLon: Double,
    gpsLat: Double?,
    gpsLon: Double?,
    onMeasureBeeline: () -> Unit,
    onNavigate: () -> Unit,
    onAvoidRoad: () -> Unit,
    onAddPlannerPoint: () -> Unit,
    onSaveViewpoint: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vp_longpress_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = String.format(Locale.US, "%.5f°, %.5f°", targetLat, targetLon),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SlatePineElevated,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val info = if (gpsLat != null && gpsLon != null) {
                        val d = GeoUtils.haversineMeters(gpsLat, gpsLon, targetLat, targetLon)
                        val brg = GeoUtils.bearingDegrees(gpsLat, gpsLon, targetLat, targetLon)
                        stringResource(
                            R.string.beeline_distance_label,
                            GeoUtils.formatDistance(d),
                            brg.roundToInt(),
                            GeoUtils.cardinalDirection(brg)
                        )
                    } else {
                        stringResource(R.string.beeline_no_gps)
                    }
                    Text(
                        text = info,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (gpsLat != null) SummitGold else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
                Button(
                    onClick = onNavigate,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF031722)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("longpress_navigate_button")
                ) {
                    Icon(CairnIcons.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.nav_go_btn), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onAddPlannerPoint,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("longpress_add_waypoint_button")
                ) {
                    Icon(CairnIcons.Route, contentDescription = null, tint = Color(0xFFA78BFA), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.planner_add_pt_btn), color = Color(0xFFA78BFA), fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onMeasureBeeline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("longpress_measure_beeline_button")
                ) {
                    Icon(CairnIcons.Straighten, contentDescription = null, tint = SummitGold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.beeline_measure_btn), color = SummitGold)
                }
                OutlinedButton(
                    onClick = onAvoidRoad,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("longpress_avoid_road_button")
                ) {
                    Text(stringResource(R.string.nav_avoid_road_point_btn), color = SignalRed)
                }
                Button(
                    onClick = onSaveViewpoint,
                    colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("longpress_save_viewpoint_button")
                ) {
                    Icon(Icons.Outlined.Place, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.cd_add_viewpoint), fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), maxLines = 1)
                }
            }
        }
    )
}

@Composable
fun ViewpointEditorDialog(
    initial: ViewpointEntity?,
    targetLat: Double,
    targetLon: Double,
    onSave: (name: String, note: String, category: ViewpointCategory) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var note by remember(initial) { mutableStateOf(initial?.note.orEmpty()) }
    var category by remember(initial) { mutableStateOf(ViewpointCategory.fromStored(initial?.category)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (initial != null) R.string.vp_dialog_edit_title else R.string.vp_dialog_new_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = String.format(Locale.US, "%.5f°, %.5f°", targetLat, targetLon),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.vp_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("viewpoint_name_input")
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.vp_note_label)) },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("viewpoint_note_input")
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ViewpointCategory.entries) { cat ->
                        val catColor = viewpointColor(cat)
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            leadingIcon = {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(catColor)
                                )
                            },
                            label = {
                                Text(
                                    stringResource(L10n.viewpointCategoryRes(cat)),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = catColor.copy(alpha = 0.22f),
                                selectedLabelColor = catColor
                            ),
                            modifier = Modifier.testTag("vp_cat_${cat.name.lowercase()}")
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, note, category) },
                colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15)),
                modifier = Modifier.testTag("save_viewpoint_confirm_button")
            ) {
                Text(stringResource(R.string.action_save), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

@Composable
fun ViewpointDetailDialog(
    viewpoint: ViewpointEntity,
    gpsLat: Double?,
    gpsLon: Double?,
    onMeasureBeeline: () -> Unit,
    onNavigate: () -> Unit,
    onCenter: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val cat = ViewpointCategory.fromStored(viewpoint.category)
    val catColor = viewpointColor(cat)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(catColor)
                )
                Text(viewpoint.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(L10n.viewpointCategoryRes(cat)),
                    style = MaterialTheme.typography.labelLarge,
                    color = catColor
                )
                if (viewpoint.note.isNotBlank()) {
                    Text(
                        text = viewpoint.note,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SlatePineElevated,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val info = if (gpsLat != null && gpsLon != null) {
                        val d = GeoUtils.haversineMeters(gpsLat, gpsLon, viewpoint.lat, viewpoint.lon)
                        val brg = GeoUtils.bearingDegrees(gpsLat, gpsLon, viewpoint.lat, viewpoint.lon)
                        stringResource(
                            R.string.beeline_distance_label,
                            GeoUtils.formatDistance(d),
                            brg.roundToInt(),
                            GeoUtils.cardinalDirection(brg)
                        )
                    } else {
                        String.format(Locale.US, "%.5f°, %.5f°", viewpoint.lat, viewpoint.lon)
                    }
                    Text(
                        text = info,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (gpsLat != null) SummitGold else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Button(
                    onClick = onNavigate,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8), contentColor = Color(0xFF031722)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("viewpoint_navigate_button")
                ) {
                    Icon(CairnIcons.Navigation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.nav_go_btn), fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onMeasureBeeline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("viewpoint_measure_beeline_button")
                ) {
                    Icon(CairnIcons.Straighten, contentDescription = null, tint = SummitGold, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.beeline_measure_btn), color = SummitGold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    onClick = onCenter,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("viewpoint_center_button")
                ) {
                    Icon(CairnIcons.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.vp_center_btn), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onEdit,
                colors = ButtonDefaults.buttonColors(containerColor = GlacierTeal, contentColor = Color(0xFF021A15))
            ) {
                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.vp_edit_btn), fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) {
                    Icon(Icons.Outlined.Delete, contentDescription = null, tint = SignalRed, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_delete), color = SignalRed)
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    )
}

@Composable
fun ViewpointsListDialog(
    viewpoints: List<ViewpointEntity>,
    gpsLat: Double?,
    gpsLon: Double?,
    onAddCurrentLocation: () -> Unit,
    onSelectViewpoint: (ViewpointEntity) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vp_list_title, viewpoints.size)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onAddCurrentLocation,
                    colors = ButtonDefaults.buttonColors(containerColor = AlpineOrange, contentColor = Color(0xFF190801)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vp_add_here_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.vp_add_gps_btn), fontWeight = FontWeight.Bold)
                }
                Text(
                    text = stringResource(R.string.vp_coords_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (viewpoints.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SlatePineElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.vp_list_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(viewpoints, key = { it.id }) { vp ->
                            val cat = ViewpointCategory.fromStored(vp.category)
                            val catColor = viewpointColor(cat)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = SlatePineElevated,
                                border = BorderStroke(1.dp, catColor.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { onSelectViewpoint(vp) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(catColor)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = vp.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val sub = if (gpsLat != null && gpsLon != null) {
                                            val d = GeoUtils.haversineMeters(gpsLat, gpsLon, vp.lat, vp.lon)
                                            val brg = GeoUtils.bearingDegrees(gpsLat, gpsLon, vp.lat, vp.lon)
                                            "${GeoUtils.formatDistance(d)} • ${brg.roundToInt()}° ${GeoUtils.cardinalDirection(brg)}"
                                        } else {
                                            stringResource(L10n.viewpointCategoryRes(cat))
                                        }
                                        Text(
                                            text = sub,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (gpsLat != null) SummitGold else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Outlined.Place,
                                        contentDescription = null,
                                        tint = catColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}
