package com.skodadash.ultra

import kotlin.math.pow

/**
 * Höhe aus Luftdruck und GPS. Der Luftdruck zeigt Änderungen auf unter einen Meter genau, kennt aber die
 * absolute Höhe nicht. Die kommt langsam gemittelt vom GPS. Ohne Drucksensor bleibt das GPS allein.
 */
class AltitudeEstimator {
    private var pressureAltitude: Double? = null
    private var offset = 0.0
    private var offsetCount = 0
    private var gpsAltitude: Double? = null

    /** Strecke und Höhe der letzten Meter für die Steigung. */
    private val profile = ArrayDeque<Pair<Double, Double>>()

    val altitude: Double?
        get() = pressureAltitude?.takeIf { offsetCount > 0 }?.plus(offset) ?: gpsAltitude

    /** Steigung in Prozent, null ohne Drucksensor oder kurz nach dem Start. */
    var slopePercent: Double? = null
        private set

    fun onPressure(hPa: Float) {
        if (hPa !in 300f..1100f) return
        val raw = 44_330.0 * (1 - (hPa / 1013.25).pow(1 / 5.255))
        pressureAltitude = pressureAltitude?.let { it + (raw - it) * 0.08 } ?: raw
    }

    fun onGps(altitude: Double?, totalMeters: Double) {
        if (altitude != null) {
            gpsAltitude = gpsAltitude?.let { it + (altitude - it) * 0.2 } ?: altitude
            pressureAltitude?.let { pressure ->
                offsetCount++
                offset += (altitude - pressure - offset) / minOf(offsetCount, 200)
            }
        }
        val pressure = pressureAltitude ?: return
        profile.addLast(totalMeters to pressure)
        while (profile.size > 2 && totalMeters - profile[1].first >= SLOPE_BASE_M) profile.removeFirst()
        val (meters, height) = profile.first()
        val run = totalMeters - meters
        slopePercent = if (run < SLOPE_BASE_M) slopePercent else ((pressure - height) / run * 100).coerceIn(-30.0, 30.0)
    }

    private companion object {
        const val SLOPE_BASE_M = 80.0
    }
}
