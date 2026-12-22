package com.skodadash.ultra

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

/** internal für den Migrationstest auf dem Gerät */
internal val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val secrets = SecretSettings(context.dataStore, KeystoreCipher) { message, error -> Log.e("Settings", message, error) }
    private val engineTypeKey = stringPreferencesKey("engine_type")
    private val autoTripKey = booleanPreferencesKey("auto_trip_enabled")
    private val autoTripThresholdKey = intPreferencesKey("auto_trip_threshold")
    private val carModelKey = stringPreferencesKey("car_model")
    private val profileImageKey = stringPreferencesKey("profile_image_uri")
    private val litersKey = doublePreferencesKey("liters_per_100km")
    private val kwhKey = doublePreferencesKey("kwh_per_100km")
    private val fuelPriceKey = doublePreferencesKey("euro_per_liter")
    private val powerPriceKey = doublePreferencesKey("euro_per_kwh")

    private suspend fun values() = context.dataStore.data.first()

    suspend fun saveApiKey(key: String) = secrets.write("api_key", key)
    suspend fun saveVin(vin: String) = secrets.write("vin", vin)
    suspend fun getApiKey(): String = secrets.read("api_key")
    suspend fun getVin(): String = secrets.read("vin")
    suspend fun isConnected(): Boolean = getApiKey().isNotEmpty() && getVin().isNotEmpty()

    /** Verbrauchswerte gehören zum Antrieb und fallen beim Wechsel auf die Vorgabe zurück. */
    suspend fun saveEngineType(type: EngineType) {
        context.dataStore.edit {
            if (EngineType.fromKey(it[engineTypeKey]) != type) {
                it.remove(litersKey)
                it.remove(kwhKey)
            }
            it[engineTypeKey] = type.key
        }
    }

    suspend fun getEngineType(): EngineType = EngineType.fromKey(values()[engineTypeKey])

    suspend fun saveCosts(costs: CostSettings) {
        context.dataStore.edit {
            it[litersKey] = costs.litersPer100Km
            it[kwhKey] = costs.kwhPer100Km
            it[fuelPriceKey] = costs.euroPerLiter
            it[powerPriceKey] = costs.euroPerKwh
        }
    }

    suspend fun getCosts(): CostSettings {
        val values = values()
        val default = CostSettings.defaults(EngineType.fromKey(values[engineTypeKey]))
        return CostSettings(
            litersPer100Km = values[litersKey] ?: default.litersPer100Km,
            kwhPer100Km = values[kwhKey] ?: default.kwhPer100Km,
            euroPerLiter = values[fuelPriceKey] ?: default.euroPerLiter,
            euroPerKwh = values[powerPriceKey] ?: default.euroPerKwh
        )
    }

    suspend fun saveAutoTripEnabled(enabled: Boolean) { context.dataStore.edit { it[autoTripKey] = enabled } }
    suspend fun getAutoTripEnabled(): Boolean = values()[autoTripKey] ?: false

    suspend fun saveAutoTripThreshold(threshold: Int) { context.dataStore.edit { it[autoTripThresholdKey] = threshold } }
    suspend fun getAutoTripThreshold(): Int = values()[autoTripThresholdKey] ?: 15

    suspend fun saveCarModel(model: String) { context.dataStore.edit { it[carModelKey] = model } }
    suspend fun getCarModel(): String = values()[carModelKey] ?: "Skoda"

    suspend fun saveProfileImageUri(uri: String) { context.dataStore.edit { it[profileImageKey] = uri } }
    suspend fun getProfileImageUri(): String = values()[profileImageKey] ?: ""

    /** Entfernt nur die Zugangsdaten. Alle anderen Einstellungen gelten auch ohne Skoda. */
    suspend fun disconnect() {
        secrets.remove("api_key")
        secrets.remove("vin")
    }

    suspend fun clear() { context.dataStore.edit { it.clear() } }
}
