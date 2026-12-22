package com.skodadash.ultra

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class StatsPeriod(val label: String) { WEEK("Woche"), MONTH("Monat"), YEAR("Jahr"), ALL("Gesamt") }

enum class StatsMetric {
    DISTANCE, TIME, TRIPS;

    fun of(trips: List<TripData>): Double = when (this) {
        DISTANCE -> trips.sumOf { it.distanceMeters }
        TIME -> trips.sumOf { it.durationSec }.toDouble()
        TRIPS -> trips.size.toDouble()
    }

    fun format(value: Double): String = when (this) {
        DISTANCE -> TripFormat.distance(value)
        TIME -> TripFormat.duration(value.toLong())
        TRIPS -> "${value.toInt()}"
    }
}

data class ChartBar(val label: String, val value: Double)

/** Fahrten eines Zeitraums, dazu der Zeitraum davor zum Vergleich. */
class PeriodStats(
    val stats: TripStats,
    val bars: List<ChartBar>,
    /** Veränderung in Prozent, null ohne Vergleichswert. */
    val changePercent: Int?
) {
    companion object {
        fun of(trips: List<TripData>, period: StatsPeriod, now: Long = System.currentTimeMillis(), metric: StatsMetric = StatsMetric.DISTANCE): PeriodStats = when (period) {
            StatsPeriod.WEEK -> rolling(trips, now, metric, Calendar.DAY_OF_YEAR, 7, "EE")
            StatsPeriod.MONTH -> rolling(trips, now, metric, Calendar.DAY_OF_YEAR, 30, "d.")
            StatsPeriod.YEAR -> rolling(trips, now, metric, Calendar.MONTH, 12, "MMM")
            StatsPeriod.ALL -> allYears(trips, now, metric)
        }

        private fun rolling(trips: List<TripData>, now: Long, metric: StatsMetric, field: Int, count: Int, pattern: String): PeriodStats {
            val edges = (count - 1 downTo -1).map { startOf(now, field, -it) }
            val current = trips.filter { it.startTime >= edges.first() && it.startTime < edges.last() }
            val before = trips.filter { it.startTime >= startOf(now, field, -(2 * count - 1)) && it.startTime < edges.first() }
            val format = SimpleDateFormat(pattern, Locale.GERMANY)
            val bars = edges.zipWithNext { from, to ->
                ChartBar(format.format(Date(from)).removeSuffix("."), metric.of(current.filter { it.startTime in from until to }))
            }
            val previous = metric.of(before)
            val change = if (previous <= 0) null else Math.round((metric.of(current) - previous) / previous * 100).toInt()
            return PeriodStats(TripStats(current), bars, change)
        }

        private fun allYears(trips: List<TripData>, now: Long, metric: StatsMetric): PeriodStats {
            fun year(time: Long) = Calendar.getInstance().apply { timeInMillis = time }.get(Calendar.YEAR)
            val byYear = trips.groupBy { year(it.startTime) }
            val first = minOf(byYear.keys.minOrNull() ?: year(now), year(now))
            val bars = (maxOf(first, year(now) - 9)..year(now)).map { ChartBar("$it", metric.of(byYear[it].orEmpty())) }
            return PeriodStats(TripStats(trips), bars, null)
        }

        private fun startOf(now: Long, field: Int, offset: Int): Long = Calendar.getInstance().apply {
            timeInMillis = now
            if (field == Calendar.MONTH) set(Calendar.DAY_OF_MONTH, 1)
            add(field, offset)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
