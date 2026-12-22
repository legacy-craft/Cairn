package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import com.example.nav.NavManeuverType
import com.example.nav.NavState
import com.example.nav.NavStep
import com.example.nav.PlaceSearchResult
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SignalRed
import com.example.ui.theme.SlatePineElevated
import com.example.ui.theme.SummitGold
import kotlin.math.roundToInt

private val NavBlue = Color(0xFF38BDF8)

@Composable
fun NavigationHudBanner(
    navState: NavState,
    onRepeatVoice: () -> Unit,
    onToggleVoice: () -> Unit,
    onStopNavigation: () -> Unit,
    onReverseTrack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val route = navState.route
    val step = navState.currentStep
    val accent = when {
        navState.hasArrived -> GlacierTeal
        navState.isOffRoute -> SignalRed
        else -> NavBlue
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SlatePineElevated.copy(alpha = 0.96f),
        border = BorderStroke(1.5.dp, accent),
        modifier = modifier
            .fillMaxWidth()
            .testTag("navigation_hud_banner")
    ) {
        if (navState.isLoading && route == null) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = NavBlue, strokeWidth = 2.dp)
                Text(
                    text = stringResource(R.string.nav_calculating),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onStopNavigation) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_cancel), modifier = Modifier.size(18.dp))
                }
            }
        } else if (route != null && step != null) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Crisp vector maneuver arrow (no extra icon pack dependency)
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    ManeuverArrowGlyph(
                        type = if (navState.hasArrived) NavManeuverType.ARRIVE else step.type,
                        color = accent,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    val primaryText = when {
                        navState.hasArrived -> stringResource(R.string.nav_dir_arrive)
                        navState.isRerouting -> stringResource(R.string.nav_rerouting)
                        navState.isOffRoute -> stringResource(R.string.nav_off_route)
                        else -> stepLabel(step)
                    }
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!navState.hasArrived) {
                            Text(
                                text = GeoUtils.formatDistance(navState.distanceToNextM),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 18.sp
                                ),
                                color = accent,
                                maxLines = 1
                            )
                        }
                        Text(
                            text = primaryText,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val etaMin = (navState.remainingDurationSec / 60.0).roundToInt().coerceAtLeast(1)
                    val metaText = if (navState.hasArrived) {
                        route.destLabel
                    } else {
                        val avoidTag = if (route.avoidRoads && route.profile == ActivityProfile.BIKE) {
                            " • ${stringResource(R.string.nav_avoid_roads_short)}"
                        } else ""
                        val revTag = if (route.isFollowTrack && route.isReversed) {
                            " • ${stringResource(R.string.follow_badge_reversed)}"
                        } else ""
                        "${GeoUtils.formatDistance(navState.remainingDistanceM)} • ${etaMin} min$avoidTag$revTag"
                    }
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (route.isFollowTrack && !navState.hasArrived && onReverseTrack != null) {
                    IconButton(
                        onClick = onReverseTrack,
                        modifier = Modifier.testTag("nav_reverse_track_button")
                    ) {
                        ReverseGlyph(
                            color = if (route.isReversed) AlpineOrange else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = onRepeatVoice,
                    modifier = Modifier.testTag("nav_repeat_voice_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.nav_cd_repeat_voice),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onToggleVoice,
                    modifier = Modifier.testTag("nav_toggle_voice_button")
                ) {
                    VoiceGlyph(
                        enabled = navState.voiceEnabled,
                        color = if (navState.voiceEnabled) GlacierTeal else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onStopNavigation,
                    modifier = Modifier.testTag("nav_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = stringResource(R.string.nav_cd_stop),
                        tint = SignalRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun stepLabel(step: NavStep): String = when (step.type) {
    NavManeuverType.START -> stringResource(R.string.nav_dir_start)
    NavManeuverType.CONTINUE -> stringResource(R.string.nav_dir_continue)
    NavManeuverType.SLIGHT_LEFT -> stringResource(R.string.nav_dir_slight_left)
    NavManeuverType.LEFT -> stringResource(R.string.nav_dir_left)
    NavManeuverType.SHARP_LEFT -> stringResource(R.string.nav_dir_sharp_left)
    NavManeuverType.SLIGHT_RIGHT -> stringResource(R.string.nav_dir_slight_right)
    NavManeuverType.RIGHT -> stringResource(R.string.nav_dir_right)
    NavManeuverType.SHARP_RIGHT -> stringResource(R.string.nav_dir_sharp_right)
    NavManeuverType.UTURN -> stringResource(R.string.nav_dir_uturn)
    NavManeuverType.ROUNDABOUT -> {
        if (step.roundaboutExit in 1..6) {
            stringResource(R.string.nav_dir_roundabout_exit, step.roundaboutExit)
        } else {
            stringResource(R.string.nav_dir_roundabout)
        }
    }
    NavManeuverType.ARRIVE -> stringResource(R.string.nav_dir_arrive)
}

@Composable
fun NavigationSearchDialog(
    navState: NavState,
    activeProfile: ActivityProfile,
    onSearch: (String) -> Unit,
    onOpenPlanner: () -> Unit,
    onClearAvoidPoints: () -> Unit,
    onToggleAvoidRoads: (Boolean) -> Unit,
    onToggleVoice: (Boolean) -> Unit,
    onSelectResult: (PlaceSearchResult) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.nav_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.nav_search_hint)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.wms_search_clear), modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch(query) }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("nav_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.nav_longpress_tip),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { onSearch(query) },
                        enabled = query.trim().length >= 2 && !navState.isSearching,
                        modifier = Modifier.testTag("nav_search_submit_button")
                    ) {
                        Text(stringResource(R.string.nav_search_btn), color = NavBlue, fontWeight = FontWeight.Bold)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = SlatePineElevated,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = stringResource(R.string.nav_prefer_trails_label),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = if (activeProfile == ActivityProfile.BIKE) {
                                        stringResource(R.string.nav_avoid_roads_bike_hint)
                                    } else {
                                        stringResource(R.string.nav_avoid_roads_gen_hint)
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = navState.avoidRoads,
                                onCheckedChange = onToggleAvoidRoads,
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF021A15), checkedTrackColor = GlacierTeal),
                                modifier = Modifier.testTag("nav_avoid_roads_switch")
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.nav_voice_label),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Switch(
                                checked = navState.voiceEnabled,
                                onCheckedChange = onToggleVoice,
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF021A15), checkedTrackColor = GlacierTeal),
                                modifier = Modifier.testTag("nav_voice_switch")
                            )
                        }
                    }
                }

                // Planner ("calcolo a tavolino") + Roadblock avoid points management row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onOpenPlanner,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("open_route_planner_button")
                    ) {
                        Text(stringResource(R.string.planner_open_btn), color = Color(0xFFA78BFA), fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    if (navState.avoidPoints.isNotEmpty()) {
                        TextButton(
                            onClick = onClearAvoidPoints,
                            modifier = Modifier.testTag("clear_avoid_points_button")
                        ) {
                            Text(
                                stringResource(R.string.nav_clear_avoids_btn, navState.avoidPoints.size),
                                color = SignalRed,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (navState.isSearching) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(26.dp), color = NavBlue, strokeWidth = 2.5.dp)
                    }
                } else if (navState.searchResults.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(navState.searchResults) { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SlatePineElevated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectResult(item) }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Outlined.Place, contentDescription = null, tint = NavBlue, modifier = Modifier.size(18.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (item.subtitle.isNotBlank()) {
                                            Text(
                                                text = item.subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else if (navState.errorMessage != null) {
                    Text(
                        text = navState.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = SignalRed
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
private fun ManeuverArrowGlyph(
    type: NavManeuverType,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path()
        when (type) {
            NavManeuverType.ARRIVE -> {
                drawCircle(color = color, radius = w * 0.28f, center = Offset(w * 0.5f, h * 0.42f), style = stroke)
                drawCircle(color = color, radius = w * 0.11f, center = Offset(w * 0.5f, h * 0.42f))
                drawLine(color = color, start = Offset(w * 0.5f, h * 0.70f), end = Offset(w * 0.5f, h * 0.88f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            NavManeuverType.LEFT -> {
                path.moveTo(w * 0.65f, h * 0.84f)
                path.lineTo(w * 0.65f, h * 0.36f)
                path.lineTo(w * 0.24f, h * 0.36f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.38f, h * 0.18f)
                    lineTo(w * 0.20f, h * 0.36f)
                    lineTo(w * 0.38f, h * 0.54f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.SHARP_LEFT -> {
                path.moveTo(w * 0.68f, h * 0.84f)
                path.lineTo(w * 0.68f, h * 0.24f)
                path.lineTo(w * 0.26f, h * 0.62f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.24f, h * 0.40f)
                    lineTo(w * 0.22f, h * 0.65f)
                    lineTo(w * 0.48f, h * 0.64f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.SLIGHT_LEFT -> {
                path.moveTo(w * 0.64f, h * 0.84f)
                path.lineTo(w * 0.64f, h * 0.54f)
                path.lineTo(w * 0.30f, h * 0.20f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.28f, h * 0.42f)
                    lineTo(w * 0.28f, h * 0.18f)
                    lineTo(w * 0.52f, h * 0.18f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.RIGHT -> {
                path.moveTo(w * 0.35f, h * 0.84f)
                path.lineTo(w * 0.35f, h * 0.36f)
                path.lineTo(w * 0.76f, h * 0.36f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.62f, h * 0.18f)
                    lineTo(w * 0.80f, h * 0.36f)
                    lineTo(w * 0.62f, h * 0.54f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.SHARP_RIGHT -> {
                path.moveTo(w * 0.32f, h * 0.84f)
                path.lineTo(w * 0.32f, h * 0.24f)
                path.lineTo(w * 0.74f, h * 0.62f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.76f, h * 0.40f)
                    lineTo(w * 0.78f, h * 0.65f)
                    lineTo(w * 0.52f, h * 0.64f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.SLIGHT_RIGHT -> {
                path.moveTo(w * 0.36f, h * 0.84f)
                path.lineTo(w * 0.36f, h * 0.54f)
                path.lineTo(w * 0.70f, h * 0.20f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.72f, h * 0.42f)
                    lineTo(w * 0.72f, h * 0.18f)
                    lineTo(w * 0.48f, h * 0.18f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.UTURN -> {
                path.moveTo(w * 0.72f, h * 0.84f)
                path.lineTo(w * 0.72f, h * 0.34f)
                path.cubicTo(w * 0.72f, h * 0.12f, w * 0.28f, h * 0.12f, w * 0.28f, h * 0.34f)
                path.lineTo(w * 0.28f, h * 0.74f)
                drawPath(path, color, style = stroke)
                val head = Path().apply {
                    moveTo(w * 0.12f, h * 0.58f)
                    lineTo(w * 0.28f, h * 0.76f)
                    lineTo(w * 0.44f, h * 0.58f)
                }
                drawPath(head, color, style = stroke)
            }
            NavManeuverType.ROUNDABOUT -> {
                drawCircle(color = color, radius = w * 0.24f, center = Offset(w * 0.5f, h * 0.50f), style = stroke)
                drawLine(color = color, start = Offset(w * 0.5f, h * 0.74f), end = Offset(w * 0.5f, h * 0.90f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
                drawLine(color = color, start = Offset(w * 0.5f, h * 0.26f), end = Offset(w * 0.5f, h * 0.12f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
            }
            NavManeuverType.START, NavManeuverType.CONTINUE -> {
                drawLine(color = color, start = Offset(w * 0.5f, h * 0.86f), end = Offset(w * 0.5f, h * 0.20f), strokeWidth = w * 0.13f, cap = StrokeCap.Round)
                val head = Path().apply {
                    moveTo(w * 0.28f, h * 0.38f)
                    lineTo(w * 0.5f, h * 0.16f)
                    lineTo(w * 0.72f, h * 0.38f)
                }
                drawPath(head, color, style = stroke)
            }
        }
    }
}

@Composable
private fun VoiceGlyph(
    enabled: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val speaker = Path().apply {
            moveTo(w * 0.14f, h * 0.38f)
            lineTo(w * 0.34f, h * 0.38f)
            lineTo(w * 0.56f, h * 0.20f)
            lineTo(w * 0.56f, h * 0.80f)
            lineTo(w * 0.34f, h * 0.62f)
            lineTo(w * 0.14f, h * 0.62f)
            close()
        }
        drawPath(speaker, color)
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        if (enabled) {
            drawArc(
                color = color,
                startAngle = -45f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset(w * 0.50f, h * 0.32f),
                size = androidx.compose.ui.geometry.Size(w * 0.24f, h * 0.36f),
                style = stroke
            )
            drawArc(
                color = color,
                startAngle = -50f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(w * 0.50f, h * 0.18f),
                size = androidx.compose.ui.geometry.Size(w * 0.42f, h * 0.64f),
                style = stroke
            )
        } else {
            drawLine(color = color, start = Offset(w * 0.68f, h * 0.34f), end = Offset(w * 0.90f, h * 0.66f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
            drawLine(color = color, start = Offset(w * 0.90f, h * 0.34f), end = Offset(w * 0.68f, h * 0.66f), strokeWidth = w * 0.10f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun RoutePlannerBar(
    navState: NavState,
    onUndo: () -> Unit,
    onClearAvoids: () -> Unit,
    onSaveGpx: () -> Unit,
    onNavigate: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val planned = navState.plannedRoute
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SlatePineElevated.copy(alpha = 0.96f),
        border = BorderStroke(1.5.dp, Color(0xFFA78BFA)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("route_planner_bar")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (navState.isLoading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color(0xFFA78BFA), strokeWidth = 2.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    val title = if (planned != null) {
                        val etaMin = (planned.totalDurationSec / 60.0).roundToInt().coerceAtLeast(1)
                        "${GeoUtils.formatDistance(planned.totalDistanceM)} • ${etaMin} min (${navState.plannerWaypoints.size} pt)"
                    } else {
                        stringResource(R.string.planner_tap_hint, navState.plannerWaypoints.size)
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = if (planned != null) JetBrainsMonoFontFamily else MaterialTheme.typography.titleSmall.fontFamily
                        ),
                        color = if (planned != null) Color(0xFFD8B4FE) else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.planner_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.testTag("planner_close_button")) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_close), modifier = Modifier.size(18.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onUndo,
                    enabled = navState.plannerWaypoints.isNotEmpty(),
                    modifier = Modifier.testTag("planner_undo_button")
                ) {
                    Text(stringResource(R.string.planner_undo_btn), maxLines = 1)
                }
                if (navState.avoidPoints.isNotEmpty()) {
                    TextButton(onClick = onClearAvoids) {
                        Text(stringResource(R.string.nav_clear_avoids_btn, navState.avoidPoints.size), color = SignalRed, maxLines = 1)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = onSaveGpx,
                    enabled = planned != null,
                    modifier = Modifier.testTag("planner_save_gpx_button")
                ) {
                    Text(stringResource(R.string.planner_save_gpx_btn), color = GlacierTeal, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (planned != null) NavBlue else SlatePineElevated,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = planned != null) { onNavigate() }
                        .testTag("planner_go_button")
                ) {
                    Text(
                        text = stringResource(R.string.planner_go_btn),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (planned != null) Color(0xFF031722) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun MapOrientationDialog(
    current: com.example.data.MapOrientationMode,
    onSelect: (com.example.data.MapOrientationMode) -> Unit,
    onDismiss: () -> Unit
) {
    val items = listOf(
        Triple(com.example.data.MapOrientationMode.NORTH_UP, R.string.orient_north_up, R.string.orient_north_desc),
        Triple(com.example.data.MapOrientationMode.COURSE_UP, R.string.orient_course_up, R.string.orient_course_desc),
        Triple(com.example.data.MapOrientationMode.COMPASS_UP, R.string.orient_compass_up, R.string.orient_compass_desc),
        Triple(com.example.data.MapOrientationMode.POV_3D, R.string.orient_pov_3d, R.string.orient_pov_desc)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.orient_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEach { (mode, labelRes, descRes) ->
                    val selected = mode == current
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) GlacierTeal.copy(alpha = 0.16f) else SlatePineElevated,
                        border = BorderStroke(1.dp, if (selected) GlacierTeal else Color.Transparent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onSelect(mode)
                                onDismiss()
                            }
                            .testTag("orient_mode_${mode.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) GlacierTeal else Color(0xFF33413B))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(labelRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) GlacierTeal else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = stringResource(descRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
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

@Composable
private fun ReverseGlyph(
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = w * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        // Top arrow pointing right
        drawLine(color = color, start = Offset(w * 0.18f, h * 0.34f), end = Offset(w * 0.80f, h * 0.34f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
        drawPath(
            Path().apply {
                moveTo(w * 0.62f, h * 0.16f)
                lineTo(w * 0.82f, h * 0.34f)
                lineTo(w * 0.62f, h * 0.52f)
            },
            color = color,
            style = stroke
        )
        // Bottom arrow pointing left
        drawLine(color = color, start = Offset(w * 0.82f, h * 0.68f), end = Offset(w * 0.20f, h * 0.68f), strokeWidth = w * 0.12f, cap = StrokeCap.Round)
        drawPath(
            Path().apply {
                moveTo(w * 0.38f, h * 0.50f)
                lineTo(w * 0.18f, h * 0.68f)
                lineTo(w * 0.38f, h * 0.86f)
            },
            color = color,
            style = stroke
        )
    }
}

@Composable
fun FollowTrackDialog(
    track: com.example.data.TrackEntity,
    points: List<com.example.data.TrackPointEntity>,
    gpsLat: Double?,
    gpsLon: Double?,
    onStart: (reverse: Boolean, startFromNearest: Boolean, navigateToStart: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var reverse by remember { mutableStateOf(false) }
    val hasGps = gpsLat != null && gpsLon != null && points.size >= 2

    val metrics = remember(points, reverse, gpsLat, gpsLon, track.distanceMeters) {
        if (points.size < 2) {
            FollowTrackMetrics(track.distanceMeters, null, null, track.distanceMeters)
        } else {
            val ordered = if (reverse) points.reversed() else points
            var total = 0.0
            val cum = DoubleArray(ordered.size)
            for (i in 1 until ordered.size) {
                total += GeoUtils.haversineMeters(ordered[i - 1].lat, ordered[i - 1].lon, ordered[i].lat, ordered[i].lon)
                cum[i] = total
            }
            if (gpsLat != null && gpsLon != null) {
                val distStart = GeoUtils.haversineMeters(gpsLat, gpsLon, ordered.first().lat, ordered.first().lon)
                var bestIdx = 0
                var bestDist = Double.MAX_VALUE
                for (i in ordered.indices) {
                    val d = GeoUtils.haversineMeters(gpsLat, gpsLon, ordered[i].lat, ordered[i].lon)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                val remNearest = (total - cum[bestIdx]).coerceAtLeast(0.0)
                FollowTrackMetrics(total, distStart, bestDist, remNearest)
            } else {
                FollowTrackMetrics(total, null, null, total)
            }
        }
    }

    var navigateToStart by remember(hasGps) {
        mutableStateOf(hasGps && (metrics.distToStartM ?: 0.0) > 80.0)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.follow_dialog_title))
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Direction selector: A -> B vs B -> A
                Text(
                    text = stringResource(R.string.follow_dir_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (!reverse) NavBlue.copy(alpha = 0.20f) else SlatePineElevated,
                        border = BorderStroke(1.dp, if (!reverse) NavBlue else Color.Transparent),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { reverse = false }
                            .testTag("follow_dir_normal_button")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                            Text(
                                text = stringResource(R.string.follow_dir_normal),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (!reverse) FontWeight.Bold else FontWeight.Medium,
                                color = if (!reverse) NavBlue else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (reverse) AlpineOrange.copy(alpha = 0.20f) else SlatePineElevated,
                        border = BorderStroke(1.dp, if (reverse) AlpineOrange else Color.Transparent),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { reverse = true }
                            .testTag("follow_dir_reverse_button")
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)) {
                            Text(
                                text = stringResource(R.string.follow_dir_reverse),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (reverse) FontWeight.Bold else FontWeight.Medium,
                                color = if (reverse) AlpineOrange else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Option 1: From start
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = NavBlue.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NavBlue.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onStart(reverse, false, hasGps && navigateToStart) }
                        .testTag("follow_from_start_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(CairnIcons.Flag, contentDescription = null, tint = NavBlue, modifier = Modifier.size(20.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.follow_start_from_begin),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = NavBlue
                            )
                            val sub = if (metrics.distToStartM != null) {
                                stringResource(
                                    R.string.follow_distance_away,
                                    GeoUtils.formatDistance(metrics.distToStartM),
                                    GeoUtils.formatDistance(metrics.totalDistM)
                                )
                            } else {
                                stringResource(R.string.follow_distance_total, GeoUtils.formatDistance(metrics.totalDistM))
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Option 2: From nearest point
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (hasGps) GlacierTeal.copy(alpha = 0.14f) else SlatePineElevated.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, if (hasGps) GlacierTeal.copy(alpha = 0.65f) else Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 54.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = hasGps) { onStart(reverse, true, navigateToStart) }
                        .testTag("follow_from_nearest_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            CairnIcons.MyLocation,
                            contentDescription = null,
                            tint = if (hasGps) GlacierTeal else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.follow_start_from_nearest),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (hasGps) GlacierTeal else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val sub = if (metrics.distToNearestM != null) {
                                stringResource(
                                    R.string.follow_distance_away,
                                    GeoUtils.formatDistance(metrics.distToNearestM),
                                    GeoUtils.formatDistance(metrics.remainingFromNearestM)
                                )
                            } else {
                                stringResource(R.string.follow_no_gps_hint)
                            }
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Approach route switch (optional online OSM route to reach the chosen entry point)
                if (hasGps) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SlatePineElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = stringResource(R.string.follow_approach_toggle),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = stringResource(R.string.follow_approach_hint),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = navigateToStart,
                                onCheckedChange = { navigateToStart = it },
                                colors = SwitchDefaults.colors(checkedThumbColor = Color(0xFF021A15), checkedTrackColor = GlacierTeal),
                                modifier = Modifier.testTag("follow_approach_switch")
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}

private data class FollowTrackMetrics(
    val totalDistM: Double,
    val distToStartM: Double?,
    val distToNearestM: Double?,
    val remainingFromNearestM: Double
)
