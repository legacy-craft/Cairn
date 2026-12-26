package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ActivityProfile
import com.example.nav.ValhallaBicycleType
import com.example.nav.ValhallaRoutingOptions
import com.example.ui.theme.GlacierTeal
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.SlatePineCard
import com.example.ui.theme.SlatePineOutline
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Collapsible per-profile Valhalla runtime costing sliders.
 * Uses local draft state so sliders drag smoothly and only commit/recalculate
 * when the user releases the thumb or toggles a chip/switch.
 */
@Composable
fun ValhallaAdvancedRoutingSection(
    activeProfile: ActivityProfile,
    options: ValhallaRoutingOptions,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onCommitOptions: (ValhallaRoutingOptions) -> Unit,
    onResetProfile: () -> Unit
) {
    var draft by remember { mutableStateOf(options) }
    LaunchedEffect(options) {
        draft = options
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            color = SlatePineOutline.copy(alpha = 0.5f),
            modifier = Modifier.padding(top = 2.dp)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onToggleExpanded)
                .padding(vertical = 4.dp)
                .testTag("nav_advanced_toggle")
        ) {
            Text(
                text = stringResource(R.string.nav_adv_title),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = NavBlue
            )
            Icon(
                imageVector = if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = stringResource(R.string.nav_adv_title),
                tint = NavBlue,
                modifier = Modifier.size(20.dp)
            )
        }

        AnimatedVisibility(visible = expanded) {
            ValhallaRoutingOptionsBody(
                activeProfile = activeProfile,
                options = options,
                onCommitOptions = onCommitOptions,
                onResetProfile = onResetProfile
            )
        }
    }
}

@Composable
fun ValhallaRoutingOptionsBody(
    activeProfile: ActivityProfile,
    options: ValhallaRoutingOptions,
    onCommitOptions: (ValhallaRoutingOptions) -> Unit,
    onResetProfile: () -> Unit
) {
    var draft by remember { mutableStateOf(options) }
    LaunchedEffect(options) {
        draft = options
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
                when (activeProfile) {
                    ActivityProfile.BIKE -> {
                        Text(
                            text = stringResource(R.string.nav_adv_bike_type),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
                        )
                        BicycleTypeChipRow(
                            selected = draft.bicycleType,
                            onSelect = { type ->
                                val next = draft.copy(bicycleType = type)
                                draft = next
                                onCommitOptions(next)
                            }
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_speed),
                            valueText = "${draft.bikeCyclingSpeedKmh.roundToInt()} km/h",
                            value = draft.bikeCyclingSpeedKmh,
                            valueRange = 5f..45f,
                            onValueChange = { draft = draft.copy(bikeCyclingSpeedKmh = it.roundToInt().toFloat()) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_bike_speed"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_roads),
                            valueText = formatFactor(draft.bikeUseRoads),
                            value = draft.bikeUseRoads,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(bikeUseRoads = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_bike_roads"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_hills),
                            valueText = formatFactor(draft.bikeUseHills),
                            value = draft.bikeUseHills,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(bikeUseHills = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_bike_hills"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_avoid_bad_surfaces),
                            valueText = formatFactor(draft.bikeAvoidBadSurfaces),
                            value = draft.bikeAvoidBadSurfaces,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(bikeAvoidBadSurfaces = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_bike_bad_surfaces"
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = stringResource(R.string.nav_adv_shortest),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Switch(
                                checked = draft.bikeShortest,
                                onCheckedChange = { checked ->
                                    val next = draft.copy(bikeShortest = checked)
                                    draft = next
                                    onCommitOptions(next)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color(0xFF021A15),
                                    checkedTrackColor = GlacierTeal
                                ),
                                modifier = Modifier.testTag("nav_adv_bike_shortest")
                            )
                        }
                    }

                    ActivityProfile.HIKE, ActivityProfile.CUSTOM -> {
                        val easyLabel = stringResource(R.string.nav_adv_diff_t0)
                        val diffLabel = if (draft.hikeMaxDifficulty == 0) easyLabel else "T${draft.hikeMaxDifficulty}"
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_speed),
                            valueText = String.format(Locale.US, "%.1f km/h", draft.hikeWalkingSpeedKmh),
                            value = draft.hikeWalkingSpeedKmh,
                            valueRange = 1.5f..10f,
                            onValueChange = { draft = draft.copy(hikeWalkingSpeedKmh = (it * 10f).roundToInt() / 10f) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_hike_speed"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_max_hiking_diff),
                            valueText = diffLabel,
                            value = draft.hikeMaxDifficulty.toFloat(),
                            valueRange = 0f..6f,
                            steps = 5,
                            onValueChange = { draft = draft.copy(hikeMaxDifficulty = it.roundToInt().coerceIn(0, 6)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_hike_difficulty"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_hills),
                            valueText = formatFactor(draft.hikeUseHills),
                            value = draft.hikeUseHills,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(hikeUseHills = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_hike_hills"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_step_penalty),
                            valueText = "${draft.hikeStepPenalty} s",
                            value = draft.hikeStepPenalty.toFloat(),
                            valueRange = 0f..600f,
                            onValueChange = { draft = draft.copy(hikeStepPenalty = ((it / 10f).roundToInt() * 10).coerceIn(0, 600)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_hike_steps"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_lit),
                            valueText = formatFactor(draft.hikeUseLit),
                            value = draft.hikeUseLit,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(hikeUseLit = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_hike_lit"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_tracks),
                            valueText = formatFactor(draft.hikeUseTracks),
                            value = draft.hikeUseTracks,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(hikeUseTracks = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_hike_tracks"
                        )
                    }

                    ActivityProfile.MOTO -> {
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_highways),
                            valueText = formatFactor(draft.motoUseHighways),
                            value = draft.motoUseHighways,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(motoUseHighways = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_moto_highways"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_tolls),
                            valueText = formatFactor(draft.motoUseTolls),
                            value = draft.motoUseTolls,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(motoUseTolls = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_moto_tolls"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_trails),
                            valueText = formatFactor(draft.motoUseTrails),
                            value = draft.motoUseTrails,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(motoUseTrails = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_moto_trails"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_tracks),
                            valueText = formatFactor(draft.motoUseTracks),
                            value = draft.motoUseTracks,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(motoUseTracks = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_moto_tracks"
                        )
                    }

                    ActivityProfile.DRIVE -> {
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_highways),
                            valueText = formatFactor(draft.autoUseHighways),
                            value = draft.autoUseHighways,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(autoUseHighways = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_auto_highways"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_tolls),
                            valueText = formatFactor(draft.autoUseTolls),
                            value = draft.autoUseTolls,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(autoUseTolls = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_auto_tolls"
                        )
                        ValhallaSliderRow(
                            label = stringResource(R.string.nav_adv_use_tracks),
                            valueText = formatFactor(draft.autoUseTracks),
                            value = draft.autoUseTracks,
                            valueRange = 0f..1f,
                            onValueChange = { draft = draft.copy(autoUseTracks = roundToTwoDecimals(it)) },
                            onValueChangeFinished = { onCommitOptions(draft) },
                            tag = "nav_adv_auto_tracks"
                        )
                    }
                }

                ValhallaSliderRow(
                    label = stringResource(R.string.nav_adv_use_ferry),
                    valueText = formatFactor(draft.useFerry),
                    value = draft.useFerry,
                    valueRange = 0f..1f,
                    onValueChange = { draft = draft.copy(useFerry = roundToTwoDecimals(it)) },
                    onValueChangeFinished = { onCommitOptions(draft) },
                    tag = "nav_adv_ferry"
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onResetProfile,
                        modifier = Modifier.testTag("nav_adv_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            tint = GlacierTeal,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = " ${stringResource(R.string.nav_adv_reset)}",
                            color = GlacierTeal,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
    }
}

@Composable
private fun BicycleTypeChipRow(
    selected: ValhallaBicycleType,
    onSelect: (ValhallaBicycleType) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ValhallaBicycleType.entries.forEach { type ->
            val isSelected = type == selected
            val labelRes = when (type) {
                ValhallaBicycleType.ROAD -> R.string.nav_adv_bike_road
                ValhallaBicycleType.HYBRID -> R.string.nav_adv_bike_hybrid
                ValhallaBicycleType.CROSS -> R.string.nav_adv_bike_cross
                ValhallaBicycleType.MOUNTAIN -> R.string.nav_adv_bike_mountain
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(type) }
                    .testTag("nav_adv_bike_type_${type.name.lowercase(Locale.ROOT)}")
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isSelected) NavBlue.copy(alpha = 0.22f) else SlatePineCard,
                    border = BorderStroke(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) NavBlue else SlatePineOutline
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) NavBlue else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ValhallaSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    tag: String,
    steps: Int = 0
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp
                ),
                color = GlacierTeal,
                maxLines = 1
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = GlacierTeal,
                activeTrackColor = NavBlue,
                inactiveTrackColor = SlatePineOutline
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(tag)
        )
    }
}

private fun roundToTwoDecimals(v: Float): Float = (v * 20f).roundToInt() / 20f

private fun formatFactor(v: Float): String = String.format(Locale.US, "%.2f", v)
