package com.example.ui

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.SentieroApp
import com.example.data.ActivityProfile
import com.example.data.BackupManager
import com.example.data.BoundingBox
import com.example.data.CacheTier
import com.example.data.CameraOrientationMode
import com.example.data.MapOrientationMode
import com.example.data.DownloadAreaProgress
import com.example.data.ExifPhotoReader
import com.example.data.GeoUtils
import com.example.data.GpxCodec
import com.example.data.L10n
import com.example.data.MapSourceEntity
import com.example.data.MeasuredPoint
import com.example.data.PhotoAddMode
import com.example.data.PhotoPinItem
import com.example.data.PhotoPlacementFilter
import com.example.data.RouteColorMode
import com.example.data.SavedVideoSession
import com.example.data.SourceCacheUsage
import com.example.data.TileMode
import com.example.data.TrackEntity
import com.example.data.TrackNoteEntity
import com.example.data.TrackPointEntity
import com.example.data.UserMapPreferences
import com.example.data.VideoExportConfig
import com.example.data.ViewpointCategory
import com.example.data.ViewpointEntity
import com.example.data.WmsCapabilitiesResult
import com.example.data.WmsLayerInfo
import com.example.data.WmsVersion
import com.example.gps.GpsLocationClient
import com.example.gps.LocationRecordingService
import com.example.gps.RecordingPhase
import com.example.gps.RecordingSnapshot
import com.example.video.ExportProgress
import com.example.video.ReliveFrameRenderer
import com.example.video.ReliveVideoExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AppTab(val label: String) {
    RECORD("Esplora"),
    TRACKS("Tracce"),
    VIDEO("Video"),
    MAPS("Mappe")
}

class SentieroViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SentieroApp
    private val db = app.database
    private val prefsStore = app.preferencesStore
    val tileEngine = app.tileEngine

    private val initialFastPrefs = prefsStore.readFastPrefsSnapshot()
    private val initialTab = prefsStore.readActiveTab()?.let { raw ->
        runCatching { AppTab.valueOf(raw) }.getOrNull()
    } ?: AppTab.RECORD

    private val _activeTab = MutableStateFlow(initialTab)
    val activeTab: StateFlow<AppTab> = _activeTab.asStateFlow()

    val prefs: StateFlow<UserMapPreferences> = prefsStore.prefsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, initialFastPrefs)

    private val _selectedProfile = MutableStateFlow(initialFastPrefs.activityProfile)
    val selectedProfile: StateFlow<ActivityProfile> = _selectedProfile.asStateFlow()
    private var hasLocalProfileSelection = false

    val mapSources: StateFlow<List<MapSourceEntity>> = db.mapSourceDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tracks: StateFlow<List<TrackEntity>> = db.trackDao().observeCompletedTracks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val viewpoints: StateFlow<List<ViewpointEntity>> = db.viewpointDao().observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recordingState: StateFlow<RecordingSnapshot> = LocationRecordingService.state

    val navState: StateFlow<com.example.nav.NavState> = com.example.nav.NavigationController.state

    private val _activeNotes = MutableStateFlow<List<TrackNoteEntity>>(emptyList())
    val activeNotes: StateFlow<List<TrackNoteEntity>> = _activeNotes.asStateFlow()
    private var observedNoteTrackId: Long? = null
    private var noteObserverJob: Job? = null

    val trackNotesCache: StateFlow<Map<Long, List<TrackNoteEntity>>> =
        db.trackNoteDao().observeAllNotes()
            .map { list -> list.groupBy { it.trackId } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val cacheUsage: StateFlow<List<SourceCacheUsage>> = combine(
        mapSources,
        db.tileCacheDao().observeUsageSummary()
    ) { sources, sums ->
        val bySource = sums.groupBy { it.sourceId }
        sources.map { src ->
            val list = bySource[src.id].orEmpty()
            val manual = list.find { it.tier == CacheTier.MANUAL.name }
            val auto = list.find { it.tier == CacheTier.AUTO.name }
            SourceCacheUsage(
                sourceId = src.id,
                sourceName = src.name,
                manualBytes = manual?.totalBytes ?: 0L,
                manualCount = manual?.tileCount ?: 0,
                autoBytes = auto?.totalBytes ?: 0L,
                autoCount = auto?.tileCount ?: 0
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Interactive map camera state (restored synchronously from fastPrefs, confirmed by DataStore)
    private val _cameraLat = MutableStateFlow(initialFastPrefs.lastMapLat)
    val cameraLat: StateFlow<Double> = _cameraLat.asStateFlow()

    private val _cameraLon = MutableStateFlow(initialFastPrefs.lastMapLon)
    val cameraLon: StateFlow<Double> = _cameraLon.asStateFlow()

    private val _cameraZoom = MutableStateFlow(initialFastPrefs.lastMapZoom)
    val cameraZoom: StateFlow<Float> = _cameraZoom.asStateFlow()

    private val _isFollowingGps = MutableStateFlow(!initialFastPrefs.hasSavedCamera)
    val isFollowingGps: StateFlow<Boolean> = _isFollowingGps.asStateFlow()

    private val _measuredPoint = MutableStateFlow<MeasuredPoint?>(null)
    val measuredPoint: StateFlow<MeasuredPoint?> = _measuredPoint.asStateFlow()

    private var cameraSaveJob: Job? = null
    private var isForegroundActive = false

    private val previewGpsClient = GpsLocationClient(app) { loc ->
        LocationRecordingService.updateForegroundPreviewFix(loc)
    }

    private val compassClient = com.example.gps.CompassSensorClient(app)
    val compassAzimuthDeg: StateFlow<Float> = compassClient.azimuthDeg

    // Download Area state
    private val _downloadProgress = MutableStateFlow(DownloadAreaProgress())
    val downloadProgress: StateFlow<DownloadAreaProgress> = _downloadProgress.asStateFlow()
    private var downloadJob: Job? = null

    // Track preview sparkline cache
    private val _trackPointsCache = MutableStateFlow<Map<Long, List<TrackPointEntity>>>(emptyMap())
    val trackPointsCache: StateFlow<Map<Long, List<TrackPointEntity>>> = _trackPointsCache.asStateFlow()

    // Video Editor state
    private val _selectedVideoTrack = MutableStateFlow<TrackEntity?>(null)
    val selectedVideoTrack: StateFlow<TrackEntity?> = _selectedVideoTrack.asStateFlow()

    private val _videoPoints = MutableStateFlow<List<TrackPointEntity>>(emptyList())
    val videoPoints: StateFlow<List<TrackPointEntity>> = _videoPoints.asStateFlow()

    private val _photoPins = MutableStateFlow<List<PhotoPinItem>>(emptyList())
    val photoPins: StateFlow<List<PhotoPinItem>> = _photoPins.asStateFlow()

    private val _photoFilter = MutableStateFlow(PhotoPlacementFilter.ALL)
    val photoFilter: StateFlow<PhotoPlacementFilter> = _photoFilter.asStateFlow()

    private val _photoAddMode = MutableStateFlow(PhotoAddMode.AUTO_EXIF)
    val photoAddMode: StateFlow<PhotoAddMode> = _photoAddMode.asStateFlow()

    private val _previewPhotoBitmaps = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val previewPhotoBitmaps: StateFlow<Map<String, Bitmap>> = _previewPhotoBitmaps.asStateFlow()

    private val _videoConfig = MutableStateFlow(VideoExportConfig())
    val videoConfig: StateFlow<VideoExportConfig> = _videoConfig.asStateFlow()

    private val _videoBaseSourceId = MutableStateFlow<String?>(null)
    val videoBaseSourceId: StateFlow<String?> = _videoBaseSourceId.asStateFlow()

    private val _videoOverlaySourceId = MutableStateFlow<String?>(null)
    val videoOverlaySourceId: StateFlow<String?> = _videoOverlaySourceId.asStateFlow()

    private val _previewBaseTiles = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val previewBaseTiles: StateFlow<Map<String, Bitmap>> = _previewBaseTiles.asStateFlow()

    private val _previewOverlayTiles = MutableStateFlow<Map<String, Bitmap>>(emptyMap())
    val previewOverlayTiles: StateFlow<Map<String, Bitmap>> = _previewOverlayTiles.asStateFlow()

    private val _exportProgress = MutableStateFlow(ExportProgress())
    val exportProgress: StateFlow<ExportProgress> = _exportProgress.asStateFlow()
    private var exportJob: Job? = null

    // Snackbar / feedback message
    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    // WMS Capabilities transient state
    private val _wmsCapabilitiesResult = MutableStateFlow<WmsCapabilitiesResult?>(null)
    val wmsCapabilitiesResult: StateFlow<WmsCapabilitiesResult?> = _wmsCapabilitiesResult.asStateFlow()
    private val _wmsLayers = MutableStateFlow<List<WmsLayerInfo>>(emptyList())
    val wmsLayers: StateFlow<List<WmsLayerInfo>> = _wmsLayers.asStateFlow()
    private val _wmsSuggestedUrl = MutableStateFlow<String?>(null)
    val wmsSuggestedUrl: StateFlow<String?> = _wmsSuggestedUrl.asStateFlow()
    private val _wmsLoading = MutableStateFlow(false)
    val wmsLoading: StateFlow<Boolean> = _wmsLoading.asStateFlow()
    private val _wmsError = MutableStateFlow<String?>(null)
    val wmsError: StateFlow<String?> = _wmsError.asStateFlow()

    // Backup & Restore state
    private val _backupBusy = MutableStateFlow(false)
    val backupBusy: StateFlow<Boolean> = _backupBusy.asStateFlow()
    private var autoBackupJob: Job? = null

    init {
        viewModelScope.launch {
            prefsStore.migrateDefaultBaseToOsm()
            if (db.tileCacheDao().getAllPathsForSource("opentopomap").isNotEmpty()) {
                tileEngine.clearSourceCache("opentopomap", tier = null)
            }
            val initialPrefs = prefsStore.prefsFlow.first()
            prefsStore.syncFastPrefsFrom(initialPrefs)
            if (!hasLocalProfileSelection) {
                _selectedProfile.value = initialPrefs.activityProfile
            }
            tileEngine.autoCacheLimitMb = initialPrefs.autoCacheLimitMb
            com.example.nav.NavigationController.init(
                app,
                initialPrefs.navAvoidRoads,
                initialPrefs.navVoiceEnabled,
                initialPrefs.navRoutingOptions
            )
            if (initialPrefs.hasSavedCamera) {
                _cameraLat.value = initialPrefs.lastMapLat
                _cameraLon.value = initialPrefs.lastMapLon
                _cameraZoom.value = initialPrefs.lastMapZoom
                _isFollowingGps.value = false
            } else {
                // First run: follow the very first real GPS fix automatically instead of Cortina
                _isFollowingGps.value = true
            }
            if (initialPrefs.warmGpsStandby &&
                hasLocationPermission() &&
                recordingState.value.phase == RecordingPhase.IDLE &&
                !recordingState.value.isWarmStandby
            ) {
                LocationRecordingService.startWarmStandby(app)
            }
            restoreVideoSessionIfPresent(initialPrefs)
            prefsStore.prefsFlow
                .map { it.copy(lastBackupMs = 0L) }
                .distinctUntilChanged()
                .drop(1)
                .collect { p ->
                    prefsStore.syncFastPrefsFrom(p)
                    tileEngine.autoCacheLimitMb = p.autoCacheLimitMb
                    if (!hasLocalProfileSelection) {
                        _selectedProfile.value = p.activityProfile
                    }
                    scheduleAutoBackup()
                }
        }

        viewModelScope.launch {
            tracks.collect { list ->
                val missing = list.filter { !_trackPointsCache.value.containsKey(it.id) }
                if (missing.isNotEmpty()) {
                    val map = _trackPointsCache.value.toMutableMap()
                    for (tr in missing) {
                        map[tr.id] = db.trackDao().getPointsForTrack(tr.id)
                    }
                    _trackPointsCache.value = map
                }
            }
        }

        // Follow live GPS fixes when locked + observe active track notes + handle finished recordings
        viewModelScope.launch {
            recordingState.collect { snap ->
                if (snap.hasGpsLock && snap.lastLat != null && snap.lastLon != null && _isFollowingGps.value) {
                    val targetZoom = if (_cameraZoom.value < 13.5f) 15.0f else _cameraZoom.value
                    _cameraLat.value = snap.lastLat
                    _cameraLon.value = snap.lastLon
                    _cameraZoom.value = targetZoom
                    saveCameraDebounced(snap.lastLat, snap.lastLon, targetZoom)
                }

                if (snap.activeTrackId != observedNoteTrackId) {
                    observedNoteTrackId = snap.activeTrackId
                    noteObserverJob?.cancel()
                    val activeId = snap.activeTrackId
                    if (activeId != null) {
                        noteObserverJob = viewModelScope.launch {
                            db.trackNoteDao().observeNotesForTrack(activeId).collect { notes ->
                                _activeNotes.value = notes
                            }
                        }
                    } else {
                        _activeNotes.value = emptyList()
                    }
                }
                val savedId = snap.savedTrackIdEvent
                if (savedId != null) {
                    LocationRecordingService.clearSavedEvent()
                    _toastMessage.value = app.getString(R.string.msg_track_saved)
                    openTrackInVideo(savedId)
                }
            }
        }
    }

    override fun onCleared() {
        previewGpsClient.release()
        compassClient.stop()
        super.onCleared()
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun onForegroundResume() {
        isForegroundActive = true
        LocationRecordingService.setUiVisible(true)
        if (!hasLocationPermission()) {
            LocationRecordingService.setForegroundSearching(false)
            updateForegroundSensors()
            return
        }
        val snap = recordingState.value
        if (prefs.value.warmGpsStandby && snap.phase == RecordingPhase.IDLE && !snap.isWarmStandby) {
            LocationRecordingService.startWarmStandby(app)
        }
        updateForegroundSensors()
    }

    fun onForegroundPause() {
        isForegroundActive = false
        LocationRecordingService.setUiVisible(false)
        previewGpsClient.stop()
        compassClient.stop()
        LocationRecordingService.setForegroundSearching(false)
        prefsStore.saveActiveTab(_activeTab.value.name)
        persistVideoSessionNow()
        val lat = _cameraLat.value
        val lon = _cameraLon.value
        val zoom = _cameraZoom.value
        app.applicationScope.launch { prefsStore.saveLastCamera(lat, lon, zoom) }
    }

    private fun updateForegroundSensors() {
        val onMapTab = isForegroundActive && _activeTab.value == AppTab.RECORD
        if (onMapTab && prefs.value.mapOrientationMode == MapOrientationMode.COMPASS_UP) {
            compassClient.start()
        } else {
            compassClient.stop()
        }

        val snap = recordingState.value
        if (!onMapTab || !hasLocationPermission()) {
            previewGpsClient.stop()
            if (!isForegroundActive) {
                LocationRecordingService.setForegroundSearching(false)
            }
            return
        }

        if (snap.phase == RecordingPhase.IDLE && !snap.isWarmStandby) {
            LocationRecordingService.setForegroundSearching(true)
            val previewInterval = if (navState.value.isActive) 2500L else 5000L
            previewGpsClient.startContinuous(previewInterval)
        } else {
            previewGpsClient.stop()
        }
    }

    fun refreshForegroundGps(showToastIfDenied: Boolean = false) {
        if (!hasLocationPermission()) {
            if (showToastIfDenied) {
                _toastMessage.value = app.getString(R.string.msg_perm_location)
            }
            return
        }
        val snap = recordingState.value
        if (snap.phase == RecordingPhase.IDLE && !snap.isWarmStandby) {
            LocationRecordingService.setForegroundSearching(true)
            val previewInterval = if (navState.value.isActive) 2500L else 5000L
            previewGpsClient.startContinuous(previewInterval)
        } else {
            previewGpsClient.fetchImmediateFix()
        }
    }

    fun setWarmGpsStandby(enabled: Boolean) {
        viewModelScope.launch {
            prefsStore.setWarmGpsStandby(enabled)
            if (enabled) {
                if (hasLocationPermission()) {
                    previewGpsClient.stop()
                    LocationRecordingService.startWarmStandby(app)
                    _toastMessage.value = app.getString(R.string.msg_warm_on)
                } else {
                    _toastMessage.value = app.getString(R.string.msg_perm_location)
                }
            } else {
                LocationRecordingService.stopWarmStandby(app)
                if (isForegroundActive && _activeTab.value == AppTab.RECORD && hasLocationPermission() && recordingState.value.phase == RecordingPhase.IDLE) {
                    LocationRecordingService.setForegroundSearching(true)
                    val previewInterval = if (navState.value.isActive) 2500L else 5000L
                    previewGpsClient.startContinuous(previewInterval)
                }
                _toastMessage.value = app.getString(R.string.msg_warm_off)
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _activeTab.value = tab
        prefsStore.saveActiveTab(tab.name)
        updateForegroundSensors()
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showMessage(msg: String) {
        _toastMessage.value = msg
    }

    /** Called by map touch pan/zoom gestures: updates viewport AND auto-detaches GPS lock (MyTrail-style) */
    fun onUserPanMap(lat: Double, lon: Double, zoom: Float) {
        val clampedZoom = zoom.coerceIn(3f, 18f)
        _cameraLat.value = lat
        _cameraLon.value = lon
        _cameraZoom.value = clampedZoom
        if (_isFollowingGps.value) {
            _isFollowingGps.value = false
        }
        saveCameraDebounced(lat, lon, clampedZoom)
    }

    fun adjustCameraZoom(delta: Float) {
        val nextZoom = (_cameraZoom.value + delta).coerceIn(3f, 18f)
        _cameraZoom.value = nextZoom
        saveCameraDebounced(_cameraLat.value, _cameraLon.value, nextZoom)
    }

    /** MyTrail-style toggle: centers & locks on GPS if detached, or detaches if currently locked */
    fun toggleFollowGps() {
        if (_isFollowingGps.value) {
            _isFollowingGps.value = false
            _toastMessage.value = app.getString(R.string.msg_follow_off)
            return
        }
        val snap = recordingState.value
        _isFollowingGps.value = true
        if (snap.lastLat != null && snap.lastLon != null) {
            val z = if (_cameraZoom.value < 14f) 15.2f else _cameraZoom.value
            _cameraLat.value = snap.lastLat
            _cameraLon.value = snap.lastLon
            _cameraZoom.value = z
            saveCameraDebounced(snap.lastLat, snap.lastLon, z)
            _toastMessage.value = app.getString(R.string.msg_follow_on)
        } else {
            refreshForegroundGps(showToastIfDenied = true)
            _toastMessage.value = app.getString(R.string.msg_no_gps)
        }
    }

    private fun saveCameraDebounced(lat: Double, lon: Double, zoom: Float) {
        cameraSaveJob?.cancel()
        cameraSaveJob = app.applicationScope.launch {
            delay(350L)
            prefsStore.saveLastCamera(lat, lon, zoom)
        }
    }

    // --- Straight-line (beeline) distance & Viewpoints ---
    fun setMeasuredPoint(point: MeasuredPoint?) {
        _measuredPoint.value = point
    }

    // --- Lightweight Online OSM Navigation + Offline TTS Voice ---
    fun searchPlaces(query: String) {
        com.example.nav.NavigationController.init(
            app,
            prefs.value.navAvoidRoads,
            prefs.value.navVoiceEnabled,
            prefs.value.navRoutingOptions
        )
        val snap = recordingState.value
        com.example.nav.NavigationController.searchPlaces(
            query = query,
            biasLat = snap.lastLat ?: _cameraLat.value,
            biasLon = snap.lastLon ?: _cameraLon.value
        )
    }

    fun clearPlaceSearch() {
        com.example.nav.NavigationController.clearSearch()
    }

    fun toggleNavAvoidRoads(avoid: Boolean? = null) {
        val next = avoid ?: !prefs.value.navAvoidRoads
        val updatedOptions = prefs.value.navRoutingOptions.withAvoidRoadsPreset(_selectedProfile.value, next)
        com.example.nav.NavigationController.setAvoidRoads(next)
        com.example.nav.NavigationController.setRoutingOptions(updatedOptions)
        recalculateIfRoutingActive()
        viewModelScope.launch {
            prefsStore.setNavAvoidRoads(next)
            prefsStore.setNavRoutingOptions(updatedOptions)
        }
    }

    fun updateNavRoutingOptions(options: com.example.nav.ValhallaRoutingOptions) {
        val sanitized = options.sanitized()
        com.example.nav.NavigationController.setRoutingOptions(sanitized)
        recalculateIfRoutingActive()
        viewModelScope.launch { prefsStore.setNavRoutingOptions(sanitized) }
    }

    fun resetNavRoutingOptions(profile: ActivityProfile) {
        val reset = prefs.value.navRoutingOptions.resetProfile(profile)
        updateNavRoutingOptions(reset)
    }

    private fun recalculateIfRoutingActive() {
        val snap = recordingState.value
        val nSnap = navState.value
        if (nSnap.isPlanning && nSnap.plannerWaypoints.size >= 2) {
            com.example.nav.NavigationController.recalculatePlannedRoute(_selectedProfile.value)
        } else if (nSnap.isActive && nSnap.route != null && !nSnap.hasArrived && !nSnap.route.isFollowTrack) {
            com.example.nav.NavigationController.onProfileChanged(_selectedProfile.value, snap.lastLat, snap.lastLon)
        }
    }

    fun toggleNavVoice(enabled: Boolean? = null) {
        val next = enabled ?: !prefs.value.navVoiceEnabled
        com.example.nav.NavigationController.setVoiceEnabled(next)
        viewModelScope.launch { prefsStore.setNavVoiceEnabled(next) }
    }

    fun repeatNavInstruction() {
        com.example.nav.NavigationController.repeatCurrentInstruction()
    }

    fun startNavigationTo(destLat: Double, destLon: Double, destLabel: String) {
        val snap = recordingState.value
        val startLat = snap.lastLat ?: _cameraLat.value
        val startLon = snap.lastLon ?: _cameraLon.value
        if (snap.lastLat == null || snap.lastLon == null) {
            _toastMessage.value = app.getString(R.string.nav_using_map_center)
        }
        val profile = _selectedProfile.value
        val avoidRoads = prefs.value.navAvoidRoads
        val voiceEnabled = prefs.value.navVoiceEnabled
        _isFollowingGps.value = true
        val startHeading = if (snap.lastSpeedMs >= 1.5f) snap.bearingDeg else null
        com.example.nav.NavigationController.startNavigation(
            context = app,
            startLat = startLat,
            startLon = startLon,
            destLat = destLat,
            destLon = destLon,
            destLabel = destLabel.ifBlank { app.getString(R.string.nav_dest_fallback) },
            profile = profile,
            avoidRoads = avoidRoads,
            voiceEnabled = voiceEnabled,
            startHeadingDeg = startHeading,
            onReady = {
                if (hasLocationPermission() &&
                    recordingState.value.phase == RecordingPhase.IDLE &&
                    !recordingState.value.isWarmStandby
                ) {
                    LocationRecordingService.startWarmStandby(app)
                }
            }
        )
    }

    fun stopNavigation() {
        com.example.nav.NavigationController.stopNavigation()
        if (!prefs.value.warmGpsStandby &&
            recordingState.value.phase == RecordingPhase.IDLE &&
            recordingState.value.isWarmStandby
        ) {
            LocationRecordingService.stopWarmStandby(app)
        }
    }

    // --- OsmAnd-style "Evita strada" roadblock points ---
    fun addAvoidPoint(lat: Double, lon: Double) {
        val snap = recordingState.value
        com.example.nav.NavigationController.addAvoidPoint(
            lat = lat,
            lon = lon,
            currentGpsLat = snap.lastLat,
            currentGpsLon = snap.lastLon,
            profile = _selectedProfile.value
        )
        _toastMessage.value = app.getString(R.string.nav_avoid_point_added)
    }

    fun removeAvoidPoint(index: Int) {
        val snap = recordingState.value
        com.example.nav.NavigationController.removeAvoidPoint(
            index = index,
            currentGpsLat = snap.lastLat,
            currentGpsLon = snap.lastLon,
            profile = _selectedProfile.value
        )
        _toastMessage.value = app.getString(R.string.nav_avoid_point_removed)
    }

    fun clearAvoidPoints() {
        val snap = recordingState.value
        com.example.nav.NavigationController.clearAvoidPoints(
            currentGpsLat = snap.lastLat,
            currentGpsLon = snap.lastLon,
            profile = _selectedProfile.value
        )
    }

    fun previewNavigationTo(destLat: Double, destLon: Double, destLabel: String) {
        val snap = recordingState.value
        val startLat = snap.lastLat ?: _cameraLat.value
        val startLon = snap.lastLon ?: _cameraLon.value
        if (snap.lastLat == null || snap.lastLon == null) {
            _toastMessage.value = app.getString(R.string.nav_using_map_center)
        }
        val startWp = com.example.nav.PlannerWaypoint(
            lat = startLat,
            lon = startLon,
            label = app.getString(R.string.planner_start_label)
        )
        val destWp = com.example.nav.PlannerWaypoint(
            lat = destLat,
            lon = destLon,
            label = destLabel.ifBlank { app.getString(R.string.nav_dest_fallback) }
        )
        com.example.nav.NavigationController.openRoutePreview(
            start = startWp,
            destination = destWp,
            profile = _selectedProfile.value
        )
    }

    fun handleIncomingGeoLink(uri: Uri) {
        val raw = uri.toString()
        _activeTab.value = AppTab.RECORD
        viewModelScope.launch {
            val resolvedUrl = if (com.example.nav.GeoLinkParser.isShortMapLink(raw)) {
                _toastMessage.value = app.getString(R.string.msg_geo_link_searching)
                withContext(Dispatchers.IO) {
                    runCatching { com.example.data.RemoteGpxFetcher.resolvePublicRedirectUrl(raw) }
                }.getOrNull() ?: run {
                    _toastMessage.value = app.getString(R.string.msg_geo_link_invalid)
                    return@launch
                }
            } else {
                raw
            }

            when (val target = com.example.nav.GeoLinkParser.parse(resolvedUrl)) {
                is com.example.nav.ParsedGeoTarget.Coordinates -> {
                    val label = target.label.ifBlank { app.getString(R.string.nav_dest_fallback) }
                    openPreviewAndFocusDestination(target.lat, target.lon, label)
                    _toastMessage.value = app.getString(R.string.msg_geo_link_loaded, label)
                }
                is com.example.nav.ParsedGeoTarget.SearchQuery -> {
                    _toastMessage.value = app.getString(R.string.msg_geo_link_searching)
                    val snap = recordingState.value
                    val biasLat = snap.lastLat ?: _cameraLat.value
                    val biasLon = snap.lastLon ?: _cameraLon.value
                    val searchRes = withContext(Dispatchers.IO) {
                        com.example.nav.OsmRoutingClient().searchPlaces(
                            query = target.query,
                            biasLat = biasLat,
                            biasLon = biasLon,
                            context = app
                        )
                    }
                    val first = searchRes.getOrNull()?.firstOrNull()
                    if (first != null) {
                        val label = first.name.ifBlank { target.query }
                        openPreviewAndFocusDestination(first.lat, first.lon, label)
                        _toastMessage.value = app.getString(R.string.msg_geo_link_loaded, label)
                    } else {
                        _toastMessage.value = app.getString(R.string.msg_geo_link_not_found, target.query)
                    }
                }
                null -> {
                    _toastMessage.value = app.getString(R.string.msg_geo_link_invalid)
                }
            }
        }
    }

    private fun openPreviewAndFocusDestination(lat: Double, lon: Double, label: String) {
        val snap = recordingState.value
        val gpsLat = snap.lastLat
        val gpsLon = snap.lastLon
        previewNavigationTo(lat, lon, label)
        // Show destination pin clearly on map (avoid overriding start point when no GPS lock)
        _isFollowingGps.value = false
        if (gpsLat == null || gpsLon == null) {
            _cameraLat.value = lat
            _cameraLon.value = lon
            _cameraZoom.value = maxOf(_cameraZoom.value, 14.5f)
        } else {
            _cameraLat.value = (gpsLat + lat) / 2.0
            _cameraLon.value = (gpsLon + lon) / 2.0
        }
    }

    // --- Multi-waypoint Route Planner ("calcolo a tavolino") ---
    fun startRoutePlanner(useCurrentGpsAsStart: Boolean = false) {
        val snap = recordingState.value
        val start = if (useCurrentGpsAsStart && snap.lastLat != null && snap.lastLon != null) {
            com.example.nav.PlannerWaypoint(snap.lastLat, snap.lastLon, app.getString(R.string.planner_start_label))
        } else null
        com.example.nav.NavigationController.startPlanner(start)
    }

    fun stopRoutePlanner() {
        com.example.nav.NavigationController.stopPlanner()
    }

    fun addPlannerWaypoint(lat: Double, lon: Double, label: String = "") {
        com.example.nav.NavigationController.addPlannerWaypoint(lat, lon, label, _selectedProfile.value)
    }

    fun undoPlannerWaypoint() {
        com.example.nav.NavigationController.undoPlannerWaypoint(_selectedProfile.value)
    }

    fun selectPlannerWaypoint(index: Int?) {
        com.example.nav.NavigationController.selectPlannerWaypoint(index)
    }

    fun movePlannerWaypoint(index: Int, delta: Int) {
        com.example.nav.NavigationController.movePlannerWaypoint(index, delta, _selectedProfile.value)
    }

    fun removePlannerWaypoint(index: Int) {
        com.example.nav.NavigationController.removePlannerWaypoint(index, _selectedProfile.value)
    }

    fun togglePlannerLegDirect(legIndex: Int) {
        com.example.nav.NavigationController.togglePlannerLegDirect(legIndex, _selectedProfile.value)
    }

    fun togglePlannerDirectMode() {
        com.example.nav.NavigationController.togglePlannerDirectMode()
    }

    fun clearPlannerWaypoints() {
        com.example.nav.NavigationController.clearPlannerWaypoints()
    }

    fun launchPlannedRoute() {
        com.example.nav.NavigationController.activatePlannedRoute {
            if (hasLocationPermission() &&
                recordingState.value.phase == RecordingPhase.IDLE &&
                !recordingState.value.isWarmStandby
            ) {
                LocationRecordingService.startWarmStandby(app)
            }
        }
        _isFollowingGps.value = true
    }

    fun savePlannedRouteAsGpx(customTitle: String? = null) {
        val planned = navState.value.plannedRoute ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val dateStr = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(now))
            val title = customTitle?.takeIf { it.isNotBlank() }
                ?: app.getString(R.string.planner_default_title, dateStr)
            val id = db.trackDao().insertTrack(
                TrackEntity(
                    title = title,
                    activityProfile = planned.profile.displayName,
                    startedAtMs = now,
                    endedAtMs = now + (planned.totalDurationSec * 1000.0).toLong(),
                    durationMs = (planned.totalDurationSec * 1000.0).toLong(),
                    distanceMeters = planned.totalDistanceM,
                    elevationGainM = 0.0,
                    elevationLossM = 0.0,
                    maxAltitudeM = 0.0,
                    maxSpeedKmh = 0.0,
                    pointCount = planned.points.size,
                    segmentCount = 1,
                    gpxFilePath = "",
                    isRecording = false
                )
            )
            val pts = planned.points.mapIndexed { idx, p ->
                TrackPointEntity(
                    trackId = id,
                    segmentIndex = 0,
                    lat = p.lat,
                    lon = p.lon,
                    ele = 0.0,
                    timeMs = now + idx * 1000L,
                    speedMs = 0f,
                    accuracyM = 0f
                )
            }
            db.trackDao().insertPoints(pts)
            val gpxDir = File(app.filesDir, "gpx").apply { mkdirs() }
            val fileName = "cairn_plan_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))}.gpx"
            val gpxFile = File(gpxDir, fileName)
            val xml = GpxCodec.buildGpxXml(title, planned.profile.displayName, pts)
            gpxFile.writeText(xml, Charsets.UTF_8)
            val inserted = db.trackDao().getTrackById(id)
            if (inserted != null) {
                db.trackDao().updateTrack(inserted.copy(gpxFilePath = gpxFile.absolutePath))
            }
            BackupManager.mirrorTrackGpxToDocuments(app, title, now, xml)
            scheduleAutoBackup()
            _toastMessage.value = app.getString(R.string.planner_saved_gpx, GeoUtils.formatDistance(planned.totalDistanceM))
        }
    }

    // --- GPX "Segui traccia" (reverse, nearest-point join, optional OSM approach) ---
    fun followTrackOffline(
        track: TrackEntity,
        reverse: Boolean = false,
        startFromNearest: Boolean = false,
        navigateToStart: Boolean = false
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val pts = _trackPointsCache.value[track.id] ?: db.trackDao().getPointsForTrack(track.id)
            if (pts.size < 2) {
                _toastMessage.value = app.getString(R.string.msg_gpx_error, "traccia vuota")
                return@launch
            }
            val snap = recordingState.value
            val profile = _selectedProfile.value
            val ordered = if (reverse) pts.reversed() else pts
            val targetPt = if (startFromNearest && snap.lastLat != null && snap.lastLon != null) {
                ordered.minByOrNull { GeoUtils.haversineMeters(snap.lastLat, snap.lastLon, it.lat, it.lon) } ?: ordered.first()
            } else {
                ordered.first()
            }
            val ok = com.example.nav.NavigationController.startFollowTrack(
                context = app,
                title = track.title,
                profile = profile,
                points = pts,
                voiceEnabled = prefs.value.navVoiceEnabled,
                reverse = reverse,
                startFromNearest = startFromNearest,
                navigateToStart = navigateToStart,
                currentGpsLat = snap.lastLat,
                currentGpsLon = snap.lastLon,
                onReady = {
                    if (hasLocationPermission() &&
                        recordingState.value.phase == RecordingPhase.IDLE &&
                        !recordingState.value.isWarmStandby
                    ) {
                        LocationRecordingService.startWarmStandby(app)
                    }
                },
                onApproachFallback = {
                    _toastMessage.value = app.getString(R.string.follow_approach_fallback)
                }
            )
            if (ok) {
                withContext(Dispatchers.Main) {
                    _activeTab.value = AppTab.RECORD
                    if (navigateToStart && snap.lastLat != null && snap.lastLon != null) {
                        _isFollowingGps.value = true
                        _cameraLat.value = snap.lastLat
                        _cameraLon.value = snap.lastLon
                        _cameraZoom.value = maxOf(_cameraZoom.value, 14.5f)
                    } else {
                        _isFollowingGps.value = false
                        _cameraLat.value = targetPt.lat
                        _cameraLon.value = targetPt.lon
                        _cameraZoom.value = maxOf(_cameraZoom.value, 14.2f)
                    }
                }
                _toastMessage.value = app.getString(R.string.nav_follow_started, track.title)
            }
        }
    }

    fun reverseActiveFollowTrack() {
        val snap = recordingState.value
        val ok = com.example.nav.NavigationController.reverseActiveFollowTrack(
            currentGpsLat = snap.lastLat,
            currentGpsLon = snap.lastLon
        )
        if (ok) {
            _toastMessage.value = app.getString(R.string.follow_reversed_toast)
        }
    }

    fun saveViewpoint(
        existingId: Long? = null,
        name: String,
        note: String,
        category: ViewpointCategory,
        lat: Double,
        lon: Double,
        ele: Double = 0.0
    ) {
        val cleanName = name.trim().ifBlank { app.getString(L10n.viewpointCategoryRes(category)) }
        viewModelScope.launch(Dispatchers.IO) {
            val entity = ViewpointEntity(
                id = existingId ?: 0L,
                name = cleanName,
                note = note.trim(),
                category = category.name,
                lat = lat,
                lon = lon,
                ele = ele,
                createdAtMs = System.currentTimeMillis()
            )
            if (existingId != null && existingId > 0L) {
                db.viewpointDao().update(entity)
            } else {
                db.viewpointDao().insert(entity)
            }
            _toastMessage.value = app.getString(R.string.msg_vp_saved)
            scheduleAutoBackup()
        }
    }

    fun deleteViewpoint(id: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.viewpointDao().deleteById(id)
            _toastMessage.value = app.getString(R.string.msg_vp_deleted)
            scheduleAutoBackup()
        }
    }

    fun focusViewpoint(vp: ViewpointEntity) {
        _isFollowingGps.value = false
        val targetZoom = maxOf(_cameraZoom.value, 15.2f)
        _cameraLat.value = vp.lat
        _cameraLon.value = vp.lon
        _cameraZoom.value = targetZoom
        saveCameraDebounced(vp.lat, vp.lon, targetZoom)
    }

    fun setBaseSource(id: String) {
        app.applicationScope.launch {
            prefsStore.setBaseSourceId(id)
        }
        if (id == "thunderforest_outdoors" && !com.example.maps.LocalTileEngine.hasThunderforestApiKey()) {
            _toastMessage.value = app.getString(R.string.msg_thunderforest_key_missing)
        }
    }

    fun setOverlaySource(id: String) {
        app.applicationScope.launch {
            prefsStore.setOverlaySourceId(id)
        }
        if (id == "thunderforest_outdoors" && !com.example.maps.LocalTileEngine.hasThunderforestApiKey()) {
            _toastMessage.value = app.getString(R.string.msg_thunderforest_key_missing)
        }
    }

    fun setOverlayOpacity(opacity: Float) {
        app.applicationScope.launch { prefsStore.setOverlayOpacity(opacity) }
    }

    fun toggleTileMode() {
        val next = if (prefs.value.tileMode == TileMode.AUTO) TileMode.OFFLINE_ONLY else TileMode.AUTO
        app.applicationScope.launch {
            prefsStore.setTileMode(next)
        }
        _toastMessage.value = if (next == TileMode.OFFLINE_ONLY) {
            app.getString(R.string.msg_offline_on)
        } else {
            app.getString(R.string.msg_auto_on)
        }
    }

    fun toggleRecordCameraMode() {
        val next = when (prefs.value.mapOrientationMode) {
            MapOrientationMode.NORTH_UP -> MapOrientationMode.COURSE_UP
            MapOrientationMode.COURSE_UP -> MapOrientationMode.COMPASS_UP
            MapOrientationMode.COMPASS_UP -> MapOrientationMode.POV_3D
            MapOrientationMode.POV_3D -> MapOrientationMode.NORTH_UP
        }
        setMapOrientationMode(next)
    }

    fun setMapOrientationMode(mode: MapOrientationMode) {
        if (mode == MapOrientationMode.COMPASS_UP && !compassClient.isAvailable) {
            _toastMessage.value = app.getString(R.string.orient_compass_unavailable)
            return
        }
        if (mode == MapOrientationMode.COMPASS_UP && isForegroundActive && _activeTab.value == AppTab.RECORD) {
            compassClient.start()
        } else {
            compassClient.stop()
        }
        app.applicationScope.launch {
            prefsStore.setMapOrientationMode(mode)
        }
        val msgRes = when (mode) {
            MapOrientationMode.NORTH_UP -> R.string.orient_north_up
            MapOrientationMode.COURSE_UP -> R.string.orient_course_up
            MapOrientationMode.COMPASS_UP -> R.string.orient_compass_up
            MapOrientationMode.POV_3D -> R.string.orient_pov_3d
        }
        _toastMessage.value = app.getString(msgRes)
    }

    fun toggleGhostTracks() {
        val next = !prefs.value.showGhostTracks
        app.applicationScope.launch {
            prefsStore.setShowGhostTracks(next)
        }
        _toastMessage.value = if (next) app.getString(R.string.msg_ghost_on) else app.getString(R.string.msg_ghost_off)
    }

    fun setRouteColorMode(mode: RouteColorMode) {
        app.applicationScope.launch { prefsStore.setRouteColorMode(mode) }
    }

    fun dismissReturnAlert() {
        LocationRecordingService.dismissReturnAlert()
    }

    fun saveFieldNote(noteText: String, photoUri: Uri?) {
        val cleanText = noteText.trim()
        if (cleanText.isEmpty() && photoUri == null) {
            _toastMessage.value = app.getString(R.string.msg_note_empty)
            return
        }
        val activeTrackId = recordingState.value.activeTrackId
        if (activeTrackId == null) {
            _toastMessage.value = app.getString(R.string.msg_note_need_rec)
            return
        }
        val snap = recordingState.value
        val noteLat = snap.lastLat ?: _cameraLat.value
        val noteLon = snap.lastLon ?: _cameraLon.value
        val noteEle = snap.currentAltitudeM
        val now = System.currentTimeMillis()
        val persistedPhotoUri = photoUri?.let { uri ->
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            uri.toString()
        }
        val isFromCameraCapture = photoUri?.toString()?.contains("field_photos") == true
        viewModelScope.launch(Dispatchers.IO) {
            var copiedToCamera = false
            val savedPath = if (persistedPhotoUri != null) {
                runCatching {
                    val notesDir = File(app.filesDir, "field_notes").apply { mkdirs() }
                    val dst = File(notesDir, "note_${now}.jpg")
                    app.contentResolver.openInputStream(photoUri)?.use { input ->
                        dst.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (dst.exists() && dst.length() > 0L) {
                        if (isFromCameraCapture) {
                            copiedToCamera = savePhotoToCameraGallery(dst, now)
                        }
                        Uri.fromFile(dst).toString()
                    } else {
                        persistedPhotoUri
                    }
                }.getOrDefault(persistedPhotoUri)
            } else null
            db.trackNoteDao().insertNote(
                TrackNoteEntity(
                    trackId = activeTrackId,
                    lat = noteLat,
                    lon = noteLon,
                    ele = noteEle,
                    timeMs = now,
                    noteText = cleanText,
                    photoUriString = savedPath
                )
            )
            _toastMessage.value = when {
                savedPath != null && copiedToCamera -> app.getString(R.string.msg_note_photo_saved_gallery)
                savedPath != null -> app.getString(R.string.msg_note_photo_saved)
                else -> app.getString(R.string.msg_note_saved)
            }
        }
    }

    fun deleteFieldNote(noteId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.trackNoteDao().deleteNote(noteId)
            _toastMessage.value = app.getString(R.string.msg_note_deleted)
        }
    }

    /**
     * Copies a captured JPEG (preserving original EXIF bytes) into the device's default
     * DCIM/Camera folder using zero-permission MediaStore on Android 10+.
     */
    private fun savePhotoToCameraGallery(sourceFile: File, timeMs: Long): Boolean {
        val fileName = "IMG_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(timeMs))}.jpg"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = app.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
                put(MediaStore.Images.Media.DATE_TAKEN, timeMs)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
            val ok = runCatching {
                resolver.openOutputStream(itemUri)?.use { out ->
                    sourceFile.inputStream().use { input -> input.copyTo(out) }
                } ?: error("Cannot open MediaStore output stream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
            }.isSuccess
            if (!ok) {
                runCatching { resolver.delete(itemUri, null, null) }
            }
            ok
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                val cameraDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                    "Camera"
                ).apply { mkdirs() }
                val dst = File(cameraDir, fileName)
                sourceFile.copyTo(dst, overwrite = true)
                dst.exists() && dst.length() > 0L
            }.getOrDefault(false)
        }
    }

    fun setAutoCacheLimitMb(mb: Int) {
        tileEngine.autoCacheLimitMb = mb
        app.applicationScope.launch { prefsStore.setAutoCacheLimitMb(mb) }
    }

    fun setActivityProfile(profile: ActivityProfile, customInterval: Int? = null, customMinDist: Int? = null) {
        hasLocalProfileSelection = true
        _selectedProfile.value = profile
        val snap = recordingState.value
        com.example.nav.NavigationController.onProfileChanged(profile, snap.lastLat, snap.lastLon)
        val interval = customInterval ?: profile.defaultIntervalSec
        val minDist = customMinDist ?: profile.defaultMinDistanceM
        app.applicationScope.launch {
            prefsStore.setActivityProfile(profile)
            if (profile == ActivityProfile.CUSTOM) {
                prefsStore.setCustomGpsParams(interval, minDist)
            }
            LocationRecordingService.updateProfile(app, profile, interval, minDist)
        }
    }

    fun startRecording() {
        previewGpsClient.stop()
        val p = prefs.value
        val activeProf = _selectedProfile.value
        val interval = if (activeProf == ActivityProfile.CUSTOM) p.customIntervalSec else activeProf.defaultIntervalSec
        val minDist = if (activeProf == ActivityProfile.CUSTOM) p.customMinDistanceM else activeProf.defaultMinDistanceM
        LocationRecordingService.start(app, activeProf, interval, minDist)
    }

    fun pauseRecording() = LocationRecordingService.pause(app)
    fun resumeRecording() = LocationRecordingService.resume(app)
    fun stopRecording(customTitle: String? = null) = LocationRecordingService.stop(app, customTitle)
    fun discardRecording() {
        LocationRecordingService.discard(app)
        _toastMessage.value = app.getString(R.string.msg_track_discarded)
    }

    // --- Offline Area & Route Corridor Download ---
    fun startAreaDownload(bbox: BoundingBox, minZoom: Int, maxZoom: Int, source: MapSourceEntity) {
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            runCatching {
                tileEngine.downloadAreaToManual(source, bbox, minZoom, maxZoom) { progress ->
                    _downloadProgress.value = progress
                }
            }
        }
    }

    fun startCorridorDownload(
        points: List<Pair<Double, Double>>,
        bufferMeters: Double,
        minZoom: Int,
        maxZoom: Int,
        source: MapSourceEntity
    ) {
        if (points.isEmpty()) return
        downloadJob?.cancel()
        downloadJob = viewModelScope.launch {
            runCatching {
                tileEngine.downloadCorridorToManual(source, points, bufferMeters, minZoom, maxZoom) { progress ->
                    _downloadProgress.value = progress
                }
            }
        }
    }

    fun cancelAreaDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    fun dismissDownloadProgress() {
        _downloadProgress.value = DownloadAreaProgress()
    }

    // --- Custom Map / WMS Sources ---
    fun saveMapSource(source: MapSourceEntity) {
        viewModelScope.launch {
            db.mapSourceDao().upsert(source)
            _toastMessage.value = app.getString(R.string.msg_source_saved, source.name)
            scheduleAutoBackup()
        }
    }

    fun deleteCustomSource(id: String) {
        viewModelScope.launch {
            tileEngine.clearSourceCache(id, tier = null)
            db.mapSourceDao().deleteCustom(id)
            if (prefs.value.baseSourceId == id) prefsStore.setBaseSourceId("osm_standard")
            if (prefs.value.overlaySourceId == id) prefsStore.setOverlaySourceId("esri_imagery")
            _toastMessage.value = app.getString(R.string.msg_source_removed)
            scheduleAutoBackup()
        }
    }

    fun fetchWmsCapabilities(url: String, version: WmsVersion) {
        if (url.isBlank()) return
        viewModelScope.launch {
            _wmsLoading.value = true
            _wmsError.value = null
            _wmsLayers.value = emptyList()
            _wmsSuggestedUrl.value = null
            _wmsCapabilitiesResult.value = null
            val result = tileEngine.fetchWmsCapabilities(url, version)
            _wmsLoading.value = false
            result.onSuccess { caps ->
                _wmsCapabilitiesResult.value = caps
                _wmsLayers.value = caps.layers
                _wmsSuggestedUrl.value = caps.suggestedGetMapUrl
                if (caps.layers.isEmpty()) {
                    _wmsError.value = app.getString(R.string.msg_wms_empty)
                }
            }.onFailure { err ->
                _wmsError.value = app.getString(R.string.msg_wms_error, err.localizedMessage ?: "")
            }
        }
    }

    fun clearWmsCapabilitiesState() {
        _wmsCapabilitiesResult.value = null
        _wmsLayers.value = emptyList()
        _wmsSuggestedUrl.value = null
        _wmsError.value = null
        _wmsLoading.value = false
    }

    fun clearCacheForSource(sourceId: String, tier: CacheTier?) {
        viewModelScope.launch {
            tileEngine.clearSourceCache(sourceId, tier)
            _toastMessage.value = app.getString(R.string.msg_cache_cleared)
        }
    }

    fun clearAllAutoCache() {
        viewModelScope.launch {
            tileEngine.clearAllAutoCache()
            _toastMessage.value = app.getString(R.string.msg_auto_cache_cleared)
        }
    }

    fun clearAllMapCache() {
        viewModelScope.launch {
            tileEngine.clearAllMapCache()
            _toastMessage.value = app.getString(R.string.msg_all_cache_cleared)
        }
    }

    // --- Uninstall-Proof Local Backup & Sync ---
    private fun scheduleAutoBackup() {
        autoBackupJob?.cancel()
        autoBackupJob = viewModelScope.launch {
            delay(1800L)
            BackupManager.autoMirrorSnapshot(app, db, prefsStore)
        }
    }

    fun exportBackupToUri(targetUri: Uri) {
        viewModelScope.launch {
            _backupBusy.value = true
            val res = BackupManager.exportToUri(app, db, prefsStore, targetUri)
            _backupBusy.value = false
            res.onSuccess { count ->
                _toastMessage.value = app.getString(R.string.msg_backup_exported, count)
            }.onFailure { err ->
                _toastMessage.value = app.getString(R.string.msg_backup_error, err.localizedMessage ?: "")
            }
        }
    }

    private suspend fun applyRestoredState(restoredSettings: Boolean) {
        val restoredPrefs = prefsStore.prefsFlow.first()
        prefsStore.syncFastPrefsFrom(restoredPrefs)
        if (restoredSettings) {
            tileEngine.autoCacheLimitMb = restoredPrefs.autoCacheLimitMb
            _selectedProfile.value = restoredPrefs.activityProfile
            com.example.nav.NavigationController.init(
                app,
                restoredPrefs.navAvoidRoads,
                restoredPrefs.navVoiceEnabled,
                restoredPrefs.navRoutingOptions
            )
            if (restoredPrefs.hasSavedCamera) {
                _cameraLat.value = restoredPrefs.lastMapLat
                _cameraLon.value = restoredPrefs.lastMapLon
                _cameraZoom.value = restoredPrefs.lastMapZoom
                _isFollowingGps.value = false
            }
            restoreVideoSessionIfPresent(restoredPrefs)
        }
    }

    fun importBackupFromUri(sourceUri: Uri, restoreSettings: Boolean = true) {
        viewModelScope.launch {
            _backupBusy.value = true
            val res = BackupManager.restoreFromFileUri(app, db, prefsStore, sourceUri, restoreSettings)
            res.getOrNull()?.let { sum ->
                applyRestoredState(sum.restoredSettings)
            }
            _backupBusy.value = false
            res.onSuccess { sum ->
                _toastMessage.value = app.getString(
                    R.string.msg_backup_restored,
                    sum.restoredTracks,
                    sum.restoredViewpoints,
                    sum.restoredMapSources
                )
            }.onFailure { err ->
                _toastMessage.value = app.getString(R.string.msg_backup_error, err.localizedMessage ?: "")
            }
        }
    }

    fun linkAndSyncBackupFolder(treeUri: Uri) {
        viewModelScope.launch {
            _backupBusy.value = true
            runCatching {
                app.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            prefsStore.setBackupTreeUri(treeUri.toString())

            val hasExistingLocalData = withContext(Dispatchers.IO) {
                db.trackDao().getCompletedTracks().isNotEmpty() || db.viewpointDao().getAll().isNotEmpty()
            }
            val restoreRes = BackupManager.restoreFromTreeUri(
                context = app,
                db = db,
                prefsStore = prefsStore,
                treeUri = treeUri,
                restoreSettings = !hasExistingLocalData
            )
            val restored = restoreRes.getOrNull()
            if (restored != null) {
                applyRestoredState(restored.restoredSettings)
            }
            BackupManager.syncToTreeUri(app, db, prefsStore, treeUri)
            _backupBusy.value = false

            if (restored != null && (restored.restoredTracks > 0 || restored.restoredViewpoints > 0 || restored.restoredMapSources > 0 || restored.restoredSettings)) {
                _toastMessage.value = app.getString(
                    R.string.msg_backup_restored,
                    restored.restoredTracks,
                    restored.restoredViewpoints,
                    restored.restoredMapSources
                )
            } else {
                _toastMessage.value = app.getString(R.string.msg_backup_folder_linked)
            }
        }
    }

    fun syncLinkedBackupFolderNow() {
        val uriStr = prefs.value.backupTreeUri ?: return
        viewModelScope.launch {
            _backupBusy.value = true
            val res = BackupManager.syncToTreeUri(app, db, prefsStore, Uri.parse(uriStr))
            _backupBusy.value = false
            res.onSuccess { count ->
                _toastMessage.value = app.getString(R.string.msg_backup_exported, count)
            }.onFailure { err ->
                _toastMessage.value = app.getString(R.string.msg_backup_error, err.localizedMessage ?: "")
            }
        }
    }

    fun restoreFromLinkedBackupFolder() {
        val uriStr = prefs.value.backupTreeUri ?: return
        viewModelScope.launch {
            _backupBusy.value = true
            val res = BackupManager.restoreFromTreeUri(app, db, prefsStore, Uri.parse(uriStr), restoreSettings = true)
            res.getOrNull()?.let { sum ->
                applyRestoredState(sum.restoredSettings)
            }
            _backupBusy.value = false
            res.onSuccess { sum ->
                _toastMessage.value = app.getString(
                    R.string.msg_backup_restored,
                    sum.restoredTracks,
                    sum.restoredViewpoints,
                    sum.restoredMapSources
                )
            }.onFailure { err ->
                _toastMessage.value = app.getString(R.string.msg_backup_error, err.localizedMessage ?: "")
            }
        }
    }

    fun unlinkBackupFolder() {
        viewModelScope.launch {
            prefsStore.setBackupTreeUri(null)
            _toastMessage.value = app.getString(R.string.msg_backup_folder_unlinked)
        }
    }

    // --- Tracks & GPX ---
    fun importGpxUri(uri: Uri, switchToTracksTab: Boolean = false) {
        val isRemote = com.example.data.RemoteGpxFetcher.isRemoteScheme(uri.scheme)
        if (isRemote) {
            _toastMessage.value = app.getString(R.string.msg_gpx_downloading)
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val (title, rawPts) = if (isRemote) {
                        val (bytes, fallbackTitle) = com.example.data.RemoteGpxFetcher.fetchGpxBytes(
                            rawUrl = uri.toString(),
                            defaultTitle = "Traccia importata"
                        )
                        bytes.inputStream().use { GpxCodec.parseGpx(it, fallbackTitle) }
                    } else {
                        val stream = app.contentResolver.openInputStream(uri)
                            ?: error("Impossibile leggere il file")
                        stream.use { GpxCodec.parseGpx(it, "Traccia importata") }
                    }
                    if (rawPts.size < 2) error("Il file GPX non contiene abbastanza punti")
                    val stats = GeoUtils.computeStats(rawPts)
                    val gpxDir = File(app.filesDir, "gpx").apply { mkdirs() }
                    val file = File(gpxDir, "imported_${System.currentTimeMillis()}.gpx")
                    val gpxXml = GpxCodec.buildGpxXml(title, "Importata GPX", rawPts)
                    file.writeText(gpxXml, Charsets.UTF_8)
                    val startedAt = rawPts.first().timeMs

                    val trackId = db.trackDao().insertTrack(
                        TrackEntity(
                            title = title,
                            activityProfile = "Importata GPX",
                            startedAtMs = startedAt,
                            endedAtMs = rawPts.last().timeMs,
                            durationMs = stats.durationMs,
                            distanceMeters = stats.distanceMeters,
                            elevationGainM = stats.elevationGainM,
                            elevationLossM = stats.elevationLossM,
                            maxAltitudeM = stats.maxAltitudeM,
                            maxSpeedKmh = stats.maxSpeedKmh,
                            pointCount = rawPts.size,
                            segmentCount = rawPts.map { it.segmentIndex }.distinct().size,
                            gpxFilePath = file.absolutePath
                        )
                    )
                    db.trackDao().insertPoints(rawPts.map { it.copy(trackId = trackId) })
                    BackupManager.mirrorTrackGpxToDocuments(app, title, startedAt, gpxXml)
                    trackId
                }
            }
            result.onSuccess {
                if (switchToTracksTab) {
                    _activeTab.value = AppTab.TRACKS
                }
                _toastMessage.value = app.getString(R.string.msg_gpx_imported)
                scheduleAutoBackup()
            }.onFailure { err ->
                _toastMessage.value = app.getString(R.string.msg_gpx_error, err.localizedMessage ?: "")
            }
        }
    }

    fun renameTrack(trackId: Long, newTitle: String) {
        val trimmed = newTitle.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                val tr = db.trackDao().getTrackById(trackId) ?: return@withContext
                val pts = db.trackDao().getPointsForTrack(trackId)
                val xml = if (pts.isNotEmpty()) GpxCodec.buildGpxXml(trimmed, tr.activityProfile, pts) else null
                if (xml != null && tr.gpxFilePath.isNotBlank()) {
                    runCatching { File(tr.gpxFilePath).writeText(xml, Charsets.UTF_8) }
                }
                val updated = tr.copy(title = trimmed)
                db.trackDao().updateTrack(updated)
                if (xml != null) {
                    BackupManager.mirrorTrackGpxToDocuments(app, trimmed, tr.startedAtMs, xml)
                }
                if (_selectedVideoTrack.value?.id == trackId) {
                    _selectedVideoTrack.value = updated
                }
            }
            _toastMessage.value = app.getString(R.string.msg_track_renamed)
            scheduleAutoBackup()
        }
    }

    fun deleteTrack(trackId: Long) {
        viewModelScope.launch {
            val tr = db.trackDao().getTrackById(trackId)
            tr?.gpxFilePath?.takeIf { it.isNotBlank() }?.let { File(it).delete() }
            db.trackDao().deleteTrack(trackId)
            _trackPointsCache.value = _trackPointsCache.value - trackId
            if (_selectedVideoTrack.value?.id == trackId) {
                _selectedVideoTrack.value = null
                _videoPoints.value = emptyList()
                _photoPins.value = emptyList()
                _exportProgress.value = ExportProgress()
                prefsStore.clearVideoSession()
            }
            _toastMessage.value = app.getString(R.string.msg_track_deleted)
            scheduleAutoBackup()
        }
    }

    fun shareTrackGpx(track: TrackEntity, trimMeters: Float = 0f) {
        viewModelScope.launch {
            var tooShortNotice = false
            val file = withContext(Dispatchers.IO) {
                val rawPts = db.trackDao().getPointsForTrack(track.id)
                if (trimMeters > 1f && rawPts.size >= 4) {
                    val trimmed = GeoUtils.slicePrivacyTrim(rawPts, trimMeters)
                    if (trimmed.size < rawPts.size) {
                        val shareDir = File(app.cacheDir, "share").apply { mkdirs() }
                        val f = File(
                            shareDir,
                            "cairn_priv_${trimMeters.toInt()}m_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(track.startedAtMs))}.gpx"
                        )
                        f.writeText(GpxCodec.buildGpxXml(track.title, track.activityProfile, trimmed), Charsets.UTF_8)
                        return@withContext f
                    } else {
                        tooShortNotice = true
                    }
                }
                val existing = File(track.gpxFilePath)
                if (existing.exists() && existing.length() > 0L) existing else {
                    val dir = File(app.filesDir, "gpx").apply { mkdirs() }
                    val f = File(dir, "cairn_${SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(track.startedAtMs))}.gpx")
                    f.writeText(GpxCodec.buildGpxXml(track.title, track.activityProfile, rawPts), Charsets.UTF_8)
                    f
                }
            }
            if (tooShortNotice) {
                _toastMessage.value = app.getString(R.string.msg_share_gpx_too_short, trimMeters.toInt())
            }
            runCatching {
                val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/gpx+xml"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, track.title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val chooser = Intent.createChooser(intent, app.getString(R.string.action_share)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(chooser)
            }.onFailure {
                _toastMessage.value = app.getString(R.string.msg_share_gpx_err)
            }
        }
    }

    // --- Video Editor & Relive Exporter ---
    private fun persistVideoSessionNow() {
        val tr = _selectedVideoTrack.value ?: return
        val exp = _exportProgress.value
        val validExportPath = exp.outputFilePath?.takeIf { File(it).exists() }
        prefsStore.saveVideoSession(
            SavedVideoSession(
                trackId = tr.id,
                baseSourceId = _videoBaseSourceId.value,
                overlaySourceId = _videoOverlaySourceId.value,
                config = _videoConfig.value,
                photoPins = _photoPins.value,
                photoFilter = _photoFilter.value,
                photoAddMode = _photoAddMode.value,
                exportFilePath = validExportPath,
                exportGalleryUri = if (validExportPath != null) exp.outputGalleryUri else null
            )
        )
    }

    private suspend fun restoreVideoSessionIfPresent(initialPrefs: UserMapPreferences) {
        if (_selectedVideoTrack.value != null) return
        val saved = prefsStore.readVideoSession() ?: return
        val track = db.trackDao().getTrackById(saved.trackId)
        val pts = if (track != null) db.trackDao().getPointsForTrack(saved.trackId) else emptyList()
        if (track == null || pts.size < 2) {
            prefsStore.clearVideoSession()
            return
        }
        // Only apply if user did not manually open another track while loading
        if (_selectedVideoTrack.value != null) return
        _selectedVideoTrack.value = track
        _videoPoints.value = pts
        _videoConfig.value = saved.config
        _videoBaseSourceId.value = saved.baseSourceId ?: initialPrefs.baseSourceId
        _videoOverlaySourceId.value = saved.overlaySourceId ?: initialPrefs.overlaySourceId
        _photoFilter.value = saved.photoFilter
        _photoAddMode.value = saved.photoAddMode
        _photoPins.value = saved.photoPins
        val exportFile = saved.exportFilePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        _exportProgress.value = if (exportFile != null) {
            ExportProgress(
                isExporting = false,
                phaseLabel = "Video MP4 pronto!",
                fraction = 1f,
                outputFilePath = exportFile.absolutePath,
                outputGalleryUri = saved.exportGalleryUri
            )
        } else {
            ExportProgress()
        }
        val bmpMap = mutableMapOf<String, Bitmap>()
        withContext(Dispatchers.IO) {
            for (pin in saved.photoPins) {
                if (pin.uriString.isNotBlank()) {
                    ReliveVideoExporter.decodeSampledBitmap(app, Uri.parse(pin.uriString), 520)?.let {
                        bmpMap[pin.id] = it
                    }
                }
            }
        }
        _previewPhotoBitmaps.value = bmpMap
        preloadPreviewTiles()
    }

    fun openTrackInVideo(trackId: Long) {
        viewModelScope.launch {
            val track = db.trackDao().getTrackById(trackId) ?: return@launch
            val pts = db.trackDao().getPointsForTrack(trackId)
            val fieldNotes = db.trackNoteDao().getNotesForTrack(trackId)
            _selectedVideoTrack.value = track
            _videoPoints.value = pts
            _exportProgress.value = ExportProgress()

            if (_videoBaseSourceId.value == null) _videoBaseSourceId.value = prefs.value.baseSourceId
            if (_videoOverlaySourceId.value == null) _videoOverlaySourceId.value = prefs.value.overlaySourceId
            val p = prefs.value
            val recommendedBase = (18 + (track.distanceMeters / 1000.0 * 1.4).toInt()).coerceIn(20, 60)
            val initSpeed = _videoConfig.value.playbackSpeed.coerceIn(0.25f, 4.0f)
            val initDur = (recommendedBase / initSpeed).toInt().coerceIn(10, 120)
            _videoConfig.value = _videoConfig.value.copy(
                staticOverlayOpacity = p.overlayOpacity,
                routeColorMode = p.routeColorMode,
                baseDurationSeconds = recommendedBase,
                playbackSpeed = initSpeed,
                durationSeconds = initDur
            )

            // Convert quick field notes/photos recorded along this track into Video Editor pins
            val trackCumDist = if (pts.size >= 2) GeoUtils.cumulativeDistances(pts) else DoubleArray(0)
            val notePins = fieldNotes.map { note ->
                val progress = if (pts.size >= 2) {
                    val bestIdx = pts.indices.minByOrNull { i ->
                        GeoUtils.haversineMeters(pts[i].lat, pts[i].lon, note.lat, note.lon)
                    } ?: 0
                    GeoUtils.distanceProgressForIndex(bestIdx, trackCumDist, pts.size).coerceIn(0.03f, 0.96f)
                } else 0.5f
                val hasPhoto = !note.photoUriString.isNullOrBlank()
                PhotoPinItem(
                    id = "note_${note.id}",
                    uriString = note.photoUriString.orEmpty(),
                    fileName = note.noteText.ifBlank { if (hasPhoto) "Foto campo" else "Nota campo" },
                    lat = note.lat,
                    lon = note.lon,
                    timestampMs = note.timeMs,
                    matchSource = if (hasPhoto) "Foto campo" else "Nota campo",
                    progress = progress,
                    hasExifGps = false,
                    hasExifTime = false,
                    noteText = note.noteText.ifBlank { null }
                )
            }.sortedBy { it.progress }

            _photoPins.value = notePins
            val bmpMap = mutableMapOf<String, Bitmap>()
            withContext(Dispatchers.IO) {
                for (pin in notePins) {
                    if (pin.uriString.isNotBlank()) {
                        ReliveVideoExporter.decodeSampledBitmap(app, Uri.parse(pin.uriString), 520)?.let {
                            bmpMap[pin.id] = it
                        }
                    }
                }
            }
            _previewPhotoBitmaps.value = bmpMap

            _activeTab.value = AppTab.VIDEO
            prefsStore.saveActiveTab(AppTab.VIDEO.name)
            persistVideoSessionNow()
            preloadPreviewTiles()
        }
    }

    fun selectVideoBaseSource(id: String) {
        _videoBaseSourceId.value = id
        persistVideoSessionNow()
        if (id == "thunderforest_outdoors" && !com.example.maps.LocalTileEngine.hasThunderforestApiKey()) {
            _toastMessage.value = app.getString(R.string.msg_thunderforest_key_missing)
        }
        preloadPreviewTiles()
    }

    fun selectVideoOverlaySource(id: String) {
        _videoOverlaySourceId.value = id
        persistVideoSessionNow()
        preloadPreviewTiles()
    }

    fun updateVideoConfig(transform: (VideoExportConfig) -> VideoExportConfig) {
        _videoConfig.value = transform(_videoConfig.value)
        persistVideoSessionNow()
    }

    fun setVideoPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 4.0f)
        val cfg = _videoConfig.value
        val newDuration = (cfg.baseDurationSeconds / clamped).toInt().coerceIn(10, 120)
        _videoConfig.value = cfg.copy(playbackSpeed = clamped, durationSeconds = newDuration)
        persistVideoSessionNow()
    }

    fun setVideoDurationSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(10, 120)
        val cfg = _videoConfig.value
        val newSpeed = (cfg.baseDurationSeconds.toFloat() / clamped.toFloat()).coerceIn(0.25f, 4.0f)
        _videoConfig.value = cfg.copy(durationSeconds = clamped, playbackSpeed = newSpeed)
        persistVideoSessionNow()
    }

    private var previewTilesJob: Job? = null

    fun preloadPreviewTiles() {
        val cfg = _videoConfig.value
        val pts = GeoUtils.slicePrivacyTrim(_videoPoints.value, cfg.trimMeters)
        val bbox = GeoUtils.computeBoundingBox(pts) ?: return
        val allowNet = prefs.value.tileMode == TileMode.AUTO
        val fmtW = cfg.format.width
        val fmtH = cfg.format.height
        val isPov = cfg.cameraMode == CameraOrientationMode.POV
        val ovTilt = if (isPov) 28f else 24f
        val ovPivotY = if (fmtW == fmtH || fmtW > fmtH) 0.545f else 0.525f
        val ovZoom = ReliveFrameRenderer.computeOverviewFitZoom(
            bbox = bbox,
            points = pts,
            viewW = fmtW,
            viewH = fmtH,
            scale = 1f,
            overviewTiltDeg = ovTilt,
            overviewPivotY = ovPivotY
        )
        val extentBoost = ((13.5f - ovZoom) * 0.30f).coerceIn(0f, 1.65f)
        val followZoomBoost = (if (isPov) 0.62f else 0.50f) + extentBoost
        val clampedZoomOff = cfg.mapZoomOffset.coerceIn(
            VideoExportConfig.MIN_MAP_ZOOM_OFFSET,
            VideoExportConfig.MAX_MAP_ZOOM_OFFSET
        )
        val z = (ovZoom + followZoomBoost + clampedZoomOff).toInt().coerceIn(5, 16)
        val desiredBaseId = _videoBaseSourceId.value ?: prefs.value.baseSourceId
        val aspect = fmtW.toFloat() / fmtH.toFloat().coerceAtLeast(1f)

        previewTilesJob?.cancel()
        previewTilesJob = viewModelScope.launch {
            val sources = mapSources.value.ifEmpty {
                withContext(Dispatchers.IO) { db.mapSourceDao().getAll() }
            }
            val base = sources.find { it.id == desiredBaseId } ?: sources.firstOrNull() ?: return@launch
            _previewBaseTiles.value = tileEngine.preloadTrackTiles(
                source = base,
                bbox = bbox,
                zoom = z,
                allowNetwork = allowNet,
                trackPoints = pts,
                overviewZoom = ovZoom,
                viewportAspect = aspect
            ) { _, _ -> }
            _previewOverlayTiles.value = emptyMap()
        }
    }

    fun setPhotoFilter(filter: PhotoPlacementFilter) {
        _photoFilter.value = filter
        persistVideoSessionNow()
    }

    fun setPhotoAddMode(mode: PhotoAddMode) {
        _photoAddMode.value = mode
        persistVideoSessionNow()
    }

    fun addPhotosFromPicker(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val pts = GeoUtils.slicePrivacyTrim(_videoPoints.value, _videoConfig.value.trimMeters)
            val preferManual = _photoAddMode.value == PhotoAddMode.MANUAL
            val newPins = withContext(Dispatchers.IO) {
                uris.mapIndexed { idx, uri ->
                    ExifPhotoReader.readPhotoPin(app, uri, pts, idx, uris.size, preferManual = preferManual)
                }
            }
            val merged = (_photoPins.value + newPins).sortedBy { it.progress }
            _photoPins.value = merged
            persistVideoSessionNow()

            val bmpMap = _previewPhotoBitmaps.value.toMutableMap()
            withContext(Dispatchers.IO) {
                for (pin in newPins) {
                    ReliveVideoExporter.decodeSampledBitmap(app, Uri.parse(pin.uriString), 520)?.let {
                        bmpMap[pin.id] = it
                    }
                }
            }
            _previewPhotoBitmaps.value = bmpMap
            val exifMatched = newPins.count { it.matchSource.startsWith("EXIF") }
            val manualCount = newPins.size - exifMatched
            _toastMessage.value = when {
                preferManual -> app.getString(R.string.msg_photos_manual, newPins.size)
                manualCount > 0 && exifMatched > 0 -> app.getString(R.string.msg_photos_mixed, exifMatched, manualCount)
                manualCount > 0 -> app.getString(R.string.msg_photos_no_exif, newPins.size)
                else -> app.getString(R.string.msg_photos_exif, newPins.size)
            }
        }
    }

    fun updatePhotoPinProgress(id: String, progress: Float) {
        _photoPins.value = _photoPins.value.map {
            if (it.id == id) it.copy(progress = progress.coerceIn(0.03f, 0.96f), matchSource = "Manuale") else it
        }
        persistVideoSessionNow()
    }

    fun nudgePhotoPin(id: String, delta: Float) {
        _photoPins.value = _photoPins.value.map {
            if (it.id == id) it.copy(progress = (it.progress + delta).coerceIn(0.03f, 0.96f), matchSource = "Manuale") else it
        }
        persistVideoSessionNow()
    }

    fun pinPhotoToPeak(id: String) {
        val pts = GeoUtils.slicePrivacyTrim(_videoPoints.value, _videoConfig.value.trimMeters)
        if (pts.size < 2) return
        val stats = GeoUtils.computeStats(pts)
        val peakP = if (stats.peakIndex >= 0) {
            (stats.peakIndex.toFloat() / pts.lastIndex.toFloat()).coerceIn(0.04f, 0.96f)
        } else 0.5f
        updatePhotoPinProgress(id, peakP)
        _toastMessage.value = app.getString(R.string.msg_photo_peak, stats.maxAltitudeM.toInt())
    }

    fun reapplyExifToPhoto(id: String) {
        val pts = GeoUtils.slicePrivacyTrim(_videoPoints.value, _videoConfig.value.trimMeters)
        val pins = _photoPins.value
        val idx = pins.indexOfFirst { it.id == id }
        if (idx < 0) return
        val updated = ExifPhotoReader.reapplyExif(pins[idx], pts, idx, pins.size)
        _photoPins.value = pins.toMutableList().apply { set(idx, updated) }
        persistVideoSessionNow()
        _toastMessage.value = app.getString(R.string.msg_photo_reapplied, updated.matchSource)
    }

    fun removePhotoPin(id: String) {
        _photoPins.value = _photoPins.value.filterNot { it.id == id }
        _previewPhotoBitmaps.value = _previewPhotoBitmaps.value - id
        persistVideoSessionNow()
    }

    fun movePhotoPin(index: Int, delta: Int) {
        val list = _photoPins.value.toMutableList()
        val target = index + delta
        if (index !in list.indices || target !in list.indices) return
        val a = list[index]
        val b = list[target]
        list[index] = b.copy(progress = a.progress)
        list[target] = a.copy(progress = b.progress)
        _photoPins.value = list
        persistVideoSessionNow()
    }

    fun exportReliveVideo() {
        val track = _selectedVideoTrack.value ?: return
        val desiredBaseId = _videoBaseSourceId.value ?: prefs.value.baseSourceId
        val desiredOverlayId = _videoOverlaySourceId.value ?: prefs.value.overlaySourceId

        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            val sources = mapSources.value.ifEmpty {
                withContext(Dispatchers.IO) { db.mapSourceDao().getAll() }
            }
            val base = sources.find { it.id == desiredBaseId } ?: sources.firstOrNull() ?: return@launch
            val overlay = sources.find { it.id == desiredOverlayId }
            ReliveVideoExporter.exportMp4(
                context = app,
                tileEngine = tileEngine,
                baseSource = base,
                overlaySource = overlay,
                tileMode = prefs.value.tileMode,
                title = track.title,
                activityProfile = L10n.activityLabel(app, track.activityProfile),
                rawPoints = _videoPoints.value,
                photoPins = _photoPins.value,
                config = _videoConfig.value,
                onProgress = { progress ->
                    _exportProgress.value = progress
                    if (!progress.isExporting && progress.outputFilePath != null) {
                        persistVideoSessionNow()
                    }
                }
            )
        }
    }

    fun cancelVideoExport() {
        exportJob?.cancel()
        _exportProgress.value = ExportProgress()
        persistVideoSessionNow()
    }

    fun shareExportedVideo(filePath: String) {
        runCatching {
            val file = File(filePath)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "video/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, app.getString(R.string.action_share)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(chooser)
        }.onFailure {
            _toastMessage.value = app.getString(R.string.msg_share_video_err)
        }
    }
}
