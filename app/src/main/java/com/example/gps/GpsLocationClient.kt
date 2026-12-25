package com.example.gps

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import java.util.concurrent.Executors

/**
 * Dual location engine combining Google Play Services FusedLocationProviderClient
 * with Android native LocationManager (FUSED / GPS / NETWORK) so fixes arrive quickly
 * indoors, on screen-on, and also on de-Googled devices.
 */
class GpsLocationClient(
    private val context: Context,
    private val onLocation: (Location) -> Unit
) : LocationListener {

    private val locationManager: LocationManager? =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val fusedClient: FusedLocationProviderClient? =
        runCatching { LocationServices.getFusedLocationProviderClient(context) }.getOrNull()

    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private var currentBestLocation: Location? = null
    private var isStarted = false
    private var currentCancelToken: CancellationTokenSource? = null

    private val fusedCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { handleIncomingLocation(it) }
        }
    }

    @SuppressLint("MissingPermission")
    fun fetchImmediateFix() {
        val lm = locationManager
        if (lm != null) {
            val providers = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
                add(LocationManager.GPS_PROVIDER)
                add(LocationManager.NETWORK_PROVIDER)
                add(LocationManager.PASSIVE_PROVIDER)
            }
            var bestLast: Location? = null
            val nowMs = System.currentTimeMillis()
            for (p in providers) {
                val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
                if (loc.time > 0L && nowMs - loc.time > 300_000L) continue
                if (isBetterLocation(loc, bestLast)) {
                    bestLast = loc
                }
            }
            if (bestLast != null) {
                handleIncomingLocation(bestLast)
            }
        }

        val client = fusedClient
        if (client != null) {
            runCatching {
                client.lastLocation.addOnSuccessListener { loc ->
                    if (loc != null) handleIncomingLocation(loc)
                }
            }
            runCatching {
                currentCancelToken?.cancel()
                val cts = CancellationTokenSource()
                currentCancelToken = cts
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { loc ->
                        if (loc != null) handleIncomingLocation(loc)
                    }
            }
        }
        fetchNativeImmediateFix(lm)
    }

    @SuppressLint("MissingPermission")
    private fun fetchNativeImmediateFix(lm: LocationManager?) {
        if (lm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val targets = buildList {
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
            ) {
                add(LocationManager.FUSED_PROVIDER)
            }
        }
        for (provider in targets) {
            runCatching {
                lm.getCurrentLocation(provider, null, callbackExecutor) { loc ->
                    if (loc != null) handleIncomingLocation(loc)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startContinuous(
        intervalMs: Long,
        minDistanceMeters: Float = 0f,
        highAccuracy: Boolean = true
    ) {
        if (isStarted) stop()
        isStarted = true
        fetchImmediateFix()

        val clampedInterval = intervalMs.coerceIn(1000L, 30_000L)
        val priority = if (highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val minUpdateMs = if (highAccuracy) minOf(clampedInterval, 1000L) else clampedInterval

        val client = fusedClient
        if (client != null) {
            runCatching {
                val req = LocationRequest.Builder(priority, clampedInterval)
                    .setMinUpdateIntervalMillis(minUpdateMs)
                    .setMinUpdateDistanceMeters(0f)
                    .setMaxUpdateDelayMillis(clampedInterval)
                    .setWaitForAccurateLocation(false)
                    .build()
                client.requestLocationUpdates(req, fusedCallback, Looper.getMainLooper())
            }
        }

        registerNativeProviders(clampedInterval, minDistanceMeters)
    }

    @SuppressLint("MissingPermission")
    private fun registerNativeProviders(intervalMs: Long, minDistanceMeters: Float) {
        val lm = locationManager ?: return
        val minDist = minDistanceMeters.coerceAtLeast(0f)
        val providers = buildList {
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.GPS_PROVIDER)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
            ) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (isEmpty() && runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                add(LocationManager.NETWORK_PROVIDER)
            }
        }
        for (provider in providers) {
            runCatching {
                lm.requestLocationUpdates(
                    provider,
                    intervalMs,
                    minDist,
                    this,
                    Looper.getMainLooper()
                )
            }
        }
    }

    fun stop() {
        isStarted = false
        runCatching { currentCancelToken?.cancel() }
        currentCancelToken = null
        runCatching { fusedClient?.removeLocationUpdates(fusedCallback) }
        runCatching { locationManager?.removeUpdates(this) }
    }

    fun release() {
        stop()
        runCatching { callbackExecutor.shutdownNow() }
    }

    override fun onLocationChanged(location: Location) {
        handleIncomingLocation(location)
    }

    @Deprecated("Deprecated in API 29")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    @Synchronized
    private fun handleIncomingLocation(location: Location) {
        if (!isBetterLocation(location, currentBestLocation)) return
        currentBestLocation = location
        onLocation(location)
    }

    private fun isBetterLocation(candidate: Location, currentBest: Location?): Boolean {
        if (currentBest == null) return true
        val timeDelta = candidate.time - currentBest.time
        val isSignificantlyNewer = timeDelta > 15_000L
        val isSignificantlyOlder = timeDelta < -15_000L
        val isNewer = timeDelta > 0L

        if (isSignificantlyNewer) return true
        if (isSignificantlyOlder) return false

        val accDelta = (candidate.accuracy - currentBest.accuracy).toInt()
        val isLessAccurate = accDelta > 0
        val isMoreAccurate = accDelta < 0
        val isSignificantlyLessAccurate = accDelta > 80
        val isFromSameProvider = candidate.provider == currentBest.provider

        return when {
            isMoreAccurate -> true
            isNewer && !isLessAccurate -> true
            isNewer && !isSignificantlyLessAccurate && isFromSameProvider -> true
            else -> false
        }
    }
}
