package com.skodadash.ultra

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/** Startet und stoppt die beiden Standort-Dienste. Prüft vorher, ob Android das überhaupt erlaubt. */
object TripControl {
    private const val TAG = "TripControl"

    fun hasLocation(context: Context): Boolean = granted(context, Manifest.permission.ACCESS_FINE_LOCATION)

    /** Ab Android 10 nötig, um die Erkennung ohne offene App zu starten, also nach einem Neustart. */
    fun hasBackgroundLocation(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    fun startTrip(context: Context, auto: Boolean = false): Boolean =
        startForeground(context, TripService::class.java, if (auto) TripService.ACTION_START_AUTO else TripService.ACTION_START)

    fun resumeTrip(context: Context): Boolean =
        startForeground(context, TripService::class.java, TripService.ACTION_RESUME)

    fun stopTrip(context: Context, parked: Boolean = false) =
        send(context, TripService::class.java, if (parked) TripService.ACTION_STOP_PARKED else TripService.ACTION_STOP)

    fun startAuto(context: Context): Boolean =
        startForeground(context, AutoTripService::class.java, AutoTripService.ACTION_START)

    fun stopAuto(context: Context) = send(context, AutoTripService::class.java, AutoTripService.ACTION_STOP)

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun startForeground(context: Context, service: Class<*>, action: String): Boolean {
        // Ohne Freigabe wirft Android 14 erst im Dienst, und das beendet die ganze App.
        if (!hasLocation(context)) return false
        return try {
            ContextCompat.startForegroundService(context, Intent(context, service).setAction(action))
            true
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: Start aus dem Hintergrund nicht erlaubt
            Log.e(TAG, "${service.simpleName} darf gerade nicht gestartet werden", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "${service.simpleName} darf nicht gestartet werden", e)
            false
        }
    }

    private fun send(context: Context, service: Class<*>, action: String) {
        try {
            context.startService(Intent(context, service).setAction(action))
        } catch (e: IllegalStateException) {
            Log.e(TAG, "${service.simpleName} nicht erreichbar", e)
        }
    }
}
