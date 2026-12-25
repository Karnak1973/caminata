package com.caminata.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.caminata.domain.model.LatLon
import com.caminata.domain.model.LocationFix
import com.caminata.domain.model.WalkMode
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Primary GPS source using FusedLocationProviderClient (Play Services) with immediate last-known
 * seeding and an automatic dual-provider watchdog fallback to AOSP LocationManager if Play Services
 * is unavailable, fails to register, or stalls without emitting a fix.
 */
@Singleton
class GpsLocationSource @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val fusedClient: FusedLocationProviderClient by lazy {
        LocationServices.getFusedLocationProviderClient(context)
    }

    private val locationManager: LocationManager? by lazy {
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    }

    fun isPlayServicesAvailable(): Boolean {
        val status = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        return status == ConnectionResult.SUCCESS
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun isSystemLocationEnabled(): Boolean {
        val lm = locationManager ?: return false
        return runCatching { LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(false)
    }

    fun locationUpdates(mode: WalkMode): Flow<LocationFix> = streamLocationUpdates(
        intervalMs = mode.gpsIntervalMs,
        minIntervalMs = mode.minUpdateIntervalMs,
        minDistanceM = 1f,
        watchdogDelayMs = 6_000L,
        maxLastKnownAgeMs = 60_000L
    )

    fun previewLocationUpdates(): Flow<LocationFix> = streamLocationUpdates(
        intervalMs = 3_000L,
        minIntervalMs = 1_500L,
        minDistanceM = 0f,
        watchdogDelayMs = 5_000L,
        maxLastKnownAgeMs = 600_000L
    )

    @SuppressLint("MissingPermission")
    fun getLastKnownAnchor(): LatLon? {
        if (!hasLocationPermission()) return null
        val lm = locationManager ?: return null
        val net = runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
        val gps = runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
        val passive = runCatching { lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) }.getOrNull()
        val best = listOfNotNull(net, gps, passive).maxByOrNull { it.time } ?: return null
        return LatLon(best.latitude, best.longitude)
    }

    /**
     * Wi-Fi + cell tower network triangulation ONLY (zero GPS radio usage).
     * Used in `Sin GPS (PDR)` mode to anchor and gently correct inertial dead-reckoning drift.
     */
    @SuppressLint("MissingPermission")
    fun networkTriangulationUpdates(): Flow<LocationFix> = callbackFlow {
        if (!hasLocationPermission()) {
            close()
            return@callbackFlow
        }
        val lm = locationManager ?: run {
            close()
            return@callbackFlow
        }

        val lastNet = runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
        if (lastNet != null) {
            val ageMs = System.currentTimeMillis() - lastNet.time
            if (ageMs in -10_000L..600_000L) {
                trySend(lastNet.toFix(providerOverride = "network_triangulation"))
            }
        }

        val networkEnabled = runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
        if (!networkEnabled) {
            awaitClose { }
            return@callbackFlow
        }

        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                trySend(location.toFix(providerOverride = "network_triangulation"))
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
            override fun onProviderEnabled(provider: String) = Unit
            override fun onProviderDisabled(provider: String) = Unit
        }

        runCatching {
            lm.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                5_000L,
                5f,
                listener,
                Looper.getMainLooper()
            )
        }

        awaitClose {
            runCatching { lm.removeUpdates(listener) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun streamLocationUpdates(
        intervalMs: Long,
        minIntervalMs: Long,
        minDistanceM: Float,
        watchdogDelayMs: Long,
        maxLastKnownAgeMs: Long
    ): Flow<LocationFix> = callbackFlow {
        val fallbackListeners = mutableListOf<LocationListener>()
        var fusedCallback: LocationCallback? = null
        var receivedLiveFusedFix = false
        var fallbackStarted = false

        fun isFresh(loc: Location): Boolean {
            val now = System.currentTimeMillis()
            val age = if (loc.time > 0L) now - loc.time else 0L
            return age in -10_000L..maxLastKnownAgeMs
        }

        fun emitLastKnownSeed() {
            val lm = locationManager
            if (isPlayServicesAvailable()) {
                runCatching {
                    fusedClient.lastLocation.addOnSuccessListener { loc ->
                        if (loc != null && isFresh(loc)) {
                            trySend(loc.toFix(providerOverride = "fused"))
                        }
                    }
                }
            }
            if (lm != null) {
                val gpsLast = runCatching { lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) }.getOrNull()
                val netLast = runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
                val best = listOfNotNull(gpsLast, netLast)
                    .filter { isFresh(it) }
                    .maxByOrNull { it.time }
                if (best != null) {
                    val label = if (best.provider == LocationManager.GPS_PROVIDER) "gnss_fallback" else "network_fallback"
                    trySend(best.toFix(providerOverride = label))
                }
            }
        }

        fun startFallbackProviders() {
            val lm = locationManager ?: return
            if (fallbackStarted) return
            fallbackStarted = true

            val providers = buildList {
                if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.GPS_PROVIDER to "gnss_fallback")
                }
                if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.NETWORK_PROVIDER to "network_fallback")
                }
            }
            providers.forEach { (provider, label) ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        trySend(location.toFix(providerOverride = label))
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                    override fun onProviderEnabled(provider: String) = Unit
                    override fun onProviderDisabled(provider: String) = Unit
                }
                runCatching {
                    lm.requestLocationUpdates(
                        provider,
                        minIntervalMs,
                        minDistanceM,
                        listener,
                        Looper.getMainLooper()
                    )
                    fallbackListeners.add(listener)
                }
            }
        }

        if (!hasLocationPermission()) {
            close()
            return@callbackFlow
        }

        emitLastKnownSeed()

        val watchdogJob = launch {
            delay(watchdogDelayMs)
            if (!receivedLiveFusedFix) {
                startFallbackProviders()
            }
        }

        if (isPlayServicesAvailable()) {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
                .setMinUpdateIntervalMillis(minIntervalMs)
                .setWaitForAccurateLocation(false)
                .build()

            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val last = result.lastLocation ?: return
                    receivedLiveFusedFix = true
                    trySend(last.toFix(providerOverride = "fused"))
                }
            }
            fusedCallback = callback

            runCatching {
                fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
                    .addOnFailureListener {
                        startFallbackProviders()
                    }
            }.onFailure {
                startFallbackProviders()
            }
        } else {
            startFallbackProviders()
        }

        awaitClose {
            watchdogJob.cancel()
            fusedCallback?.let { runCatching { fusedClient.removeLocationUpdates(it) } }
            fallbackListeners.forEach { listener ->
                runCatching { locationManager?.removeUpdates(listener) }
            }
        }
    }

    private fun Location.toFix(providerOverride: String): LocationFix = LocationFix(
        timestampMs = if (time > 0L) time else System.currentTimeMillis(),
        lat = latitude,
        lon = longitude,
        accuracyM = if (hasAccuracy()) accuracy else 15f,
        altitudeM = if (hasAltitude()) altitude else null,
        bearingDeg = if (hasBearing()) bearing else null,
        speedMps = if (hasSpeed()) speed else null,
        provider = providerOverride
    )
}
