package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.CacheTier
import com.example.data.GeoUtils
import com.example.data.MapSourceEntity
import com.example.data.SourceType
import com.example.data.WmsCrs
import com.example.data.WmsVersion
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun MapSourcesScreen(
    viewModel: SentieroViewModel,
    topPadding: PaddingValues
) {
    val sources by viewModel.mapSources.collectAsStateWithLifecycle()
    val prefs by viewModel.prefs.collectAsStateWithLifecycle()
    val usage by viewModel.cacheUsage.collectAsStateWithLifecycle()

    var editingSource by remember { mutableStateOf<MapSourceEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    val totalAutoBytes = usage.sumOf { it.autoBytes }
    val totalManualBytes = usage.sumOf { it.manualBytes }
    val limitBytes = prefs.autoCacheLimitMb.toLong() * 1024L * 1024L

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            top = topPadding.calculateTopPadding() + 14.dp,
            bottom = 28.dp,
            start = 16.dp,
            end = 16.dp
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.maps_title), style = MaterialTheme.typography.headlineLarge)
                    Text(
                        stringResource(R.string.maps_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Button(
                    onClick = {
                        viewModel.clearWmsCapabilitiesState()
                        editingSource = null
                        showAddDialog = true
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color(0xFF190801)
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.testTag("add_map_source_button")
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_add), fontWeight = FontWeight.Bold)
                }
            }
        }

        // Map Source Cards
        items(sources, key = { it.id }) { source ->
            val isBase = source.id == prefs.baseSourceId
            val isOverlay = source.id == prefs.overlaySourceId
            val stats = usage.find { it.sourceId == source.id }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    1.dp,
                    when {
                        isBase -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
                        isOverlay -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
                        else -> MaterialTheme.colorScheme.outline
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (source.sourceType == SourceType.WMS) Icons.Outlined.Layers else Icons.Outlined.Map,
                            contentDescription = null,
                            tint = if (source.sourceType == SourceType.WMS) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(source.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = if (source.sourceType == SourceType.WMS) {
                                    "WMS ${source.wmsVersion} • ${source.wmsCrs} • ${source.wmsLayers}"
                                } else {
                                    "XYZ • z${source.minZoom}–z${source.maxZoom}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (!source.isPreset) {
                            IconButton(onClick = {
                                viewModel.clearWmsCapabilitiesState()
                                editingSource = source
                                showAddDialog = true
                            }) {
                                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.maps_dialog_edit), modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.deleteCustomSource(source.id) }) {
                                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Text(
                        source.attribution,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = isBase,
                            onClick = { viewModel.setBaseSource(source.id) },
                            label = { Text(stringResource(R.string.maps_use_base)) }
                        )
                        FilterChip(
                            selected = isOverlay,
                            onClick = { viewModel.setOverlaySource(source.id) },
                            label = { Text(stringResource(R.string.maps_use_overlay)) }
                        )
                    }

                    // Per-source Cache Breakdown
                    if (stats != null && (stats.manualCount > 0 || stats.autoCount > 0)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                stringResource(
                                    R.string.maps_cache_line,
                                    GeoUtils.formatBytes(stats.manualBytes),
                                    stats.manualCount,
                                    GeoUtils.formatBytes(stats.autoBytes),
                                    stats.autoCount
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = { viewModel.clearCacheForSource(source.id, null) }) {
                                Text(stringResource(R.string.action_clear))
                            }
                        }
                    }
                }
            }
        }

        // Separated Manual vs Auto LRU Storage Summary
        item {
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.maps_storage_title), style = MaterialTheme.typography.titleMedium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text(stringResource(R.string.maps_manual_areas), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(GeoUtils.formatBytes(totalManualBytes), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(stringResource(R.string.maps_auto_lru), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                "${GeoUtils.formatBytes(totalAutoBytes)} / ${prefs.autoCacheLimitMb} MB",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { (totalAutoBytes.toFloat() / limitBytes.toFloat()).coerceIn(0f, 1f) },
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(stringResource(R.string.maps_auto_limit, prefs.autoCacheLimitMb), style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = prefs.autoCacheLimitMb.toFloat(),
                        onValueChange = { viewModel.setAutoCacheLimitMb(it.roundToInt()) },
                        valueRange = 100f..1000f,
                        steps = 8
                    )
                    OutlinedButton(
                        onClick = { viewModel.clearAllAutoCache() },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.maps_clear_all_auto))
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddEditMapSourceDialog(
            initial = editingSource,
            viewModel = viewModel,
            onDismiss = { showAddDialog = false },
            onSave = { src ->
                viewModel.saveMapSource(src)
                showAddDialog = false
            }
        )
    }
}

@Composable
private fun AddEditMapSourceDialog(
    initial: MapSourceEntity?,
    viewModel: SentieroViewModel,
    onDismiss: () -> Unit,
    onSave: (MapSourceEntity) -> Unit
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var sourceType by remember { mutableStateOf(initial?.sourceType ?: SourceType.WMS) }
    var urlTemplate by remember { mutableStateOf(initial?.urlTemplate ?: "") }
    var attribution by remember { mutableStateOf(initial?.attribution ?: "") }
    var subdomains by remember { mutableStateOf(initial?.subdomains ?: "") }
    var wmsVersion by remember { mutableStateOf(initial?.parsedWmsVersion ?: WmsVersion.V1_3_0) }
    var wmsCrs by remember { mutableStateOf(initial?.parsedWmsCrs ?: WmsCrs.EPSG_3857) }
    var wmsLayers by remember { mutableStateOf(initial?.wmsLayers ?: "") }
    var wmsFormat by remember { mutableStateOf(initial?.wmsFormat ?: "image/png") }
    var wmsTransparent by remember { mutableStateOf(initial?.wmsTransparent ?: true) }

    val wmsLayerList by viewModel.wmsLayers.collectAsStateWithLifecycle()
    val wmsLoading by viewModel.wmsLoading.collectAsStateWithLifecycle()
    val wmsError by viewModel.wmsError.collectAsStateWithLifecycle()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.maps_dialog_new else R.string.maps_dialog_edit)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = sourceType == SourceType.XYZ,
                        onClick = { sourceType = SourceType.XYZ },
                        label = { Text("XYZ Tile") }
                    )
                    FilterChip(
                        selected = sourceType == SourceType.WMS,
                        onClick = { sourceType = SourceType.WMS },
                        label = { Text("WMS 1.1.1 / 1.3.0") }
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.maps_name_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = urlTemplate,
                    onValueChange = { urlTemplate = it },
                    label = {
                        Text(stringResource(if (sourceType == SourceType.XYZ) R.string.maps_url_xyz else R.string.maps_url_wms))
                    },
                    placeholder = {
                        Text(
                            if (sourceType == SourceType.XYZ) "https://.../{z}/{x}/{y}.png"
                            else "https://wms.pcn.minambiente.it/ogc?map=..."
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                if (sourceType == SourceType.XYZ) {
                    OutlinedTextField(
                        value = subdomains,
                        onValueChange = { subdomains = it },
                        label = { Text(stringResource(R.string.maps_subdomains)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(stringResource(R.string.maps_wms_version), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = wmsVersion == WmsVersion.V1_1_1,
                            onClick = { wmsVersion = WmsVersion.V1_1_1 },
                            label = { Text("1.1.1") }
                        )
                        FilterChip(
                            selected = wmsVersion == WmsVersion.V1_3_0,
                            onClick = { wmsVersion = WmsVersion.V1_3_0 },
                            label = { Text("1.3.0") }
                        )
                    }

                    Text(
                        stringResource(
                            if (wmsVersion == WmsVersion.V1_3_0 && wmsCrs == WmsCrs.EPSG_4326) R.string.maps_crs_130
                            else R.string.maps_crs_default
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = wmsCrs == WmsCrs.EPSG_3857,
                            onClick = { wmsCrs = WmsCrs.EPSG_3857 },
                            label = { Text("EPSG:3857") }
                        )
                        FilterChip(
                            selected = wmsCrs == WmsCrs.EPSG_4326,
                            onClick = { wmsCrs = WmsCrs.EPSG_4326 },
                            label = { Text("EPSG:4326") }
                        )
                    }

                    OutlinedButton(
                        onClick = { if (urlTemplate.isNotBlank()) viewModel.fetchWmsCapabilities(urlTemplate, wmsVersion) },
                        enabled = urlTemplate.isNotBlank() && !wmsLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (wmsLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Outlined.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.maps_get_capabilities))
                    }

                    wmsError?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }

                    if (wmsLayerList.isNotEmpty()) {
                        Text(stringResource(R.string.maps_pick_layer), style = MaterialTheme.typography.labelLarge)
                        wmsLayerList.take(15).forEach { layer ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (wmsLayers == layer.name) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { wmsLayers = layer.name }
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(layer.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text(layer.name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }

                    OutlinedTextField(
                        value = wmsLayers,
                        onValueChange = { wmsLayers = it },
                        label = { Text(stringResource(R.string.maps_layers_param)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = wmsFormat == "image/png",
                            onClick = { wmsFormat = "image/png" },
                            label = { Text("image/png") }
                        )
                        FilterChip(
                            selected = wmsFormat == "image/jpeg",
                            onClick = { wmsFormat = "image/jpeg" },
                            label = { Text("image/jpeg") }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.maps_transparent), style = MaterialTheme.typography.bodySmall)
                        Switch(checked = wmsTransparent, onCheckedChange = { wmsTransparent = it })
                    }
                }

                OutlinedTextField(
                    value = attribution,
                    onValueChange = { attribution = it },
                    label = { Text(stringResource(R.string.maps_attribution)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val entity = MapSourceEntity(
                        id = initial?.id ?: "custom_${UUID.randomUUID().toString().take(8)}",
                        name = name.trim(),
                        type = sourceType.name,
                        urlTemplate = urlTemplate.trim(),
                        attribution = attribution.trim().ifBlank { context.getString(R.string.maps_custom_attr_default) },
                        subdomains = subdomains.trim(),
                        minZoom = initial?.minZoom ?: 1,
                        maxZoom = initial?.maxZoom ?: 18,
                        isPreset = false,
                        wmsVersion = wmsVersion.paramValue,
                        wmsCrs = wmsCrs.code,
                        wmsLayers = wmsLayers.trim(),
                        wmsFormat = wmsFormat,
                        wmsTransparent = wmsTransparent
                    )
                    onSave(entity)
                },
                enabled = name.isNotBlank() && urlTemplate.isNotBlank() &&
                    (sourceType == SourceType.XYZ || wmsLayers.isNotBlank())
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
