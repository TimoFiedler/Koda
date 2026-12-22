package com.skodadash.ultra

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleParserTest {
    private fun lock(json: String) = VehicleParser.parse("""{"vehicle":{"status":{"overall":$json}}}""").doorsLocked

    @Test
    fun `Elektro`() {
        val data = VehicleParser.parse(
            """{"vehicle":{"name":"Testwagen E","odometer":{"mileageInKm":12345},
            "status":{"overall":{"doorsLocked":"YES"}},
            "charging":{"status":{"state":"CHARGING","chargePowerInKw":11.0,
            "battery":{"stateOfChargeInPercent":64,"remainingCruisingRangeInMeters":251000}}}}}"""
        )
        assertEquals(VehicleData("Testwagen E", 64.0, null, 251.0, 12345.0, true, "CHARGING", 11.0), data)
    }

    @Test
    fun `Verbrenner`() {
        val data = VehicleParser.parse(
            """{"vehicle":{"name":"Testwagen V","fuelStatus":{"totalRangeInKm":480,
            "primaryEngineRange":{"currentFuelLevelInPercent":55,"remainingRangeInKm":470}},
            "status":{"overall":{"locked":"NO"}}}}"""
        )
        assertEquals(VehicleData("Testwagen V", fuelPercent = 55.0, rangeKm = 480.0, doorsLocked = false), data)
        assertEquals(VehicleText.Level("Tank", 55), VehicleText.level(data, EngineType.COMBUSTION))
    }

    @Test
    fun `Hybrid trennt Akku und Tank`() {
        val data = VehicleParser.parse(
            """{"vehicle":{"fuelStatus":{"totalRangeInKm":600,
            "primaryEngineRange":{"currentFuelLevelInPercent":80,"remainingRangeInKm":560},
            "secondaryEngineRange":{"currentSoCInPercent":35,"remainingRangeInKm":40}}}}"""
        )
        assertEquals(35.0, data.batteryPercent!!, 0.0)
        assertEquals(80.0, data.fuelPercent!!, 0.0)
        assertEquals(VehicleText.Level("Akku", 35), VehicleText.level(data, EngineType.HYBRID))
    }

    @Test
    fun `fehlende Reichweite bleibt unbekannt statt 0 km`() {
        val data = VehicleParser.parse("""{"vehicle":{"fuelStatus":{"primaryEngineRange":{"currentFuelLevelInPercent":55}}}}""")
        assertNull(data.rangeKm)
        assertEquals("--", VehicleText.kilometers(data.rangeKm))
        assertEquals("48.213 km", VehicleText.kilometers(48_213.4))
    }

    @Test
    fun `JSON-null und Text statt Zahl werden nicht zu 0`() {
        val data = VehicleParser.parse(
            """{"vehicle":{"name":null,"odometer":{"mileageInKm":null},"charging":{"status":{"state":null,
            "battery":{"stateOfChargeInPercent":"unbekannt","remainingCruisingRangeInMeters":null}}}}}"""
        )
        assertEquals(VehicleData("Skoda"), data)
    }

    @Test
    fun `Reichweite aus dem Primärmotor, wenn die Gesamtreichweite fehlt`() {
        assertEquals(300.0, VehicleParser.parse("""{"fuelStatus":{"totalRangeInKm":null,"primaryEngineRange":{"remainingRangeInKm":300}}}""").rangeKm!!, 0.0)
    }

    @Test
    fun `leere Antwort enthält nur Unbekanntes`() {
        assertEquals(VehicleData("Skoda"), VehicleParser.parse("{}"))
        assertThrows(JSONException::class.java) { VehicleParser.parse("<html>") }
    }

    @Test
    fun `Türstatus`() {
        assertTrue(lock("""{"doorsLocked":"LOCKED"}""")!!)
        assertTrue(lock("""{"doorsLocked":"UNKNOWN","reliableLockStatus":"LOCKED"}""")!!)
        assertFalse(lock("""{"doorsLocked":"TRUNK_OPENED","locked":"YES"}""")!!)
        assertFalse(lock("""{"reliableLockStatus":"UNLOCKED"}""")!!)
        assertNull(lock("""{"doorsLocked":"UNKNOWN"}"""))
        assertNull(lock("{}"))
    }

    @Test
    fun `unbekannter Türstatus heißt Unbekannt und nicht Offen`() {
        assertEquals("Unbekannt", VehicleText.lock(null))
        assertEquals("Offen", VehicleText.lock(false))
        assertEquals("Verriegelt", VehicleText.lock(true))
    }

    @Test
    fun `falsch eingestellter Antrieb beschriftet den Tank nicht als Ladezustand`() {
        val combustion = VehicleData("x", fuelPercent = 40.0)
        assertEquals(VehicleText.Level("Tank", 40), VehicleText.level(combustion, EngineType.ELECTRIC))
        assertEquals(VehicleText.Level("Ladezustand", null), VehicleText.level(null, EngineType.ELECTRIC))
    }

    @Test
    fun `Standard-Antrieb passt zum Standard-Modell SCALA`() {
        assertEquals(EngineType.COMBUSTION, EngineType.fromKey(null))
        assertEquals(EngineType.ELECTRIC, EngineType.fromKey("electric"))
    }
}
