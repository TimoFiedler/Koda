package com.skodadash.ultra

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.skodadash.ultra.databinding.FragmentStatsBinding
import com.skodadash.ultra.databinding.ItemBandBinding
import com.skodadash.ultra.databinding.ItemRecordBinding
import com.skodadash.ultra.databinding.ItemShareBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

class StatsFragment : Fragment(R.layout.fragment_stats) {
    private var trips: List<TripData> = emptyList()
    private var engine = EngineType.DEFAULT
    private var costs = CostSettings.defaults(EngineType.DEFAULT)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentStatsBinding.bind(view)
        ui.period.addOnButtonCheckedListener { _, _, checked -> if (checked) show(ui) }
        ui.metric.setOnCheckedStateChangeListener { _, _ -> show(ui) }
        viewLifecycleOwner.lifecycleScope.launch {
            val settings = SettingsRepository(requireContext().applicationContext)
            engine = settings.getEngineType()
            costs = settings.getCosts()
            trips = try {
                val storage = TripStorage.get(requireContext())
                withContext(Dispatchers.IO) { storage.getTrips() }
            } catch (e: IOException) {
                Log.e("StatsFragment", "Fahrten nicht lesbar", e)
                emptyList()
            }
            show(ui)
        }
    }

    private fun show(ui: FragmentStatsBinding) {
        val period = when (ui.period.checkedButtonId) {
            R.id.periodMonth -> StatsPeriod.MONTH
            R.id.periodYear -> StatsPeriod.YEAR
            R.id.periodAll -> StatsPeriod.ALL
            else -> StatsPeriod.WEEK
        }
        val metric = when (ui.metric.checkedChipId) {
            R.id.metricTime -> StatsMetric.TIME
            R.id.metricTrips -> StatsMetric.TRIPS
            else -> StatsMetric.DISTANCE
        }
        val result = PeriodStats.of(trips, period, metric = metric)
        val stats = result.stats
        ui.total.text = metric.format(metric.of(stats.trips))
        ui.change.text = result.changePercent?.let { "${if (it > 0) "+" else ""}$it %" }.orEmpty()
        ui.chart.show(result.bars, metric::format)
        ui.content.isVisible = stats.trips.isNotEmpty()
        ui.empty.isVisible = stats.trips.isEmpty()
        if (stats.trips.isEmpty()) return

        ui.trips.value = "${stats.trips.size}"
        ui.duration.value = TripFormat.duration(stats.totalMinutes * 60)
        ui.averageDistance.value = TripFormat.distance(stats.averageKm * 1000)
        ui.maxSpeed.value = "${stats.maxSpeedKmh.roundToInt()} km/h"
        ui.averageSpeed.value = "${stats.averageSpeedKmh.roundToInt()} km/h"
        ui.standing.value = stats.standingMinutes?.let { TripFormat.duration(it * 60) } ?: VehicleText.UNKNOWN

        ui.speedCard.isVisible = stats.speedBands.isNotEmpty()
        ui.speedBar.showBands(stats.speedBands)
        ui.speedBands.showBands(stats.speedBands)

        ui.brakes.value = "${stats.brakes}"
        ui.accelerations.value = "${stats.accelerations}"
        ui.curves.value = "${stats.curves}"
        ui.maxBrake.value = Strength.format(stats.maxBrake)
        ui.maxAccel.value = Strength.format(stats.maxAccel)
        ui.maxG.value = "${TripFormat.decimal(stats.maxG, 2)} G"

        ui.heatmap.show(stats.byWeekdayAndHour)
        showRecords(ui, stats.trips)
        showCategories(ui, stats)

        val cost = CostCalculator.calculateTotal(stats.trips, engine, costs)
        ui.cost.value = TripFormat.euro(cost.costEuro)
        ui.costPer100.value = TripFormat.euro(cost.costEuro / stats.totalKm * 100)
        ui.consumption.value = CostText.consumption(cost, engine)
    }

    private fun showRecords(ui: FragmentStatsBinding, trips: List<TripData>) {
        ui.records.removeAllViews()
        fun add(name: String, icon: Int, trip: TripData?, value: (TripData) -> String) {
            if (trip == null) return
            val row = ItemRecordBinding.inflate(layoutInflater, ui.records, true)
            row.recordIcon.setImageResource(icon)
            row.recordName.text = name
            row.recordDate.text = TripFormat.title(trip)
            row.recordValue.text = value(trip)
            row.root.setOnClickListener { requireContext().openTrip(trip.id) }
        }
        add("Höchstes Tempo", R.drawable.ic_speed, trips.maxByOrNull { it.maxSpeedKmh }) { "${it.maxSpeedKmh.roundToInt()} km/h" }
        add("Weiteste Fahrt", R.drawable.ic_distance, trips.maxByOrNull { it.distanceMeters }) { TripFormat.distance(it.distanceMeters) }
        add("Längste Fahrt", R.drawable.ic_time, trips.maxByOrNull { it.durationSec }) { TripFormat.duration(it.durationSec) }
        add("Schnellster Schnitt", R.drawable.ic_average, trips.filter { it.distanceMeters >= 2_000 }.maxByOrNull { it.avgSpeedKmh }) { "${it.avgSpeedKmh.roundToInt()} km/h" }
        add("Stärkste Bremsung", R.drawable.ic_brake, trips.maxByOrNull { it.maxBrake }?.takeIf { it.maxBrake > 0 }) { Strength.format(it.maxBrake) }
    }

    private fun showCategories(ui: FragmentStatsBinding, stats: TripStats) {
        ui.categoryCard.isVisible = stats.byCategory.isNotEmpty()
        ui.categories.removeAllViews()
        for ((category, km) in stats.byCategory) {
            val row = ItemShareBinding.inflate(layoutInflater, ui.categories, true)
            row.shareName.text = if (category == TripCategory.NONE) "Ohne Kategorie" else category.label
            row.shareValue.text = TripFormat.distance(km * 1000)
            row.shareBar.max = 1000
            row.shareBar.progress = (km / stats.totalKm * 1000).roundToInt()
        }
    }
}

/** Tempostufen als Balken und als Liste mit Zeiten, in Statistik und Detailansicht. */
fun SegmentBarView.showBands(seconds: List<Int>) = show(SpeedColor.STEPS.zip(seconds) { step, value -> step.color to value.toDouble() })

fun ViewGroup.showBands(seconds: List<Int>) {
    removeAllViews()
    SpeedColor.STEPS.zip(seconds).filter { it.second > 0 }.forEach { (step, value) ->
        val row = ItemBandBinding.inflate(LayoutInflater.from(context), this, true)
        row.swatch.background.mutate().setTint(step.color)
        row.bandName.text = context.getString(R.string.speed_band, step.label)
        row.bandValue.text = TripFormat.duration(value.toLong())
    }
}

object Strength {
    fun format(value: Double): String = if (value <= 0) VehicleText.UNKNOWN else "${TripFormat.decimal(value)} m/s²"
}

object CostText {
    fun consumption(cost: CostCalculator.CostResult, engine: EngineType): String = listOfNotNull(
        "${TripFormat.decimal(cost.fuelLiters)} L".takeIf { engine != EngineType.ELECTRIC },
        "${TripFormat.decimal(cost.kwh)} kWh".takeIf { engine != EngineType.COMBUSTION }
    ).joinToString(" + ")
}
