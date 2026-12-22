package com.skodadash.ultra

import org.junit.Assert.assertEquals
import org.junit.Test

class CostCalculatorTest {
    private val km100 = trip(distanceMeters = 100_000.0, avgSpeedKmh = 90.0, maxG = 0.2)

    @Test
    fun `Verbrenner auf 100 km`() {
        val cost = CostCalculator.calculate(km100, EngineType.COMBUSTION)
        assertEquals(7.5, cost.fuelLiters, 1e-9)
        assertEquals(0.0, cost.kwh, 0.0)
        assertEquals(13.875, cost.costEuro, 1e-9)
        assertEquals(17.325, cost.co2Kg, 1e-9)
        assertEquals("Effizient", cost.efficiency)
    }

    @Test
    fun `Elektro auf 100 km`() {
        val cost = CostCalculator.calculate(km100, EngineType.ELECTRIC)
        assertEquals(18.0, cost.kwh, 1e-9)
        assertEquals(0.0, cost.fuelLiters, 0.0)
        assertEquals(6.3, cost.costEuro, 1e-9)
        assertEquals(7.2, cost.co2Kg, 1e-9)
    }

    @Test
    fun `Hybrid braucht beides`() {
        val cost = CostCalculator.calculate(km100, EngineType.HYBRID)
        assertEquals(4.95, cost.fuelLiters, 1e-9)
        assertEquals(9.0, cost.kwh, 1e-9)
        assertEquals(4.95 * 1.85 + 9.0 * 0.35, cost.costEuro, 1e-9)
    }

    @Test
    fun `schnelle und harte Fahrt kostet mehr`() {
        val fast = CostCalculator.calculate(km100.copy(avgSpeedKmh = 130.0, maxG = 0.9), EngineType.COMBUSTION)
        assertEquals(7.5 * 1.3 * 1.2, fast.fuelLiters, 1e-9)
        assertEquals("Hoher Verbrauch", fast.efficiency)
    }

    @Test
    fun `ohne Strecke keine Kosten, Summe stimmt`() {
        assertEquals("Keine Distanz", CostCalculator.calculate(km100.copy(distanceMeters = 0.0), EngineType.ELECTRIC).efficiency)
        assertEquals(27.75, CostCalculator.calculateTotal(listOf(km100, km100), EngineType.COMBUSTION).costEuro, 1e-9)
    }
}
