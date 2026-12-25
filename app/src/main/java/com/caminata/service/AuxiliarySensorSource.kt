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

/**
 * Lightweight auxiliary hardware sensor streams for Phase 1:
 * - TYPE_STEP_DETECTOR (if available & permitted) for accurate cadence.
 * - TYPE_PRESSURE (barometer, if available) for smooth elevation gain/loss.
 */
@Singleton
class AuxiliarySensorSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val sensorManager: SensorManager? by lazy {
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    }

    fun stepEvents(): Flow<Long> = callbackFlow {
        val sm = sensorManager
        val stepSensor = sm?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
        if (sm == null || stepSensor == null) {
            awaitClose { }
            return@callbackFlow
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                trySend(System.currentTimeMillis())
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.registerListener(listener, stepSensor, SensorManager.SENSOR_DELAY_NORMAL, 500_000)

        awaitClose {
            sm.unregisterListener(listener)
        }
    }

    fun barometerEvents(): Flow<Pair<Long, Float>> = callbackFlow {
        val sm = sensorManager
        val pressureSensor = sm?.getDefaultSensor(Sensor.TYPE_PRESSURE)
        if (sm == null || pressureSensor == null) {
            awaitClose { }
            return@callbackFlow
        }

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val hpa = event.values.firstOrNull() ?: return
                trySend(System.currentTimeMillis() to hpa)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        // Low-frequency sampling (~1 Hz) with FIFO batching for negligible battery impact
        sm.registerListener(listener, pressureSensor, 1_000_000, 2_000_000)

        awaitClose {
            sm.unregisterListener(listener)
        }
    }
}
