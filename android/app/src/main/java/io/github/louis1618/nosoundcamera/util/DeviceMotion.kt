package io.github.louis1618.nosoundcamera.util

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Gravity-based device orientation for the portrait-locked UI: rotates icons like the iPhone
 * camera, drives the level, the top-down crosshair and the output rotation of captures.
 */
class DeviceMotion(context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyro = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    /** True when a gyroscope is available (panorama sweep prediction). */
    val hasGyro: Boolean get() = gyro != null

    /**
     * Integrated rotation (radians) about the device's vertical axis (yaw) and its horizontal
     * axis (pitch) in portrait. Read from the analysis thread.
     */
    @Volatile var yaw = 0f
        private set
    @Volatile var pitch = 0f
        private set
    private var lastGyroNs = 0L

    /** 0, 90, 180 or 270: clockwise rotation of the device from natural portrait. */
    var orientation by mutableIntStateOf(0)
        private set

    /** Tilt from the snapped orientation in degrees (positive = clockwise). */
    var roll by mutableFloatStateOf(0f)
        private set

    /** True while the phone lies (nearly) flat, for the top-down level. */
    var isFlat by mutableStateOf(false)
        private set

    /** Gravity components (normalised) for the top-down crosshair. */
    var flatX by mutableFloatStateOf(0f)
        private set
    var flatY by mutableFloatStateOf(0f)
        private set

    /** Running estimate of hand shake (0 = tripod-still). */
    var shake by mutableFloatStateOf(1f)
        private set

    var onOrientationChanged: ((Int) -> Unit)? = null

    private var lastX = 0f
    private var lastY = 0f
    private var lastZ = 0f

    fun start() {
        sensor?.let { sensors?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        gyro?.let { sensors?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        lastGyroNs = 0L
    }

    fun stop() {
        sensors?.unregisterListener(this)
    }

    /** Surface rotation constant for CameraX use cases (opposite sense to [orientation]). */
    val surfaceRotation: Int
        get() = when (orientation) {
            90 -> Surface.ROTATION_270
            180 -> Surface.ROTATION_180
            270 -> Surface.ROTATION_90
            else -> Surface.ROTATION_0
        }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val last = lastGyroNs
            lastGyroNs = event.timestamp
            if (last != 0L) {
                val dt = ((event.timestamp - last) / 1e9f).coerceIn(0f, 0.1f)
                pitch += event.values[0] * dt
                yaw += event.values[1] * dt
            }
            return
        }
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val g = sqrt(x * x + y * y + z * z).coerceAtLeast(0.1f)
        val delta = abs(x - lastX) + abs(y - lastY) + abs(z - lastZ)
        lastX = x; lastY = y; lastZ = z
        shake = shake * 0.92f + (delta / g) * 0.08f * 10f

        val flat = abs(z) / g > 0.9f
        isFlat = flat
        if (flat) {
            flatX = (x / g).coerceIn(-1f, 1f)
            flatY = (y / g).coerceIn(-1f, 1f)
            roll = 0f
            return
        }
        var angle = Math.toDegrees(atan2(-x.toDouble(), y.toDouble())).toFloat()
        if (angle < 0) angle += 360f
        // Snap with hysteresis so the UI does not flicker near 45°.
        val current = orientation.toFloat()
        val diff = ((angle - current + 540f) % 360f) - 180f
        if (abs(diff) > 55f) {
            val snapped = (((angle + 45f) / 90f).toInt() % 4) * 90
            if (snapped != orientation) {
                orientation = snapped
                onOrientationChanged?.invoke(snapped)
            }
        }
        roll = ((angle - orientation + 540f) % 360f) - 180f
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
