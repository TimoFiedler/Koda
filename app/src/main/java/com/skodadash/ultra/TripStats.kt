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

    val level: String = when {
        totalScore >= 10000 -> "Legende"
        totalScore >= 5000 -> "Meister"
        totalScore >= 2500 -> "Profi"
        totalScore >= 1000 -> "Fortgeschritten"
        totalScore >= 300 -> "Geuebt"
        else -> "Einsteiger"
    }
}
