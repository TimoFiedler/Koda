package com.skodadash.ultra

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object GpxExporter {

    fun exportTrip(context: Context, trip: TripData): File? = try {
        val dir = File(context.cacheDir, "gpx").apply { mkdirs() }
        val date = SimpleDateFormat("yyyyMMdd_HHmm", Locale.GERMANY).format(Date(trip.startTime))
        File(dir, "trip_${trip.id}_$date.gpx").apply { writeText(GpxWriter.write(trip)) }
    } catch (e: IOException) {
        Log.e("GpxExporter", "GPX nicht geschrieben", e)
        null
    }

    /** @return false, wenn keine App die Datei annehmen kann */
    fun shareGpx(context: Context, file: File): Boolean {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/gpx+xml"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(Intent.createChooser(intent, "GPX teilen"))
            true
        } catch (e: ActivityNotFoundException) {
            Log.w("GpxExporter", "Keine App zum Teilen", e)
            false
        }
    }
}
