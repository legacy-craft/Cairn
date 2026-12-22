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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.RangeSlider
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
import com.example.data.WmsLayerInfo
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
    var showClearAllDialog by remember { mutableStateOf(false) }

    val totalAutoBytes = usage.sumOf { it.autoBytes }
    val totalManualBytes = usage.sumOf { it.manualBytes }
    val totalCacheBytes = totalAutoBytes + totalManualBytes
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
            val stats = usage.find { stats -> stats.sourceId == source.id }

            Surface(
                shape = RoundedCornerShape(16.dp),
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
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (source.sourceType == SourceType.WMS) CairnIcons.Layers else CairnIcons.Map,
                            contentDescription = null,
                            tint = if (source.sourceType == SourceType.WMS) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    source.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (source.sourceType == SourceType.WMS) {
                                        "WMS • ${source.wmsLayers.take(24)}"
                                    } else {
                                        "XYZ • z${source.minZoom}–z${source.maxZoom}"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (!source.isPreset) {
                            IconButton(
                                onClick = {
                                    viewModel.clearWmsCapabilitiesState()
                                    editingSource = source
                                    showAddDialog = true
                                }
                            ) {
                                Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.maps_dialog_edit), modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { viewModel.deleteCustomSource(source.id) }
                            ) {
                                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.action_delete), modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = isBase,
                                onClick = { viewModel.setBaseSource(source.id) },
                                label = { Text(stringResource(R.string.maps_use_base), style = MaterialTheme.typography.labelSmall) }
                            )
                            FilterChip(
                                selected = isOverlay,
                                onClick = { viewModel.setOverlaySource(source.id) },
                                label = { Text(stringResource(R.string.maps_use_overlay), style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        if (source.attribution.isNotBlank()) {
                            Text(
                                source.attribution,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.width(130.dp)
                            )
                        }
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
                            TextButton(
                                onClick = { viewModel.clearCacheForSource(source.id, null) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(stringResource(R.string.action_clear), style = MaterialTheme.typography.labelSmall)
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(R.string.maps_storage_title), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.maps_storage_total, GeoUtils.formatBytes(totalCacheBytes)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_auto_map_cache_button")
                    ) {
                        Icon(CairnIcons.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.maps_clear_all_auto))
                    }
                    OutlinedButton(
                        onClick = { showClearAllDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_all_map_cache_button")
                    ) {
                        Icon(Icons.Outlined.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.maps_clear_all_total))
                    }
                }
            }
        }

        // Uninstall-proof Backup & Restore section
        item {
            BackupRestoreCard(viewModel = viewModel)
        }
    }

    if (showClearAllDialog) {
        AlertDialog(
            onDismissRequest = { showClearAllDialog = false },
            title = { Text(stringResource(R.string.maps_clear_all_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.maps_clear_all_confirm_body,
                        GeoUtils.formatBytes(totalCacheBytes)
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearAllMapCache()
                        showClearAllDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(stringResource(R.string.maps_clear_all_confirm_btn))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearAllDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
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
private fun WmsLayerPickerDialog(
    layers: List<WmsLayerInfo>,
    initialSelected: String,
    isLoading: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    val initialSet = remember(initialSelected) {
        initialSelected.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }
    var selectedLayers by remember { mutableStateOf(initialSet) }

    val filteredLayers = remember(layers, searchQuery) {
        if (searchQuery.isBlank()) layers
        else {
            val q = searchQuery.trim().lowercase(java.util.Locale.getDefault())
            layers.filter {
                it.name.lowercase(java.util.Locale.getDefault()).contains(q) ||
                it.title.lowercase(java.util.Locale.getDefault()).contains(q) ||
                it.abstractText.lowercase(java.util.Locale.getDefault()).contains(q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${stringResource(R.string.wms_dialog_layers_title)} (${layers.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.wms_search_layers)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(20.dp))
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.wms_search_clear), modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.wms_selected_count, selectedLayers.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { selectedLayers = filteredLayers.map { it.name }.toSet() },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(stringResource(R.string.wms_select_all), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { selectedLayers = emptySet() },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                        ) {
                            Text(stringResource(R.string.wms_deselect_all), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(32.dp))
                    }
                } else if (errorMessage != null) {
                    Text(
                        errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else if (filteredLayers.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            stringResource(R.string.msg_wms_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredLayers, key = { it.name }) { layer ->
                            val isChecked = selectedLayers.contains(layer.name)
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isChecked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedLayers = if (isChecked) {
                                            selectedLayers - layer.name
                                        } else {
                                            selectedLayers + layer.name
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            selectedLayers = if (checked) {
                                                selectedLayers + layer.name
                                            } else {
                                                selectedLayers - layer.name
                                            }
                                        }
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = layer.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = layer.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (layer.abstractText.isNotBlank()) {
                                            Text(
                                                text = layer.abstractText,
                                                style = MaterialTheme.typography.labelSmall,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                color = MaterialTheme.colorScheme.outline
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(selectedLayers.joinToString(","))
                }
            ) {
                Text("OK (${selectedLayers.size})")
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
    var minZoom by remember { mutableStateOf(initial?.minZoom ?: 0) }
    var maxZoom by remember { mutableStateOf(initial?.maxZoom ?: 18) }

    var showLayerPicker by remember { mutableStateOf(false) }
    var showUrlSuggestion by remember { mutableStateOf(true) }

    val wmsCapabilitiesResult by viewModel.wmsCapabilitiesResult.collectAsStateWithLifecycle()
    val wmsSuggestedUrl by viewModel.wmsSuggestedUrl.collectAsStateWithLifecycle()
    val wmsLayerList by viewModel.wmsLayers.collectAsStateWithLifecycle()
    val wmsLoading by viewModel.wmsLoading.collectAsStateWithLifecycle()
    val wmsError by viewModel.wmsError.collectAsStateWithLifecycle()

    if (showLayerPicker) {
        WmsLayerPickerDialog(
            layers = wmsLayerList,
            initialSelected = wmsLayers,
            isLoading = wmsLoading,
            errorMessage = wmsError,
            onDismiss = { showLayerPicker = false },
            onConfirm = { selected ->
                wmsLayers = selected
                showLayerPicker = false
                if (name.isBlank() && selected.isNotBlank()) {
                    val matching = wmsLayerList.firstOrNull { it.name == selected.substringBefore(",") }
                    if (matching != null) {
                        name = matching.title
                    }
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial == null) R.string.maps_dialog_new else R.string.maps_dialog_edit)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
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

                // URL Input + Connect button
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = urlTemplate,
                            onValueChange = {
                                urlTemplate = it
                                showUrlSuggestion = true
                            },
                            label = {
                                Text(stringResource(if (sourceType == SourceType.XYZ) R.string.maps_url_xyz else R.string.maps_url_wms))
                            },
                            placeholder = {
                                Text(
                                    if (sourceType == SourceType.XYZ) "https://.../{z}/{x}/{y}.png"
                                    else "https://www502.regione.toscana.it/wmsraster/..."
                                )
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (sourceType == SourceType.WMS) {
                            Button(
                                onClick = {
                                    if (urlTemplate.isNotBlank()) {
                                        viewModel.fetchWmsCapabilities(urlTemplate, wmsVersion)
                                    }
                                },
                                enabled = urlTemplate.isNotBlank() && !wmsLoading,
                                modifier = Modifier.padding(top = 8.dp)
                            ) {
                                if (wmsLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(CairnIcons.CloudSync, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }

                    // Connection status badge for WMS
                    if (sourceType == SourceType.WMS) {
                        if (wmsLoading) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                                Text(stringResource(R.string.wms_connecting), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                            }
                        } else if (wmsLayerList.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Outlined.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                val titleSuffix = wmsCapabilitiesResult?.serviceTitle?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""
                                Text(stringResource(R.string.wms_connected_count, wmsLayerList.size) + titleSuffix, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                            }
                        } else if (wmsError != null) {
                            Text(wmsError ?: "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                // Suggested URL prompt card (Screenshot 2)
                if (sourceType == SourceType.WMS && showUrlSuggestion && !wmsSuggestedUrl.isNullOrBlank()) {
                    val cleanCurrent = urlTemplate.trim().trimEnd('&', '?')
                    val cleanSuggested = wmsSuggestedUrl!!.trim().trimEnd('&', '?')
                    if (cleanCurrent != cleanSuggested && cleanSuggested.startsWith("http", ignoreCase = true)) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Outlined.Info, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
                                    Text(stringResource(R.string.wms_suggested_url_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                }
                                Text(
                                    stringResource(R.string.wms_suggested_url_body, cleanSuggested),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            urlTemplate = cleanSuggested
                                            showUrlSuggestion = false
                                        }
                                    ) {
                                        Text(stringResource(R.string.wms_apply_suggestion))
                                    }
                                    TextButton(onClick = { showUrlSuggestion = false }) {
                                        Text(stringResource(R.string.wms_ignore_suggestion))
                                    }
                                }
                            }
                        }
                    }
                }

                if (sourceType == SourceType.XYZ) {
                    OutlinedTextField(
                        value = subdomains,
                        onValueChange = { subdomains = it },
                        label = { Text(stringResource(R.string.maps_subdomains)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(stringResource(R.string.wms_params_header), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)

                    // Livelli (LAYERS) with SELEZIONA button (Screenshot 3)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = wmsLayers,
                            onValueChange = { wmsLayers = it },
                            label = { Text(stringResource(R.string.maps_layers_param)) },
                            placeholder = { Text("es. r_toscan_cst_fogli") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (wmsLayerList.isEmpty() && urlTemplate.isNotBlank()) {
                                    viewModel.fetchWmsCapabilities(urlTemplate, wmsVersion)
                                }
                                showLayerPicker = true
                            },
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text(stringResource(R.string.wms_select_button))
                        }
                    }
                    if (wmsLayers.isBlank()) {
                        Text(
                            stringResource(R.string.wms_no_layers_selected),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }

                    // Formato (FORMAT)
                    Text(stringResource(R.string.wms_format_label), style = MaterialTheme.typography.labelMedium)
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

                    // Versione WMS
                    Text(stringResource(R.string.maps_wms_version), style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = wmsVersion == WmsVersion.V1_3_0,
                            onClick = { wmsVersion = WmsVersion.V1_3_0 },
                            label = { Text("1.3.0") }
                        )
                        FilterChip(
                            selected = wmsVersion == WmsVersion.V1_1_1,
                            onClick = { wmsVersion = WmsVersion.V1_1_1 },
                            label = { Text("1.1.1") }
                        )
                    }

                    // Sistema di coordinate (CRS)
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

                    // Zoom level range slider (0 to 18)
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            stringResource(R.string.wms_zoom_range_label, minZoom, maxZoom),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        RangeSlider(
                            value = minZoom.toFloat()..maxZoom.toFloat(),
                            onValueChange = { range ->
                                minZoom = range.start.roundToInt()
                                maxZoom = range.endInclusive.roundToInt()
                            },
                            valueRange = 0f..18f,
                            steps = 17,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    // Trasparenza overlay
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
                    val finalName = name.trim().ifBlank {
                        if (sourceType == SourceType.WMS && wmsLayers.isNotBlank()) wmsLayers
                        else context.getString(R.string.maps_custom_attr_default)
                    }
                    val entity = MapSourceEntity(
                        id = initial?.id ?: "custom_${UUID.randomUUID().toString().take(8)}",
                        name = finalName,
                        type = sourceType.name,
                        urlTemplate = urlTemplate.trim(),
                        attribution = attribution.trim().ifBlank { context.getString(R.string.maps_custom_attr_default) },
                        subdomains = subdomains.trim(),
                        minZoom = minZoom,
                        maxZoom = maxZoom,
                        isPreset = false,
                        wmsVersion = wmsVersion.paramValue,
                        wmsCrs = wmsCrs.code,
                        wmsLayers = wmsLayers.trim(),
                        wmsFormat = wmsFormat,
                        wmsTransparent = wmsTransparent
                    )
                    onSave(entity)
                },
                enabled = urlTemplate.isNotBlank() && (sourceType == SourceType.XYZ || wmsLayers.isNotBlank())
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}
