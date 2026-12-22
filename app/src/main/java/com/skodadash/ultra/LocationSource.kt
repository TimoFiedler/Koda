package com.skodadash.ultra

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.SystemClock

/**
 * Wählt die genaueste Ortung. Ab Android 12 ist das die Fusion aus Satelliten und Bewegungssensoren,
 * darunter oder auf Wunsch das reine GPS. Beide Dienste benutzen dieselbe Quelle.
 */
class LocationSource(private val context: Context, private val listener: LocationListener) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var intervalMs = 0L

    /** @throws SecurityException ohne Freigabe, IllegalArgumentException wenn das Gerät keine Ortung hat */
    @SuppressLint("MissingPermission")
    fun start(intervalMs: Long) {
        if (this.intervalMs == intervalMs) return
        val provider = provider(manager, gpsOnly(context))
        // Kein Mindestabstand: Auch im Stand kommen Messungen, sonst ist Stehen nicht von Funkloch zu unterscheiden
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val request = LocationRequest.Builder(intervalMs)
                .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                .setMinUpdateIntervalMillis(intervalMs / 2)
                .build()
            manager.requestLocationUpdates(provider, request, context.mainExecutor, listener)
        } else {
            manager.requestLocationUpdates(provider, intervalMs, 0f, listener)
        }
        this.intervalMs = intervalMs
    }

    fun stop() {
        intervalMs = 0
        manager.removeUpdates(listener)
    }

    companion object {
        private const val KEY_GPS_ONLY = "gps_only"

        fun gpsOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_GPS_ONLY, false)
        fun setGpsOnly(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_GPS_ONLY, value).apply()
        private fun prefs(context: Context) = context.getSharedPreferences("settings_cache", Context.MODE_PRIVATE)

        fun provider(manager: LocationManager, gpsOnly: Boolean): String = when {
            gpsOnly || Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> LocationManager.GPS_PROVIDER
            manager.hasProvider(LocationManager.FUSED_PROVIDER) -> LocationManager.FUSED_PROVIDER
            else -> LocationManager.GPS_PROVIDER
        }

        fun sample(location: Location) = GpsSample(
            lat = location.latitude,
            lon = location.longitude,
            accuracy = if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
            speedMs = if (location.hasSpeed()) location.speed.toDouble() else null,
            altitude = if (location.hasAltitude()) location.altitude else null,
            // Alter der Messung abziehen: Sie kommt oft einige Zehntelsekunden später an
            time = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos).coerceAtLeast(0) / 1_000_000,
            bearingDeg = if (location.hasBearing()) location.bearing.toDouble() else null,
            speedAccuracyMs = if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond.toDouble() else null
        )
    }
}
