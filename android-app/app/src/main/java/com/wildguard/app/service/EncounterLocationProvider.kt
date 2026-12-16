package com.wildguard.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.wildguard.app.ai.EncounterLocation
import com.wildguard.app.ai.LocationFix
import com.wildguard.app.ai.LocationFixPolicy

/**
 * Samples the phone's location only during an explicitly opted-in Driving Mode session.
 * Keeps recent fixes in memory; no path or background location permission.
 */
class EncounterLocationProvider(context: Context) {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(LocationManager::class.java)
    private val lock = Any()
    private val fixes = mutableMapOf<String, LocationFix>()
    private var active = false
    private var startedWithFine = false
    private var startNanos = 0L

    private fun has(permission: String) =
        ContextCompat.checkSelfPermission(appContext, permission) == PackageManager.PERMISSION_GRANTED

    private fun hasFine() = has(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun hasAny() = hasFine() || has(Manifest.permission.ACCESS_COARSE_LOCATION)

    fun isAvailable(): Boolean {
        val service = manager ?: return false
        if (!hasAny()) return false
        return try {
            if (Build.VERSION.SDK_INT >= 28) service.isLocationEnabled
            else service.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                service.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        } catch (e: Exception) { false }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!location.hasAccuracy()) return
            synchronized(lock) {
                if (!active || location.elapsedRealtimeNanos < startNanos || !hasAny()) return
                if (startedWithFine && !hasFine()) {
                    fixes.clear()
                    return
                }
                val fix = LocationFix(location.latitude, location.longitude,
                    location.accuracy, location.elapsedRealtimeNanos)
                val key = location.provider ?: "unknown"
                val previous = fixes[key]
                if (previous == null || fix.elapsedRealtimeNanos >= previous.elapsedRealtimeNanos) {
                    fixes[key] = fix
                }
            }
        }

        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) {
            synchronized(lock) { fixes.remove(provider) }
        }

        @Deprecated("Legacy callback")
        override fun onStatusChanged(provider: String, status: Int, extras: Bundle?) = Unit
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val service = manager ?: return false
        if (!isAvailable()) return false
        synchronized(lock) {
            if (active) return true
            startedWithFine = hasFine()
            startNanos = SystemClock.elapsedRealtimeNanos()
            fixes.clear()
            active = true
        }
        val providers = if (startedWithFine)
            listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        else listOf(LocationManager.NETWORK_PROVIDER)
        var registered = false
        for (provider in providers) {
            try {
                if (service.isProviderEnabled(provider)) {
                    service.requestLocationUpdates(provider, 2000L, 0f, listener, Looper.getMainLooper())
                    registered = true
                }
            } catch (e: Exception) {
                Log.w(TAG, "Location provider unavailable: $provider", e)
            }
        }
        if (!registered) stop()
        return registered
    }

    /** Non-blocking snapshot for the analyzer; an unavailable fix never stops detection. */
    fun snapshot(): EncounterLocation? = synchronized(lock) {
        if (!active || !hasAny() || (startedWithFine && !hasFine()) || !isAvailable()) {
            fixes.clear()
            return@synchronized null
        }
        LocationFixPolicy.select(fixes.values, SystemClock.elapsedRealtimeNanos(), hasFine())
    }

    fun stop() {
        synchronized(lock) {
            active = false
            fixes.clear()
        }
        try {
            manager?.removeUpdates(listener)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to release location listener", e)
        }
    }

    companion object {
        private const val TAG = "EncounterLocation"
    }
}
