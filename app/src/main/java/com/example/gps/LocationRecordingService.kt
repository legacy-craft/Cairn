package com.example.gps

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.SentieroApp
import com.example.data.ActivityProfile
import com.example.data.GeoUtils
import com.example.data.GpxCodec
import com.example.data.TrackEntity
import com.example.data.TrackPointEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class RecordingPhase {
    IDLE,
    RECORDING,
    PAUSED
}

data class RecordingSnapshot(
    val phase: RecordingPhase = RecordingPhase.IDLE,
    val isWarmStandby: Boolean = false,
    val isSearchingGps: Boolean = false,
    val activeTrackId: Long? = null,
    val trackTitle: String = "",
    val activityProfile: ActivityProfile = ActivityProfile.HIKE,
    val intervalSec: Int = 3,
    val minDistanceM: Int = 6,
    val segmentIndex: Int = 0,
    val points: List<TrackPointEntity> = emptyList(),
    val elapsedMs: Long = 0L,
    val distanceMeters: Double = 0.0,
    val currentAltitudeM: Double = 0.0,
    val elevationGainM: Double = 0.0,
    val currentSpeedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val lastLat: Double? = null,
    val lastLon: Double? = null,
    val lastAccuracyM: Float = 0f,
    val lastFixTimeMs: Long = 0L,
    val bearingDeg: Float = 0f,
    val lastSpeedMs: Float = 0f,
    val hasGpsLock: Boolean = false,
    val returnToStartAlert: Boolean = false,
    val distanceFromStartM: Double = 0.0,
    val savedTrackIdEvent: Long? = null
)

class LocationRecordingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var gpsClient: GpsLocationClient? = null

    private var currentTrackId: Long? = null
    private var currentSegmentIndex = 0
    private var activeSegmentStartMs = 0L
    private var accumulatedActiveMs = 0L
    private var recordingStartedWallMs = 0L
    private var lastSavedEleRef: Double? = null
    private var lastPoint: TrackPointEntity? = null
    private val inMemoryPoints = mutableListOf<TrackPointEntity>()

    private var startLat: Double? = null
    private var startLon: Double? = null
    private var maxDistFromStartM = 0.0
    private var nearStartStationarySinceMs: Long? = null
    private var keepWarmAfterStop = false

    private var currentProfile = ActivityProfile.HIKE
    private var currentIntervalSec = 3
    private var currentMinDistanceM = 6

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        ensureNotificationChannel()
        gpsClient = GpsLocationClient(this) { loc -> onLocationUpdate(loc) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_WARM_STANDBY -> {
                keepWarmAfterStop = true
                if (_state.value.phase == RecordingPhase.IDLE) {
                    startWarmStandby()
                }
            }
            ACTION_STOP_WARM_STANDBY -> {
                keepWarmAfterStop = false
                if (_state.value.phase == RecordingPhase.IDLE) {
                    stopWarmStandby()
                }
            }
            ACTION_START -> {
                val profileName = intent.getStringExtra(EXTRA_PROFILE) ?: ActivityProfile.HIKE.name
                currentProfile = ActivityProfile.fromStored(profileName)
                currentIntervalSec = intent.getIntExtra(EXTRA_INTERVAL_SEC, currentProfile.defaultIntervalSec).coerceIn(1, 30)
                currentMinDistanceM = intent.getIntExtra(EXTRA_MIN_DIST_M, currentProfile.defaultMinDistanceM).coerceIn(1, 50)
                startRecordingSession()
            }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopAndSaveRecording(intent.getStringExtra(EXTRA_TRACK_TITLE))
            ACTION_DISCARD -> discardRecording()
            ACTION_UPDATE_PROFILE -> {
                val profileName = intent.getStringExtra(EXTRA_PROFILE) ?: currentProfile.name
                currentProfile = ActivityProfile.fromStored(profileName)
                currentIntervalSec = intent.getIntExtra(EXTRA_INTERVAL_SEC, currentProfile.defaultIntervalSec).coerceIn(1, 30)
                currentMinDistanceM = intent.getIntExtra(EXTRA_MIN_DIST_M, currentProfile.defaultMinDistanceM).coerceIn(1, 50)
                if (_state.value.phase == RecordingPhase.RECORDING) {
                    gpsClient?.startContinuous(currentIntervalSec * 1000L)
                }
                _state.value = _state.value.copy(
                    activityProfile = currentProfile,
                    intervalSec = currentIntervalSec,
                    minDistanceM = currentMinDistanceM
                )
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startWarmStandby() {
        acquireWakeLock()
        val snap = _state.value
        val text = if (snap.hasGpsLock) {
            getString(R.string.notif_warm_locked, snap.lastAccuracyM.toInt())
        } else {
            getString(R.string.notif_searching_gps)
        }
        startForegroundSafe(buildNotification(getString(R.string.notif_warm_title), text))
        _state.value = _state.value.copy(isWarmStandby = true, isSearchingGps = true)
        val navActive = com.example.nav.NavigationController.state.value.isActive
        gpsClient?.startContinuous(
            intervalMs = if (navActive) 2000L else 5000L,
            minDistanceMeters = 0f
        )
    }

    private fun stopWarmStandby() {
        gpsClient?.stop()
        releaseWakeLock()
        _state.value = _state.value.copy(isWarmStandby = false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startRecordingSession() {
        if (_state.value.phase != RecordingPhase.IDLE) return

        acquireWakeLock()
        val app = application as SentieroApp
        val now = System.currentTimeMillis()
        recordingStartedWallMs = now
        activeSegmentStartMs = now
        accumulatedActiveMs = 0L
        currentSegmentIndex = 0
        lastSavedEleRef = null
        lastPoint = null
        inMemoryPoints.clear()
        startLat = null
        startLon = null
        maxDistFromStartM = 0.0
        nearStartStationarySinceMs = null
        returnAlertDismissed = false

        val prev = _state.value
        startForegroundSafe(buildNotification(getString(R.string.notif_recording_title), getString(R.string.notif_searching_gps)))

        serviceScope.launch {
            val dateStr = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault()).format(Date(now))
            val title = getString(R.string.default_track_title, dateStr)
            val id = app.database.trackDao().insertTrack(
                TrackEntity(
                    title = title,
                    activityProfile = currentProfile.displayName,
                    startedAtMs = now,
                    endedAtMs = now,
                    durationMs = 0L,
                    distanceMeters = 0.0,
                    elevationGainM = 0.0,
                    elevationLossM = 0.0,
                    maxAltitudeM = 0.0,
                    maxSpeedKmh = 0.0,
                    pointCount = 0,
                    segmentCount = 1,
                    gpxFilePath = "",
                    isRecording = true
                )
            )
            currentTrackId = id
            _state.value = RecordingSnapshot(
                phase = RecordingPhase.RECORDING,
                isWarmStandby = prev.isWarmStandby,
                isSearchingGps = true,
                activeTrackId = id,
                trackTitle = title,
                activityProfile = currentProfile,
                intervalSec = currentIntervalSec,
                minDistanceM = currentMinDistanceM,
                segmentIndex = 0,
                lastLat = prev.lastLat,
                lastLon = prev.lastLon,
                lastAccuracyM = prev.lastAccuracyM,
                currentAltitudeM = prev.currentAltitudeM,
                lastFixTimeMs = prev.lastFixTimeMs,
                bearingDeg = prev.bearingDeg,
                hasGpsLock = prev.hasGpsLock
            )
        }

        gpsClient?.startContinuous(currentIntervalSec * 1000L)
        startTimerLoop()
    }

    private fun pauseRecording() {
        if (_state.value.phase != RecordingPhase.RECORDING) return
        accumulatedActiveMs += (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
        timerJob?.cancel()
        timerJob = null
        gpsClient?.stop()
        releaseWakeLock()
        _state.value = _state.value.copy(
            phase = RecordingPhase.PAUSED,
            currentSpeedKmh = 0.0
        )
        updateNotification(
            getString(R.string.notif_recording_title),
            getString(R.string.notif_recording_paused) + " • " + GeoUtils.formatDistance(_state.value.distanceMeters)
        )
    }

    private fun resumeRecording() {
        if (_state.value.phase != RecordingPhase.PAUSED) return
        acquireWakeLock()
        currentSegmentIndex += 1
        activeSegmentStartMs = System.currentTimeMillis()
        lastPoint = null
        lastSavedEleRef = null
        _state.value = _state.value.copy(
            phase = RecordingPhase.RECORDING,
            segmentIndex = currentSegmentIndex
        )
        gpsClient?.startContinuous(currentIntervalSec * 1000L)
        startTimerLoop()
        updateNotification(
            getString(R.string.notif_recording_title),
            "${GeoUtils.formatDistance(_state.value.distanceMeters)} • ${getString(R.string.notif_new_segment)}"
        )
    }

    private fun stopAndSaveRecording(customTitle: String? = null) {
        timerJob?.cancel()
        timerJob = null
        acquireWakeLock(15_000L)
        val app = application as SentieroApp
        val trackId = currentTrackId
        val snapshotPts = synchronized(inMemoryPoints) { inMemoryPoints.toList() }
        val endMs = System.currentTimeMillis()
        val finalElapsed = if (_state.value.phase == RecordingPhase.RECORDING) {
            accumulatedActiveMs + (endMs - activeSegmentStartMs).coerceAtLeast(0L)
        } else {
            accumulatedActiveMs
        }
        val prevLat = _state.value.lastLat
        val prevLon = _state.value.lastLon
        val prevAcc = _state.value.lastAccuracyM
        val prevEle = _state.value.currentAltitudeM
        val prevHasLock = _state.value.hasGpsLock
        val prevBearing = _state.value.bearingDeg

        serviceScope.launch {
            var savedId: Long? = null
            if (trackId != null) {
                val track = app.database.trackDao().getTrackById(trackId)
                if (snapshotPts.size >= 2 && track != null) {
                    val finalTitle = customTitle?.trim()?.takeIf { it.isNotEmpty() } ?: track.title
                    val stats = GeoUtils.computeStats(snapshotPts)
                    val gpxDir = File(filesDir, "gpx").apply { mkdirs() }
                    val fileName = "cairn_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(track.startedAtMs))}.gpx"
                    val gpxFile = File(gpxDir, fileName)
                    val xml = GpxCodec.buildGpxXml(finalTitle, track.activityProfile, snapshotPts)
                    gpxFile.writeText(xml, Charsets.UTF_8)

                    app.database.trackDao().updateTrack(
                        track.copy(
                            title = finalTitle,
                            endedAtMs = endMs,
                            durationMs = finalElapsed.coerceAtLeast(stats.durationMs),
                            distanceMeters = stats.distanceMeters,
                            elevationGainM = stats.elevationGainM,
                            elevationLossM = stats.elevationLossM,
                            maxAltitudeM = stats.maxAltitudeM,
                            maxSpeedKmh = stats.maxSpeedKmh,
                            pointCount = snapshotPts.size,
                            segmentCount = snapshotPts.map { it.segmentIndex }.distinct().size,
                            gpxFilePath = gpxFile.absolutePath,
                            isRecording = false
                        )
                    )
                    com.example.data.BackupManager.mirrorTrackGpxToDocuments(
                        this@LocationRecordingService,
                        finalTitle,
                        track.startedAtMs,
                        xml
                    )
                    com.example.data.BackupManager.autoMirrorSnapshot(
                        this@LocationRecordingService,
                        app.database,
                        app.preferencesStore
                    )
                    savedId = trackId
                } else {
                    app.database.trackDao().deleteTrack(trackId)
                }
            }
            currentTrackId = null
            _state.value = RecordingSnapshot(
                phase = RecordingPhase.IDLE,
                isWarmStandby = keepWarmAfterStop,
                isSearchingGps = keepWarmAfterStop,
                lastLat = prevLat,
                lastLon = prevLon,
                lastAccuracyM = prevAcc,
                currentAltitudeM = prevEle,
                hasGpsLock = prevHasLock,
                bearingDeg = prevBearing,
                savedTrackIdEvent = savedId
            )
            if (keepWarmAfterStop) {
                acquireWakeLock()
                val navActive = com.example.nav.NavigationController.state.value.isActive
                gpsClient?.startContinuous(
                    intervalMs = if (navActive) 2000L else 5000L,
                    minDistanceMeters = 0f
                )
                updateNotification(
                    getString(R.string.notif_warm_title),
                    getString(R.string.notif_warm_locked, prevAcc.toInt())
                )
            } else {
                gpsClient?.stop()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun discardRecording() {
        timerJob?.cancel()
        timerJob = null
        acquireWakeLock(10_000L)
        val app = application as SentieroApp
        val trackId = currentTrackId
        val prevLat = _state.value.lastLat
        val prevLon = _state.value.lastLon
        val prevAcc = _state.value.lastAccuracyM
        val prevEle = _state.value.currentAltitudeM
        val prevHasLock = _state.value.hasGpsLock
        val prevBearing = _state.value.bearingDeg

        synchronized(inMemoryPoints) { inMemoryPoints.clear() }
        accumulatedActiveMs = 0L
        activeSegmentStartMs = 0L
        currentSegmentIndex = 0
        lastSavedEleRef = null
        lastPoint = null
        startLat = null
        startLon = null
        maxDistFromStartM = 0.0
        nearStartStationarySinceMs = null
        returnAlertDismissed = false
        currentTrackId = null

        serviceScope.launch {
            if (trackId != null) {
                runCatching {
                    val notes = app.database.trackNoteDao().getNotesForTrack(trackId)
                    val filesRoot = filesDir.canonicalFile
                    notes.forEach { note ->
                        val rawUri = note.photoUriString ?: return@forEach
                        val parsed = runCatching { android.net.Uri.parse(rawUri) }.getOrNull()
                        val candidatePath = when (parsed?.scheme) {
                            "file" -> parsed.path
                            null -> rawUri
                            else -> null
                        }
                        if (!candidatePath.isNullOrBlank()) {
                            val candidate = File(candidatePath).canonicalFile
                            if (candidate.path.startsWith(filesRoot.path + File.separator)) {
                                candidate.delete()
                            }
                        }
                    }
                    app.database.trackDao().deleteTrack(trackId)
                }
            }
            _state.value = RecordingSnapshot(
                phase = RecordingPhase.IDLE,
                isWarmStandby = keepWarmAfterStop,
                isSearchingGps = keepWarmAfterStop,
                lastLat = prevLat,
                lastLon = prevLon,
                lastAccuracyM = prevAcc,
                currentAltitudeM = prevEle,
                hasGpsLock = prevHasLock,
                bearingDeg = prevBearing
            )
            if (keepWarmAfterStop) {
                acquireWakeLock()
                val navActive = com.example.nav.NavigationController.state.value.isActive
                gpsClient?.startContinuous(
                    intervalMs = if (navActive) 2000L else 5000L,
                    minDistanceMeters = 0f
                )
                updateNotification(
                    getString(R.string.notif_warm_title),
                    getString(R.string.notif_warm_locked, prevAcc.toInt())
                )
            } else {
                gpsClient?.stop()
                releaseWakeLock()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun onLocationUpdate(location: Location) {
        if (location.hasAccuracy() && location.accuracy > 250f) return

        val snap = _state.value
        val smoothBearing = computeSmoothedBearing(location, snap.lastLat, snap.lastLon, snap.bearingDeg)
        val acc = if (location.hasAccuracy()) location.accuracy else 0f
        val ele = if (location.hasAltitude()) location.altitude else snap.currentAltitudeM
        val fixTime = if (location.time > 0) location.time else System.currentTimeMillis()
        val rawSpeedMs = if (location.hasSpeed()) location.speed else 0f
        val navBearing = if (location.hasBearing() && rawSpeedMs >= 1.5f) location.bearing else smoothBearing
        com.example.nav.NavigationController.onLocationUpdate(
            lat = location.latitude,
            lon = location.longitude,
            bearingDeg = navBearing,
            speedMs = rawSpeedMs,
            accuracyM = if (location.hasAccuracy()) location.accuracy else null
        )

        // Warm standby (not recording): just keep live puck & notification warm without saving a track
        if (snap.phase == RecordingPhase.IDLE) {
            _state.value = snap.copy(
                lastLat = location.latitude,
                lastLon = location.longitude,
                lastAccuracyM = acc,
                currentAltitudeM = ele,
                lastFixTimeMs = fixTime,
                bearingDeg = smoothBearing,
                lastSpeedMs = rawSpeedMs,
                hasGpsLock = true
            )
            if (snap.isWarmStandby) {
                val navSummary = com.example.nav.NavigationController.currentNotificationSummary()
                val notifText = navSummary ?: getString(R.string.notif_warm_locked, acc.toInt())
                updateNotification(
                    getString(if (navSummary != null) R.string.nav_notif_title else R.string.notif_warm_title),
                    notifText
                )
            }
            return
        }

        if (snap.phase != RecordingPhase.RECORDING) return

        // Reject stale cached fixes (e.g., hours-old lastKnownLocation from another town)
        val wallNow = System.currentTimeMillis()
        if (location.time > 0L && wallNow - location.time > 20_000L) {
            return
        }

        // Tighter GPS accuracy filter so initial start & recorded tracks never jump onto cell towers
        val waitSinceStartMs = (wallNow - recordingStartedWallMs).coerceAtLeast(0L)
        val staleMs = lastPoint?.let { fixTime - it.timeMs } ?: 0L
        val maxRecordAcc = when {
            lastPoint == null && waitSinceStartMs >= 12_000L -> 38f
            lastPoint == null -> 28f
            staleMs >= 15_000L -> 55f
            else -> 30f
        }
        if (location.hasAccuracy() && location.accuracy > maxRecordAcc) {
            _state.value = snap.copy(
                lastLat = location.latitude,
                lastLon = location.longitude,
                lastAccuracyM = acc,
                currentAltitudeM = ele,
                lastFixTimeMs = fixTime,
                bearingDeg = smoothBearing,
                lastSpeedMs = rawSpeedMs,
                hasGpsLock = true
            )
            return
        }

        val prev = lastPoint
        if (prev != null) {
            val dist = GeoUtils.haversineMeters(prev.lat, prev.lon, location.latitude, location.longitude)
            if (dist < currentMinDistanceM * 0.7) {
                _state.value = snap.copy(
                    lastLat = location.latitude,
                    lastLon = location.longitude,
                    lastAccuracyM = acc,
                    currentAltitudeM = ele,
                    lastFixTimeMs = fixTime,
                    bearingDeg = smoothBearing,
                    hasGpsLock = true
                )
                return
            }
            // Reject impossible teleport spikes (e.g. 20 km jump in a few seconds from cell/cached fix)
            if (prev.segmentIndex == currentSegmentIndex && dist > 120.0) {
                val dtSec = ((fixTime - prev.timeMs) / 1000.0).coerceAtLeast(0.5)
                val impliedKmh = (dist / dtSec) * 3.6
                val maxReasonableKmh = when (currentProfile) {
                    ActivityProfile.HIKE -> 35.0
                    ActivityProfile.BIKE -> 95.0
                    ActivityProfile.MOTO, ActivityProfile.DRIVE -> 230.0
                    ActivityProfile.CUSTOM -> 160.0
                }
                if (impliedKmh > maxReasonableKmh) {
                    return
                }
            }
        }

        val trackId = currentTrackId ?: return
        val pt = TrackPointEntity(
            trackId = trackId,
            segmentIndex = currentSegmentIndex,
            lat = location.latitude,
            lon = location.longitude,
            ele = if (location.hasAltitude()) location.altitude else (lastPoint?.ele ?: 0.0),
            timeMs = fixTime,
            speedMs = if (location.hasSpeed()) location.speed else 0f,
            accuracyM = acc
        )

        var newDist = snap.distanceMeters
        var newGain = snap.elevationGainM
        if (prev != null && prev.segmentIndex == pt.segmentIndex) {
            val step = GeoUtils.haversineMeters(prev.lat, prev.lon, pt.lat, pt.lon)
            if (step in 0.5..2000.0) newDist += step
        }
        val refEle = lastSavedEleRef
        if (refEle == null) {
            lastSavedEleRef = pt.ele
        } else {
            val diff = pt.ele - refEle
            if (abs(diff) >= 3.5) {
                if (diff > 0) newGain += diff
                lastSavedEleRef = pt.ele
            }
        }

        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6).coerceIn(0.0, 220.0) else 0.0
        val newMaxSpeed = maxOf(snap.maxSpeedKmh, speedKmh)
        lastPoint = pt

        if (startLat == null || startLon == null) {
            startLat = pt.lat
            startLon = pt.lon
        }
        val distFromStart = GeoUtils.haversineMeters(startLat!!, startLon!!, pt.lat, pt.lon)
        if (distFromStart > maxDistFromStartM) maxDistFromStartM = distFromStart

        var showReturnAlert = snap.returnToStartAlert
        if (!returnAlertDismissed && maxDistFromStartM >= 120.0 && distFromStart <= 65.0 && speedKmh < 1.8) {
            val since = nearStartStationarySinceMs ?: pt.timeMs
            nearStartStationarySinceMs = since
            if (pt.timeMs - since >= 120_000L) {
                showReturnAlert = true
            }
        } else if (distFromStart > 80.0 || speedKmh >= 2.5) {
            nearStartStationarySinceMs = null
            showReturnAlert = false
        }

        val listCopy = synchronized(inMemoryPoints) {
            inMemoryPoints.add(pt)
            inMemoryPoints.toList()
        }

        val app = application as SentieroApp
        serviceScope.launch {
            app.database.trackDao().insertPoint(pt)
        }

        _state.value = _state.value.copy(
            points = listCopy,
            distanceMeters = newDist,
            currentAltitudeM = pt.ele,
            elevationGainM = newGain,
            currentSpeedKmh = speedKmh,
            maxSpeedKmh = newMaxSpeed,
            lastLat = pt.lat,
            lastLon = pt.lon,
            lastAccuracyM = pt.accuracyM,
            lastFixTimeMs = pt.timeMs,
            bearingDeg = smoothBearing,
            lastSpeedMs = rawSpeedMs,
            distanceFromStartM = distFromStart,
            returnToStartAlert = showReturnAlert,
            hasGpsLock = true
        )
    }

    private fun onUiBecameVisible() {
        val snap = _state.value
        if (snap.phase == RecordingPhase.RECORDING) {
            val elapsed = accumulatedActiveMs + (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
            _state.value = snap.copy(elapsedMs = elapsed)
        }
    }

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            var tick = 0
            while (true) {
                delay(1000L)
                val snap = _state.value
                if (snap.phase != RecordingPhase.RECORDING) break
                val elapsed = accumulatedActiveMs + (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
                _state.value = snap.copy(elapsedMs = elapsed)
                tick++
                if (tick % 3600 == 0) {
                    acquireWakeLock()
                }
                if (tick % 5 == 0) {
                    val navSummary = com.example.nav.NavigationController.currentNotificationSummary()
                    val recText = "${GeoUtils.formatDistance(snap.distanceMeters)} • ${GeoUtils.formatDuration(elapsed)} • +${snap.elevationGainM.toInt()} m"
                    updateNotification(
                        getString(R.string.notif_recording_title),
                        if (navSummary != null) "$navSummary | $recText" else recText
                    )
                }
            }
        }
    }

    @Synchronized
    private fun acquireWakeLock(timeoutMs: Long = 6L * 60L * 60L * 1000L) {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        val lock = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sentiero::GpsRecordingWakeLock").apply {
            setReferenceCounted(false)
        }.also { wakeLock = it }
        runCatching {
            lock.acquire(timeoutMs)
        }
    }

    @Synchronized
    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_recording_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_recording_desc)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(pi)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, buildNotification(title, text))
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        gpsClient?.release()
        gpsClient = null
        timerJob?.cancel()
        releaseWakeLock()
        wakeLock = null
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "sentiero_gps_recording"
        private const val NOTIF_ID = 1042

        const val ACTION_START = "com.example.sentiero.ACTION_START"
        const val ACTION_PAUSE = "com.example.sentiero.ACTION_PAUSE"
        const val ACTION_RESUME = "com.example.sentiero.ACTION_RESUME"
        const val ACTION_STOP = "com.example.sentiero.ACTION_STOP"
        const val ACTION_DISCARD = "com.example.sentiero.ACTION_DISCARD"
        const val ACTION_UPDATE_PROFILE = "com.example.sentiero.ACTION_UPDATE_PROFILE"
        const val ACTION_START_WARM_STANDBY = "com.example.sentiero.ACTION_START_WARM_STANDBY"
        const val ACTION_STOP_WARM_STANDBY = "com.example.sentiero.ACTION_STOP_WARM_STANDBY"

        const val EXTRA_PROFILE = "extra_profile"
        const val EXTRA_INTERVAL_SEC = "extra_interval_sec"
        const val EXTRA_MIN_DIST_M = "extra_min_dist_m"
        const val EXTRA_TRACK_TITLE = "extra_track_title"

        @Volatile
        private var returnAlertDismissed: Boolean = false

        @Volatile
        private var isUiVisible: Boolean = true

        @Volatile
        private var activeInstance: LocationRecordingService? = null

        private val _state = MutableStateFlow(RecordingSnapshot())
        val state: StateFlow<RecordingSnapshot> = _state.asStateFlow()

        fun setUiVisible(visible: Boolean) {
            isUiVisible = visible
            if (visible) {
                activeInstance?.onUiBecameVisible()
            }
        }

        private fun computeSmoothedBearing(
            location: Location,
            prevLat: Double?,
            prevLon: Double?,
            currentBearing: Float
        ): Float {
            val rawBearing = when {
                location.hasBearing() && location.speed > 1.2f -> location.bearing
                prevLat != null && prevLon != null &&
                    GeoUtils.haversineMeters(prevLat, prevLon, location.latitude, location.longitude) >= 5.0 ->
                    GeoUtils.bearingDegrees(prevLat, prevLon, location.latitude, location.longitude)
                else -> currentBearing
            }
            return GeoUtils.lerpAngleDegrees(currentBearing, rawBearing, 0.22f)
        }

        fun updateForegroundPreviewFix(location: Location) {
            if (location.hasAccuracy() && location.accuracy > 250f) return
            val snap = _state.value
            if (snap.phase != RecordingPhase.IDLE || snap.isWarmStandby) return
            val smoothBearing = computeSmoothedBearing(location, snap.lastLat, snap.lastLon, snap.bearingDeg)
            val previewSpeedMs = if (location.hasSpeed()) location.speed else 0f
            val navBearing = if (location.hasBearing() && previewSpeedMs >= 1.5f) location.bearing else smoothBearing
            com.example.nav.NavigationController.onLocationUpdate(
                lat = location.latitude,
                lon = location.longitude,
                bearingDeg = navBearing,
                speedMs = previewSpeedMs
            )
            _state.value = snap.copy(
                lastLat = location.latitude,
                lastLon = location.longitude,
                lastAccuracyM = if (location.hasAccuracy()) location.accuracy else 0f,
                currentAltitudeM = if (location.hasAltitude()) location.altitude else snap.currentAltitudeM,
                lastFixTimeMs = if (location.time > 0) location.time else System.currentTimeMillis(),
                bearingDeg = smoothBearing,
                lastSpeedMs = previewSpeedMs,
                hasGpsLock = true,
                isSearchingGps = true
            )
        }

        fun setForegroundSearching(searching: Boolean) {
            val snap = _state.value
            if (snap.phase == RecordingPhase.IDLE && !snap.isWarmStandby) {
                _state.value = snap.copy(isSearchingGps = searching)
            }
        }

        fun clearSavedEvent() {
            _state.value = _state.value.copy(savedTrackIdEvent = null)
        }

        fun dismissReturnAlert() {
            returnAlertDismissed = true
            _state.value = _state.value.copy(returnToStartAlert = false)
        }

        fun startWarmStandby(context: Context) {
            val intent = Intent(context, LocationRecordingService::class.java).apply {
                action = ACTION_START_WARM_STANDBY
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopWarmStandby(context: Context) {
            if (_state.value.phase != RecordingPhase.IDLE && !_state.value.isWarmStandby) return
            val intent = Intent(context, LocationRecordingService::class.java).apply {
                action = ACTION_STOP_WARM_STANDBY
            }
            context.startService(intent)
        }

        fun start(context: Context, profile: ActivityProfile, intervalSec: Int, minDistanceM: Int) {
            val intent = Intent(context, LocationRecordingService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PROFILE, profile.name)
                putExtra(EXTRA_INTERVAL_SEC, intervalSec)
                putExtra(EXTRA_MIN_DIST_M, minDistanceM)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            val intent = Intent(context, LocationRecordingService::class.java).apply { action = ACTION_PAUSE }
            context.startService(intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, LocationRecordingService::class.java).apply { action = ACTION_RESUME }
            context.startService(intent)
        }

        fun stop(context: Context, customTitle: String? = null) {
            val intent = Intent(context, LocationRecordingService::class.java).apply {
                action = ACTION_STOP
                if (!customTitle.isNullOrBlank()) {
                    putExtra(EXTRA_TRACK_TITLE, customTitle.trim())
                }
            }
            context.startService(intent)
        }

        fun discard(context: Context) {
            val intent = Intent(context, LocationRecordingService::class.java).apply {
                action = ACTION_DISCARD
            }
            context.startService(intent)
        }

        fun updateProfile(context: Context, profile: ActivityProfile, intervalSec: Int, minDistanceM: Int) {
            if (_state.value.phase == RecordingPhase.IDLE) return
            val intent = Intent(context, LocationRecordingService::class.java).apply {
                action = ACTION_UPDATE_PROFILE
                putExtra(EXTRA_PROFILE, profile.name)
                putExtra(EXTRA_INTERVAL_SEC, intervalSec)
                putExtra(EXTRA_MIN_DIST_M, minDistanceM)
            }
            context.startService(intent)
        }
    }
}
