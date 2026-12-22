package com.skodadash.ultra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

/** Zeichnet eine Fahrt auf. Gerechnet wird in [TripRecorder], hier liegen nur GPS, Sensor und Dienst. */
class TripService : Service(), SensorEventListener, LocationListener {

    companion object {
        const val ACTION_START = "START"
        const val ACTION_START_AUTO = "START_AUTO"
        const val ACTION_RESUME = "RESUME"
        const val ACTION_STOP = "STOP"
        private const val TAG = "TripService"
        private const val NOTIFICATION_ID = 1
        private const val ERROR_NOTIFICATION_ID = 3
        private const val CHANNEL = "trip_channel"

        @Volatile
        var isRunning = false
            private set

        @Volatile
        var isAutoStarted = false
            private set
    }

    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private lateinit var activeTrip: ActiveTripStore
    private var recorder: TripRecorder? = null
    private val handler = Handler(Looper.getMainLooper())

    /** Läuft auch im Stand weiter, wenn das GPS mangels Bewegung keine neuen Positionen meldet. */
    private val saveTick = object : Runnable {
        override fun run() {
            checkpoint(System.currentTimeMillis())
            handler.postDelayed(this, ActiveTripStore.SAVE_INTERVAL_MS)
        }
    }

    /** Ein einziger Thread, damit Zwischenstände und das Fahrtende in der richtigen Reihenfolge geschrieben werden. */
    private val writer = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LocationManager::class.java)
        sensorManager = getSystemService(SensorManager::class.java)
        activeTrip = ActiveTripStore.get(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Fahrten Tracker", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startTrip(auto = false)
            ACTION_START_AUTO -> startTrip(auto = true)
            ACTION_STOP -> stopTrip()
            ACTION_RESUME -> resumeTrip(startedAsForeground = true)
            // Ohne Intent hat Android den Dienst nach einem Abbruch selbst neu gestartet
            null -> resumeTrip(startedAsForeground = false)
        }
        return START_STICKY
    }

    private fun startTrip(auto: Boolean) {
        if (recorder != null) return
        // Eine ältere, unterbrochene Fahrt zuerst sichern, sonst würde sie überschrieben
        finishInterrupted()
        record(TripRecorder(System.currentTimeMillis(), auto, ActiveTripStore::androidDistance))
    }

    private fun resumeTrip(startedAsForeground: Boolean) {
        if (recorder != null) return
        val restored = activeTrip.load()
        if (restored != null && ActiveTripStore.canResume(restored.savedAt, System.currentTimeMillis())) {
            Log.i(TAG, "Unterbrochene Fahrt wird fortgesetzt")
            record(restored.recorder)
            return
        }
        // startForegroundService verlangt eine Benachrichtigung, auch wenn gleich wieder Schluss ist
        if (startedAsForeground) enterForeground("Fahrt wird gesichert")
        finishInterrupted()
        leave()
    }

    private fun record(newRecorder: TripRecorder) {
        val label = if (newRecorder.isAuto) "Auto Fahrt - Tracking" else "Fahrt - Tracking"
        if (!enterForeground(label)) {
            finishInterrupted()
            leave()
            return
        }
        recorder = newRecorder
        isAutoStarted = newRecorder.isAuto
        isRunning = true
        saveTick.run()

        try {
            // Nur GPS für genaue Daten
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 2f, this)
        } catch (e: SecurityException) {
            Log.e(TAG, "Standort nicht freigegeben", e)
            showError("Keine GPS-Daten: Standortfreigabe fehlt")
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "Gerät hat kein GPS", e)
            showError("Keine GPS-Daten: Gerät hat kein GPS")
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun stopTrip() {
        val current = recorder
        if (current == null) {
            finishInterrupted()
            leave()
            return
        }
        stopSensors()
        val trip = current.finish(System.currentTimeMillis())
        try {
            writer.submit {
                TripStorage.get(this).saveTrip(trip)
                activeTrip.clear()
            }.get()
        } catch (e: ExecutionException) {
            // Der Zwischenstand bleibt liegen und wird beim nächsten Öffnen erneut gespeichert
            Log.e(TAG, "Fahrt konnte nicht gespeichert werden", e)
            showError("Fahrt noch nicht gespeichert. Ist der Speicher voll?")
        }
        leave()
    }

    /** Speichert eine liegen gebliebene Fahrt als abgeschlossen. */
    private fun finishInterrupted() {
        try {
            activeTrip.finishInto(TripStorage.get(this))?.let { Log.i(TAG, "Unterbrochene Fahrt gesichert") }
        } catch (e: IOException) {
            Log.e(TAG, "Unterbrochene Fahrt konnte nicht gesichert werden", e)
        }
    }

    private fun checkpoint(now: Long) {
        val current = recorder ?: return
        val json = current.toJson(now)
        writer.execute {
            try {
                activeTrip.save(json.toString())
            } catch (e: IOException) {
                Log.e(TAG, "Zwischenstand konnte nicht geschrieben werden", e)
            }
        }
    }

    private fun enterForeground(text: String): Boolean = try {
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(text), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        true
    } catch (e: SecurityException) {
        Log.e(TAG, "Standort-Dienst nicht erlaubt", e)
        showError("Aufzeichnung nicht möglich: Standortfreigabe fehlt")
        false
    } catch (e: IllegalStateException) {
        Log.e(TAG, "Vordergrunddienst nicht erlaubt", e)
        showError("Aufzeichnung unterbrochen. Zum Fortsetzen App öffnen")
        false
    }

    private fun stopSensors() {
        handler.removeCallbacks(saveTick)
        locationManager.removeUpdates(this)
        sensorManager.unregisterListener(this)
    }

    private fun leave() {
        recorder = null
        isRunning = false
        isAutoStarted = false
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (recorder != null) {
            // Android beendet den Dienst mitten in der Fahrt: letzten Stand sichern
            stopSensors()
            checkpoint(System.currentTimeMillis())
            recorder = null
            isRunning = false
            isAutoStarted = false
        }
        writer.shutdown()
        super.onDestroy()
    }

    override fun onLocationChanged(location: Location) {
        val current = recorder ?: return
        val now = System.currentTimeMillis()
        val speedKmh = current.onLocation(
            GpsSample(
                lat = location.latitude,
                lon = location.longitude,
                accuracy = location.accuracy,
                speedMs = if (location.hasSpeed()) location.speed.toDouble() else null,
                altitude = if (location.hasAltitude()) location.altitude else null,
                time = now
            )
        )
        if (speedKmh != null) {
            notify(NOTIFICATION_ID, "${String.format("%.0f km/h", speedKmh)} - ${String.format("%.1f km", current.distanceMeters / 1000)}")
        }
    }

    // Vor Android 11 sind diese Methoden abstrakt. Ohne eigene Umsetzung stürzt die App dort ab,
    // sobald GPS während der Fahrt aus- oder eingeschaltet wird.
    override fun onProviderDisabled(provider: String) = notify(NOTIFICATION_ID, "GPS ist ausgeschaltet")
    override fun onProviderEnabled(provider: String) = notify(NOTIFICATION_ID, "GPS ist an, warte auf Position")

    @Deprecated("Wird nur bis Android 9 aufgerufen")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_LINEAR_ACCELERATION) return
        recorder?.onAcceleration(event.values[0], event.values[1], event.values[2], System.currentTimeMillis())
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun notify(id: Int, text: String) {
        getSystemService(NotificationManager::class.java).notify(id, buildNotification(text, ongoing = id == NOTIFICATION_ID))
    }

    private fun showError(text: String) = notify(ERROR_NOTIFICATION_ID, text)

    private fun buildNotification(content: String, ongoing: Boolean = true): Notification =
        NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Fahrten Tracker")
            .setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()

    override fun onBind(intent: Intent?): IBinder? = null
}
