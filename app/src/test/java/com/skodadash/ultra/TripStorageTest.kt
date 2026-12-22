package com.skodadash.ultra

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TripStorageTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val dir get() = File(temp.root, "trips")
    private fun storage(legacy: KeyValueStore? = null) = TripStorage(dir, legacy)

    @Test
    fun `Fahrt kommt vollständig zurück`() {
        val original = trip(
            id = 5, points = points(10), pointCount = 10, events = listOf(event("CORNER", -1.7)),
            score = 42, customName = "Zur Arbeit", standingSec = 30, stopCount = 2, isAuto = true
        ).copy(notes = "Stau", tags = listOf("a", "b"))
        storage().saveTrip(original)
        assertEquals(original, storage().getTripById(5))
    }

    @Test
    fun `Liste ist nach Startzeit sortiert und kommt ohne Route aus`() {
        val storage = storage()
        listOf(30L, 10L, 20L).forEach { storage.saveTrip(trip(id = it, points = points(5))) }
        assertEquals(listOf(10L, 20L, 30L), storage.getTrips().map { it.id })
        assertTrue(storage.getTrips().all { it.points.isEmpty() })
    }

    @Test
    fun `eine kaputte Datei kostet nicht die anderen Fahrten`() {
        storage().saveTrip(trip(id = 1))
        storage().saveTrip(trip(id = 2))
        File(dir, "1.json").writeText("{\"id\": 1, \"startT")

        storage().saveTrip(trip(id = 3))

        val result = storage().loadAll()
        assertEquals(listOf(2L, 3L), result.trips.map { it.id })
        assertEquals(1, result.unreadable)
        assertTrue("Beschädigte Datei muss liegen bleiben", File(dir, "1.json").exists())
    }

    @Test
    fun `kaputte Route lässt die Fahrt bestehen`() {
        storage().saveTrip(trip(id = 1, points = points(5)))
        File(dir, "1.track.gz").writeText("kein gzip")
        val loaded = storage().getTripById(1)
        assertNotNull(loaded)
        assertTrue(loaded!!.points.isEmpty())
    }

    @Test
    fun `mehr als 100 Fahrten bleiben erhalten`() {
        val storage = storage()
        (1L..120L).forEach { storage.saveTrip(trip(id = it)) }
        assertEquals(120, storage.getTrips().size)
    }

    @Test
    fun `lange Fahrt behält Anfang und Ende der Route`() {
        val all = points(9000)
        storage().saveTrip(trip(id = 1, points = all, pointCount = 9000))
        val stored = storage().getTripById(1)!!.points
        assertEquals(TripStorage.MAX_STORED_POINTS, stored.size)
        assertEquals(all.first(), stored.first())
        assertEquals(all.last(), stored.last())
        val gaps = stored.zipWithNext { a, b -> b.time - a.time }
        assertTrue("Abstände müssen gleichmäßig sein: ${gaps.min()}..${gaps.max()}", gaps.max() - gaps.min() <= 1000)
    }

    @Test
    fun `Name und Notiz ändern lässt die Route unberührt`() {
        val storage = storage()
        storage.saveTrip(trip(id = 1, points = points(5)))
        assertTrue(storage.updateDetails(1, "Neu", "Text"))
        val loaded = storage.getTripById(1)!!
        assertEquals("Neu", loaded.customName)
        assertEquals("Text", loaded.notes)
        assertEquals(5, loaded.points.size)
        assertFalse(storage.updateDetails(99, "x", "y"))
    }

    @Test
    fun `Löschen entfernt genau diese Fahrt`() {
        val storage = storage()
        storage.saveTrip(trip(id = 1, points = points(2)))
        storage.saveTrip(trip(id = 2))
        storage.deleteTrip(1)
        assertNull(storage.getTripById(1))
        assertEquals(listOf(2L), storage.getTrips().map { it.id })
        assertFalse(File(dir, "1.track.gz").exists())
    }

    @Test
    fun `NaN verhindert das Speichern nicht`() {
        storage().saveTrip(trip(id = 1, avgSpeedKmh = Double.NaN, maxG = Double.POSITIVE_INFINITY))
        assertEquals(0.0, storage().getTripById(1)!!.avgSpeedKmh, 0.0)
    }

    @Test
    fun `Migration übernimmt alle Daten aus Version 6_2`() {
        val old = MapStore("trips_json" to JSONArray().put(legacyTripJson(1_000)).put(legacyTripJson(2_000)).toString())
        val storage = storage(old)

        assertEquals(listOf(1_000L, 2_000L), storage.getTrips().map { it.id })
        val first = storage.getTripById(1_000)!!
        assertEquals("Fahrt 1000", first.customName)
        assertEquals("Notiz mit \"Zitat\" und {Klammer}", first.notes)
        assertEquals(77, first.score)
        assertEquals(1234.5, first.distanceMeters, 0.0)
        assertEquals(listOf("test"), first.tags)
        assertTrue(first.isAuto)
        assertEquals(points(3, 1_000), first.points)
        assertEquals("BRAKE", first.events.single().type)
        assertNull("Alter Eintrag wird nach der Übernahme entfernt", old.map["trips_json"])
        assertEquals("Neustart findet dieselben Fahrten", 2, storage(old).getTrips().size)
    }

    @Test
    fun `Migration rettet heile Fahrten aus abgeschnittenem JSON`() {
        val full = JSONArray().put(legacyTripJson(1_000)).put(legacyTripJson(2_000)).put(legacyTripJson(3_000)).toString()
        val raw = full.dropLast(200)
        val result = storage(MapStore("trips_json" to raw)).loadAll()
        assertEquals(listOf(1_000L, 2_000L), result.trips.map { it.id })
        assertEquals(1, result.unreadable)
        assertEquals("Rohdaten bleiben als Sicherung liegen", raw, File(dir, TripStorage.LEGACY_REMAINS).readText())
    }

    @Test
    fun `Migration überspringt nur den kaputten Eintrag`() {
        val broken = legacyTripJson(2_000).apply { remove("startTime") }
        val raw = JSONArray().put(legacyTripJson(1_000)).put(broken).put(legacyTripJson(3_000)).toString()
        assertEquals(listOf(1_000L, 3_000L), storage(MapStore("trips_json" to raw)).getTrips().map { it.id })
    }

    @Test
    fun `speichern nach kaputtem Altbestand überschreibt nichts`() {
        val raw = JSONArray().put(legacyTripJson(1_000)).toString().dropLast(1) + ",Müll"
        val storage = storage(MapStore("trips_json" to raw))
        storage.saveTrip(trip(id = 5_000))
        assertEquals(listOf(1_000L, 5_000L), storage.getTrips().map { it.id })
    }

    @Test
    fun `gescheiterte Migration behält den alten Bestand`() {
        // Ein Ordner an der Stelle der Zieldatei lässt das Schreiben scheitern
        File(dir, "2000.json.tmp").mkdirs()
        val old = MapStore("trips_json" to JSONArray().put(legacyTripJson(1_000)).put(legacyTripJson(2_000)).toString())
        storage(old).loadAll()
        assertNotNull(old.map["trips_json"])

        File(dir, "2000.json.tmp").delete()
        assertEquals(listOf(1_000L, 2_000L), storage(old).getTrips().map { it.id })
        assertNull(old.map["trips_json"])
    }

    @Test
    fun `doppelte alte IDs gehen nicht verloren`() {
        val raw = JSONArray().put(legacyTripJson(1_000)).put(legacyTripJson(1_000)).toString()
        assertEquals(2, storage(MapStore("trips_json" to raw)).getTrips().size)
    }

    @Test
    fun `Standzeit alter Fahrten nur bei vollständiger Route`() {
        val withStop = points(3, 1_000) + points(3, 63_000).map { it.copy(lat = it.lat + 0.0003) }
        val complete = legacyTripJson(1_000, withStop).put("endTime", 65_000)
        val truncated = legacyTripJson(2_000, withStop, pointCount = 900)
        val storage = storage(MapStore("trips_json" to JSONArray().put(complete).put(truncated).toString()))
        assertEquals(60L, storage.getTripById(1_000)!!.standingSec)
        assertEquals(1, storage.getTripById(1_000)!!.stopCount)
        assertNull(storage.getTripById(2_000)!!.standingSec)
    }

    @Test
    fun `alles löschen entfernt auch den Altbestand`() {
        val old = MapStore("trips_json" to JSONArray().put(legacyTripJson(1_000)).toString())
        storage(old).clearAll()
        assertTrue(storage(old).getTrips().isEmpty())
    }

    @Test
    fun `alte Fahrt ohne Punktzahl wird nachgerechnet`() {
        val raw = JSONArray().put(legacyTripJson(1_000).put("score", 0)).toString()
        assertTrue(storage(MapStore("trips_json" to raw)).getTrips().single().score > 0)
    }
}
