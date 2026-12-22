package com.skodadash.ultra

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.TextView
import android.widget.Toast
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
        map.showRoute(trip.points)
        trip.events.filter { it.type.startsWith("HARD") || it.type.startsWith("SHARP") }.forEach { event ->
            map.addMarker(event.lat, event.lon, R.drawable.marker_event) { showInfo("${eventName(event.type)}: ${TripFormat.decimal(abs(event.value))} m/s² bei ${event.speedKmh.toInt()} km/h") }
        }
        trip.points.firstOrNull()?.let { map.addMarker(it.lat, it.lon, R.drawable.marker_start) { showInfo("Start ${TripFormat.clock(trip.startTime)}") } }
        trip.points.lastOrNull()?.let { map.addMarker(it.lat, it.lon, R.drawable.marker_end) { showInfo("Ziel ${TripFormat.clock(it.time)}") } }
        map.fit(trip.points)
        if (trip.points.isEmpty()) showInfo("Zu dieser Fahrt gibt es keine Route")

        ui.legend.isVisible = trip.points.size > 1
        SpeedColor.STEPS.forEach { step ->
            ui.legend.addView(TextView(this).apply {
                text = step.label
                textSize = 11f
                setTextColor(step.color)
                setPadding(dp(4f).toInt(), 0, dp(4f).toInt(), 0)
            })
        }
        ui.mapStyle.setOnClickListener {
            map.style = MapStyle.entries[(map.style.ordinal + 1) % MapStyle.entries.size]
            ui.attribution.text = if (map.style == MapStyle.SATELLITE) "© Esri" else "© OpenStreetMap"
        }
    }

    private fun showInfo(text: String?) {
        ui.mapInfo.isVisible = text != null
        ui.mapInfo.text = text
    }

    private fun showTitle() {
        ui.title.text = trip.customName.ifEmpty { StatsHelper.suggestTripName(trip) }
        ui.subtitle.text = listOfNotNull(
            TripFormat.date(trip.startTime),
            TripFormat.clock(trip.startTime) + trip.endTime?.let { " – ${TripFormat.clock(it)}" }.orEmpty(),
            if (trip.isAuto) "automatisch" else "manuell"
        ).joinToString(" · ")
    }

    private suspend fun showValues() {
        showTitle()
        ui.distance.value = TripFormat.distance(trip.distanceMeters)
        ui.duration.value = TripFormat.duration(trip.durationSec)
        ui.average.value = "${trip.avgSpeedKmh.roundToInt()} km/h"
        ui.max.value = "${trip.maxSpeedKmh.roundToInt()} km/h"
        ui.standing.value = trip.standingSec?.let(TripFormat::duration) ?: VehicleText.UNKNOWN
        ui.ascent.value = Elevation.ascent(trip.points)?.let { "${it.roundToInt()} m" } ?: VehicleText.UNKNOWN

        val settings = SettingsRepository(applicationContext)
        val engine = settings.getEngineType()
        val cost = CostCalculator.calculate(trip, engine, settings.getCosts())
        ui.cost.value = TripFormat.euro(cost.costEuro)
        ui.consumption.value = listOfNotNull(
            "${TripFormat.decimal(cost.fuelLiters, 2)} L".takeIf { engine != EngineType.ELECTRIC },
            "${TripFormat.decimal(cost.kwh)} kWh".takeIf { engine != EngineType.COMBUSTION }
        ).joinToString(" + ")
        ui.co2.value = "${TripFormat.decimal(cost.co2Kg)} kg"
        ui.efficiency.value = cost.efficiency

        ui.score.value = "${trip.score}"
        ui.style.value = trip.getDrivingStyle()
        ui.maxBrake.value = "${TripFormat.decimal(trip.maxBrake)} m/s²"
        ui.maxAccel.value = "${TripFormat.decimal(trip.maxAccel)} m/s²"
        ui.behavior.text = StatsHelper.getDrivingBehavior(trip).entries.joinToString("\n") { "${it.key}: ${it.value}" }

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
        ui.chart.show(trip.points)
        ui.chart.onSelect = { point ->
            replay?.cancel()
            showPoint(point)
        }
        ui.replay.setOnClickListener { if (replay?.isActive == true) replay?.cancel() else startReplay() }
    }

    private fun showPoint(point: TripPoint?) {
        if (point == null) {
            map.hidePosition()
            ui.chartInfo.text = "Mit dem Finger über die Kurve fahren"
            return
        }
        map.showPosition(point.lat, point.lon, follow = false)
        ui.chartInfo.text = listOfNotNull(
            TripFormat.clock(point.time),
            "${point.speedKmh.roundToInt()} km/h",
            "${point.altitude.roundToInt()} m Höhe".takeIf { point.altitude != 0.0 }
        ).joinToString(" · ")
    }

    private fun startReplay() {
        val indices = TrackThinner.thin(trip.points.indices.toList(), REPLAY_STEPS)
        ui.replay.text = "Stopp"
        ui.replay.setIconResource(R.drawable.ic_stop)
        replay = lifecycleScope.launch {
            try {
                for (index in indices) {
                    ui.chart.select(index)
                    showPoint(trip.points[index])
                    delay(REPLAY_STEP_MS)
                }
            } finally {
                ui.chart.select(-1)
                showPoint(null)
                ui.replay.text = "Abspielen"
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
                "Schnitt ${trip.avgSpeedKmh.roundToInt()} km/h, ${trip.score} Punkte"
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

    private fun eventName(type: String) = when (type) {
        "HARD_BRAKE" -> "Starke Bremsung"
        "HARD_ACCEL" -> "Starkes Beschleunigen"
        "SHARP_CORNER" -> "Schnelle Kurve"
        else -> type
    }

    private fun dp(value: Float) = ui.root.dp(value)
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
        ui.map.onDetach()
        super.onDestroy()
    }
}
