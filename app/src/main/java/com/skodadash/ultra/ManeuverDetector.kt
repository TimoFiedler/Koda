package com.skodadash.ultra

import kotlin.math.PI
import kotlin.math.abs

/**
 * Erkennt Bremsen, Gas geben und Kurven aus Tempo und Fahrtrichtung des GPS. Damit ist egal, wie das Handy
 * in der Halterung steckt. Der Beschleunigungssensor allein weiß nicht, wo vorne ist.
 *
 * Ein Manöver zählt einmal, mit seinem Höchstwert.
 */
class ManeuverDetector {
    data class Maneuver(val type: String, val value: Double, val at: GpsSample)

    /** Beschleunigung längs, positiv = Gas. */
    var longitudinal = 0.0
        private set

    /** Querbeschleunigung, positiv = Rechtskurve. */
    var lateral = 0.0
        private set
    var maxAccel = 0.0
    var maxBrake = 0.0

    private var last: GpsSample? = null
    private val accel = Phase(1.8, "ACCEL", "HARD_ACCEL", 3.5)
    private val brake = Phase(1.8, "BRAKE", "HARD_BRAKE", 3.5)
    private val left = Phase(1.8, "CORNER", "SHARP_CORNER", 3.2)
    private val right = Phase(1.8, "CORNER", "SHARP_CORNER", 3.2)

    fun update(sample: GpsSample): List<Maneuver> {
        val previous = last
        last = sample
        val speed = sample.speedMs
        val previousSpeed = previous?.speedMs
        val dt = if (previous == null) 0.0 else (sample.time - previous.time) / 1000.0
        if (previous == null || speed == null || previousSpeed == null || dt < 0.2 || dt > 3.0) {
            longitudinal = 0.0
            lateral = 0.0
            return finish()
        }

        val rawLongitudinal = (speed - previousSpeed) / dt
        // Mehr schafft kein Straßenauto, das ist ein Messfehler
        if (abs(rawLongitudinal) > 13) return emptyList()
        longitudinal = smooth(longitudinal, rawLongitudinal)
        lateral = smooth(lateral, lateralOf(previous, sample, (speed + previousSpeed) / 2, dt))

        if (longitudinal > ACCEL_LIMIT) maxAccel = maxOf(maxAccel, longitudinal)
        if (longitudinal < -ACCEL_LIMIT) maxBrake = maxOf(maxBrake, -longitudinal)

        return listOfNotNull(
            accel.update(longitudinal, sample),
            brake.update(-longitudinal, sample),
            right.update(lateral, sample),
            left.update(-lateral, sample)?.let { it.copy(value = -it.value) }
        )
    }

    /** Schließt laufende Manöver ab, am Fahrtende oder bei einer GPS-Lücke. */
    fun finish(): List<Maneuver> =
        listOfNotNull(accel.close(), brake.close(), right.close(), left.close()?.let { it.copy(value = -it.value) })

    private fun lateralOf(from: GpsSample, to: GpsSample, speed: Double, dt: Double): Double {
        // Unter 15 km/h ist die Richtung des GPS zu ungenau
        if (speed < 4 || from.bearingDeg == null || to.bearingDeg == null) return 0.0
        var turn = (to.bearingDeg - from.bearingDeg) % 360
        if (turn > 180) turn -= 360
        if (turn < -180) turn += 360
        val value = speed * turn * PI / 180 / dt
        return if (abs(value) > 13) 0.0 else value
    }

    private fun smooth(old: Double, new: Double) = 0.35 * old + 0.65 * new

    private class Phase(private val start: Double, private val normal: String, private val hard: String, private val hardFrom: Double) {
        private var peak = 0.0
        private var at: GpsSample? = null

        fun update(value: Double, sample: GpsSample): Maneuver? {
            if (value >= start && value > peak) {
                peak = value
                at = sample
            }
            return if (value < start * 0.6) close() else null
        }

        fun close(): Maneuver? {
            val result = at?.let { Maneuver(if (peak >= hardFrom) hard else normal, peak, it) }
            peak = 0.0
            at = null
            return result
        }
    }

    companion object {
        const val ACCEL_LIMIT = 1.8
    }
}
