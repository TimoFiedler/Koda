package com.skodadash.ultra

import com.skodadash.ultra.AutoTripDetector.Action.NONE
import com.skodadash.ultra.AutoTripDetector.Action.START
import com.skodadash.ultra.AutoTripDetector.Action.STOP
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class AutoTripDetectorTest {
    private val detector = AutoTripDetector(thresholdKmh = 15)
    private var now = 1_700_000_000_000L
    private var lat = 50.0
    private var running = false

    /** Fährt eine Sekunde lang wirklich mit diesem Tempo. */
    private fun move(kmh: Double, accuracy: Float = 5f): AutoTripDetector.Action {
        now += 1000
        lat += kmh / 3.6 / 111_195
        return detector.onSample(GpsSample(lat, 8.0, accuracy, kmh / 3.6, null, now, 0.0), running)
    }

    private fun drive() {
        assertEquals(START, (1..10).asSequence().map { move(40.0) }.first { it != NONE })
        running = true
    }

    @Test
    fun `startet nach wenigen Sekunden und kennt den Anfang der Fahrt`() {
        val departure = now + 1000
        drive()
        assertTrue("nach ${now - departure} ms", now - departure <= 6_000)
        assertEquals(departure, detector.approach.first().time)
    }

    @Test
    fun `langsames Losrollen gehört schon zur Fahrt`() {
        val departure = now + 1000
        repeat(5) { assertEquals(NONE, move(9.0)) }
        drive()
        assertEquals(departure, detector.approach.first().time)
    }

    @Test
    fun `springendes GPS im Haus startet keine Fahrt`() {
        val random = Random(7)
        repeat(2_000) {
            now += 1000
            // Gemeldetes Tempo ist hoch, die Position kommt aber nicht vom Fleck
            val sample = GpsSample(50.0 + random.nextGaussian() * 0.0001, 8.0 + random.nextGaussian() * 0.0001, 12f + random.nextInt(30), 4.0 + random.nextInt(6), null, now)
            assertEquals(NONE, detector.onSample(sample, false))
        }
    }

    @Test
    fun `einmaliger Sprung zu einem anderen Ort startet keine Fahrt`() {
        repeat(3) { move(0.0) }
        lat += 0.002
        assertTrue(List(3) { move(20.0) }.all { it == NONE })
        assertTrue(List(20) { move(0.0) }.all { it == NONE })
    }

    @Test
    fun `ungenaue Messungen und fehlendes Tempo starten nichts`() {
        assertTrue(List(20) { move(40.0, accuracy = 45f) }.all { it == NONE })
        assertEquals(NONE, detector.onSample(GpsSample(50.0, 8.0, 5f, null, null, now), false))
    }

    @Test
    fun `stoppt nach zwei Minuten Stillstand`() {
        drive()
        move(0.0)
        assertEquals(NONE, detector.onTick(now + 110_000, running))
        assertEquals(STOP, detector.onTick(now + 121_000, running))
        running = false
        assertEquals(NONE, detector.onTick(now + 130_000, running))
    }

    @Test
    fun `Stop-and-go unter der Startschwelle beendet die Fahrt nicht`() {
        drive()
        repeat(300) {
            move(10.0)
            assertEquals(NONE, detector.onTick(now, running))
        }
    }

    @Test
    fun `manuelle Fahrt wird nie automatisch beendet`() {
        running = true
        assertTrue(List(10) { move(50.0) }.all { it == NONE })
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
        move(0.0)
        drive()
    }

    @Test
    fun `im Stand wird selten gemessen, bei Bewegung jede Sekunde`() {
        assertEquals(1_000, AutoTripDetector.intervalMs(true, 0, true))
        assertEquals(3_000, AutoTripDetector.intervalMs(false, 60_000, true))
        assertEquals(30_000, AutoTripDetector.intervalMs(false, 600_000, true))
        assertEquals("ohne Bewegungssensor häufiger", 5_000, AutoTripDetector.intervalMs(false, 600_000, false))
    }
}
