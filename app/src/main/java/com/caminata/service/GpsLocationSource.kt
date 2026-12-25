package com.caminata.service

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Primary GPS source using FusedLocationProviderClient (Play Services) with automatic
 * fallback to AOSP LocationManager.GPS_PROVIDER if Play Services is unavailable or fails.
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

    @SuppressLint("MissingPermission")
    fun locationUpdates(mode: WalkMode): Flow<LocationFix> = callbackFlow {
        var fallbackListener: LocationListener? = null
        var fusedCallback: LocationCallback? = null

        fun startFallbackGps() {
            val lm = locationManager ?: return
            if (fallbackListener != null) return
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    trySend(location.toFix(providerOverride = "gnss_fallback"))
                }

                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
                override fun onProviderEnabled(provider: String) = Unit
                override fun onProviderDisabled(provider: String) = Unit
            }
            fallbackListener = listener
            val provider = when {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                else -> return
            }
            runCatching {
                lm.requestLocationUpdates(
                    provider,
                    mode.minUpdateIntervalMs,
                    1f,
                    listener,
                    Looper.getMainLooper()
                )
            }
        }

        if (isPlayServicesAvailable()) {
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, mode.gpsIntervalMs)
                .setMinUpdateIntervalMillis(mode.minUpdateIntervalMs)
                .setWaitForAccurateLocation(false)
                .build()

            val callback = object : LocationCallback() {
                override fun onLocationResult(result: LocationResult) {
                    val last = result.lastLocation ?: return
                    trySend(last.toFix(providerOverride = "fused"))
                }
            }
            fusedCallback = callback

            runCatching {
                fusedClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
                    .addOnFailureListener {
                        startFallbackGps()
                    }
            }.onFailure {
                startFallbackGps()
            }
        } else {
            startFallbackGps()
        }

        awaitClose {
            fusedCallback?.let { runCatching { fusedClient.removeLocationUpdates(it) } }
            fallbackListener?.let { runCatching { locationManager?.removeUpdates(it) } }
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
