package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class StatsHelperTest {
    private fun at(day: Int, hour: Int, minute: Int = 0, second: Int = 0, millis: Int = 0): Long =
        Calendar.getInstance().apply { set(2026, Calendar.MARCH, day, hour, minute, second); set(Calendar.MILLISECOND, millis) }.timeInMillis

    private val now = at(20, 12)

    @Test
    fun `Fahrten landen am richtigen Tag, auch in der letzten Sekunde`() {
        val trips = listOf(at(20, 0), at(19, 23, 59, 59, 900), at(14, 0), at(13, 23, 59, 59, 999)).map { trip(id = it) }
        val days = StatsHelper.getLast7Days(trips, now)
        assertEquals(listOf("14.03", "15.03", "16.03", "17.03", "18.03", "19.03", "20.03"), days.map { it.date })
        assertEquals(listOf(1, 0, 0, 0, 0, 1, 1), days.map { it.trips })
    }

    @Test
    fun `Wochensumme passt zum Diagramm`() {
        val trips = listOf(at(20, 8), at(14, 1), at(13, 20)).map { trip(id = it, distanceMeters = 5_000.0) }
        assertEquals(10.0, StatsHelper.getWeeklySummary(trips, now).totalKm, 1e-9)
        assertEquals(StatsHelper.getLast7Days(trips, now).sumOf { it.distanceKm }, StatsHelper.getWeeklySummary(trips, now).totalKm, 1e-9)
    }

    @Test
    fun `Namensvorschlag nach Uhrzeit, Strecke und Wochentag`() {
        // 20. März 2026 ist ein Freitag
        assertEquals("Morgen Fahrt - Kurzstrecke", StatsHelper.suggestTripName(trip(id = at(20, 7), distanceMeters = 3_000.0)))
        assertEquals("Wochenende Roadtrip", StatsHelper.suggestTripName(trip(id = at(21, 7), distanceMeters = 200_000.0)))
    }
}
