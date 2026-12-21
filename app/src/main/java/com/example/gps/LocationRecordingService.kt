package com.example.gps

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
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
    val activeTrackId: Long? = null,
    val activityProfile: ActivityProfile = ActivityProfile.HIKE,
    val intervalSec: Int = 5,
    val minDistanceM: Int = 8,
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
    val bearingDeg: Float = 0f,
    val hasGpsLock: Boolean = false,
    val returnToStartAlert: Boolean = false,
    val distanceFromStartM: Double = 0.0,
    val savedTrackIdEvent: Long? = null
)

class LocationRecordingService : Service(), LocationListener {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var timerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var locationManager: LocationManager? = null

    private var currentTrackId: Long? = null
    private var currentSegmentIndex = 0
    private var recordingStartMs = 0L
    private var accumulatedActiveMs = 0L
    private var activeSegmentStartMs = 0L
    private var lastSavedEleRef: Double? = null
    private var lastPoint: TrackPointEntity? = null
    private val inMemoryPoints = mutableListOf<TrackPointEntity>()

    private var startLat: Double? = null
    private var startLon: Double? = null
    private var maxDistFromStartM = 0.0
    private var nearStartStationarySinceMs: Long? = null

    private var currentProfile = ActivityProfile.HIKE
    private var currentIntervalSec = 5
    private var currentMinDistanceM = 8

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val profileName = intent.getStringExtra(EXTRA_PROFILE) ?: ActivityProfile.HIKE.name
                currentProfile = runCatching { ActivityProfile.valueOf(profileName) }.getOrDefault(ActivityProfile.HIKE)
                currentIntervalSec = intent.getIntExtra(EXTRA_INTERVAL_SEC, currentProfile.defaultIntervalSec).coerceIn(1, 30)
                currentMinDistanceM = intent.getIntExtra(EXTRA_MIN_DIST_M, currentProfile.defaultMinDistanceM).coerceIn(1, 50)
                startRecordingSession()
            }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopAndSaveRecording()
            ACTION_UPDATE_PROFILE -> {
                val profileName = intent.getStringExtra(EXTRA_PROFILE) ?: currentProfile.name
                currentProfile = runCatching { ActivityProfile.valueOf(profileName) }.getOrDefault(currentProfile)
                currentIntervalSec = intent.getIntExtra(EXTRA_INTERVAL_SEC, currentProfile.defaultIntervalSec).coerceIn(1, 30)
                currentMinDistanceM = intent.getIntExtra(EXTRA_MIN_DIST_M, currentProfile.defaultMinDistanceM).coerceIn(1, 50)
                if (_state.value.phase == RecordingPhase.RECORDING) {
                    unregisterLocationUpdates()
                    registerLocationUpdates()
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

    private fun startRecordingSession() {
        if (_state.value.phase != RecordingPhase.IDLE) return

        val app = application as SentieroApp
        val now = System.currentTimeMillis()
        recordingStartMs = now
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

        acquireWakeLock()
        startForegroundSafe(buildNotification(getString(R.string.notif_searching_gps)))

        serviceScope.launch {
            val title = "Uscita ${SimpleDateFormat("dd MMM HH:mm", Locale.ITALIAN).format(Date(now))}"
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
                activeTrackId = id,
                activityProfile = currentProfile,
                intervalSec = currentIntervalSec,
                minDistanceM = currentMinDistanceM,
                segmentIndex = 0
            )
        }

        registerLocationUpdates()
        startTimerLoop()
    }

    private fun pauseRecording() {
        if (_state.value.phase != RecordingPhase.RECORDING) return
        accumulatedActiveMs += (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
        unregisterLocationUpdates()
        _state.value = _state.value.copy(
            phase = RecordingPhase.PAUSED,
            currentSpeedKmh = 0.0
        )
        updateNotification(getString(R.string.notif_recording_paused) + " • " + GeoUtils.formatDistance(_state.value.distanceMeters))
    }

    private fun resumeRecording() {
        if (_state.value.phase != RecordingPhase.PAUSED) return
        // Increment segmentIndex -> creates a fresh <trkseg> in GPX so pauses never draw straight lines
        currentSegmentIndex += 1
        activeSegmentStartMs = System.currentTimeMillis()
        lastPoint = null
        lastSavedEleRef = null
        _state.value = _state.value.copy(
            phase = RecordingPhase.RECORDING,
            segmentIndex = currentSegmentIndex
        )
        registerLocationUpdates()
        updateNotification("${GeoUtils.formatDistance(_state.value.distanceMeters)} • ${getString(R.string.notif_new_segment)}")
    }

    private fun stopAndSaveRecording() {
        unregisterLocationUpdates()
        timerJob?.cancel()
        val app = application as SentieroApp
        val trackId = currentTrackId
        val snapshotPts = synchronized(inMemoryPoints) { inMemoryPoints.toList() }
        val endMs = System.currentTimeMillis()
        val finalElapsed = if (_state.value.phase == RecordingPhase.RECORDING) {
            accumulatedActiveMs + (endMs - activeSegmentStartMs).coerceAtLeast(0L)
        } else {
            accumulatedActiveMs
        }

        serviceScope.launch {
            var savedId: Long? = null
            if (trackId != null) {
                val track = app.database.trackDao().getTrackById(trackId)
                if (snapshotPts.size >= 2 && track != null) {
                    val stats = GeoUtils.computeStats(snapshotPts)
                    val gpxDir = File(filesDir, "gpx").apply { mkdirs() }
                    val fileName = "cairn_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(track.startedAtMs))}.gpx"
                    val gpxFile = File(gpxDir, fileName)
                    val xml = GpxCodec.buildGpxXml(track.title, track.activityProfile, snapshotPts)
                    gpxFile.writeText(xml, Charsets.UTF_8)

                    app.database.trackDao().updateTrack(
                        track.copy(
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
                    savedId = trackId
                } else {
                    // Too few points to save a valid route -> discard cleanly
                    app.database.trackDao().deleteTrack(trackId)
                }
            }
            currentTrackId = null
            _state.value = RecordingSnapshot(
                phase = RecordingPhase.IDLE,
                savedTrackIdEvent = savedId
            )
            releaseWakeLock()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationUpdates() {
        val lm = locationManager ?: return
        val intervalMs = currentIntervalSec * 1000L
        val minDist = currentMinDistanceM.toFloat()
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, intervalMs, minDist, this, Looper.getMainLooper())
            }
        } catch (_: Exception) {
        }
        try {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, intervalMs * 2, minDist * 1.5f, this, Looper.getMainLooper())
            }
        } catch (_: Exception) {
        }
    }

    private fun unregisterLocationUpdates() {
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        if (_state.value.phase != RecordingPhase.RECORDING) return
        // Reject wildly inaccurate fixes when GPS lock exists
        if (location.hasAccuracy() && location.accuracy > 80f) return

        val prev = lastPoint
        if (prev != null) {
            val dist = GeoUtils.haversineMeters(prev.lat, prev.lon, location.latitude, location.longitude)
            if (dist < currentMinDistanceM * 0.7) {
                // Still update live accuracy / speed HUD smoothly
                _state.value = _state.value.copy(
                    lastLat = location.latitude,
                    lastLon = location.longitude,
                    lastAccuracyM = if (location.hasAccuracy()) location.accuracy else 0f,
                    hasGpsLock = true
                )
                return
            }
        }

        val trackId = currentTrackId ?: return
        val pt = TrackPointEntity(
            trackId = trackId,
            segmentIndex = currentSegmentIndex,
            lat = location.latitude,
            lon = location.longitude,
            ele = if (location.hasAltitude()) location.altitude else (lastPoint?.ele ?: 0.0),
            timeMs = if (location.time > 0) location.time else System.currentTimeMillis(),
            speedMs = if (location.hasSpeed()) location.speed else 0f,
            accuracyM = if (location.hasAccuracy()) location.accuracy else 0f
        )

        var newDist = _state.value.distanceMeters
        var newGain = _state.value.elevationGainM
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

        val speedKmh = if (location.hasSpeed()) (location.speed * 3.6).coerceIn(0.0, 160.0) else 0.0
        val newMaxSpeed = maxOf(_state.value.maxSpeedKmh, speedKmh)
        val rawBearing = when {
            location.hasBearing() && location.speed > 0.6f -> location.bearing
            prev != null && GeoUtils.haversineMeters(prev.lat, prev.lon, pt.lat, pt.lon) >= 2.5 ->
                GeoUtils.bearingDegrees(prev.lat, prev.lon, pt.lat, pt.lon)
            else -> _state.value.bearingDeg
        }
        val smoothBearing = GeoUtils.lerpAngleDegrees(_state.value.bearingDeg, rawBearing, 0.45f)
        lastPoint = pt

        if (startLat == null || startLon == null) {
            startLat = pt.lat
            startLon = pt.lon
        }
        val distFromStart = GeoUtils.haversineMeters(startLat!!, startLon!!, pt.lat, pt.lon)
        if (distFromStart > maxDistFromStartM) maxDistFromStartM = distFromStart

        var showReturnAlert = _state.value.returnToStartAlert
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

        // Incremental crash-safe persistence to Room on EVERY fix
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
            bearingDeg = smoothBearing,
            distanceFromStartM = distFromStart,
            returnToStartAlert = showReturnAlert,
            hasGpsLock = true
        )
    }

    @Deprecated("Deprecated in API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun startTimerLoop() {
        timerJob?.cancel()
        timerJob = serviceScope.launch {
            while (true) {
                delay(1000L)
                val snap = _state.value
                if (snap.phase == RecordingPhase.RECORDING) {
                    val elapsed = accumulatedActiveMs + (System.currentTimeMillis() - activeSegmentStartMs).coerceAtLeast(0L)
                    _state.value = snap.copy(elapsedMs = elapsed)
                    if (elapsed % 5000L < 1100L) {
                        updateNotification(
                            "${GeoUtils.formatDistance(snap.distanceMeters)} • ${GeoUtils.formatDuration(elapsed)} • +${snap.elevationGainM.toInt()} m"
                        )
                    }
                }
            }
        }
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Sentiero::GpsRecordingWakeLock").apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L) // Safe 12h cap
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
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

    private fun buildNotification(text: String): Notification {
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
            .setContentTitle(getString(R.string.notif_recording_title))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(pi)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID, buildNotification(text))
    }

    private fun startForegroundSafe(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    override fun onDestroy() {
        unregisterLocationUpdates()
        timerJob?.cancel()
        releaseWakeLock()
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
        const val ACTION_UPDATE_PROFILE = "com.example.sentiero.ACTION_UPDATE_PROFILE"

        const val EXTRA_PROFILE = "extra_profile"
        const val EXTRA_INTERVAL_SEC = "extra_interval_sec"
        const val EXTRA_MIN_DIST_M = "extra_min_dist_m"

        @Volatile
        private var returnAlertDismissed: Boolean = false

        private val _state = MutableStateFlow(RecordingSnapshot())
        val state: StateFlow<RecordingSnapshot> = _state.asStateFlow()

        fun clearSavedEvent() {
            _state.value = _state.value.copy(savedTrackIdEvent = null)
        }

        fun dismissReturnAlert() {
            returnAlertDismissed = true
            _state.value = _state.value.copy(returnToStartAlert = false)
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

        fun stop(context: Context) {
            val intent = Intent(context, LocationRecordingService::class.java).apply { action = ACTION_STOP }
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
