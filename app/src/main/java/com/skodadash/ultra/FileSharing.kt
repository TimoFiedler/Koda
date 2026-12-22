package com.skodadash.ultra

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/** Schreibt eine Datei in den Export-Ordner und öffnet den Teilen-Dialog. */
object FileSharing {
    /** @return false, wenn es nicht geklappt hat */
    fun share(context: Context, fileName: String, mimeType: String, content: String, title: String): Boolean = try {
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val file = File(dir, fileName).apply { writeText(content) }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, title))
        true
    } catch (e: IOException) {
        Log.e("FileSharing", "Datei nicht geschrieben", e)
        false
    } catch (e: ActivityNotFoundException) {
        Log.w("FileSharing", "Keine App zum Teilen", e)
        false
    }
}
