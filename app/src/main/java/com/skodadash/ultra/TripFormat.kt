package com.skodadash.ultra

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Einheitliche Schreibweise für Zeiten und Strecken in der ganzen App. */
object TripFormat {
    fun distance(meters: Double): String = when {
        meters < 1000 -> "${meters.toInt()} m"
        meters < 100_000 -> String.format(Locale.GERMANY, "%.1f km", meters / 1000)
        else -> String.format(Locale.GERMANY, "%,.0f km", meters / 1000)
    }

    fun duration(seconds: Long): String {
        val minutes = seconds / 60
        return when {
            seconds < 60 -> "$seconds s"
            minutes < 60 -> "$minutes min"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
    }

    /** Laufende Uhr im Cockpit. */
    fun stopwatch(seconds: Long): String = String.format(Locale.GERMANY, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)

    fun date(time: Long): String = format("EEE, dd.MM.yyyy", time)
    fun clock(time: Long): String = format("HH:mm", time)
    fun month(time: Long): String = format("MMMM yyyy", time)
    fun euro(value: Double): String = String.format(Locale.GERMANY, "%.2f €", value)
    fun decimal(value: Double, digits: Int = 1): String = String.format(Locale.GERMANY, "%.${digits}f", value)

    fun isToday(time: Long, now: Long = System.currentTimeMillis()): Boolean = daysBetween(time, now) == 0

    fun dayAndClock(time: Long, now: Long = System.currentTimeMillis()): String {
        val day = when (daysBetween(time, now)) {
            0 -> "Heute"
            1 -> "Gestern"
            else -> format("dd.MM.", time)
        }
        return "$day, ${clock(time)}"
    }

    /** Eigener Name oder schlicht der Zeitpunkt. */
    fun title(trip: TripData, now: Long = System.currentTimeMillis()): String = trip.customName.ifEmpty { dayAndClock(trip.startTime, now) }

    private fun daysBetween(time: Long, now: Long): Int {
        fun day(value: Long) = Calendar.getInstance().apply {
            timeInMillis = value
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return Math.round((day(now) - day(time)) / 86_400_000.0).toInt()
    }

    private fun format(pattern: String, time: Long) = SimpleDateFormat(pattern, Locale.GERMANY).format(Date(time))
}
