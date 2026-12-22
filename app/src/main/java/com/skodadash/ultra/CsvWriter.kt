package com.skodadash.ultra

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fahrtenliste als CSV, so dass ein deutsches Excel sie ohne Nacharbeit öffnet. */
object CsvWriter {
    private val HEADER = listOf(
        "Datum", "Start", "Ende", "Dauer (Min)", "Strecke (km)", "Schnitt (km/h)", "Max (km/h)", "Standzeit (Min)",
        "Kategorie", "Name", "Notiz", "Kosten (EUR)", "Aufzeichnung"
    )

    fun write(trips: List<TripData>, engine: EngineType, costs: CostSettings): String = buildString {
        // Ohne diese Kennung zeigt Excel Umlaute falsch an
        append('\uFEFF')
        append(HEADER.joinToString(";")).append("\r\n")
        val day = SimpleDateFormat("dd.MM.yyyy", Locale.GERMANY)
        val clock = SimpleDateFormat("HH:mm", Locale.GERMANY)
        for (trip in trips.sortedBy { it.startTime }) {
            append(
                listOf(
                    day.format(Date(trip.startTime)),
                    clock.format(Date(trip.startTime)),
                    trip.endTime?.let { clock.format(Date(it)) }.orEmpty(),
                    number(trip.durationSec / 60.0, 0),
                    number(trip.distanceMeters / 1000, 1),
                    number(trip.avgSpeedKmh, 0),
                    number(trip.maxSpeedKmh, 0),
                    trip.standingSec?.let { number(it / 60.0, 0) }.orEmpty(),
                    if (trip.category == TripCategory.NONE) "" else trip.category.label,
                    text(trip.customName.ifEmpty { StatsHelper.suggestTripName(trip) }),
                    text(trip.notes),
                    number(CostCalculator.calculate(trip, engine, costs).costEuro, 2),
                    if (trip.isAuto) "automatisch" else "manuell"
                ).joinToString(";")
            ).append("\r\n")
        }
    }

    private fun number(value: Double, digits: Int) = String.format(Locale.GERMANY, "%.${digits}f", value)

    private fun text(value: String): String {
        // Excel würde Texte mit diesen Anfängen als Formel ausführen
        val safe = if (value.firstOrNull() in listOf('=', '+', '-', '@')) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"") + "\""
    }
}
