package com.skodadash.ultra

import org.json.JSONObject

/**
 * Zahl oder null. JSONObject.optDouble liefert für fehlende, leere und nicht lesbare Werte NaN,
 * und NaN.toInt() ist 0. Dadurch wurden unbekannte Werte als "0" angezeigt.
 */
fun JSONObject.doubleOrNull(key: String): Double? {
    val number = when (val raw = opt(key)) {
        is Number -> raw.toDouble()
        is String -> raw.trim().toDoubleOrNull()
        else -> null
    }
    return number?.takeIf { it.isFinite() }
}

/** Text oder null. optString macht aus JSON-null den Text "null". */
fun JSONObject.textOrNull(key: String): String? = (opt(key) as? String)?.trim()?.ifEmpty { null }
