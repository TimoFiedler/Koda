package com.skodadash.ultra

/** Verbrauch und Preise, in den Einstellungen änderbar. */
data class CostSettings(
    val litersPer100Km: Double,
    val kwhPer100Km: Double,
    val euroPerLiter: Double,
    val euroPerKwh: Double
) {
    companion object {
        const val DEFAULT_FUEL_PRICE = 1.85
        const val DEFAULT_POWER_PRICE = 0.35

        fun defaults(engine: EngineType) = when (engine) {
            EngineType.COMBUSTION -> CostSettings(7.5, 0.0, DEFAULT_FUEL_PRICE, DEFAULT_POWER_PRICE)
            EngineType.ELECTRIC -> CostSettings(0.0, 18.0, DEFAULT_FUEL_PRICE, DEFAULT_POWER_PRICE)
            EngineType.HYBRID -> CostSettings(4.95, 9.0, DEFAULT_FUEL_PRICE, DEFAULT_POWER_PRICE)
        }
    }
}

object CostCalculator {
    private const val CO2_PER_LITER = 2.31 // Benzin
    private const val CO2_PER_KWH = 0.4 // Strommix

    data class CostResult(
        val fuelLiters: Double,
        val kwh: Double,
        val costEuro: Double,
        val co2Kg: Double,
        val efficiency: String
    )

    fun calculate(trip: TripData, engine: EngineType, settings: CostSettings = CostSettings.defaults(engine)): CostResult {
        val km = trip.distanceMeters / 1000.0
        if (km <= 0) return CostResult(0.0, 0.0, 0.0, 0.0, "Keine Distanz")
        val factor = styleFactor(trip, engine)
        val liters = if (engine == EngineType.ELECTRIC) 0.0 else km * settings.litersPer100Km / 100 * factor
        val kwh = if (engine == EngineType.COMBUSTION) 0.0 else km * settings.kwhPer100Km / 100 * factor
        return CostResult(
            fuelLiters = liters,
            kwh = kwh,
            costEuro = liters * settings.euroPerLiter + kwh * settings.euroPerKwh,
            co2Kg = liters * CO2_PER_LITER + kwh * CO2_PER_KWH,
            efficiency = when {
                engine == EngineType.HYBRID -> "Hybrid Mix"
                factor < 0.95 -> "Sehr effizient"
                factor < 1.05 -> "Effizient"
                factor < 1.2 -> "Normal"
                else -> "Hoher Verbrauch"
            }
        )
    }

    /** Schätzt, wie stark Tempo und Fahrweise vom Durchschnitt abweichen. */
    private fun styleFactor(trip: TripData, engine: EngineType): Double {
        val speed = trip.avgSpeedKmh
        val (speedFactor, hardFactor) = when (engine) {
            EngineType.HYBRID -> return 1.0
            EngineType.COMBUSTION -> when {
                speed > 120 -> 1.3
                speed > 100 -> 1.15
                speed > 80 -> 1.0
                speed > 50 -> 0.9
                else -> 1.1
            } to 1.2
            EngineType.ELECTRIC -> when {
                speed > 120 -> 1.4
                speed > 100 -> 1.2
                speed > 80 -> 1.0
                speed > 50 -> 0.85
                else -> 0.95
            } to 1.25
        }
        return speedFactor * when {
            trip.maxG > 0.8 -> hardFactor
            trip.maxG > 0.5 -> 1.1
            else -> 1.0
        }
    }

    fun calculateTotal(trips: List<TripData>, engine: EngineType, settings: CostSettings = CostSettings.defaults(engine)): CostResult {
        val results = trips.map { calculate(it, engine, settings) }
        return CostResult(results.sumOf { it.fuelLiters }, results.sumOf { it.kwh }, results.sumOf { it.costEuro }, results.sumOf { it.co2Kg }, "Gesamt")
    }
}
