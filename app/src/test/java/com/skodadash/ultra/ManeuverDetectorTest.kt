package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManeuverDetectorTest {
    /** Tempo in m/s und Richtung je Sekunde. */
    private fun run(vararg steps: Pair<Double, Double>): Pair<ManeuverDetector, List<ManeuverDetector.Maneuver>> {
        val detector = ManeuverDetector()
        val found = steps.flatMapIndexed { i, (speed, heading) -> detector.update(GpsSample(50.0, 8.0, 5f, speed, null, i * 1000L, heading)) }
        return detector to found + detector.finish()
    }

    @Test
    fun `eine Vollbremsung ist ein Ereignis mit Höchstwert`() {
        val (detector, found) = run(25.0 to 0.0, 25.0 to 0.0, 18.0 to 0.0, 11.0 to 0.0, 4.0 to 0.0, 0.0 to 0.0, 0.0 to 0.0, 0.0 to 0.0)
        assertEquals("HARD_BRAKE", found.single().type)
        assertEquals(6.7, found.single().value, 0.4)
        assertEquals(found.single().value, detector.maxBrake, 0.0)
        assertEquals(0.0, detector.maxAccel, 0.0)
    }

    @Test
    fun `sanftes Fahren löst nichts aus`() {
        assertTrue(run(10.0 to 0.0, 11.0 to 0.0, 12.0 to 1.0, 12.0 to 2.0, 11.0 to 1.0, 10.0 to 0.0).second.isEmpty())
    }

    @Test
    fun `Links- und Rechtskurve werden unterschieden, auch über Norden hinweg`() {
        val right = run(12.0 to 350.0, 12.0 to 5.0, 12.0 to 20.0, 12.0 to 35.0, 12.0 to 35.0, 12.0 to 35.0).second.single()
        assertTrue(right.type.contains("CORNER") && right.value > 0)
        val left = run(12.0 to 10.0, 12.0 to 355.0, 12.0 to 340.0, 12.0 to 325.0, 12.0 to 325.0, 12.0 to 325.0).second.single()
        assertTrue(left.type.contains("CORNER") && left.value < 0)
    }

    @Test
    fun `Messfehler und Lücken sind keine Manöver`() {
        assertTrue(run(10.0 to 0.0, 40.0 to 0.0).second.isEmpty())
        val detector = ManeuverDetector()
        detector.update(GpsSample(50.0, 8.0, 5f, 25.0, null, 0, 0.0))
        assertTrue(detector.update(GpsSample(50.0, 8.0, 5f, 0.0, null, 60_000, 180.0)).isEmpty())
    }

    @Test
    fun `Beschleunigen wird erkannt`() {
        assertEquals("ACCEL", run(0.0 to 0.0, 3.0 to 0.0, 6.0 to 0.0, 9.0 to 0.0, 9.0 to 0.0, 9.0 to 0.0).second.single().type)
    }
}
