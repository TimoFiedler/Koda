package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewFeaturesTest {
    @Test
    fun `CSV ist für ein deutsches Excel lesbar und führt keine Formeln aus`() {
        val trip = trip(id = 1_700_000_000_000, distanceMeters = 12_345.0, durationSec = 900, customName = "=1+1").copy(notes = "Stau; \"A5\"", category = TripCategory.BUSINESS)
        val lines = CsvWriter.write(listOf(trip), EngineType.COMBUSTION, CostSettings.defaults(EngineType.COMBUSTION)).split("\r\n")
        assertTrue(lines[0].startsWith("\uFEFFDatum;Start;Ende"))
        val row = lines[1]
        assertTrue(row, "12,3" in row && "Geschäftlich" in row)
        assertTrue(row, "\"'=1+1\"" in row)
        assertTrue(row, "\"Stau; \"\"A5\"\"\"" in row)
    }

    @Test
    fun `Suche und Kategorie`() {
        val trips = listOf(
            trip(id = 1, customName = "Zur Arbeit").copy(category = TripCategory.COMMUTE),
            trip(id = 2, customName = "Urlaub").copy(notes = "Mit Anhänger", category = TripCategory.PRIVATE),
            trip(id = 3)
        )
        assertEquals(listOf(3L, 2L, 1L), TripFilter().apply(trips).map { it.id })
        assertEquals(listOf(1L), TripFilter(category = TripCategory.COMMUTE).apply(trips).map { it.id })
        assertEquals(listOf(3L), TripFilter(category = TripCategory.NONE).apply(trips).map { it.id })
        assertEquals(listOf(2L), TripFilter("anhänger URLAUB").apply(trips).map { it.id })
        assertTrue(TripFilter("arbeit", TripCategory.PRIVATE).apply(trips).isEmpty())
    }

    @Test
    fun `eigene Preise und Verbräuche`() {
        val km100 = trip(distanceMeters = 100_000.0, avgSpeedKmh = 90.0)
        val cost = CostCalculator.calculate(km100, EngineType.COMBUSTION, CostSettings(6.0, 0.0, 2.0, 0.0))
        assertEquals(12.0, cost.costEuro, 1e-9)
    }

    @Test
    fun `Bluetooth startet und beendet nur, was es soll`() {
        fun event(connected: Boolean, address: String? = "aa:bb", car: String = "AA:BB", running: Boolean = false, auto: Boolean = false) =
            BluetoothTrigger.onEvent(connected, address, car, running, auto)
        assertEquals(BluetoothTrigger.Action.START, event(true))
        assertEquals(BluetoothTrigger.Action.NONE, event(true, running = true))
        assertEquals("Kopfhörer", BluetoothTrigger.Action.NONE, event(true, address = "11:22"))
        assertEquals("nicht eingerichtet", BluetoothTrigger.Action.NONE, event(true, address = "", car = ""))
        assertEquals(BluetoothTrigger.Action.STOP, event(false, running = true, auto = true))
        assertEquals("von Hand gestartet", BluetoothTrigger.Action.NONE, event(false, running = true))
    }

    @Test
    fun `Farbabschnitte hängen lückenlos aneinander`() {
        val speeds = listOf(20.0, 20.0, 60.0, 60.0, 120.0)
        val points = points(5).mapIndexed { i, p -> p.copy(speedKmh = speeds[i]) }
        val segments = SpeedColor.segments(points)
        assertEquals(points.first(), segments.first().second.first())
        assertEquals(points.last(), segments.last().second.last())
        segments.zipWithNext { a, b -> assertEquals(a.second.last(), b.second.first()) }
        assertTrue(SpeedColor.segments(points.take(1)).isEmpty())
    }

    @Test
    fun `Höhenmeter ignorieren das Schwanken des GPS`() {
        fun track(vararg heights: Double) = points(heights.size).mapIndexed { i, p -> p.copy(altitude = heights[i]) }
        assertEquals(0.0, Elevation.ascent(track(100.0, 104.0, 99.0, 105.0, 100.0))!!, 0.0)
        assertEquals(50.0, Elevation.ascent(track(100.0, 110.0, 130.0, 150.0, 120.0))!!, 0.0)
        assertNull(Elevation.ascent(track(0.0, 0.0)))
    }

    @Test
    fun `Schreibweisen`() {
        assertEquals("850 m", TripFormat.distance(850.0))
        assertEquals("12,3 km", TripFormat.distance(12_345.0))
        assertEquals("1.234 km", TripFormat.distance(1_234_000.0))
        assertEquals("1 h 5 min", TripFormat.duration(3_900))
        assertEquals("0:01:05", TripFormat.stopwatch(65))
        assertEquals(7.5, NumberInput.parse("7,5")!!, 0.0)
        assertNull(NumberInput.parse("-1"))
        assertEquals("1,85", NumberInput.format(1.85))
        assertEquals("0", NumberInput.format(0.0))
    }

    @Test
    fun `automatisch beendete Fahrt endet beim Einparken`() {
        val start = 1_700_000_000_000L
        val recorder = TripRecorder(start, isAuto = true)
        repeat(60) { recorder.onLocation(GpsSample(50.0 + it * 0.0001, 8.0, 5f, 11.12, 100.0, start + it * 1000L, 0.0)) }
        repeat(120) { recorder.onLocation(GpsSample(50.0059, 8.0, 5f, 0.0, 100.0, start + (60 + it) * 1000L)) }
        val trip = recorder.finishWhenParked(start + 185_000)
        assertEquals(64L, trip.durationSec)
        assertEquals(38.0, trip.avgSpeedKmh, 1.5)
    }
}
