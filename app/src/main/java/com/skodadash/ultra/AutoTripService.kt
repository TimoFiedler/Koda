package com.skodadash.ultra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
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
        private const val IDLE_INTERVAL_MS = 5_000L
        private const val MOVING_INTERVAL_MS = 1_000L

        @Volatile
        var isRunning = false
            private set
    }

    private lateinit var locations: LocationSource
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
        locations = LocationSource(this, this)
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
            locations.start(IDLE_INTERVAL_MS)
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
        if (location.accuracy > TripRecorder.MAX_ACCURACY_M) return
        val speedKmh = if (location.hasSpeed()) location.speed * 3.6 else null
        val current = detector ?: return
        handle(current, current.onSpeed(speedKmh, System.currentTimeMillis(), TripService.isRunning))
        // Im Stand reicht seltenes Nachsehen, das spart Akku. Bei Bewegung zählt jede Sekunde.
        if (detector != null) {
            val moving = TripService.isRunning || (speedKmh ?: 0.0) >= AutoTripDetector.STANDING_BELOW_KMH
            locations.start(if (moving) MOVING_INTERVAL_MS else IDLE_INTERVAL_MS)
        }
    }

    private fun handle(detector: AutoTripDetector, action: AutoTripDetector.Action) {
        when (action) {
            AutoTripDetector.Action.START ->
                if (!TripControl.startTrip(this, auto = true)) {
                    updateNotification("Fahrt erkannt, Aufzeichnung nicht erlaubt - App öffnen")
                    return
                }
            AutoTripDetector.Action.STOP -> TripControl.stopTrip(this, parked = true)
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
        locations.stop()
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
            .setSmallIcon(R.drawable.ic_auto)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(MainActivity.openIntent(this, MainActivity.TAB_DRIVE))
            .build()

    private var shownText = ""

    private fun updateNotification(content: String) {
        if (content == shownText) return
        shownText = content
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(content))
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
