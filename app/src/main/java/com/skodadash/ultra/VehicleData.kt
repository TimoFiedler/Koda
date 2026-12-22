package com.skodadash.ultra

import org.json.JSONException
import org.json.JSONObject

/** Fahrzeugdaten. null heißt immer: vom Server nicht geliefert, also unbekannt. */
data class VehicleData(
    val name: String,
    val batteryPercent: Double? = null,
    val fuelPercent: Double? = null,
    val rangeKm: Double? = null,
    val odometerKm: Double? = null,
    val doorsLocked: Boolean? = null,
    val chargingState: String? = null,
    val chargingPowerKw: Double? = null
)

object VehicleParser {
    const val DEFAULT_NAME = "Skoda"

    /** @throws JSONException wenn die Antwort kein JSON-Objekt ist */
    @Throws(JSONException::class)
    fun parse(text: String): VehicleData {
        val root = JSONObject(text)
        val vehicle = root.optJSONObject("vehicle") ?: root
        val chargingStatus = vehicle.optJSONObject("charging")?.optJSONObject("status")
        val battery = chargingStatus?.optJSONObject("battery")
        val fuel = vehicle.optJSONObject("fuelStatus")
        val primary = fuel?.optJSONObject("primaryEngineRange")
        val secondary = fuel?.optJSONObject("secondaryEngineRange")

        return VehicleData(
            // Nicht die FIN als Ersatz nehmen, der Name steht auch im Widget auf dem Startbildschirm
            name = vehicle.textOrNull("name") ?: DEFAULT_NAME,
            batteryPercent = battery?.doubleOrNull("stateOfChargeInPercent")
                ?: primary?.doubleOrNull("currentSoCInPercent")
                ?: secondary?.doubleOrNull("currentSoCInPercent"),
            fuelPercent = primary?.doubleOrNull("currentFuelLevelInPercent")
                ?: secondary?.doubleOrNull("currentFuelLevelInPercent"),
            rangeKm = battery?.doubleOrNull("remainingCruisingRangeInMeters")?.div(1000)
                ?: chargingStatus?.doubleOrNull("remainingCruisingRangeInMeters")?.div(1000)
                ?: fuel?.doubleOrNull("totalRangeInKm")
                ?: primary?.doubleOrNull("remainingRangeInKm"),
            odometerKm = vehicle.optJSONObject("odometer")?.doubleOrNull("mileageInKm"),
            doorsLocked = vehicle.optJSONObject("status")?.optJSONObject("overall")?.let(::parseLock),
            chargingState = chargingStatus?.textOrNull("state"),
            chargingPowerKw = chargingStatus?.doubleOrNull("chargePowerInKw")
        )
    }

    private fun parseLock(overall: JSONObject): Boolean? {
        val doors = overall.textOrNull("doorsLocked").orEmpty().uppercase()
        val locked = overall.textOrNull("locked").orEmpty().uppercase()
        val reliable = overall.textOrNull("reliableLockStatus").orEmpty().uppercase()
        return when {
            doors == "YES" || doors == "LOCKED" -> true
            doors == "NO" || doors == "UNLOCKED" || "OPEN" in doors -> false
            locked == "YES" || reliable == "LOCKED" -> true
            locked == "NO" || reliable == "UNLOCKED" -> false
            else -> null
        }
    }
}

/** Texte für Dashboard und Widget. Eine Stelle für beide, damit sie nie Verschiedenes zeigen. */
object VehicleText {
    const val UNKNOWN = "--"
    const val CHARGE_LEVEL = "Ladezustand"

    data class Level(val label: String, val percent: Int?)

    /** Tank oder Akku, je nach Antrieb. Fehlt der passende Wert, wird der andere mit richtigem Namen gezeigt. */
    fun level(data: VehicleData?, engine: EngineType): Level {
        val batteryLabel = if (engine == EngineType.ELECTRIC) CHARGE_LEVEL else "Akku"
        val battery = Level(batteryLabel, data?.batteryPercent?.toInt())
        val fuel = Level("Tank", data?.fuelPercent?.toInt())
        val (preferred, other) = if (engine == EngineType.COMBUSTION) fuel to battery else battery to fuel
        return if (preferred.percent == null && other.percent != null) other else preferred
    }

    fun percent(level: Level): String = level.percent?.let { "$it%" } ?: UNKNOWN

    fun kilometers(value: Double?): String = value?.let { String.format(java.util.Locale.GERMANY, "%,d km", it.toInt()) } ?: UNKNOWN

    fun lock(locked: Boolean?): String = when (locked) {
        true -> "Verriegelt"
        false -> "Offen"
        null -> "Unbekannt"
    }

    fun charging(state: String?): String? = when (state) {
        "CHARGING" -> "Laden"
        "CHARGED" -> "Vollstaendig"
        "READY_FOR_CHARGING" -> "Bereit"
        "CONSERVING" -> "Erhaltung"
        "CHARGING_INTERRUPTED" -> "Unterbrochen"
        else -> state
    }
}
