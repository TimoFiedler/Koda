package com.skodadash.ultra

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Wo das Auto steht: das Ende der letzten Fahrt. */
object VehicleLocation {
    suspend fun last(context: Context): GeoPosition? = withContext(Dispatchers.IO) {
        try {
            TripStorage.get(context).getTrips().lastOrNull()?.preview?.lastOrNull()
        } catch (e: IOException) {
            Log.e("VehicleLocation", "Fahrten nicht lesbar", e)
            null
        }
    }
}
