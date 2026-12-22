package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fährt erfundene Manöver ab und erzeugt daraus Messwerte wie auf einem echten Handy: Sensoren mit 50 Hz, Rauschen
 * und Vibration, GPS einmal pro Sekunde und leicht verspätet, das Handy in beliebiger Lage.
 */
class MotionFusionTest {
    private val start = 1_700_000_000_000L

    /** Beschleunigung längs in m/s² und Drehung in Grad pro Sekunde (rechts positiv) über eine Dauer. */
    private data class Step(val seconds: Double, val accel: Double = 0.0, val turn: Double = 0.0)
    private class Result(val events: List<MotionFusion.Maneuver>, val fusion: MotionFusion) {
        fun count(type: String) = events.count { it.type.endsWith(type) }
    }

    /** Dreht Fahrzeugachsen (rechts, vorne, oben) in die Achsen eines beliebig gehaltenen Handys. */
    private class Mount(yaw: Double, pitch: Double, roll: Double) {
        private val m: Array<DoubleArray>
        init {
            val (cy, sy) = cos(yaw) to sin(yaw)
            val (cp, sp) = cos(pitch) to sin(pitch)
            val (cr, sr) = cos(roll) to sin(roll)
            m = arrayOf(
                doubleArrayOf(cy * cr - sy * sp * sr, sy * cr + cy * sp * sr, -cp * sr),
                doubleArrayOf(-sy * cp, cy * cp, sp),
                doubleArrayOf(cy * sr + sy * sp * cr, sy * sr - cy * sp * cr, cp * cr)
            )
        }
        fun toPhone(x: Double, y: Double, z: Double) = FloatArray(3) { (m[it][0] * x + m[it][1] * y + m[it][2] * z).toFloat() }
    }

    private fun drive(steps: List<Step>, mount: Mount = Mount(0.0, 0.0, 0.0), seed: Long = 1, sensors: Boolean = true, disturb: (Double) -> Triple<Double, Double, Double>? = { null }): Result {
        val random = Random(seed)
        val fusion = MotionFusion()
        val events = ArrayList<MotionFusion.Maneuver>()
        var speed = 0.0
        var heading = 90.0
        var time = 0.0
        val speeds = ArrayDeque<Double>()
        var ticks = 0
        for (step in steps) {
            repeat((step.seconds * 50).toInt()) {
                val before = speed
                speed = (speed + step.accel * 0.02).coerceAtLeast(0.0)
                val accel = (speed - before) / 0.02
                heading += step.turn * 0.02
                time += 0.02
                speeds.addLast(speed)
                if (speeds.size > 35) speeds.removeFirst()
                ticks++
                val now = start + (time * 1000).toLong()
                val shake = disturb(time)
                if (sensors) {
                    val up = mount.toPhone(random.nextGaussian() * 0.05, random.nextGaussian() * 0.05, 9.81)
                    fusion.onGravity(up[0], up[1], up[2])
                    val lateral = step.turn * PI / 180 * speed
                    val a = mount.toPhone(
                        lateral + random.nextGaussian() * 0.4 + (shake?.first ?: 0.0),
                        accel + random.nextGaussian() * 0.4 + (shake?.second ?: 0.0),
                        random.nextGaussian() * 0.8 + (shake?.third ?: 0.0)
                    )
                    fusion.onLinearAcceleration(a[0], a[1], a[2], now)
                    val g = mount.toPhone(random.nextGaussian() * 0.02, random.nextGaussian() * 0.02, -step.turn * PI / 180 + random.nextGaussian() * 0.01)
                    fusion.onGyroscope(g[0], g[1], g[2], now)
                }
                if (ticks % 50 == 0) {
                    // GPS-Tempo ist geglättet und etwa eine drittel Sekunde alt
                    val delayed = speeds.average()
                    events += fusion.onGps(GpsSample(50.0, 8.0, 5f, (delayed + random.nextGaussian() * 0.1).coerceAtLeast(0.0), null, now, (heading % 360 + 360) % 360))
                }
            }
        }
        return Result(events + fusion.finish(), fusion)
    }

    /** Zehnmal anfahren, fahren, bremsen, mit wechselnder Stärke. */
    private fun cityTraffic() = (0 until 10).flatMap { i ->
        val accel = 1.5 + i % 3 * 0.5
        val brake = 1.6 + i % 4 * 0.7
        val top = 11.0
        listOf(Step(4.0), Step(top / accel, accel), Step(8.0), Step(top / brake, -brake), Step(4.0))
    }

    private val mounts = listOf(Mount(0.0, 0.0, 0.0), Mount(0.4, 1.2, 0.0), Mount(PI / 2, 1.3, 0.2), Mount(2.5, 0.7, -0.6), Mount(-1.0, 1.5, 1.5))

    @Test
    fun `jede Bremsung und jedes Anfahren wird genau einmal erkannt, egal wie das Handy steckt`() {
        for ((i, mount) in mounts.withIndex()) for (seed in 1L..3L) {
            val result = drive(cityTraffic(), mount, seed)
            assertEquals("Bremsungen, Lage $i", 10, result.count("BRAKE"))
            assertEquals("Anfahren, Lage $i", 10, result.count("ACCEL"))
            assertEquals("Kurven, Lage $i", 0, result.count("CORNER"))
            assertTrue("Lage $i gelernt", result.fusion.calibrated)
        }
    }

    @Test
    fun `ohne Sensoren genügt das GPS`() {
        val result = drive(cityTraffic(), sensors = false)
        assertEquals(10, result.count("BRAKE"))
        assertEquals(10, result.count("ACCEL"))
        assertFalse(result.fusion.calibrated)
    }

    @Test
    fun `das alte Verfahren hat Bremsungen übersehen`() {
        // Bis 7.0: Tempo je Sekunde, geglättet, ab 1,8 m/s²
        fun oldCount(brake: Double): Int {
            var smooth = 0.0
            val peak = (1..(11 / brake).toInt()).maxOf { smooth = 0.35 * smooth + 0.65 * brake; smooth }
            return if (peak >= 1.8) 1 else 0
        }
        assertEquals("1,6 m/s² wurde nicht erkannt", 0, oldCount(1.6))
        val gentle = listOf(Step(2.0), Step(7.0, 1.57), Step(6.0), Step(6.9, -1.6), Step(4.0))
        assertEquals(1, drive(gentle).count("BRAKE"))
    }

    @Test
    fun `Stärke stimmt nach dem Lernen`() {
        val result = drive(cityTraffic() + listOf(Step(5.0, 2.0), Step(5.0), Step(2.0, -5.0), Step(4.0)), mounts[2])
        val last = result.events.last { it.type.endsWith("BRAKE") }
        assertEquals("HARD_BRAKE", last.type)
        assertEquals(5.0, last.value, 0.8)
    }

    @Test
    fun `Kurven links und rechts`() {
        val turns = listOf(Step(8.0, 1.5), Step(3.0), Step(3.0, 0.0, 30.0), Step(4.0), Step(3.0, 0.0, -30.0), Step(4.0))
        for (mount in mounts) {
            val curves = drive(turns, mount).events.filter { it.type.endsWith("CORNER") }
            assertEquals(2, curves.size)
            assertTrue(curves[0].value > 0 && curves[1].value < 0)
        }
        assertEquals("nur GPS", 2, drive(turns, sensors = false).count("CORNER"))
        assertEquals("Spurwechsel ist keine Kurve", 0, drive(listOf(Step(10.0, 2.0), Step(1.0, 0.0, 6.0), Step(1.0, 0.0, -6.0), Step(3.0))).count("CORNER"))
    }

    @Test
    fun `Schlaglöcher und Wackeln in der Hand sind keine Manöver`() {
        val steady = cityTraffic() + Step(60.0, 0.0) + Step(5.5, 2.0) + Step(60.0)
        val calm = drive(steady).events.size
        val potholes = drive(steady, disturb = { t -> if (t % 7 < 0.1) Triple(0.0, 0.0, 25.0) else null })
        assertEquals(calm, potholes.events.size)
        val fumbling = drive(steady, disturb = { t -> if (t > 345 && t < 380) Triple(4 * sin(t * 3), 4 * cos(t * 2), 0.0) else null })
        assertEquals("ohne Tempoänderung kein Ereignis", calm, fumbling.events.size)
    }

    @Test
    fun `gleichmäßige Fahrt und sanftes Rollen lösen nichts aus`() {
        assertTrue(drive(listOf(Step(40.0, 0.4), Step(60.0), Step(40.0, -0.4))).events.isEmpty())
    }

    @Test
    fun `umgestecktes Handy wird neu gelernt`() {
        val fusion = MotionFusion()
        assertFalse(fusion.calibrated)
        val learned = drive(cityTraffic(), mounts[0]).fusion
        assertTrue(learned.calibrated)
        learned.onGravity(9.81f, 0f, 0f)
        assertFalse(learned.calibrated)
    }

    @Test
    fun `GPS-Lücke und Messfehler sind keine Manöver`() {
        val fusion = MotionFusion()
        fun fix(second: Int, speed: Double, heading: Double = 0.0) = fusion.onGps(GpsSample(50.0, 8.0, 5f, speed, null, start + second * 1000L, heading))
        val events = fix(0, 25.0) + fix(1, 25.0) + fix(60, 0.0, 180.0) + fix(61, 0.0) + fix(62, 40.0) + fix(63, 0.0) + fusion.finish()
        assertTrue("$events", events.isEmpty())
    }
}
