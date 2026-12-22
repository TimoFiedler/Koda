package com.skodadash.ultra

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.skodadash.ultra.databinding.ActivityTripDetailBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class TripDetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "trip_id"
        private const val TAG = "TripDetailActivity"

        /** So viele Schritte zeigt das Abspielen höchstens, damit es bei langen Fahrten nicht ewig dauert. */
        private const val REPLAY_STEPS = 300
        private const val REPLAY_STEP_MS = 60L
    }

    private lateinit var ui: ActivityTripDetailBinding
    private lateinit var map: TripMap
    private lateinit var trip: TripData
    private var replay: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        Accent.applyTo(this)
        TripMap.configure(this)
        super.onCreate(savedInstanceState)
        ui = ActivityTripDetailBinding.inflate(layoutInflater)
        setContentView(ui.root)
        map = TripMap(ui.map)
        ui.back.setOnClickListener { finish() }

        lifecycleScope.launch {
            val id = intent.getLongExtra(EXTRA_ID, -1)
            val loaded = try {
                val storage = TripStorage.get(this@TripDetailActivity)
                withContext(Dispatchers.IO) { storage.getTripById(id) }
            } catch (e: IOException) {
                Log.e(TAG, "Fahrt nicht lesbar", e)
                null
            }
            if (loaded == null) {
                toast("Diese Fahrt gibt es nicht mehr")
                finish()
                return@launch
            }
            trip = loaded
            showMap()
            showValues()
            showChart()
            listen()
        }
    }

    private fun showMap() {
        map.following = false
        map.showRoute(trip.points)
        trip.events.forEach { event ->
            val (icon, name) = when {
                event.type.endsWith("BRAKE") -> R.drawable.marker_brake to "Bremsen"
                event.type.endsWith("ACCEL") -> R.drawable.marker_accelerate to "Beschleunigen"
                event.type.endsWith("CORNER") -> R.drawable.marker_curve to if (event.value < 0) "Linkskurve" else "Rechtskurve"
                else -> return@forEach
            }
            map.addMarker(event.lat, event.lon, icon) { showInfo("$name · ${Strength.format(abs(event.value))} · ${event.speedKmh.toInt()} km/h") }
        }
        trip.points.firstOrNull()?.let { map.addMarker(it.lat, it.lon, R.drawable.marker_start) { showInfo("Start ${TripFormat.clock(trip.startTime)}") } }
        trip.points.lastOrNull()?.let { map.addMarker(it.lat, it.lon, R.drawable.marker_end) { showInfo("Ziel ${TripFormat.clock(it.time)}") } }
        map.fit(trip.points)
        if (trip.points.isEmpty()) showInfo("Keine Route")

        map.onTouched = {
            showInfo(null)
            ui.mapFit.isVisible = true
            ui.mapNorth.isVisible = map.isRotated
        }
        ui.mapStyle.setOnClickListener {
            map.nextStyle()
            ui.attribution.text = map.attribution
        }
        ui.mapNorth.setOnClickListener {
            map.faceNorth()
            ui.mapNorth.isVisible = false
        }
        ui.mapFit.setOnClickListener {
            map.fit(trip.points)
            ui.mapFit.isVisible = false
            ui.mapNorth.isVisible = false
        }
        ui.mapFull.setOnClickListener { setFullscreen(ui.panel.isVisible) }
        onBackPressedDispatcher.addCallback(this, leaveFullscreen)
    }

    private val leaveFullscreen = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setFullscreen(false)
    }

    private fun setFullscreen(full: Boolean) {
        ui.panel.isVisible = !full
        ui.mapFull.setIconResource(if (full) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen)
        leaveFullscreen.isEnabled = full
        // Hat der Nutzer die Karte noch nicht selbst bewegt, die Route neu einpassen
        if (!ui.mapFit.isVisible) map.fit(trip.points)
    }

    private fun showInfo(text: String?) {
        ui.mapInfo.isVisible = text != null
        ui.mapInfo.text = text
    }

    private fun showTitle() {
        ui.title.text = TripFormat.title(trip)
        ui.subtitle.text = listOfNotNull(
            TripFormat.date(trip.startTime),
            TripFormat.clock(trip.startTime) + trip.endTime?.let { " – ${TripFormat.clock(it)}" }.orEmpty()
        ).joinToString(" · ")
    }

    private suspend fun showValues() {
        showTitle()
        ui.distance.value = TripFormat.distance(trip.distanceMeters)
        ui.duration.value = TripFormat.duration(trip.durationSec)
        ui.average.value = "${trip.avgSpeedKmh.roundToInt()} km/h"
        ui.max.value = "${trip.maxSpeedKmh.roundToInt()} km/h"
        ui.standing.value = trip.standingSec?.let(TripFormat::duration) ?: VehicleText.UNKNOWN

        val settings = SettingsRepository(applicationContext)
        ui.cost.value = TripFormat.euro(CostCalculator.calculate(trip, settings.getEngineType(), settings.getCosts()).costEuro)

        val stats = TripStats(listOf(trip))
        ui.brakes.value = "${stats.brakes}"
        ui.accelerations.value = "${stats.accelerations}"
        ui.curves.value = "${stats.curves}"
        ui.maxBrake.value = Strength.format(trip.maxBrake)
        ui.maxAccel.value = Strength.format(trip.maxAccel)
        ui.maxG.value = "${TripFormat.decimal(trip.maxG, 2)} G"

        ui.name.setText(trip.customName)
        ui.notes.setText(trip.notes)
        when (trip.category) {
            TripCategory.PRIVATE -> ui.categories.check(R.id.categoryPrivate)
            TripCategory.COMMUTE -> ui.categories.check(R.id.categoryCommute)
            TripCategory.BUSINESS -> ui.categories.check(R.id.categoryBusiness)
            TripCategory.NONE -> ui.categories.clearCheck()
        }
    }

    private fun showChart() {
        ui.chartCard.isVisible = trip.points.size > 1
        ui.speedChart.show(trip.points, step = 20, fromZero = true) { it.speedKmh }
        ui.speedBar.isVisible = trip.speedBands.isNotEmpty()
        ui.speedBar.showBands(trip.speedBands)
        ui.speedBands.showBands(trip.speedBands)
        // Punkte ohne Höhe würden die Kurve auf null ziehen
        val withAltitude = trip.points.size > 1 && trip.points.all { it.altitude != 0.0 }
        ui.altitudeCard.isVisible = withAltitude
        if (withAltitude) ui.altitudeChart.show(trip.points, step = 10, fromZero = false) { it.altitude }
        for (chart in listOf(ui.speedChart, ui.altitudeChart)) chart.onSelect = { index ->
            replay?.cancel()
            select(index)
        }
        select(-1)
        ui.replay.setOnClickListener { if (replay?.isActive == true) replay?.cancel() else startReplay() }
    }

    /** Zeigt eine Stelle in beiden Kurven und auf der Karte, -1 hebt die Auswahl auf. */
    private fun select(index: Int) {
        ui.speedChart.select(index)
        ui.altitudeChart.select(index)
        val point = trip.points.getOrNull(index)
        if (point == null) {
            map.hidePosition()
            ui.speedInfo.text = null
            ui.altitudeInfo.text = Elevation.ascent(trip.points)?.let { "↑ ${it.roundToInt()} m" }
            return
        }
        map.showPosition(point.lat, point.lon)
        ui.speedInfo.text = "${TripFormat.clock(point.time)} · ${point.speedKmh.roundToInt()} km/h"
        ui.altitudeInfo.text = "${point.altitude.roundToInt()} m"
    }

    private fun startReplay() {
        val indices = TrackThinner.thin(trip.points.indices.toList(), REPLAY_STEPS)
        ui.replay.setIconResource(R.drawable.ic_stop)
        replay = lifecycleScope.launch {
            try {
                for (index in indices) {
                    select(index)
                    delay(REPLAY_STEP_MS)
                }
            } finally {
                select(-1)
                ui.replay.setIconResource(R.drawable.ic_play)
            }
        }
    }

    private fun listen() {
        ui.categories.setOnCheckedStateChangeListener { _, checked ->
            val category = when (checked.firstOrNull()) {
                R.id.categoryPrivate -> TripCategory.PRIVATE
                R.id.categoryCommute -> TripCategory.COMMUTE
                R.id.categoryBusiness -> TripCategory.BUSINESS
                else -> TripCategory.NONE
            }
            change { it.copy(category = category) }
        }
        ui.save.setOnClickListener {
            val name = ui.name.text.toString().trim()
            val notes = ui.notes.text.toString().trim()
            if (change { it.copy(customName = name, notes = notes) }) toast("Gespeichert")
            showTitle()
        }
        ui.openMaps.isEnabled = trip.points.isNotEmpty()
        ui.openMaps.setOnClickListener {
            val start = trip.points.first()
            val end = trip.points.last()
            val uri = String.format(Locale.US, "https://www.google.com/maps/dir/%.6f,%.6f/%.6f,%.6f/", start.lat, start.lon, end.lat, end.lon)
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "Keine App für Karten", e)
                toast("Keine Karten-App gefunden")
            }
        }
        ui.exportGpx.setOnClickListener {
            val name = "Fahrt_${SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.GERMANY).format(Date(trip.startTime))}.gpx"
            if (!FileSharing.share(this, name, "application/gpx+xml", GpxWriter.write(trip), "GPX teilen")) toast("Teilen nicht möglich")
        }
        ui.share.setOnClickListener {
            val text = "${ui.title.text}: ${TripFormat.distance(trip.distanceMeters)} in ${TripFormat.duration(trip.durationSec)}, " +
                "Schnitt ${trip.avgSpeedKmh.roundToInt()} km/h"
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Teilen"))
        }
        ui.delete.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Fahrt löschen")
                .setMessage("Diese Fahrt wird endgültig gelöscht.")
                .setPositiveButton("Löschen") { _, _ ->
                    TripStorage.get(this).deleteTrip(trip.id)
                    finish()
                }
                .setNegativeButton("Abbrechen", null)
                .show()
        }
    }

    private fun change(edit: (TripData) -> TripData): Boolean {
        val saved = try {
            TripStorage.get(this).update(trip.id, edit)
        } catch (e: IOException) {
            Log.e(TAG, "Änderung nicht gespeichert", e)
            false
        }
        if (saved) trip = edit(trip) else toast("Speichern fehlgeschlagen")
        return saved
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    override fun onResume() {
        super.onResume()
        ui.map.onResume()
    }

    override fun onPause() {
        replay?.cancel()
        ui.map.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        map.close()
        super.onDestroy()
    }
}
