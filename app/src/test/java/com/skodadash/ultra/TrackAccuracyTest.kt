package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fährt eine erfundene Strecke mit bekannter Länge ab und verfälscht sie so, wie ein Handy im Auto misst:
 * langsam wandernder Ortsfehler, einzelne Ausreißer, kleines Rauschen bei Tempo und Richtung.
 */
class TrackAccuracyTest {
    private val start = 1_700_000_000_000L

    private class Truth(val lat: Double, val lon: Double, val speed: Double, val heading: Double)
    private class Drive(val truth: List<Truth>, val meters: Double)

    /** Stadtfahrt: anfahren, fahren, abbiegen, an der Ampel warten. */
    private fun cityDrive(blocks: Int = 12): Drive {
        val steps = ArrayList<Truth>()
        var lat = 50.0
        var lon = 8.0
        var heading = 0.0
        var speed = 0.0
        var meters = 0.0
        fun step(target: Double, turn: Double = 0.0) {
            speed += (target - speed).coerceIn(-2.0, 1.5)
            heading = (heading + turn + 360) % 360
            meters += speed
            lat += speed * cos(heading * PI / 180) / 111_195
            lon += speed * sin(heading * PI / 180) / (111_195 * cos(lat * PI / 180))
            steps.add(Truth(lat, lon, speed, heading))
        }
        repeat(blocks) { block ->
            repeat(35) { step(13.9) }
            repeat(6) { step(7.0, if (block % 2 == 0) 15.0 else -15.0) }
            repeat(20) { step(13.9) }
            repeat(45) { step(0.0) }
        }
        return Drive(steps, meters)
    }

    private fun measure(drive: Drive, seed: Long, sigma: Double): List<GpsSample> {
        val random = Random(seed)
        var errorEast = random.nextGaussian() * sigma
        var errorNorth = random.nextGaussian() * sigma
        val keep = 0.9
        val fresh = sigma * sqrt(1 - keep * keep)
        return drive.truth.mapIndexed { i, t ->
            errorEast = keep * errorEast + fresh * random.nextGaussian()
            errorNorth = keep * errorNorth + fresh * random.nextGaussian()
            val jump = if (i > 20 && random.nextInt(60) == 0) 120.0 else 0.0
            GpsSample(
                lat = t.lat + (errorNorth + jump) / 111_195,
                lon = t.lon + errorEast / (111_195 * cos(t.lat * PI / 180)),
                accuracy = (sigma * 1.5 + abs(random.nextGaussian()) * 4).toFloat(),
                speedMs = (t.speed + random.nextGaussian() * 0.15).coerceAtLeast(0.0),
                altitude = 100.0,
                time = start + i * 1000L,
                bearingDeg = (t.heading + random.nextGaussian() * 2 + 360) % 360
            )
        }
    }

    /** Verfahren bis Version 6.3: rohe Positionen, Strecke nur bei unter 20 m Ungenauigkeit. */
    private fun oldDistance(samples: List<GpsSample>): Double {
        var last: GpsSample? = null
        var meters = 0.0
        samples.filter { it.accuracy <= 30f }.forEachIndexed { i, s ->
            val previous = last
            last = s
            if (i < 3 || previous == null) return@forEachIndexed
            val step = haversineMeters(previous.lat, previous.lon, s.lat, s.lon)
            if (step in 1.0..200.0 && s.accuracy < 20f && previous.accuracy < 20f) meters += step
        }
        return meters
    }

    private fun record(samples: List<GpsSample>) = TripRecorder(start, false).apply { samples.forEach { onLocation(it) } }

    /** Mittlerer Abstand der gespeicherten Punkte von der wahren Position. */
    private fun positionError(points: List<Pair<Long, Pair<Double, Double>>>, drive: Drive): Double =
        points.map { (time, p) ->
            val t = drive.truth[((time - start) / 1000).toInt()]
            haversineMeters(p.first, p.second, t.lat, t.lon)
        }.average()

    @Test
    fun `Strecke stimmt auf zwei Prozent, das alte Verfahren lag weit daneben`() {
        val drive = cityDrive()
        for (sigma in listOf(4.0, 8.0, 12.0)) {
            for (seed in 1L..5L) {
                val samples = measure(drive, seed, sigma)
                val new = abs(record(samples).distanceMeters - drive.meters) / drive.meters
                val old = abs(oldDistance(samples) - drive.meters) / drive.meters
                println("sigma=$sigma seed=$seed Fehler alt=%.1f%% neu=%.1f%%".format(old * 100, new * 100))
                assertTrue("sigma $sigma seed $seed: ${new * 100} %", new < 0.02)
                assertTrue("neu muss besser sein als alt", new < old)
            }
        }
    }

    @Test
    fun `Route liegt näher an der Wahrheit als die rohen Messungen`() {
        val drive = cityDrive()
        for (seed in 1L..5L) {
            val samples = measure(drive, seed, 8.0)
            val track = record(samples).finish(start + samples.size * 1000L).points
            val raw = samples.filter { it.time in track.map(TripPoint::time).toSet() }
            val newError = positionError(track.map { it.time to (it.lat to it.lon) }, drive)
            val rawError = positionError(raw.map { it.time to (it.lat to it.lon) }, drive)
            println("seed=$seed Ortsfehler roh=%.1f m neu=%.1f m".format(rawError, newError))
            assertTrue("roh $rawError neu $newError", newError < rawError)
        }
    }

    @Test
    fun `im Stand wandert die Route nicht`() {
        val parked = Drive(List(600) { Truth(50.0, 8.0, 0.0, 0.0) }, 0.0)
        val recorder = record(measure(parked, 3, 5.0))
        assertEquals(0.0, recorder.distanceMeters, 1.0)
        assertTrue("Punkte im Stand: ${recorder.finish(start + 600_000).points.size}", recorder.finish(start + 600_000).points.size < 15)
    }

    @Test
    fun `einzelner Ausreißer landet nicht in der Route`() {
        val samples = List(40) { i -> GpsSample(50.0 + i * 0.0001, 8.0, 5f, 11.12, 100.0, start + i * 1000L, 0.0) }.toMutableList()
        samples[20] = samples[20].copy(lon = 8.01)
        val points = record(samples).finish(start + 40_000).points
        assertTrue(points.all { abs(it.lon - 8.0) < 0.0001 })
    }

    @Test
    fun `Tunnel zählt mit Luftlinie`() {
        val before = List(20) { i -> GpsSample(50.0 + i * 0.0002, 8.0, 5f, 22.24, 100.0, start + i * 1000L, 0.0) }
        // 90 Sekunden ohne Empfang, danach 2 km weiter
        val after = List(20) { i -> GpsSample(50.0038 + 0.018 + i * 0.0002, 8.0, 5f, 22.24, 100.0, start + 109_000 + i * 1000L, 0.0) }
        assertEquals(19 * 22.24 * 2 + 2001.5, record(before + after).distanceMeters, 40.0)
    }

    @Test
    fun `unmöglicher Sprung nach einer Lücke zählt nicht`() {
        val before = List(5) { i -> GpsSample(50.0, 8.0 + i * 0.0001, 5f, 7.0, 100.0, start + i * 1000L, 90.0) }
        val far = GpsSample(51.0, 8.0, 5f, 7.0, 100.0, start + 30_000, 90.0)
        assertEquals(record(before).distanceMeters, record(before + far).distanceMeters, 0.001)
    }

    @Test
    fun `schlechtes Signal am Anfang wird abgewartet`() {
        val bad = List(5) { i -> GpsSample(50.01, 8.01, 45f, 0.0, 100.0, start + i * 1000L) }
        val good = List(10) { i -> GpsSample(50.0 + i * 0.0001, 8.0, 5f, 11.12, 100.0, start + 5_000 + i * 1000L, 0.0) }
        assertEquals(50.0, record(bad + good).finish(start + 20_000).points.first().lat, 0.0001)
    }
}
