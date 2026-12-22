package com.skodadash.ultra

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.hamcrest.Matchers.allOf
import org.hamcrest.Matchers.containsString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Bedient die App wie ein Nutzer. Es sind keine Zugangsdaten hinterlegt, also geht nichts an den Skoda-Server. */
@RunWith(AndroidJUnit4::class)
class AppFlowTest {
    @get:Rule
    val permissions = permissionRule()

    @Before
    fun reset() = resetApp()

    @After
    fun cleanUp() = resetApp()

    private fun openTab(name: String) {
        onView(allOf(withText(name), isDescendantOfA(withId(R.id.tabLayout)))).perform(click())
    }

    private fun startTripFromDashboard() {
        openTab("Tracker")
        openTab("Dashboard")
        onView(withId(R.id.btnStartTrip)).perform(scrollTo(), click())
        waitUntil("Fahrt läuft") { TripService.isRunning }
    }

    @Test
    fun appStartsAndAllTabsOpen() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.btnLogin)).check(matches(isEnabled()))
            openTab("Tracker")
            onView(withId(R.id.tvTotalDistance)).check(matches(isDisplayed()))
            openTab("Profil")
            onView(withId(R.id.etFinSettings)).check(matches(isDisplayed()))
            openTab("Dashboard")
            onView(withId(R.id.tvRange)).check(matches(isDisplayed()))
            onView(withId(R.id.tvRange)).check(matches(withText("--")))
        }
    }

    @Test
    fun startAndStopTrip() {
        FakeGps().use { gps ->
            ActivityScenario.launch(MainActivity::class.java).use {
                startTripFromDashboard()
                gps.drive(seconds = 12, kmh = 50.0)
                onView(withId(R.id.btnStopTrip)).perform(scrollTo())
                waitUntil("Knopf zum Beenden aktiv") {
                    runCatching { onView(withId(R.id.btnStopTrip)).check(matches(isEnabled())) }.isSuccess
                }
                onView(withId(R.id.btnStopTrip)).perform(click())
                waitUntil("Fahrt beendet") { !TripService.isRunning }

                val trip = TripStorage.get(app).getTrips().single()
                assertFalse(trip.isAuto)
                assertTrue("Strecke ${trip.distanceMeters} m", trip.distanceMeters in 50.0..200.0)
                assertEquals(50.0, trip.maxSpeedKmh, 1.0)
                assertFalse("Zwischenstand ist aufgeräumt", activeTripFile.exists())

                openTab("Tracker")
                waitUntil("Fahrt steht in der Liste") {
                    runCatching { onView(withId(R.id.tvTileType)).check(matches(withText(containsString("Manuell")))) }.isSuccess
                }
            }
        }
    }

    @Test
    fun autoDetectionStartsTripWhileAppIsInBackground() {
        FakeGps().use { gps ->
            ActivityScenario.launch(MainActivity::class.java).use {
                openTab("Tracker")
                openTab("Dashboard")
                onView(withId(R.id.swAutoTrip)).perform(scrollTo(), click())
                waitUntil("Erkennung läuft") { AutoTripService.isRunning }

                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                // Kurz nach dem Verlassen gilt die App noch als sichtbar
                SystemClock.sleep(12_000)

                gps.drive(seconds = 5, kmh = 40.0)
                waitUntil("Auto-Fahrt läuft") { TripService.isRunning && TripService.isAutoStarted }
                gps.drive(seconds = 10, kmh = 40.0)
                TripControl.stopTrip(app)
                waitUntil("Fahrt beendet") { !TripService.isRunning }
            }
        }
        val trip = TripStorage.get(app).getTrips().single()
        assertTrue(trip.isAuto)
        assertTrue("Im Hintergrund kamen GPS-Daten an: ${trip.distanceMeters} m", trip.distanceMeters > 30)
    }

    @Test
    fun enablingAutoDetectionExplainsBackgroundLocation() {
        app.getSharedPreferences("hints", 0).edit().clear().commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            openTab("Profil")
            onView(withId(R.id.swAutoTripSettings)).perform(scrollTo(), click())
            onView(withText("Nicht jetzt")).inRoot(isDialog()).perform(click())
            waitUntil("Erkennung läuft") { AutoTripService.isRunning }
        }
    }

    @Test
    fun interruptedTripIsFinishedOnNextStart() {
        writeInterruptedTrip(savedAt = System.currentTimeMillis() - 3_600_000)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Fahrt gesichert") { TripStorage.get(app).getTrips().size == 1 }
        }
        assertFalse(TripService.isRunning)
        assertEquals(60L, TripStorage.get(app).getTrips().single().durationSec)
    }

    @Test
    fun freshlyInterruptedTripContinues() {
        writeInterruptedTrip(savedAt = System.currentTimeMillis() - 5_000)
        ActivityScenario.launch(MainActivity::class.java).use {
            waitUntil("Fahrt läuft weiter") { TripService.isRunning }
            TripControl.stopTrip(app)
            waitUntil("Fahrt beendet") { !TripService.isRunning }
        }
        val trip = TripStorage.get(app).getTrips().single()
        assertTrue("Teil vor dem Abbruch ist enthalten", trip.distanceMeters > 500)
        assertTrue(trip.durationSec >= 65)
    }

    private fun writeInterruptedTrip(savedAt: Long) {
        val start = savedAt - 60_000
        val recorder = TripRecorder(start, isAuto = false)
        fakePoints(60, start).forEach { recorder.onLocation(GpsSample(it.lat, it.lon, 5f, 11.0, 120.0, it.time)) }
        activeTripFile.writeText(recorder.toJson(savedAt).toString())
    }

    @Test
    fun tripDetailOpensAndDeletesAfterConfirmation() {
        val start = 1_700_000_000_000L
        TripStorage.get(app).saveTrip(
            TripData(
                id = start, startTime = start, endTime = start + 60_000, distanceMeters = 650.0, durationSec = 60,
                maxSpeedKmh = 40.0, avgSpeedKmh = 39.0, maxG = 0.2, maxAccel = 0.0, maxBrake = 2.0, pointCount = 60,
                points = fakePoints(60, start), events = listOf(TripEvent("BRAKE", start + 5, 2.0, 50.0, 8.0, 40.0)), customName = "Testfahrt"
            )
        )
        val intent = Intent(app, TripDetailActivity::class.java).putExtra("trip_id", start)
        ActivityScenario.launch<TripDetailActivity>(intent).use {
            onView(withId(R.id.tvDetailTitle)).check(matches(withText("Testfahrt")))
            onView(withId(R.id.btnDeleteTrip)).perform(scrollTo(), click())
            assertEquals(1, TripStorage.get(app).getTrips().size)
            onView(withText("Löschen")).inRoot(isDialog()).perform(click())
            waitUntil("Fahrt gelöscht") { TripStorage.get(app).getTrips().isEmpty() }
        }
    }
}
