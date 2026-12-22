package com.skodadash.ultra

import android.content.Context
import org.json.JSONException
import org.json.JSONObject

/** [fetchedAt] ist 0 bei Werten, die aus einer alten App-Version übernommen wurden. */
data class VehicleSnapshot(val data: VehicleData, val fetchedAt: Long)

/** Letzte Fahrzeugdaten für Dashboard und Widget. Enthält bewusst weder FIN noch API-Key. */
class VehicleCache(private val store: KeyValueStore) {

    fun load(): VehicleSnapshot? {
        val json = store.getString(KEY_DATA) ?: return null
        return try {
            val o = JSONObject(json)
            VehicleSnapshot(
                VehicleData(
                    name = o.textOrNull("name") ?: VehicleParser.DEFAULT_NAME,
                    batteryPercent = o.doubleOrNull("batteryPercent"),
                    fuelPercent = o.doubleOrNull("fuelPercent"),
                    rangeKm = o.doubleOrNull("rangeKm"),
                    odometerKm = o.doubleOrNull("odometerKm"),
                    doorsLocked = o.opt("doorsLocked") as? Boolean,
                    chargingState = o.textOrNull("chargingState"),
                    chargingPowerKw = o.doubleOrNull("chargingPowerKw")
                ),
                o.optLong("fetchedAt")
            )
        } catch (_: JSONException) {
            // Nur ein Zwischenspeicher: ohne ihn wird neu abgerufen
            store.remove(KEY_DATA)
            null
        }
    }

    fun save(snapshot: VehicleSnapshot) {
        val d = snapshot.data
        store.putString(KEY_DATA, JSONObject().apply {
            put("name", d.name)
            putOpt("batteryPercent", d.batteryPercent)
            putOpt("fuelPercent", d.fuelPercent)
            putOpt("rangeKm", d.rangeKm)
            putOpt("odometerKm", d.odometerKm)
            putOpt("doorsLocked", d.doorsLocked)
            putOpt("chargingState", d.chargingState)
            putOpt("chargingPowerKw", d.chargingPowerKw)
            put("fetchedAt", snapshot.fetchedAt)
        }.toString())
    }

    /** Das Widget kann die Einstellungen nicht synchron lesen, deshalb liegt der Antrieb auch hier. */
    var engine: EngineType
        get() = EngineType.fromKey(store.getString(KEY_ENGINE))
        set(value) = store.putString(KEY_ENGINE, value.key)

    var lastAttemptAt: Long
        get() = store.getString(KEY_ATTEMPT)?.toLongOrNull() ?: 0
        set(value) = store.putString(KEY_ATTEMPT, value.toString())

    fun clear() {
        store.remove(KEY_DATA)
        store.remove(KEY_ATTEMPT)
    }

    companion object {
        private const val KEY_DATA = "vehicle"
        private const val KEY_ENGINE = "engine_type"
        private const val KEY_ATTEMPT = "last_attempt"
        private val VIN_PATTERN = Regex("[A-HJ-NPR-Z0-9]{17}")

        fun get(context: Context): VehicleCache {
            val app = context.applicationContext
            val cache = VehicleCache(PrefsStore(app.getSharedPreferences("vehicle_cache", Context.MODE_PRIVATE)))
            val old = app.getSharedPreferences("widget_data", Context.MODE_PRIVATE)
            if (old.all.isNotEmpty()) {
                cache.importLegacy(old.all)
                old.edit().clear().apply()
            }
            return cache
        }
    }

    /** Übernimmt die Werte des Widgets aus Version 6.2, damit es nach dem Update nicht leer ist. */
    fun importLegacy(old: Map<String, *>) {
        val engineType = EngineType.fromKey(old["engine_type"] as? String)
        fun number(key: String) = (old[key] as? Int)?.takeIf { it >= 0 }?.toDouble()
        val level = number("battery")
        engine = engineType
        save(
            VehicleSnapshot(
                VehicleData(
                    // Früher stand hier ersatzweise die FIN
                    name = (old["name"] as? String)?.takeUnless { VIN_PATTERN.matches(it) || it.isBlank() } ?: VehicleParser.DEFAULT_NAME,
                    batteryPercent = level.takeIf { engineType != EngineType.COMBUSTION },
                    fuelPercent = level.takeIf { engineType == EngineType.COMBUSTION },
                    rangeKm = number("range"),
                    odometerKm = number("odometer"),
                    // false stand früher auch für "unbekannt" und ist deshalb nicht verlässlich
                    doorsLocked = if (old["locked"] == true) true else null,
                    chargingState = (old["charging"] as? String)?.ifEmpty { null }
                ),
                fetchedAt = 0
            )
        )
    }
}
