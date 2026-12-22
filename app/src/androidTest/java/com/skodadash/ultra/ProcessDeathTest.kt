package com.skodadash.ultra

import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Echter Abbruch mitten in der Fahrt. Android beendet den Prozess am Ende jedes Testlaufs, deshalb
 * braucht es zwei getrennte Läufe, siehe scripts/emulator-test.sh.
 */
@RunWith(AndroidJUnit4::class)
class ProcessDeathTest {
    @get:Rule
    val permissions = permissionRule()

    private fun onlyInPhase(phase: String) =
        assumeTrue(InstrumentationRegistry.getArguments().getString("phase") == phase)

    @Test
    fun startTripAndGetKilled() {
        onlyInPhase("1")
        resetApp()
        FakeGps().use { gps ->
            val intent = Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            InstrumentationRegistry.getInstrumentation().startActivitySync(intent)
            assertTrue(TripControl.startTrip(app))
            waitUntil("Fahrt läuft") { TripService.isRunning }
            gps.drive(seconds = 25, kmh = 50.0)
        }
        assertTrue(TripStorage.get(app).getTrips().isEmpty())
    }

    @Test
    fun tripIsStillThere() {
        onlyInPhase("2")
        assertTrue("Zwischenstand liegt noch da", activeTripFile.exists())
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Fahrt läuft weiter") { TripService.isRunning }
            TripControl.stopTrip(app)
            waitUntil("Fahrt beendet") { !TripService.isRunning }
        }
        val trip = TripStorage.get(app).getTrips().single()
        assertTrue("Strecke ${trip.distanceMeters} m", trip.distanceMeters > 80)
        resetApp()
    }
}
