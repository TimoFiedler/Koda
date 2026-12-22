package com.skodadash.ultra

import android.Manifest
import android.content.Context
import android.os.Build
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.runBlocking
import java.io.File

val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

fun permissionRule(): GrantPermissionRule = GrantPermissionRule.grant(
    *listOfNotNull(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
    ).toTypedArray()
)

fun waitUntil(what: String, timeoutMs: Long = 15_000, condition: () -> Boolean) {
    val end = SystemClock.elapsedRealtime() + timeoutMs
    while (!condition()) {
        if (SystemClock.elapsedRealtime() > end) throw AssertionError("Nicht eingetreten: $what")
        SystemClock.sleep(100)
    }
}

/** Alles auf Anfang. Ohne Zugangsdaten macht die App keine Anfrage an den Skoda-Server. */
fun resetApp() {
    if (TripService.isRunning) TripControl.stopTrip(app)
    if (AutoTripService.isRunning) TripControl.stopAuto(app)
    waitUntil("Dienste beendet") { !TripService.isRunning && !AutoTripService.isRunning }
    runBlocking { SettingsRepository(app).clear() }
    ActiveTripStore.get(app).clear()
    TripStorage.get(app).clearAll()
    VehicleCache.get(app).clear()
    // Die einmalige Erklärung zum Hintergrund-Standort nur dort zeigen, wo sie getestet wird
    app.getSharedPreferences("hints", Context.MODE_PRIVATE).edit().putBoolean("background_location", true).commit()
}

fun shell(command: String): String {
    val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { it.readText() }
}

/** Ersetzt das GPS durch eine erfundene Strecke geradeaus nach Norden. */
class FakeGps : AutoCloseable {
    private val manager = app.getSystemService(LocationManager::class.java)

    // Genau die Quelle ersetzen, die die App auf diesem Android benutzt
    private val provider = LocationSource.provider(manager, gpsOnly = false)
    private var lat = 50.0

    init {
        shell("appops set ${app.packageName} android:mock_location allow")
        @Suppress("DEPRECATION")
        manager.addTestProvider(
            provider, false, false, false, false, true, true, true,
            Criteria.POWER_LOW, Criteria.ACCURACY_FINE
        )
        manager.setTestProviderEnabled(provider, true)
    }

    fun drive(seconds: Int, kmh: Double) = repeat(seconds) {
        lat += kmh / 3.6 / 111_195
        manager.setTestProviderLocation(provider, Location(provider).apply {
            latitude = lat
            longitude = 8.0
            accuracy = 5f
            altitude = 120.0
            speed = (kmh / 3.6).toFloat()
            bearing = 0f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })
        SystemClock.sleep(1000)
    }

    override fun close() = manager.removeTestProvider(provider)
}

val activeTripFile: File get() = File(app.filesDir, "active_trip.json")

fun fakePoints(count: Int, start: Long) = List(count) { i ->
    TripPoint(50.0 + i * 0.0001, 8.0, 40.0, start + i * 1000L, 5f, 120.0)
}
