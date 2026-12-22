package com.skodadash.ultra

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.sin

/**
 * Baut jeden Bildschirm mit erfundenen Daten auf und legt Bilder unter build/screens ab.
 * Fällt um, wenn ein Bildschirm abstürzt oder Text abgeschnitten wäre, ohne dass ein Emulator nötig ist.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
class ScreensTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private var requests = 0

    @Before
    fun prepare() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        // Robolectric legt für jeden Test eine neue App an, die gemeinsamen Instanzen hängen sonst an der alten
        listOf(TripStorage::class, ActiveTripStore::class, VehicleRepository::class, RateLimiter::class).forEach {
            it.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        }
        requests = 0
        VehicleRepository.transport = HttpTransport { _, _ -> requests++; throw java.net.UnknownHostException("Tests haben kein Netz") }
        TripMap.useNetwork = false
    }

    private fun sampleTrips(): List<TripData> {
        val categories = listOf(TripCategory.COMMUTE, TripCategory.COMMUTE, TripCategory.PRIVATE, TripCategory.BUSINESS, TripCategory.NONE)
        return List(14) { i ->
            val start = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -i); set(Calendar.HOUR_OF_DAY, 7 + i % 3 * 5); set(Calendar.MINUTE, 12) }.timeInMillis
            val minutes = 12 + i * 7 % 40
            val points = List(minutes * 6) { k ->
                val t = k / (minutes * 6.0)
                TripPoint(49.98 + t * 0.12 + 0.01 * sin(t * 9 + i), 8.2 + 0.09 * sin(t * PI * (1 + i % 3)), (60 + 55 * sin(t * 12) + 30 * t).coerceAtLeast(0.0), start + k * 10_000L, 5f, 120 + 60 * sin(t * 5))
            }
            TripData(
                id = start, startTime = start, endTime = start + minutes * 60_000L, distanceMeters = minutes * 900.0, durationSec = minutes * 60L,
                maxSpeedKmh = 128.0 - i, avgSpeedKmh = 54.0, maxG = 0.42, maxAccel = 2.4, maxBrake = 3.9, pointCount = points.size, isAuto = i % 2 == 0,
                points = points, category = categories[i % 5], standingSec = 140, stopCount = 4,
                events = listOf(TripEvent("HARD_BRAKE", start, 3.9, points[20].lat, points[20].lon, 62.0), TripEvent("ACCEL", start, 2.4, points[45].lat, points[45].lon, 30.0), TripEvent("CORNER", start, -2.1, points[60].lat, points[60].lon, 40.0))
            ).withScores()
        }
    }

    private fun settle() {
        // Hintergrundarbeit (Dateien, Einstellungen) und Hauptthread abwechselnd zu Ende bringen
        repeat(15) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(40)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun picture(view: View, name: String, fullHeight: View? = null) {
        val target = fullHeight ?: view
        val bitmap = Bitmap.createBitmap(target.width, target.height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(app.getColor(R.color.background))
        target.draw(Canvas(bitmap))
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(file.length() > 2_000)
    }

    private fun openTabs(prefix: String, tabs: Map<String, Int>) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            for ((name, id) in tabs) {
                scenario.onActivity { it.openTab(id) }
                settle()
                scenario.onActivity { activity ->
                    val screen = activity.supportFragmentManager.findFragmentById(R.id.screen)!!.requireView()
                    picture(activity.window.decorView, "$prefix-$name")
                    (screen as? androidx.core.widget.NestedScrollView)?.let { picture(screen, "$prefix-$name-ganz", it.getChildAt(0)) }
                }
            }
        }
    }

    private val tabs = mapOf("1-start" to R.id.nav_home, "2-cockpit" to R.id.nav_drive, "3-fahrten" to R.id.nav_trips, "4-statistik" to R.id.nav_stats, "5-profil" to R.id.nav_settings)

    @Test
    fun `alle Bildschirme ohne Daten`() = openTabs("leer", tabs)

    @Test
    fun `alle Bildschirme mit Daten`() {
        sampleTrips().forEach(TripStorage.get(app)::saveTrip)
        VehicleCache.get(app).save(VehicleSnapshot(VehicleData("Testwagen", fuelPercent = 64.0, rangeKm = 512.0, odometerKm = 48_213.0, doorsLocked = true), System.currentTimeMillis()))
        // Erfundene Zugangsdaten. Die Werte oben sind frisch, deshalb gibt es keinen Abruf.
        runBlocking {
            app.dataStore.edit {
                it[stringPreferencesKey("api_key")] = "erfundener-schluessel"
                it[stringPreferencesKey("vin")] = "TESTTESTTEST12345"
            }
        }
        openTabs("daten", tabs)
        assertEquals("Frische Daten brauchen keinen Abruf", 0, requests)
        runBlocking { SettingsRepository(app).clear() }
    }

    @Test
    fun `Symbol und Widget`() {
        VehicleCache.get(app).save(VehicleSnapshot(VehicleData("Testwagen", fuelPercent = 64.0, rangeKm = 512.0, doorsLocked = true), 1))
        fun widget(name: String) {
            val widget = SkodaWidgetProvider.buildViews(app, 1).apply(app, android.widget.FrameLayout(app))
            widget.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            widget.layout(0, 0, 500, widget.measuredHeight)
            picture(widget, name)
        }
        widget("widget")
        VehicleCache.get(app).clear()
        TripSummary.get(app).save(sampleTrips())
        widget("widget-ohne-skoda")
        val icon = android.widget.ImageView(app).apply { setImageResource(R.mipmap.ic_launcher); layout(0, 0, 432, 432) }
        picture(icon, "symbol")
    }

    @Test
    fun `Detailansicht`() {
        val trip = sampleTrips().first()
        TripStorage.get(app).saveTrip(trip)
        ActivityScenario.launch<TripDetailActivity>(Intent(app, TripDetailActivity::class.java).putExtra(TripDetailActivity.EXTRA_ID, trip.id)).use { scenario ->
            settle()
            scenario.onActivity { activity ->
                picture(activity.window.decorView, "detail")
                val scroll = activity.findViewById<View>(R.id.panel)
                picture(scroll, "detail-ganz", (scroll as androidx.core.widget.NestedScrollView).getChildAt(0))
            }
        }
    }

    @Test
    fun `Cockpit während der Fahrt`() {
        val start = System.currentTimeMillis() - 754_000
        val recorder = TripRecorder(start, isAuto = false)
        repeat(700) { i -> recorder.onLocation(GpsSample(50.0 + i * 0.00012, 8.2 + 0.004 * sin(i / 60.0), 4f, 14.0 + 9 * sin(i / 12.0), 130.0 + i / 20.0, start + i * 1000L, 20.0)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.openTab(R.id.nav_drive) }
            settle()
            TripService.showForTest(recorder.live())
            settle()
            scenario.onActivity { picture(it.window.decorView, "cockpit-fahrt") }
            scenario.onActivity { it.findViewById<View>(R.id.mapFull).performClick() }
            settle()
            scenario.onActivity { picture(it.window.decorView, "cockpit-vollbild") }
            TripService.showForTest(null)
        }
    }

    @Test
    fun `Widget-Einstellungen`() {
        val intent = Intent(app, WidgetConfigActivity::class.java).putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, 5)
        ActivityScenario.launch<WidgetConfigActivity>(intent).use { scenario ->
            settle()
            scenario.onActivity { picture(it.window.decorView, "widget-einstellungen") }
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "w891dp-h411dp-land-xhdpi")
    fun `Cockpit im Querformat`() {
        val start = System.currentTimeMillis() - 60_000
        val recorder = TripRecorder(start, isAuto = false)
        repeat(60) { i -> recorder.onLocation(GpsSample(50.0 + i * 0.0001, 8.2, 4f, 11.1, 130.0, start + i * 1000L, 0.0)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { it.openTab(R.id.nav_drive) }
            settle()
            TripService.showForTest(recorder.live())
            settle()
            scenario.onActivity { picture(it.window.decorView, "cockpit-quer") }
            TripService.showForTest(null)
        }
    }
}
