package com.example.gps

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import com.example.data.GeoUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Battery-friendly compass heading listener active only while COMPASS_UP map mode is selected
 * and the app is in foreground. Uses DisplayManager for API 24-37+ safe axis remapping.
 */
class CompassSensorClient(context: Context) : SensorEventListener {
    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)

    private val rotationSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val accelSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

    private val rotMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientAngles = FloatArray(3)
    private val lastAccel = FloatArray(3)
    private val lastMag = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false
    private var isRunning = false
    private var lastEmitMs = 0L
    private var smoothedAzimuth = 0f

    private val _azimuthDeg = MutableStateFlow(0f)
    val azimuthDeg: StateFlow<Float> = _azimuthDeg.asStateFlow()

    val isAvailable: Boolean
        get() = rotationSensor != null || (accelSensor != null && magSensor != null)

    fun start() {
        if (isRunning || sensorManager == null) return
        isRunning = true
        lastEmitMs = 0L
        if (rotationSensor != null) {
            sensorManager.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            accelSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
            magSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }

    fun stop() {
        if (!isRunning || sensorManager == null) return
        isRunning = false
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        var computedAzimuth: Float? = null
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                computedAzimuth = extractAzimuth(rotMatrix)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                System.arraycopy(event.values, 0, lastAccel, 0, 3)
                hasAccel = true
                if (hasMag && SensorManager.getRotationMatrix(rotMatrix, null, lastAccel, lastMag)) {
                    computedAzimuth = extractAzimuth(rotMatrix)
                }
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                System.arraycopy(event.values, 0, lastMag, 0, 3)
                hasMag = true
                if (hasAccel && SensorManager.getRotationMatrix(rotMatrix, null, lastAccel, lastMag)) {
                    computedAzimuth = extractAzimuth(rotMatrix)
                }
            }
        }
        computedAzimuth?.let { raw ->
            smoothedAzimuth = GeoUtils.lerpAngleDegrees(smoothedAzimuth, raw, 0.18f)
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastEmitMs < 80L) return
            val diff = kotlin.math.abs(((smoothedAzimuth - _azimuthDeg.value + 540f) % 360f) - 180f)
            if (diff >= 0.8f || lastEmitMs == 0L) {
                lastEmitMs = nowMs
                _azimuthDeg.value = smoothedAzimuth
            }
        }
    }

    private fun extractAzimuth(r: FloatArray): Float {
        val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val (axisX, axisY) = when (rotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
        SensorManager.remapCoordinateSystem(r, axisX, axisY, remappedMatrix)
        SensorManager.getOrientation(remappedMatrix, orientAngles)
        val deg = Math.toDegrees(orientAngles[0].toDouble()).toFloat()
        return (deg + 360f) % 360f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
