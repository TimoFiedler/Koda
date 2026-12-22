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
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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

    private fun openTab(id: Int) {
        onView(withId(id)).perform(click())
    }

    private fun eventually(what: String, check: () -> Unit) = waitUntil(what) {
        try {
            check()
            true
        } catch (_: AssertionError) {
            false
        } catch (_: androidx.test.espresso.NoMatchingViewException) {
            false
        }
    }

    @Test
    fun appStartsAndAllTabsOpen() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.connect)).check(matches(isDisplayed()))
            openTab(R.id.nav_drive)
            onView(withId(R.id.speedometer)).check(matches(isDisplayed()))
            openTab(R.id.nav_trips)
            eventually("Hinweis ohne Fahrten") { onView(withId(R.id.emptyText)).check(matches(isDisplayed())) }
            openTab(R.id.nav_stats)
            onView(withId(R.id.totalDistance)).check(matches(isDisplayed()))
            openTab(R.id.nav_settings)
            onView(withId(R.id.vin)).check(matches(isDisplayed()))
            openTab(R.id.nav_home)
            onView(withId(R.id.drive)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun startAndStopTrip() {
        FakeGps().use { gps ->
            ActivityScenario.launch(MainActivity::class.java).use {
                onView(withId(R.id.drive)).perform(scrollTo(), click())
                waitUntil("Fahrt läuft") { TripService.isRunning }
                gps.drive(seconds = 12, kmh = 50.0)
                eventually("Cockpit zeigt die Fahrt") { onView(withId(R.id.tripButton)).check(matches(withText("Fahrt beenden"))) }
                onView(withId(R.id.gpsQuality)).check(matches(withText(containsString("5 m"))))
                onView(withId(R.id.tripButton)).perform(click())
                waitUntil("Fahrt beendet") { !TripService.isRunning }

                val trip = TripStorage.get(app).getTrips().single()
                assertFalse(trip.isAuto)
                assertTrue("Strecke ${trip.distanceMeters} m", trip.distanceMeters in 110.0..190.0)
                assertEquals(50.0, trip.maxSpeedKmh, 1.0)
                assertFalse("Zwischenstand ist aufgeräumt", activeTripFile.exists())

                openTab(R.id.nav_trips)
                eventually("Fahrt steht in der Liste") { onView(withId(R.id.tripName)).check(matches(isDisplayed())) }
            }
        }
    }

    @Test
    fun autoDetectionStartsTripWhileAppIsInBackground() {
        FakeGps().use { gps ->
            ActivityScenario.launch(MainActivity::class.java).use {
                openTab(R.id.nav_drive)
                eventually("Schalter bereit") { onView(withId(R.id.autoInfo)).check(matches(withText(containsString("km/h")))) }
                onView(withId(R.id.autoSwitch)).perform(click())
                waitUntil("Erkennung läuft") { AutoTripService.isRunning }

                InstrumentationRegistry.getInstrumentation().uiAutomation
                    .performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                // Kurz nach dem Verlassen gilt die App noch als sichtbar
                SystemClock.sleep(12_000)

                gps.drive(seconds = 20, kmh = 40.0)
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
            openTab(R.id.nav_drive)
            eventually("Schalter bereit") { onView(withId(R.id.autoInfo)).check(matches(withText(containsString("km/h")))) }
            onView(withId(R.id.autoSwitch)).perform(click())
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
        val intent = Intent(app, TripDetailActivity::class.java).putExtra(TripDetailActivity.EXTRA_ID, start)
        ActivityScenario.launch<TripDetailActivity>(intent).use {
            eventually("Fahrt geladen") { onView(withId(R.id.title)).check(matches(withText("Testfahrt"))) }
            onView(withId(R.id.categoryBusiness)).perform(scrollTo(), click())
            waitUntil("Kategorie gespeichert") { TripStorage.get(app).getTrips().single().category == TripCategory.BUSINESS }
            onView(withId(R.id.delete)).perform(scrollTo(), click())
            assertEquals(1, TripStorage.get(app).getTrips().size)
            onView(withText("Löschen")).inRoot(isDialog()).perform(click())
            waitUntil("Fahrt gelöscht") { TripStorage.get(app).getTrips().isEmpty() }
        }
    }
}
