package com.skodadash.ultra

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Erzeugt GPX 1.1 als Text. Reihenfolge und Zahlenformat folgen dem Schema, sonst lehnen strenge Programme die Datei ab. */
object GpxWriter {

    fun write(trip: TripData): String = buildString {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        fun time(millis: Long) = iso.format(Date(millis))
        val name = trip.customName.ifEmpty { "Fahrt " + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(trip.startTime)) }

        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"SkodaDash Vollversion\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v2\">\n")
        append("  <metadata><name>${escape("Fahrt ${trip.id} - ${trip.getDrivingStyle()}")}</name>")
        append("<desc>Score ${trip.score} - ${String.format(Locale.GERMANY, "%.1f km", trip.distanceMeters / 1000)}</desc></metadata>\n")
        // Wegpunkte stehen im Schema vor dem Track
        for (e in trip.events) {
            append("  <wpt lat=\"${decimal(e.lat, 7)}\" lon=\"${decimal(e.lon, 7)}\"><time>${time(e.time)}</time>")
            append("<name>${escape("${e.type} ${decimal(e.value, 1)}")}</name><desc>${escape("${e.type} at ${e.speedKmh.toInt()} km/h")}</desc></wpt>\n")
        }
        append("  <trk><name>${escape(name)}</name>\n    <trkseg>\n")
        for (p in trip.points) {
            append("      <trkpt lat=\"${decimal(p.lat, 7)}\" lon=\"${decimal(p.lon, 7)}\">")
            // 0 heißt: GPS lieferte keine Höhe
            if (p.altitude != 0.0) append("<ele>${decimal(p.altitude, 1)}</ele>")
            append("<time>${time(p.time)}</time>")
            append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>${decimal(p.speedKmh / 3.6, 2)}</gpxtpx:speed></gpxtpx:TrackPointExtension></extensions></trkpt>\n")
        }
        append("    </trkseg>\n  </trk>\n</gpx>\n")
    }

    /** Immer mit Punkt und ohne Exponent. 0.00001.toString() wäre "1.0E-5", das erlaubt XML hier nicht. */
    private fun decimal(value: Double, digits: Int) = String.format(Locale.US, "%.${digits}f", value)

    private fun escape(text: String) = text
        .filter { it >= ' ' || it == '\n' || it == '\t' }
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
