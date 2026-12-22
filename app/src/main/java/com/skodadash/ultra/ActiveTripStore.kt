package com.skodadash.ultra

import android.content.Context
import android.location.Location
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Zwischenstand der laufenden Fahrt. Wird während der Fahrt regelmäßig geschrieben, damit sie nicht
 * verloren geht, wenn Android den Dienst beendet oder der Akku leer ist.
 */
class ActiveTripStore(
    private val file: File,
    private val distance: DistanceFunction = ::haversineMeters,
    private val logError: (String, Throwable?) -> Unit = { _, _ -> }
) {
    @Synchronized
    @Throws(IOException::class)
    fun save(json: String) = AtomicWriter.write(file, json.toByteArray())

    @Synchronized
    fun load(): TripRecorder.Restored? {
        if (!file.exists()) return null
        return try {
            TripRecorder.fromJson(JSONObject(file.readText()), distance)
        } catch (e: JSONException) {
            logError("Zwischenstand ist beschädigt und wird beiseitegelegt", e)
            file.renameTo(File(file.parentFile, "${file.name}.defekt"))
            null
        } catch (e: IOException) {
            logError("Zwischenstand ist nicht lesbar", e)
            null
        }
    }

    @Synchronized
    fun clear() {
        file.delete()
    }

    /**
     * Schließt eine liegen gebliebene Fahrt ab und speichert sie. Ende ist der letzte Zwischenstand.
     * @return die gerettete Fahrt oder null, wenn es keine gab
     */
    @Throws(IOException::class)
    fun finishInto(storage: TripStorage): TripData? {
        val restored = load() ?: return null
        val trip = restored.recorder.finish(restored.savedAt)
        val real = TripQuality.isReal(trip)
        if (real) storage.saveTrip(trip)
        clear()
        return trip.takeIf { real }
    }

    companion object {
        const val SAVE_INTERVAL_MS = 10_000L

        /** So lange nach dem letzten Zwischenstand wird fortgesetzt, danach wird die Fahrt abgeschlossen. */
        private const val RESUME_WITHIN_MS = 10 * 60_000L

        fun canResume(savedAt: Long, now: Long): Boolean = now - savedAt in 0..RESUME_WITHIN_MS

        @Volatile
        private var instance: ActiveTripStore? = null

        fun get(context: Context): ActiveTripStore = instance ?: synchronized(this) {
            instance ?: ActiveTripStore(
                file = File(context.applicationContext.filesDir, "active_trip.json"),
                distance = ::androidDistance,
                logError = { message, error -> Log.e("ActiveTripStore", message, error) }
            ).also { instance = it }
        }

        fun androidDistance(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val result = FloatArray(1)
            Location.distanceBetween(lat1, lon1, lat2, lon2, result)
            return result[0].toDouble()
        }
    }
}
