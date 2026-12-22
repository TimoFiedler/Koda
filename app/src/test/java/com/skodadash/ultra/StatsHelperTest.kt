package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

class StatsHelperTest {
    private fun at(day: Int, hour: Int, minute: Int = 0, second: Int = 0, millis: Int = 0): Long =
        Calendar.getInstance().apply { set(2026, Calendar.MARCH, day, hour, minute, second); set(Calendar.MILLISECOND, millis) }.timeInMillis

    private val now = at(20, 12)

    private fun week(trips: List<TripData>) = PeriodStats.of(trips, StatsPeriod.WEEK, now)

    @Test
    fun `Fahrten landen am richtigen Tag, auch in der letzten Sekunde`() {
        val trips = listOf(at(20, 0), at(19, 23, 59, 59, 900), at(14, 0), at(13, 23, 59, 59, 999)).map { trip(id = it, distanceMeters = 1_000.0) }
        val week = week(trips)
        assertEquals(listOf("Sa", "So", "Mo", "Di", "Mi", "Do", "Fr"), week.bars.map { it.label })
        assertEquals(listOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 1.0), week.bars.map { it.value })
        assertEquals(3, week.stats.trips.size)
    }

    @Test
    fun `Summe passt zum Diagramm, in jedem Zeitraum`() {
        val trips = listOf(at(20, 8), at(14, 1), at(1, 20), at(-60, 3), at(-500, 3)).map { trip(id = it, distanceMeters = 5_000.0) }
        val expected = mapOf(StatsPeriod.WEEK to 10.0, StatsPeriod.MONTH to 15.0, StatsPeriod.YEAR to 20.0, StatsPeriod.ALL to 25.0)
        for ((period, km) in expected) {
            val result = PeriodStats.of(trips, period, now)
            assertEquals(period.name, km, result.stats.totalKm, 1e-9)
            assertEquals(period.name, km, result.bars.sumOf { it.value }, 1e-9)
        }
        assertEquals(12, PeriodStats.of(trips, StatsPeriod.YEAR, now).bars.size)
    }

    @Test
    fun `Vergleich mit dem Zeitraum davor`() {
        val trips = listOf(trip(id = at(20, 8), distanceMeters = 15_000.0), trip(id = at(12, 8), distanceMeters = 10_000.0))
        assertEquals(50, week(trips).changePercent)
        assertEquals(null, week(trips.take(1)).changePercent)
        assertEquals(-100, week(trips.drop(1)).changePercent)
    }

    @Test
    fun `ohne Fahrten bleibt alles leer statt abzustürzen`() {
        for (period in StatsPeriod.entries) assertEquals(0.0, PeriodStats.of(emptyList(), period, now).bars.sumOf { it.value }, 0.0)
    }

    @Test
    fun `Namensvorschlag nach Uhrzeit, Strecke und Wochentag`() {
        // 20. März 2026 ist ein Freitag
        assertEquals("Morgenfahrt, Kurzstrecke", StatsHelper.suggestTripName(trip(id = at(20, 7), distanceMeters = 3_000.0)))
        assertEquals("Wochenendfahrt, Roadtrip", StatsHelper.suggestTripName(trip(id = at(21, 7), distanceMeters = 200_000.0)))
    }
}
