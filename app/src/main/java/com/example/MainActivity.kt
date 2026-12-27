package com.example

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.core.content.IntentCompat
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.flow.MutableStateFlow
import com.example.data.L10n
import com.example.ui.AppTab
import com.example.ui.CairnIcons
import com.example.ui.MapSourcesScreen
import com.example.ui.RecordMapScreen
import com.example.ui.SentieroViewModel
import com.example.ui.TracksScreen
import com.example.ui.VideoEditorScreen
import com.example.ui.theme.AlpineOrange
import com.example.ui.theme.SentieroTheme
import com.example.ui.theme.SlatePineSurface

class MainActivity : ComponentActivity() {
    private val pendingGpxUri = MutableStateFlow<Uri?>(null)
    private val pendingGeoUri = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            routeIncomingIntent(intent)
        }
        enableEdgeToEdge()
        setContent {
            SentieroTheme(darkTheme = true) {
                val incomingUri by pendingGpxUri.collectAsStateWithLifecycle()
                val incomingGeo by pendingGeoUri.collectAsStateWithLifecycle()
                SentieroRoot(
                    incomingGpxUri = incomingUri,
                    onIncomingGpxConsumed = { pendingGpxUri.value = null },
                    incomingGeoUri = incomingGeo,
                    onIncomingGeoConsumed = { pendingGeoUri.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        routeIncomingIntent(intent)
    }

    private fun routeIncomingIntent(intent: Intent?) {
        val uri = extractIncomingUri(intent) ?: return
        if (intent?.action == Intent.ACTION_VIEW &&
            com.example.nav.GeoLinkParser.isGeoOrMapLink(uri.toString())
        ) {
            pendingGeoUri.value = uri
        } else {
            pendingGpxUri.value = uri
        }
    }

    private fun extractIncomingUri(intent: Intent?): Uri? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
    }
}

@Composable
private fun SentieroRoot(
    incomingGpxUri: Uri? = null,
    onIncomingGpxConsumed: () -> Unit = {},
    incomingGeoUri: Uri? = null,
    onIncomingGeoConsumed: () -> Unit = {},
    viewModel: SentieroViewModel = viewModel()
) {
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    LaunchedEffect(incomingGpxUri) {
        val uri = incomingGpxUri ?: return@LaunchedEffect
        onIncomingGpxConsumed()
        viewModel.importGpxUri(uri, switchToTracksTab = true)
    }

    LaunchedEffect(incomingGeoUri) {
        val uri = incomingGeoUri ?: return@LaunchedEffect
        onIncomingGeoConsumed()
        viewModel.handleIncomingGeoLink(uri)
    }

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onForegroundResume()
                Lifecycle.Event.ON_PAUSE -> viewModel.onForegroundPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onForegroundPause()
        }
    }

    LaunchedEffect(toast) {
        val msg = toast ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearToast()
    }

    // Back button returns to Registra home tab from secondary tabs
    BackHandler(enabled = activeTab != AppTab.RECORD) {
        viewModel.selectTab(AppTab.RECORD)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    Surface(
                        color = SlatePineSurface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.navigationBarsPadding()) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f), thickness = 0.5.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AppTab.entries.forEach { tab ->
                                    val selected = activeTab == tab
                                    val tint = if (selected) AlpineOrange else MaterialTheme.colorScheme.onSurfaceVariant
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight()
                                            .clickable { viewModel.selectTab(tab) }
                                            .testTag("nav_${tab.name.lowercase()}"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (selected) AlpineOrange.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                                                .padding(horizontal = 14.dp, vertical = 3.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = tabIcon(tab, selected),
                                                contentDescription = stringResource(L10n.tabLabelRes(tab)),
                                                tint = tint,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Text(
                                            text = stringResource(L10n.tabLabelRes(tab)),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = tint,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            if (useRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = SlatePineSurface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = stringResource(L10n.tabLabelRes(tab))
                                    )
                                },
                                label = { Text(stringResource(L10n.tabLabelRes(tab))) }
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(bottom = innerPadding.calculateBottomPadding())
                    ) {
                        ActiveTabContent(activeTab, viewModel, PaddingValues(top = innerPadding.calculateTopPadding()))
                    }
                }
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(bottom = innerPadding.calculateBottomPadding())
                ) {
                    ActiveTabContent(activeTab, viewModel, PaddingValues(top = innerPadding.calculateTopPadding()))
                }
            }
        }
    }
}

@Composable
private fun ActiveTabContent(
    tab: AppTab,
    viewModel: SentieroViewModel,
    topPadding: PaddingValues
) {
    when (tab) {
        AppTab.RECORD -> RecordMapScreen(viewModel, topPadding)
        AppTab.TRACKS -> TracksScreen(viewModel, topPadding)
        AppTab.VIDEO -> VideoEditorScreen(viewModel, topPadding)
        AppTab.MAPS -> MapSourcesScreen(viewModel, topPadding)
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.RECORD -> if (selected) CairnIcons.FilledMyLocation else CairnIcons.MyLocation
    AppTab.TRACKS -> if (selected) CairnIcons.FilledRoute else CairnIcons.Route
    AppTab.VIDEO -> if (selected) CairnIcons.FilledMovieCreation else CairnIcons.MovieCreation
    AppTab.MAPS -> if (selected) CairnIcons.FilledLayers else CairnIcons.Layers
}
