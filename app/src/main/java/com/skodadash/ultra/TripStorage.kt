package com.skodadash.ultra

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** [unreadable] zählt Dateien, die nicht gelesen werden konnten. Sie bleiben auf dem Gerät liegen. */
data class TripLoadResult(val trips: List<TripData>, val unreadable: Int)

/** Ergebnis beim Einlesen einer Sicherung. */
data class ImportResult(val added: Int, val alreadyThere: Int, val invalid: Int)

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

    /** Fahrten, bei denen das Nachrechnen schon versucht wurde. */
    private val upgraded = HashSet<Long>()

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
            readMeta(file).also { if (it == null) unreadable++ }?.let(::withPreview)
        }
        // Fehlmessungen aus älteren Versionen nicht zeigen. Die Dateien bleiben liegen.
        return TripLoadResult(trips.filter(TripQuality::isReal).sortedBy { it.startTime }, unreadable)
    }

    fun getTrips(): List<TripData> = loadAll().trips

    /** Eine Fahrt mit Route. */
    @Synchronized
    fun getTripById(id: Long): TripData? {
        ensureReady()
        val file = metaFile(id)
        if (!file.exists()) return null
        return readMeta(file)?.let(::withPreview)?.copy(points = readTrack(id))
    }

    /** Ändert Kopfdaten wie Name, Notiz oder Kategorie. Die Route bleibt unberührt. */
    @Synchronized
    fun update(id: Long, change: (TripData) -> TripData): Boolean {
        ensureReady()
        val trip = metaFile(id).takeIf { it.exists() }?.let(::readMeta) ?: return false
        writeMeta(change(trip).copy(id = id))
        return true
    }

    /** Ältere Fahrten haben noch keine Vorschau oder Tempostufen. Beides wird einmal berechnet und gemerkt. */
    private fun withPreview(trip: TripData): TripData {
        if (trip.preview.isNotEmpty() && trip.speedBands.isNotEmpty() || !trackFile(trip.id).exists()) return trip
        if (trip.id in upgraded) return trip
        upgraded.add(trip.id)
        val points = readTrack(trip.id)
        val updated = trip.copy(preview = previewOf(points), speedBands = trip.speedBands.ifEmpty { SpeedColor.bandsOf(points) })
        if (updated.preview.isEmpty()) return trip
        try {
            writeMeta(updated)
        } catch (e: IOException) {
            logError("Vorschau konnte nicht gespeichert werden", e)
        }
        return updated
    }

    private fun previewOf(points: List<TripPoint>) =
        TrackThinner.thin(points, PREVIEW_POINTS).map { GeoPosition(it.lat, it.lon) }

    private fun writeMeta(trip: TripData) =
        AtomicWriter.write(metaFile(trip.id), TripJson.metaToJson(trip).toString().toByteArray())

    /** Schreibt alle Fahrten als ZIP. Zugangsdaten sind nicht enthalten. */
    @Synchronized
    fun exportTo(out: OutputStream): Int {
        ensureReady()
        val files = metaFiles().filter { BACKUP_NAME.matches(it.name) }
        ZipOutputStream(out).use { zip ->
            for (meta in files) {
                val track = trackFile(meta.name.removeSuffix(META_SUFFIX).toLong())
                for (file in listOf(meta, track).filter { it.exists() }) {
                    zip.putNextEntry(ZipEntry(file.name))
                    file.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
            }
        }
        return files.size
    }

    /** Liest eine Sicherung ein. Vorhandene Fahrten bleiben, wie sie sind. */
    @Synchronized
    fun importFrom(input: InputStream): ImportResult {
        ensureReady()
        var invalid = 0
        val trips = LinkedHashMap<Long, TripData>()
        val tracks = HashMap<Long, List<TripPoint>>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = BACKUP_NAME.matchEntire(entry.name)
                if (name == null) {
                    invalid++
                    continue
                }
                try {
                    val id = name.groupValues[1].toLong()
                    val bytes = readLimited(zip)
                    if (entry.name.endsWith(META_SUFFIX)) trips[id] = TripJson.fromJson(JSONObject(bytes.decodeToString())).copy(id = id)
                    else tracks[id] = trackFrom(bytes.inputStream())
                } catch (e: JSONException) {
                    logError("Eintrag ${entry.name} in der Sicherung ist beschädigt", e)
                    invalid++
                } catch (e: NumberFormatException) {
                    invalid++
                }
            }
        }
        var added = 0
        for ((id, trip) in trips) {
            if (metaFile(id).exists()) continue
            write(trip.copy(points = tracks[id].orEmpty()))
            added++
        }
        return ImportResult(added, trips.size - added, invalid)
    }

    /** Schutz vor manipulierten Dateien, die beim Entpacken riesig werden. */
    private fun readLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return out.toByteArray()
            out.write(buffer, 0, count)
            if (out.size() > MAX_ENTRY_BYTES) throw IOException("Eintrag in der Sicherung ist zu groß")
        }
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
        val points = TrackThinner.thin(trip.points, MAX_STORED_POINTS)
        // Erst die Route, dann die Kopfdaten: Eine sichtbare Fahrt hat damit immer ihre Route.
        if (points.isNotEmpty()) {
            AtomicWriter.write(trackFile(trip.id), gzip(JSONObject().put("points", TripJson.pointsToJson(points)).toString()))
        }
        writeMeta(if (points.isEmpty()) trip else trip.copy(preview = previewOf(points), speedBands = trip.speedBands.ifEmpty { SpeedColor.bandsOf(points) }))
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
            file.inputStream().use(::trackFrom)
        } catch (e: IOException) {
            logError("Route ${file.name} ist nicht lesbar", e)
            emptyList()
        } catch (e: JSONException) {
            logError("Route ${file.name} ist beschädigt", e)
            emptyList()
        }
    }

    private fun trackFrom(input: InputStream): List<TripPoint> {
        val text = readLimited(GZIPInputStream(input)).decodeToString()
        return JSONObject(text).optJSONArray("points")?.let(TripJson::pointsFromJson).orEmpty()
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
        if (!complete) AtomicWriter.write(File(dir, LEGACY_REMAINS), raw.toByteArray())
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

    private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { out ->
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
        private const val PREVIEW_POINTS = 60
        private const val MAX_ENTRY_BYTES = 20 * 1024 * 1024

        /** Nur solche Namen werden aus einer Sicherung gelesen, keine Pfade. */
        private val BACKUP_NAME = Regex("(-?\\d{1,18})\\.(json|track\\.gz)")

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
