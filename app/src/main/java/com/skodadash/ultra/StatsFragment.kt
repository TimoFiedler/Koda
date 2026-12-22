package com.skodadash.ultra

import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.skodadash.ultra.databinding.FragmentStatsBinding
import com.skodadash.ultra.databinding.ItemAchievementBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class StatsFragment : Fragment(R.layout.fragment_stats) {
    private var trips: List<TripData> = emptyList()
    private var engine = EngineType.DEFAULT
    private var costs = CostSettings.defaults(EngineType.DEFAULT)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val ui = FragmentStatsBinding.bind(view)
        ui.period.addOnButtonCheckedListener { _, _, checked -> if (checked) show(ui) }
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
            showAchievements(ui)
        }
    }

    private fun show(ui: FragmentStatsBinding) {
        val period = when (ui.period.checkedButtonId) {
            R.id.periodMonth -> StatsPeriod.MONTH
            R.id.periodYear -> StatsPeriod.YEAR
            R.id.periodAll -> StatsPeriod.ALL
            else -> StatsPeriod.WEEK
        }
        val result = PeriodStats.of(trips, period)
        val stats = result.stats
        ui.totalDistance.text = TripFormat.distance(stats.totalKm * 1000)
        ui.change.text = result.changePercent?.let { "${if (it > 0) "+" else ""}$it % zum Zeitraum davor" }.orEmpty()
        ui.chart.show(result.bars)

        ui.trips.value = "${stats.trips.size}"
        ui.duration.value = TripFormat.duration(stats.totalMinutes * 60)
        ui.averageDistance.value = TripFormat.distance(stats.averageKm * 1000)
        ui.maxSpeed.value = "${stats.maxSpeedKmh.toInt()} km/h"
        ui.standing.value = stats.standingMinutes?.let { TripFormat.duration(it * 60) } ?: VehicleText.UNKNOWN
        ui.stops.value = stats.stops?.toString() ?: VehicleText.UNKNOWN

        val cost = CostCalculator.calculateTotal(stats.trips, engine, costs)
        ui.cost.value = TripFormat.euro(cost.costEuro)
        ui.consumption.value = listOfNotNull(
            "${TripFormat.decimal(cost.fuelLiters)} L".takeIf { engine != EngineType.ELECTRIC },
            "${TripFormat.decimal(cost.kwh)} kWh".takeIf { engine != EngineType.COMBUSTION }
        ).joinToString(" + ")
        ui.costPerKm.value = if (stats.totalKm > 0) TripFormat.euro(cost.costEuro / stats.totalKm * 100) else VehicleText.UNKNOWN
        ui.co2.value = "${TripFormat.decimal(cost.co2Kg)} kg"

        ui.brakes.value = "${stats.brakes}"
        ui.curves.value = "${stats.leftCurves} / ${stats.rightCurves}"
        ui.maxBrake.value = "${TripFormat.decimal(stats.maxBrake)} m/s²"
        ui.maxAccel.value = "${TripFormat.decimal(stats.maxAccel)} m/s²"
        ui.maxG.value = "${TripFormat.decimal(stats.maxG, 2)} G"
        ui.score.value = "${stats.totalScore}"
    }

    private fun showAchievements(ui: FragmentStatsBinding) {
        val all = AchievementsHelper.getAchievements(trips)
        ui.achievementSummary.text = "${all.count { it.unlocked }} von ${all.size} · Stufe ${TripStats(trips).level}"
        ui.achievements.removeAllViews()
        // Was als Nächstes drin ist, steht oben, Erreichtes darunter
        for (item in all.sortedWith(compareBy({ it.unlocked }, { -it.progress.toDouble() / it.target }))) {
            val row = ItemAchievementBinding.inflate(layoutInflater, ui.achievements, true)
            row.achievementTitle.text = item.title
            row.achievementText.text = item.description
            row.achievementProgress.text = if (item.unlocked) "Geschafft" else "${item.progress} / ${item.target}"
            row.achievementBar.max = item.target
            row.achievementBar.progress = item.progress.coerceAtMost(item.target)
            row.achievementIcon.setColorFilter(if (item.unlocked) ui.root.accentColor() else ContextCompat.getColor(requireContext(), R.color.text_muted))
        }
    }
}
