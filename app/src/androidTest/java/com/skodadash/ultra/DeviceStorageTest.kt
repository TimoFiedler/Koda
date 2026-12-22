package com.skodadash.ultra

import android.content.Context
import android.widget.FrameLayout
import android.widget.TextView
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Was nur auf einem Gerät prüfbar ist: Android Keystore, echte SharedPreferences, RemoteViews. */
@RunWith(AndroidJUnit4::class)
class DeviceStorageTest {
    @Before
    fun reset() = resetApp()

    @After
    fun cleanUp() = resetApp()

    @Test
    fun plainCredentialsFromOldVersionAreEncryptedAndKept() = runBlocking {
        app.dataStore.edit {
            it[stringPreferencesKey("api_key")] = "erfundener-schluessel"
            it[stringPreferencesKey("vin")] = "TESTTESTTEST12345"
            it[stringPreferencesKey("car_model")] = "OCTAVIA"
        }
        val file = File(app.filesDir, "datastore/settings.preferences_pb")
        assertTrue("erfundener-schluessel" in file.readBytes().decodeToString())

        assertEquals("erfundener-schluessel", SettingsRepository(app).getApiKey())
        assertEquals("TESTTESTTEST12345", SettingsRepository(app).getVin())

        val text = file.readBytes().decodeToString()
        assertFalse("erfundener-schluessel" in text)
        assertFalse("TESTTESTTEST12345" in text)
        assertEquals("erfundener-schluessel", SettingsRepository(app).getApiKey())
        assertEquals("OCTAVIA", SettingsRepository(app).getCarModel())
    }

    @Test
    fun tripsFromOldVersionAreMigrated() {
        val prefs = app.getSharedPreferences("trips", Context.MODE_PRIVATE)
        val point = JSONObject().put("lat", 50.0).put("lon", 8.0).put("speedKmh", 30.0).put("time", 5L).put("accuracy", 5.0).put("altitude", 100.0)
        val trip = JSONObject().put("id", 1_000L).put("startTime", 1_000L).put("endTime", 61_000L)
            .put("distanceMeters", 700.0).put("durationSec", 60L).put("maxSpeedKmh", 50.0).put("avgSpeedKmh", 42.0)
            .put("maxG", 0.2).put("maxAccel", 1.0).put("maxBrake", 1.0).put("pointCount", 1).put("score", 12)
            .put("customName", "Alt").put("points", JSONArray().put(point))
        prefs.edit().putString("trips_json", JSONArray().put(trip).toString()).commit()

        val storage = TripStorage(File(app.filesDir, "trips"), PrefsStore(prefs))

        assertEquals("Alt", storage.getTrips().single().customName)
        assertEquals(50.0, storage.getTripById(1_000)!!.points.single().lat, 0.0)
        assertNull(prefs.getString("trips_json", null))
    }

    @Test
    fun widgetInflatesAndShowsUnknownLock() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            VehicleCache.get(app).engine = EngineType.COMBUSTION
            VehicleCache.get(app).save(VehicleSnapshot(VehicleData("Testwagen", fuelPercent = 55.0, rangeKm = 480.0), 1))
            // apply lädt das Layout mit denselben Regeln wie der Startbildschirm
            val view = SkodaWidgetProvider.buildViews(app, 4711).apply(app, FrameLayout(app))
            assertEquals("TESTWAGEN", view.findViewById<TextView>(R.id.tvWidgetTitle).text.toString())
            assertEquals("55% Tank", view.findViewById<TextView>(R.id.tvWidgetBattery).text.toString())
            assertEquals("480 km Reichweite", view.findViewById<TextView>(R.id.tvWidgetRange).text.toString())
            assertEquals("Unbekannt", view.findViewById<TextView>(R.id.tvWidgetLock).text.toString())

            // Ohne Skoda: Fahrten der letzten 7 Tage
            VehicleCache.get(app).clear()
            TripSummary(PrefsStore(app.getSharedPreferences("trip_summary", Context.MODE_PRIVATE))).save(emptyList())
            val tracker = SkodaWidgetProvider.buildViews(app, 4711).apply(app, FrameLayout(app))
            assertEquals("FAHRTEN", tracker.findViewById<TextView>(R.id.tvWidgetTitle).text.toString())
            assertEquals("0 m", tracker.findViewById<TextView>(R.id.tvWidgetBattery).text.toString())
        }
    }
}
