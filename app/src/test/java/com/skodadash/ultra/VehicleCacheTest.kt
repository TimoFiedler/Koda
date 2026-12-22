package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VehicleCacheTest {
    @Test
    fun `Daten kommen unverändert zurück, Unbekanntes bleibt unbekannt`() {
        val cache = VehicleCache(MapStore())
        val full = VehicleSnapshot(VehicleData("Test", 1.0, 2.0, 3.0, 4.0, false, "CHARGING", 5.0), 99)
        cache.save(full)
        assertEquals(full, cache.load())
        val empty = VehicleSnapshot(VehicleData("Test"), 100)
        cache.save(empty)
        assertEquals(empty, cache.load())
    }

    @Test
    fun `kaputter Zwischenspeicher führt nur zu neuem Abruf`() {
        assertNull(VehicleCache(MapStore("vehicle" to "{kaputt")).load())
    }

    @Test
    fun `Widget-Daten aus Version 6_2 werden übernommen`() {
        val cache = VehicleCache(MapStore())
        cache.importLegacy(
            mapOf("battery" to 55, "range" to 480, "odometer" to -1, "locked" to true, "charging" to "", "name" to "Mein Auto", "engine_type" to "combustion")
        )
        assertEquals(VehicleSnapshot(VehicleData("Mein Auto", fuelPercent = 55.0, rangeKm = 480.0, doorsLocked = true), 0), cache.load())
        assertEquals(EngineType.COMBUSTION, cache.engine)
    }

    @Test
    fun `alte FIN im Namen wird entfernt und altes Offen gilt als unbekannt`() {
        val cache = VehicleCache(MapStore())
        cache.importLegacy(mapOf("battery" to 60, "locked" to false, "name" to "TESTTESTTEST12345", "engine_type" to "electric"))
        val data = cache.load()!!.data
        assertEquals("Skoda", data.name)
        assertNull(data.doorsLocked)
        assertEquals(60.0, data.batteryPercent!!, 0.0)
    }
}
