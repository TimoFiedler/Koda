package com.skodadash.ultra

import com.skodadash.ultra.AutoTripDetector.Action.NONE
import com.skodadash.ultra.AutoTripDetector.Action.START
import com.skodadash.ultra.AutoTripDetector.Action.STOP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTripDetectorTest {
    private val detector = AutoTripDetector(thresholdKmh = 15)
    private var now = 1_700_000_000_000L
    private var running = false

    private fun speed(kmh: Double?): AutoTripDetector.Action {
        now += 1000
        return detector.onSpeed(kmh, now, running)
    }

    private fun drive() {
        assertEquals(listOf(NONE, NONE, START), List(3) { speed(40.0) })
        running = true
    }

    @Test
    fun `startet nach drei Messungen über der Schwelle`() = drive()

    @Test
    fun `einzelne Ausreißer starten nichts`() {
        assertTrue(listOf(40.0, 40.0, 3.0, 40.0, 40.0, 0.0).map(::speed).all { it == NONE })
    }

    @Test
    fun `ohne gemessene Geschwindigkeit passiert nichts`() {
        assertTrue(List(10) { speed(null) }.all { it == NONE })
    }

    @Test
    fun `stoppt nach zwei Minuten Stillstand`() {
        drive()
        speed(0.0)
        assertEquals(NONE, detector.onTick(now + 110_000, running))
        assertEquals(STOP, detector.onTick(now + 121_000, running))
        running = false
        assertEquals(NONE, detector.onTick(now + 130_000, running))
    }

    @Test
    fun `Stop-and-go unter der Startschwelle beendet die Fahrt nicht`() {
        drive()
        repeat(300) {
            speed(10.0)
            assertEquals(NONE, detector.onTick(now, running))
        }
    }

    @Test
    fun `manuelle Fahrt wird nie automatisch beendet`() {
        running = true
        assertTrue(List(5) { speed(50.0) }.all { it == NONE })
        assertEquals(NONE, detector.onTick(now + 600_000, running))
    }

    @Test
    fun `nach Neustart des Dienstes wird die laufende Auto-Fahrt weiter beendet`() {
        running = true
        detector.adopt(now)
        assertEquals(STOP, detector.onTick(now + 121_000, running))
    }

    @Test
    fun `von Hand beendete Auto-Fahrt gibt die Erkennung wieder frei`() {
        drive()
        now += 10_000
        running = false
        assertEquals(listOf(NONE, NONE, START), List(3) { speed(40.0) })
    }

    @Test
    fun `Countdown wird nie negativ`() {
        speed(40.0)
        assertEquals("Bewegung 40 km/h - Start in 2", detector.status)
        running = true
        repeat(10) { speed(40.0) }
        assertEquals("Manuelle Fahrt läuft", detector.status)
    }
}
