package com.caminata.service

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class ArOrientation(
    val azimuthDeg: Double = 0.0,
    val pitchDeg: Double = 0.0,
    val hasSensor: Boolean = true,
    val lowMagneticAccuracy: Boolean = false
)

/**
 * Upright portrait camera orientation provider using TYPE_ROTATION_VECTOR (with automatic fallback
 * to accelerometer + magnetometer) and circular sin/cos low-pass smoothing.
 */
@Singleton
class ArOrientationSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val sensorManager: SensorManager? by lazy {
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }

    fun orientationUpdates(): Flow<ArOrientation> = callbackFlow {
        val sm = sensorManager ?: run {
            trySend(ArOrientation(hasSensor = false))
            awaitClose { }
            return@callbackFlow
        }

        val rotSensor = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        val accelSensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val magSensor = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        if (rotSensor == null && (accelSensor == null || magSensor == null)) {
            trySend(ArOrientation(hasSensor = false))
            awaitClose { }
            return@callbackFlow
        }

        val rotMat = FloatArray(9)
        val remappedMat = FloatArray(9)
        val orientationAngles = FloatArray(3)
        val accelValues = FloatArray(3)
        val magValues = FloatArray(3)
        var hasAccel = false
        var hasMag = false
        var lowMagAccuracy = false

        var sinSmooth = 0.0
        var cosSmooth = 1.0
        var pitchSmooth = 0.0
        var initialized = false
        var lastEmitMs = 0L

        fun emitMatrixOrientation() {
            val now = System.currentTimeMillis()
            if (initialized && now - lastEmitMs < EMIT_INTERVAL_MS) return
            val ok = runCatching {
                // Remap for upright portrait rear-camera aiming (device screen facing user)
                SensorManager.remapCoordinateSystem(
                    rotMat,
                    SensorManager.AXIS_X,
                    SensorManager.AXIS_Z,
                    remappedMat
                )
                SensorManager.getOrientation(remappedMat, orientationAngles)
            }.isSuccess
            if (!ok) return

            val rawAzimuthRad = orientationAngles[0].toDouble()
            val rawPitchDeg = Math.toDegrees(orientationAngles[1].toDouble()).coerceIn(-60.0, 60.0)
            if (!initialized) {
                sinSmooth = sin(rawAzimuthRad)
                cosSmooth = cos(rawAzimuthRad)
                pitchSmooth = rawPitchDeg
                initialized = true
            } else {
                sinSmooth = (1.0 - ALPHA) * sinSmooth + ALPHA * sin(rawAzimuthRad)
                cosSmooth = (1.0 - ALPHA) * cosSmooth + ALPHA * cos(rawAzimuthRad)
                pitchSmooth = (1.0 - ALPHA) * pitchSmooth + ALPHA * rawPitchDeg
            }
            val azimuthDeg = ((Math.toDegrees(atan2(sinSmooth, cosSmooth)) + 360.0) % 360.0)
            lastEmitMs = now
            trySend(
                ArOrientation(
                    azimuthDeg = azimuthDeg,
                    pitchDeg = pitchSmooth,
                    hasSensor = true,
                    lowMagneticAccuracy = lowMagAccuracy
                )
            )
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ROTATION_VECTOR -> {
                        runCatching {
                            SensorManager.getRotationMatrixFromVector(rotMat, event.values)
                            emitMatrixOrientation()
                        }
                    }
                    Sensor.TYPE_ACCELEROMETER -> {
                        System.arraycopy(event.values, 0, accelValues, 0, 3)
                        hasAccel = true
                        if (hasMag && SensorManager.getRotationMatrix(rotMat, null, accelValues, magValues)) {
                            emitMatrixOrientation()
                        }
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        System.arraycopy(event.values, 0, magValues, 0, 3)
                        hasMag = true
                        if (hasAccel && SensorManager.getRotationMatrix(rotMat, null, accelValues, magValues)) {
                            emitMatrixOrientation()
                        }
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
                    lowMagAccuracy = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
                        accuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW
                }
            }
        }

        if (rotSensor != null) {
            sm.registerListener(listener, rotSensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            sm.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_UI)
            sm.registerListener(listener, magSensor, SensorManager.SENSOR_DELAY_UI)
        }

        awaitClose {
            sm.unregisterListener(listener)
        }
    }

    companion object {
        private const val ALPHA = 0.18
        private const val EMIT_INTERVAL_MS = 40L // ~25 Hz smooth HUD updates
    }
}
