package com.skodadash.ultra

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** [unreadable] zählt Dateien, die nicht gelesen werden konnten. Sie bleiben auf dem Gerät liegen. */
data class TripLoadResult(val trips: List<TripData>, val unreadable: Int)

/**
 * Speichert jede Fahrt in eigenen Dateien: `<id>.json` mit Kopfdaten und `<id>.track.gz` mit der Route.
 * Ein Schaden betrifft so höchstens eine Fahrt, und beim Speichern werden die anderen nicht angefasst.
 *
 * Bis Version 6.2 lagen alle Fahrten in einem einzigen SharedPreferences-Eintrag. Er wird beim ersten
 * Zugriff übernommen und erst gelöscht, wenn alles geschrieben ist.
 */
class TripStorage(
    private val dir: File,
    private val legacy: KeyValueStore? = null,
    private val logError: (String, Throwable?) -> Unit = { _, _ -> }
) {
    private var migrated = false

    /** @throws IOException wenn die Fahrt nicht geschrieben werden konnte */
    @Synchronized
    fun saveTrip(trip: TripData) {
        ensureReady()
        write(trip)
    }

    /** Alle Fahrten ohne Routenpunkte, älteste zuerst. */
    @Synchronized
    fun loadAll(): TripLoadResult {
        ensureReady()
        var unreadable = if (File(dir, LEGACY_REMAINS).exists()) 1 else 0
        val trips = metaFiles().mapNotNull { file ->
            readMeta(file).also { if (it == null) unreadable++ }
        }
        return TripLoadResult(trips.sortedBy { it.startTime }, unreadable)
    }

    fun getTrips(): List<TripData> = loadAll().trips

    /** Eine Fahrt mit Route. */
    @Synchronized
    fun getTripById(id: Long): TripData? {
        ensureReady()
        val file = metaFile(id)
        if (!file.exists()) return null
        return readMeta(file)?.copy(points = readTrack(id))
    }

    @Synchronized
    fun updateDetails(id: Long, customName: String, notes: String): Boolean {
        ensureReady()
        val trip = metaFile(id).takeIf { it.exists() }?.let(::readMeta) ?: return false
        writeAtomically(metaFile(id), TripJson.metaToJson(trip.copy(customName = customName, notes = notes)).toString().toByteArray())
        return true
    }

    @Synchronized
    fun deleteTrip(id: Long) {
        ensureReady()
        metaFile(id).delete()
        trackFile(id).delete()
    }

    @Synchronized
    fun clearAll() {
        legacy?.remove(LEGACY_KEY)
        dir.listFiles()?.forEach { it.delete() }
        migrated = true
    }

    private fun write(trip: TripData) {
        val points = JSONObject().put("points", TripJson.pointsToJson(TrackThinner.thin(trip.points, MAX_STORED_POINTS)))
        // Erst die Route, dann die Kopfdaten: Eine sichtbare Fahrt hat damit immer ihre Route.
        if (trip.points.isNotEmpty()) writeAtomically(trackFile(trip.id), gzip(points.toString()))
        writeAtomically(metaFile(trip.id), TripJson.metaToJson(trip).toString().toByteArray())
    }

    private fun readMeta(file: File): TripData? = try {
        TripJson.fromJson(JSONObject(file.readText()))
    } catch (e: JSONException) {
        logError("Fahrt ${file.name} ist beschädigt und wird übersprungen", e)
        null
    } catch (e: IOException) {
        logError("Fahrt ${file.name} ist nicht lesbar", e)
        null
    }

    private fun readTrack(id: Long): List<TripPoint> {
        val file = trackFile(id)
        if (!file.exists()) return emptyList()
        return try {
            val text = GZIPInputStream(file.inputStream()).use { it.readBytes().decodeToString() }
            JSONObject(text).optJSONArray("points")?.let(TripJson::pointsFromJson).orEmpty()
        } catch (e: IOException) {
            logError("Route ${file.name} ist nicht lesbar", e)
            emptyList()
        } catch (e: JSONException) {
            logError("Route ${file.name} ist beschädigt", e)
            emptyList()
        }
    }

    private fun ensureReady() {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Ordner für Fahrten fehlt: $dir")
        if (migrated) return
        try {
            migrateLegacy()
            migrated = true
        } catch (e: IOException) {
            // Der alte Bestand bleibt unangetastet, beim nächsten Zugriff wird es erneut versucht.
            logError("Alte Fahrten konnten noch nicht übernommen werden", e)
        }
    }

    private fun migrateLegacy() {
        val raw = legacy?.getString(LEGACY_KEY) ?: return
        val (objects, damaged) = splitLegacy(raw)
        var complete = !damaged
        val usedIds = HashSet<Long>()
        for (o in objects) {
            val trip = try {
                TripJson.fromJson(o)
            } catch (e: JSONException) {
                logError("Alte Fahrt ist beschädigt", e)
                complete = false
                continue
            }
            var id = trip.id
            while (!usedIds.add(id)) id++
            // Schon übernommene Fahrten nicht überschreiben, falls ein früherer Versuch abgebrochen ist
            if (!metaFile(id).exists()) write(withStandstill(trip.copy(id = id)))
        }
        if (!complete) writeAtomically(File(dir, LEGACY_REMAINS), raw.toByteArray())
        legacy.remove(LEGACY_KEY)
    }

    /** Standzeit nachrechnen, aber nur wenn die Route vollständig ist (alt: höchstens 500 Punkte). */
    private fun withStandstill(trip: TripData): TripData {
        val end = trip.endTime ?: return trip
        if (trip.standingSec != null || trip.points.size < 2 || trip.pointCount > trip.points.size) return trip
        val tracker = StandstillTracker()
        trip.points.zipWithNext { a, b -> tracker.onSegment(b.time - a.time, haversineMeters(a.lat, a.lon, b.lat, b.lon)) }
        return trip.copy(standingSec = tracker.standingSecondsAt(end - trip.points.last().time), stopCount = tracker.stops)
    }

    /** Zerlegt den alten Eintrag in einzelne Fahrten. Ist das Ganze kaputt, werden die heilen Teile gerettet. */
    private fun splitLegacy(raw: String): Pair<List<JSONObject>, Boolean> {
        try {
            val array = JSONArray(raw)
            val objects = (0 until array.length()).mapNotNull { array.optJSONObject(it) }
            return objects to (objects.size != array.length())
        } catch (e: JSONException) {
            logError("Alter Fahrten-Eintrag ist beschädigt, rette einzelne Fahrten", e)
        }
        val objects = ArrayList<JSONObject>()
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        raw.forEachIndexed { i, c ->
            when {
                escaped -> escaped = false
                inString -> if (c == '\\') escaped = true else if (c == '"') inString = false
                c == '"' -> inString = true
                c == '{' -> if (depth++ == 0) start = i
                c == '}' -> if (depth > 0 && --depth == 0) {
                    try {
                        objects.add(JSONObject(raw.substring(start, i + 1)))
                    } catch (e: JSONException) {
                        logError("Eine alte Fahrt ist nicht mehr lesbar", e)
                    }
                }
            }
        }
        return objects to true
    }

    private fun writeAtomically(target: File, bytes: ByteArray) = AtomicWriter.write(target, bytes)

    private fun gzip(text: String): ByteArray = java.io.ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(text.toByteArray()) }
    }.toByteArray()

    private fun metaFiles(): List<File> = dir.listFiles { f -> f.name.endsWith(META_SUFFIX) }?.toList().orEmpty()
    private fun metaFile(id: Long) = File(dir, "$id$META_SUFFIX")
    private fun trackFile(id: Long) = File(dir, "$id.track.gz")

    companion object {
        const val LEGACY_KEY = "trips_json"
        const val LEGACY_REMAINS = "alte_fahrten_beschaedigt.bak"
        const val MAX_STORED_POINTS = 1000
        private const val META_SUFFIX = ".json"

        @Volatile
        private var instance: TripStorage? = null

        /** Eine gemeinsame Instanz, damit Dienst und Oberfläche sich nicht gegenseitig überschreiben. */
        fun get(context: Context): TripStorage = instance ?: synchronized(this) {
            instance ?: TripStorage(
                dir = File(context.applicationContext.filesDir, "trips"),
                legacy = PrefsStore(context.applicationContext.getSharedPreferences("trips", Context.MODE_PRIVATE)),
                logError = { message, error -> Log.e("TripStorage", message, error) }
            ).also { instance = it }
        }
    }
}

/** Schreibt erst in eine Nebendatei und benennt dann um. Bei einem Absturz bleibt die alte Datei heil. */
object AtomicWriter {
    @Throws(IOException::class)
    fun write(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            if (!temp.renameTo(target)) throw IOException("Umbenennen fehlgeschlagen: ${target.name}")
        } catch (e: IOException) {
            temp.delete()
            throw e
        }
    }
}
