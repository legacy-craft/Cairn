package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SentieroTheme(darkTheme = true) {
                SentieroRoot()
            }
        }
    }
}

@Composable
private fun SentieroRoot(viewModel: SentieroViewModel = viewModel()) {
    val activeTab by viewModel.activeTab.collectAsStateWithLifecycle()
    val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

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
                    NavigationBar(containerColor = SlatePineSurface) {
                        AppTab.entries.forEach { tab ->
                            val selected = activeTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = stringResource(L10n.tabLabelRes(tab))
                                    )
                                },
                                label = { Text(stringResource(L10n.tabLabelRes(tab)), style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = AlpineOrange,
                                    selectedTextColor = AlpineOrange,
                                    indicatorColor = AlpineOrange.copy(alpha = 0.16f)
                                ),
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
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
