package com.skodadash.ultra

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TripRecorderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val start = 1_700_000_000_000L

    private fun sample(second: Int, lat: Double = 50.0 + second * 0.0001, kmh: Double? = 40.0, accuracy: Float = 5f) =
        GpsSample(lat, 8.0, accuracy, kmh?.div(3.6), 100.0, start + second * 1000L, bearingDeg = 0.0)

    private fun TripRecorder.drive(seconds: IntRange) = apply { seconds.forEach { onLocation(sample(it)) } }

    @Test
    fun `Strecke, Dauer und Geschwindigkeit stimmen`() {
        val trip = TripRecorder(start, isAuto = false).drive(0..102).finish(start + 102_000)
        // 102 Sekunden mit 40 km/h, vom ersten Punkt an
        assertEquals(1133.3, trip.distanceMeters, 1.0)
        assertEquals(102L, trip.durationSec)
        assertEquals(40.0, trip.maxSpeedKmh, 0.001)
        assertEquals(40.0, trip.avgSpeedKmh, 0.1)
        assertEquals(103, trip.pointCount)
        assertTrue(trip.score > 0)
    }

    @Test
    fun `ungenaue Punkte und Sprünge zählen nicht`() {
        val recorder = TripRecorder(start, false).drive(0..5)
        val before = recorder.distanceMeters
        assertNull(recorder.onLocation(sample(6, accuracy = 51f)))
        assertNull(recorder.onLocation(sample(7, lat = 51.0)))
        assertEquals(before, recorder.distanceMeters, 0.0)
    }

    @Test
    fun `lange Fahrt behält den Anfang der Route`() {
        val trip = TripRecorder(start, false).drive(0..12_000).finish(start + 12_000_000)
        assertEquals(start, trip.points.first().time)
        assertEquals(start + 12_000_000, trip.points.last().time)
        assertTrue(trip.points.size <= TripStorage.MAX_STORED_POINTS)
        val gaps = trip.points.zipWithNext { a, b -> b.time - a.time }
        assertTrue("Abstände ${gaps.min()}..${gaps.max()}", gaps.max() <= gaps.dropLast(1).min() * 2)
    }

    @Test
    fun `Bremsung landet mit Höchstwert in der Fahrt`() {
        val recorder = TripRecorder(start, false)
        var lat = 50.0
        listOf(90.0, 90.0, 72.0, 54.0, 36.0, 36.0, 36.0, 36.0).forEachIndexed { i, kmh ->
            recorder.onLocation(sample(i, lat = lat, kmh = kmh))
            lat += kmh / 3.6 / 111_195
        }
        recorder.closeManeuvers()
        val trip = recorder.finish(start + 10_000)
        assertEquals(listOf("HARD_BRAKE"), trip.events.map { it.type })
        assertEquals(4.7, trip.maxBrake, 0.3)
    }

    @Test
    fun `Standzeit und Stopps werden gemessen`() {
        val recorder = TripRecorder(start, false).drive(0..60)
        // 90 Sekunden Ampel: kein neuer Punkt, weil sich nichts bewegt
        (150..200).forEach { recorder.onLocation(sample(it, lat = 50.0 + (it - 89) * 0.0001)) }
        val trip = recorder.finish(start + 200_000)
        assertEquals(90.0, trip.standingSec!!.toDouble(), 1.0)
        assertEquals(1, trip.stopCount)
    }

    @Test
    fun `ohne GPS ist die Standzeit unbekannt`() {
        assertNull(TripRecorder(start, false).finish(start + 60_000).standingSec)
    }

    @Test
    fun `Zwischenstand setzt die Fahrt nahtlos fort`() {
        val whole = TripRecorder(start, true).drive(0..3_000)
        val json = JSONObject(whole.toJson(start + 3_000_000).toString())
        val restored = TripRecorder.fromJson(json)

        assertEquals(start + 3_000_000, restored.savedAt)
        assertEquals(whole.finish(start + 3_000_000), restored.recorder.finish(start + 3_000_000))

        restored.recorder.drive(3_001..3_100)
        val trip = restored.recorder.finish(start + 3_100_000)
        assertEquals(start, trip.startTime)
        assertTrue(trip.isAuto)
        assertEquals(start + 3_100_000, trip.points.last().time)
        assertTrue(trip.distanceMeters > whole.distanceMeters)
    }

    @Test
    fun `abgebrochene Fahrt landet im Speicher`() {
        val file = File(temp.root, "active_trip.json")
        val store = ActiveTripStore(file)
        val storage = TripStorage(File(temp.root, "trips"))
        store.save(TripRecorder(start, false).drive(0..100).toJson(start + 100_000).toString())

        val saved = ActiveTripStore(file).finishInto(storage)

        assertNotNull(saved)
        assertEquals(100L, storage.getTrips().single().durationSec)
        assertNull(store.load())
        assertNull("Zweiter Aufruf legt nichts doppelt an", store.finishInto(storage))
        assertEquals(1, storage.getTrips().size)
    }

    @Test
    fun `beschädigter Zwischenstand wird aufgehoben statt gelöscht`() {
        val file = File(temp.root, "active_trip.json").apply { writeText("{kaputt") }
        assertNull(ActiveTripStore(file).load())
        assertTrue(File(temp.root, "active_trip.json.defekt").exists())
    }

    @Test
    fun `nur frische Fahrten werden fortgesetzt`() {
        assertTrue(ActiveTripStore.canResume(savedAt = start, now = start + 60_000))
        assertEquals(false, ActiveTripStore.canResume(savedAt = start, now = start + 3_600_000))
        assertEquals(false, ActiveTripStore.canResume(savedAt = start, now = start - 1))
    }

    @Test
    fun `Tempostufen summieren sich zur Fahrzeit`() {
        val trip = TripRecorder(start, false).drive(0..100).finish(start + 100_000)
        assertEquals(100, trip.speedBands.sum())
        assertEquals("40 km/h liegt in der zweiten Stufe", 100, trip.speedBands[1])
    }

    @Test
    fun `Luftdruck glättet die Höhe und liefert die Steigung`() {
        val heights = AltitudeEstimator()
        val random = java.util.Random(4)
        // 1 km mit 5 Prozent Steigung, das GPS schwankt um 8 m
        for (i in 0..100) {
            val real = 200 + i * 0.5
            val pressure = 1013.25 * Math.pow(1 - real / 44_330.0, 5.255)
            repeat(5) { heights.onPressure(pressure.toFloat()) }
            heights.onGps(real + random.nextGaussian() * 8, i * 10.0)
        }
        assertEquals(250.0, heights.altitude!!, 4.0)
        assertEquals(5.0, heights.slopePercent!!, 1.0)
        assertNull("ohne Drucksensor keine Steigung", AltitudeEstimator().apply { onGps(100.0, 0.0); onGps(150.0, 500.0) }.slopePercent)
    }

    @Test
    fun `zu kurze Aufzeichnung wird verworfen, auch nach einem Abbruch`() {
        val file = File(temp.root, "active_trip.json")
        val storage = TripStorage(File(temp.root, "trips"))
        ActiveTripStore(file).save(TripRecorder(start, true).drive(0..5).toJson(start + 10_000).toString())
        assertNull(ActiveTripStore(file).finishInto(storage))
        assertTrue(storage.getTrips().isEmpty())
        assertEquals(false, file.exists())
    }
}
