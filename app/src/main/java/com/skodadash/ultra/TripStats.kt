package com.skodadash.ultra

/** Gesamtwerte über alle Fahrten. */
class TripStats(val trips: List<TripData>) {
    val totalKm: Double = trips.sumOf { it.distanceMeters } / 1000.0
    val totalMinutes: Long = trips.sumOf { it.durationSec } / 60
    val totalScore: Int = trips.sumOf { it.score }
    val averageKm: Double = if (trips.isEmpty()) 0.0 else totalKm / trips.size
    val maxSpeedKmh: Double = trips.maxOfOrNull { it.maxSpeedKmh } ?: 0.0
    val maxBrake: Double = trips.maxOfOrNull { it.maxBrake } ?: 0.0
    val maxAccel: Double = trips.maxOfOrNull { it.maxAccel } ?: 0.0
    val maxG: Double = trips.maxOfOrNull { it.maxG } ?: 0.0

    private val events = trips.flatMap { it.events }
    private val corners = events.filter { it.type.contains("CORNER") }
    val leftCurves: Int = corners.count { it.value < 0 }
    val rightCurves: Int = corners.count { it.value >= 0 }
    val brakes: Int = events.count { it.type.contains("BRAKE") }
    val leftPercent: Double = if (corners.isEmpty()) 50.0 else leftCurves * 100.0 / corners.size

    /** Summe der gemessenen Werte, null wenn sie für keine Fahrt bekannt sind. */
    val standingMinutes: Long? = trips.mapNotNull { it.standingSec }.takeIf { it.isNotEmpty() }?.let { it.sum() / 60 }
    val stops: Int? = trips.mapNotNull { it.stopCount }.takeIf { it.isNotEmpty() }?.sum()
    val hardBrakes: Int = events.count { it.type == "HARD_BRAKE" }
    val accelerations: Int = events.count { it.type.contains("ACCEL") }
    val curves: Int = leftCurves + rightCurves
    val averageSpeedKmh: Double = trips.sumOf { it.durationSec }.let { if (it == 0L) 0.0 else totalKm / (it / 3600.0) }

    /** Sekunden je Tempostufe, leer wenn für keine Fahrt bekannt. */
    val speedBands: List<Int> = trips.map { it.speedBands }.filter { it.isNotEmpty() }
        .reduceOrNull { a, b -> a.zip(b) { x, y -> x + y } }.orEmpty()

    /** Kilometer je Wochentag (Montag zuerst) und Drei-Stunden-Block. */
    val byWeekdayAndHour: Array<DoubleArray> = Array(7) { DoubleArray(8) }.also { grid ->
        val calendar = java.util.Calendar.getInstance()
        for (trip in trips) {
            calendar.timeInMillis = trip.startTime
            val day = (calendar.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
            grid[day][calendar.get(java.util.Calendar.HOUR_OF_DAY) / 3] += trip.distanceMeters / 1000
        }
    }

    /** Kilometer je Kategorie, die größte zuerst. Leer, solange nichts eingeordnet ist. */
    val byCategory: List<Pair<TripCategory, Double>> = trips.groupBy { it.category }
        .map { (category, group) -> category to group.sumOf { it.distanceMeters } / 1000 }
        .sortedByDescending { it.second }
        .takeIf { shares -> shares.any { it.first != TripCategory.NONE } }.orEmpty()
}
