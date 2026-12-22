package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripStatsTest {
    @Test
    fun `Standzeit kommt aus Messwerten, nicht aus 20 Prozent der Dauer`() {
        val stats = TripStats(listOf(trip(durationSec = 6_000, standingSec = 120, stopCount = 3), trip(durationSec = 6_000)))
        assertEquals(2L, stats.standingMinutes)
        assertEquals(3, stats.stops)
        val unknown = TripStats(listOf(trip(durationSec = 6_000)))
        assertNull(unknown.standingMinutes)
        assertNull(unknown.stops)
    }

    @Test
    fun `Summen und Höchstwerte`() {
        val stats = TripStats(
            listOf(
                trip(distanceMeters = 1_000.0, maxSpeedKmh = 50.0, score = 200, events = listOf(event("CORNER", -2.0), event("SHARP_CORNER", 4.0))),
                trip(distanceMeters = 3_000.0, maxSpeedKmh = 120.0, score = 150, events = listOf(event("CORNER", 2.0), event("CORNER", 2.0), event("HARD_BRAKE")))
            )
        )
        assertEquals(4.0, stats.totalKm, 1e-9)
        assertEquals(2.0, stats.averageKm, 1e-9)
        assertEquals(120.0, stats.maxSpeedKmh, 0.0)
        assertEquals(1, stats.leftCurves)
        assertEquals(3, stats.rightCurves)
        assertEquals(25.0, stats.leftPercent, 1e-9)
        assertEquals(1, stats.brakes)
    }

    @Test
    fun `ohne Fahrten stürzt nichts ab`() {
        val stats = TripStats(emptyList())
        assertEquals(0.0, stats.averageKm, 0.0)
        assertEquals(50.0, stats.leftPercent, 0.0)
    }

    @Test
    fun `Kategorien und Tempostufen`() {
        val trips = listOf(
            trip(distanceMeters = 2_000.0).copy(category = TripCategory.COMMUTE, speedBands = listOf(10, 20, 0, 0, 0, 0)),
            trip(distanceMeters = 5_000.0).copy(category = TripCategory.PRIVATE, speedBands = listOf(5, 5, 5, 0, 0, 0)),
            trip(distanceMeters = 1_000.0)
        )
        val stats = TripStats(trips)
        assertEquals(listOf(TripCategory.PRIVATE to 5.0, TripCategory.COMMUTE to 2.0, TripCategory.NONE to 1.0), stats.byCategory)
        assertEquals(listOf(15, 25, 5, 0, 0, 0), stats.speedBands)
        assertEquals("nichts eingeordnet, nichts zu zeigen", emptyList<Any>(), TripStats(trips.takeLast(1)).byCategory)
    }

    @Test
    fun `Kurzform für das Widget`() {
        val now = 1_700_000_000_000L
        val summary = TripSummary(MapStore())
        assertEquals(TripSummary.Week(0.0, 0, null), summary.week(now))
        summary.save(listOf(trip(id = now - 8 * 86_400_000L), trip(id = now - 1_000, distanceMeters = 5_000.0), trip(id = now - 6 * 86_400_000L, distanceMeters = 2_000.0)), now)
        assertEquals(TripSummary.Week(7_000.0, 2, now - 1_000), summary.week(now))
        assertEquals("altert von selbst", 1, summary.week(now + 2 * 86_400_000L).trips)
    }
}
