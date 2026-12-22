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
        assertEquals("Geuebt", stats.level)
    }

    @Test
    fun `ohne Fahrten stürzt nichts ab`() {
        val stats = TripStats(emptyList())
        assertEquals(0.0, stats.averageKm, 0.0)
        assertEquals(50.0, stats.leftPercent, 0.0)
        assertEquals("Einsteiger", stats.level)
    }
}
