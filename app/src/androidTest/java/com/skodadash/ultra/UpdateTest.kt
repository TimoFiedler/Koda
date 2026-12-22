package com.skodadash.ultra

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Prüft die Anleitung aus dem README: Daten sichern, neu installieren, zurückspielen. */
@RunWith(AndroidJUnit4::class)
class UpdateTest {
    private fun onlyInPhase(phase: String) =
        assumeTrue(InstrumentationRegistry.getArguments().getString("phase") == phase)

    @Test
    fun writeDataLikeOldVersion() {
        onlyInPhase("3")
        val trip = """{"id":1000,"startTime":1000,"endTime":61000,"distanceMeters":700.0,"durationSec":60,"maxSpeedKmh":50.0,
            "avgSpeedKmh":42.0,"maxG":0.2,"maxAccel":1.0,"maxBrake":1.0,"pointCount":1,"score":12,"customName":"Alt",
            "points":[{"lat":50.0,"lon":8.0,"speedKmh":30.0,"time":5000}]}"""
        app.getSharedPreferences("trips", Context.MODE_PRIVATE).edit().putString("trips_json", "[$trip]").commit()
        runBlocking {
            app.dataStore.edit {
                it[stringPreferencesKey("api_key")] = "erfundener-schluessel"
                it[stringPreferencesKey("vin")] = "TESTTESTTEST12345"
                it[stringPreferencesKey("car_model")] = "OCTAVIA"
            }
        }
    }

    @Test
    fun newVersionKeepsEverything() {
        onlyInPhase("4")
        assertEquals("Alt", TripStorage.get(app).getTrips().single().customName)
        assertEquals(1, TripStorage.get(app).getTripById(1000)!!.points.size)
        runBlocking {
            assertEquals("erfundener-schluessel", SettingsRepository(app).getApiKey())
            assertEquals("TESTTESTTEST12345", SettingsRepository(app).getVin())
            assertEquals("OCTAVIA", SettingsRepository(app).getCarModel())
        }
    }
}
