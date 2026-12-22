package com.skodadash.ultra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Wartet per GPS auf Bewegung und startet dann [TripService]. Entschieden wird in [AutoTripDetector]. */
class AutoTripService : Service(), LocationListener {

    companion object {
        const val ACTION_START = "AUTO_START"
        const val ACTION_STOP = "AUTO_STOP"
        private const val TAG = "AutoTripService"
        private const val NOTIFICATION_ID = 2
        private const val CHANNEL = "auto_trip_channel"
        private const val TICK_MS = 5_000L

        @Volatile
        var isRunning = false
            private set
    }

    private lateinit var locationManager: LocationManager
    private var detector: AutoTripDetector? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            detector?.let { handle(it, it.onTick(System.currentTimeMillis(), TripService.isRunning)) }
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LocationManager::class.java)
        val channel = NotificationChannel(CHANNEL, "Auto Erkennung", NotificationManager.IMPORTANCE_LOW).also {
            it.description = "Automatische Fahrt Erkennung"
            it.setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Ohne Intent hat Android den Dienst nach einem Abbruch selbst neu gestartet
        if (intent?.action == ACTION_STOP) leave() else startAuto()
        return START_STICKY
    }

    private fun startAuto() {
        // Schon aktiv, zum Beispiel weil die App geöffnet wurde: laufende Erkennung nicht zurücksetzen
        detector?.let {
            enterForeground(it.status)
            loadThreshold()
            return
        }
        val cached = getSharedPreferences("settings_cache", MODE_PRIVATE).getInt("auto_threshold", 15)
        val newDetector = AutoTripDetector(cached)
        if (!enterForeground(newDetector.status)) {
            leave()
            return
        }
        if (TripService.isRunning && TripService.isAutoStarted) newDetector.adopt(System.currentTimeMillis())
        detector = newDetector
        isRunning = true
        loadThreshold()

        try {
            // Nur GPS: Netzwerk-Ortung springt und liefert keine Geschwindigkeit
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 1f, this)
        } catch (e: SecurityException) {
            Log.e(TAG, "Standort nicht freigegeben", e)
            leave()
            return
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Gerät hat kein GPS", e)
            leave()
            return
        }
        handler.postDelayed(tick, TICK_MS)
    }

    private fun loadThreshold() {
        scope.launch {
            val threshold = SettingsRepository(this@AutoTripService).getAutoTripThreshold()
            detector?.thresholdKmh = threshold
            getSharedPreferences("settings_cache", MODE_PRIVATE).edit().putInt("auto_threshold", threshold).apply()
        }
    }

    override fun onLocationChanged(location: Location) {
        if (location.accuracy > 50f) return
        val speedKmh = if (location.hasSpeed()) location.speed * 3.6 else null
        detector?.let { handle(it, it.onSpeed(speedKmh, System.currentTimeMillis(), TripService.isRunning)) }
    }

    private fun handle(detector: AutoTripDetector, action: AutoTripDetector.Action) {
        when (action) {
            AutoTripDetector.Action.START ->
                if (!TripControl.startTrip(this, auto = true)) {
                    updateNotification("Fahrt erkannt, Aufzeichnung nicht erlaubt - App öffnen")
                    return
                }
            AutoTripDetector.Action.STOP -> TripControl.stopTrip(this)
            AutoTripDetector.Action.NONE -> Unit
        }
        updateNotification(detector.status)
    }

    private fun enterForeground(text: String): Boolean = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        true
    } catch (e: SecurityException) {
        Log.e(TAG, "Standort-Dienst nicht erlaubt", e)
        AutoStartNotice.show(this)
        false
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Vordergrunddienst nicht erlaubt", e)
        AutoStartNotice.show(this)
        false
    }

    private fun leave() {
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun release() {
        detector = null
        isRunning = false
        handler.removeCallbacks(tick)
        locationManager.removeUpdates(this)
    }

    override fun onDestroy() {
        release()
        scope.cancel()
        super.onDestroy()
    }

    // Vor Android 11 abstrakt, ohne eigene Umsetzung stürzt die App beim Umschalten von GPS ab
    override fun onProviderDisabled(provider: String) = updateNotification("GPS ist ausgeschaltet")
    override fun onProviderEnabled(provider: String) = updateNotification(detector?.status ?: "Auto aktiv")

    @Deprecated("Wird nur bis Android 9 aufgerufen")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun buildNotification(content: String): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Auto Erkennung")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

    private var shownText = ""

    private fun updateNotification(content: String) {
        if (content == shownText) return
        shownText = content
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(content))
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
