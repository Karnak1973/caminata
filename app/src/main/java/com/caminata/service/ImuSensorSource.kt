package com.caminata.service

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import com.caminata.domain.model.ImuSample
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 50 Hz IMU stream (Accelerometer + Gyroscope + Magnetometer) using Hardware FIFO Batching:
 *  - Screen OFF: maxReportLatencyUs = 1_000_000 (1 s batch) to minimize CPU wakeups & battery drain.
 *  - Screen ON: maxReportLatencyUs = 200_000 (200 ms) for responsive relative PDR visualization.
 */
@Singleton
class ImuSensorSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val sensorManager: SensorManager? by lazy {
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }

    private val powerManager: PowerManager? by lazy {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }

    private var activeListener: SensorEventListener? = null

    fun flush() {
        val listener = activeListener ?: return
        runCatching { sensorManager?.flush(listener) }
    }

    fun imuSamples(): Flow<ImuSample> = callbackFlow {
        val sm = sensorManager
        val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sm == null || accel == null) {
            awaitClose { }
            return@callbackFlow
        }
        val gyro = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        val mag = sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)

        var lastAx = 0f; var lastAy = 0f; var lastAz = 9.81f
        var lastGx = 0f; var lastGy = 0f; var lastGz = 0f
        var lastMx = 0f; var lastMy = 0f; var lastMz = 0f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_ACCELEROMETER -> {
                        lastAx = event.values[0]
                        lastAy = event.values[1]
                        lastAz = event.values[2]
                        trySend(
                            ImuSample(
                                timestampMs = System.currentTimeMillis(),
                                ax = lastAx, ay = lastAy, az = lastAz,
                                gx = lastGx, gy = lastGy, gz = lastGz,
                                mx = lastMx, my = lastMy, mz = lastMz
                            )
                        )
                    }
                    Sensor.TYPE_GYROSCOPE -> {
                        lastGx = event.values[0]
                        lastGy = event.values[1]
                        lastGz = event.values[2]
                    }
                    Sensor.TYPE_MAGNETIC_FIELD -> {
                        lastMx = event.values[0]
                        lastMy = event.values[1]
                        lastMz = event.values[2]
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        activeListener = listener

        val samplingPeriodUs = 20_000 // 50 Hz
        val maxLatencyUs = if (powerManager?.isInteractive == true) 200_000 else 1_000_000

        sm.registerListener(listener, accel, samplingPeriodUs, maxLatencyUs)
        gyro?.let { sm.registerListener(listener, it, samplingPeriodUs, maxLatencyUs) }
        mag?.let { sm.registerListener(listener, it, samplingPeriodUs, maxLatencyUs) }

        awaitClose {
            activeListener = null
            sm.unregisterListener(listener)
        }
    }
}
