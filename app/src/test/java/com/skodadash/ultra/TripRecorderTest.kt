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
        GpsSample(lat, 8.0, accuracy, kmh?.div(3.6), 100.0, start + second * 1000L)

    private fun TripRecorder.drive(seconds: IntRange) = apply { seconds.forEach { onLocation(sample(it)) } }

    @Test
    fun `Strecke, Dauer und Geschwindigkeit stimmen`() {
        val trip = TripRecorder(start, isAuto = false).drive(0..102).finish(start + 102_000)
        // 100 Abschnitte zu je 0,0001 Grad Breite = 11,12 m
        assertEquals(1112.0, trip.distanceMeters, 2.0)
        assertEquals(102L, trip.durationSec)
        assertEquals(40.0, trip.maxSpeedKmh, 0.001)
        assertEquals(39.2, trip.avgSpeedKmh, 0.2)
        assertEquals(100, trip.pointCount)
        assertTrue(trip.score > 0)
    }

    @Test
    fun `ungenaue Punkte und Sprünge zählen nicht`() {
        val recorder = TripRecorder(start, false).drive(0..5)
        val before = recorder.distanceMeters
        assertNull(recorder.onLocation(sample(6, accuracy = 31f)))
        recorder.onLocation(sample(7, lat = 51.0))
        assertEquals(before, recorder.distanceMeters, 0.0)
    }

    @Test
    fun `lange Fahrt behält den Anfang der Route`() {
        val trip = TripRecorder(start, false).drive(0..12_000).finish(start + 12_000_000)
        assertEquals(start + 3_000, trip.points.first().time)
        assertEquals(start + 12_000_000, trip.points.last().time)
        assertTrue(trip.points.size <= TripStorage.MAX_STORED_POINTS)
        val gaps = trip.points.zipWithNext { a, b -> b.time - a.time }
        assertTrue("Abstände ${gaps.min()}..${gaps.max()}", gaps.max() <= gaps.dropLast(1).min() * 2)
    }

    @Test
    fun `Höchstwert der Bremsung wird trotz Ereignis-Drossel erfasst`() {
        val recorder = TripRecorder(start, false).drive(0..5)
        repeat(3) { recorder.onAcceleration(0f, -4f, 0f, start + 10_000 + it * 20) }
        repeat(60) { recorder.onAcceleration(0f, -7f, 0f, start + 10_060 + it * 20) }
        val trip = recorder.finish(start + 20_000)
        assertEquals("Drossel: ein Ereignis in 2 Sekunden", 1, trip.events.size)
        assertEquals(7.0, trip.maxBrake, 0.1)
    }

    @Test
    fun `Standzeit und Stopps werden gemessen`() {
        val recorder = TripRecorder(start, false).drive(0..60)
        // 90 Sekunden Ampel: kein neuer Punkt, weil sich nichts bewegt
        (150..200).forEach { recorder.onLocation(sample(it, lat = 50.0 + (it - 89) * 0.0001)) }
        val trip = recorder.finish(start + 200_000)
        assertEquals(90L, trip.standingSec)
        assertEquals(1, trip.stopCount)
    }

    @Test
    fun `ohne GPS ist die Standzeit unbekannt`() {
        assertNull(TripRecorder(start, false).finish(start + 60_000).standingSec)
    }

    @Test
    fun `Zwischenstand setzt die Fahrt nahtlos fort`() {
        val whole = TripRecorder(start, true).drive(0..3_000).apply { onAcceleration(0f, -20f, 0f, start + 3_000_000) }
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
}
