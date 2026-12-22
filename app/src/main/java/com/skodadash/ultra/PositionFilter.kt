package com.skodadash.ultra

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/**
 * Glättet GPS-Positionen mit einem Kalman-Filter (Modell: gleichbleibende Geschwindigkeit).
 *
 * Jede Messung zählt so viel, wie das GPS ihr selbst zutraut. Tempo und Richtung misst das GPS über den
 * Doppler-Effekt viel genauer als den Ort, deshalb führen sie die Linie. Einzelne Ausreißer passen nicht
 * zur bisherigen Bewegung und werden verworfen.
 */
class PositionFilter {
    data class Fix(val lat: Double, val lon: Double)

    private var lat = 0.0
    private var lon = 0.0
    private var velocityEast = 0.0
    private var velocityNorth = 0.0

    // Unsicherheit je Achse (für Ost und Nord gleich): Ort, Kopplung, Geschwindigkeit
    private var p00 = 0.0
    private var p01 = 0.0
    private var p11 = 0.0
    private var lastTime = 0L
    private var started = false
    private var rejected = 0

    /** @return geglättete Position oder null, wenn die Messung ein Ausreißer war */
    fun update(sample: GpsSample): Fix? {
        val sigma = max(sample.accuracy / SIGMA_PER_ACCURACY, MIN_SIGMA_M)
        val dt = (sample.time - lastTime) / 1000.0
        if (!started || dt > MAX_GAP_S || dt < 0) return restart(sample, sigma)
        if (dt == 0.0) return null

        predict(dt)
        val east = (sample.lon - lon) * metersPerDegreeLon()
        val north = (sample.lat - lat) * METERS_PER_DEGREE
        val variance = sigma * sigma

        val limit = GATE * GATE * (p00 + variance)
        if (east * east + north * north > limit) {
            // Mehrmals hintereinander heißt: Nicht die Messung liegt falsch, sondern der Filter
            if (++rejected >= MAX_REJECTED) return restart(sample, sigma)
            lastTime = sample.time
            return null
        }
        rejected = 0

        val speed = sample.speedMs
        if (speed != null && speed < STANDING_MS) {
            // Im Stand wandert die GPS-Position umher. Der Ort bleibt stehen, bis das Auto wieder rollt.
            if (hypot(east, north) < max(sample.accuracy.toDouble(), HOLD_RADIUS_M)) {
                velocityEast = 0.0
                velocityNorth = 0.0
                p11 = 0.1
                p01 = 0.0
                p00 = max(p00, 1.0)
                lastTime = sample.time
                return Fix(lat, lon)
            }
        }

        correctPosition(east, north, variance)
        if (speed != null && sample.bearingDeg != null && speed > 1.5) {
            val heading = sample.bearingDeg * PI / 180
            val speedSigma = max(sample.speedAccuracyMs ?: 0.5, 0.3)
            correctVelocity(speed * sin(heading), speed * cos(heading), speedSigma * speedSigma)
        }
        lastTime = sample.time
        return Fix(lat, lon)
    }

    private fun restart(sample: GpsSample, sigma: Double): Fix {
        lat = sample.lat
        lon = sample.lon
        val speed = sample.speedMs ?: 0.0
        val heading = (sample.bearingDeg ?: 0.0) * PI / 180
        velocityEast = if (sample.bearingDeg != null) speed * sin(heading) else 0.0
        velocityNorth = if (sample.bearingDeg != null) speed * cos(heading) else 0.0
        p00 = sigma * sigma
        p01 = 0.0
        p11 = if (sample.bearingDeg != null) 4.0 else 400.0
        lastTime = sample.time
        started = true
        rejected = 0
        return Fix(lat, lon)
    }

    private fun predict(dt: Double) {
        move(velocityEast * dt, velocityNorth * dt)
        val q = ACCELERATION_NOISE * ACCELERATION_NOISE
        p00 += dt * (2 * p01 + dt * p11) + q * dt * dt * dt * dt / 4
        p01 += dt * p11 + q * dt * dt * dt / 2
        p11 += q * dt * dt
    }

    private fun correctPosition(east: Double, north: Double, variance: Double) {
        val s = p00 + variance
        val gainPosition = p00 / s
        val gainVelocity = p01 / s
        move(gainPosition * east, gainPosition * north)
        velocityEast += gainVelocity * east
        velocityNorth += gainVelocity * north
        p11 -= gainVelocity * p01
        p01 -= gainPosition * p01
        p00 -= gainPosition * p00
    }

    private fun correctVelocity(east: Double, north: Double, variance: Double) {
        val s = p11 + variance
        val gainPosition = p01 / s
        val gainVelocity = p11 / s
        val errorEast = east - velocityEast
        val errorNorth = north - velocityNorth
        move(gainPosition * errorEast, gainPosition * errorNorth)
        velocityEast += gainVelocity * errorEast
        velocityNorth += gainVelocity * errorNorth
        p00 -= gainPosition * p01
        p01 -= gainPosition * p11
        p11 -= gainVelocity * p11
    }

    private fun move(east: Double, north: Double) {
        lon += east / metersPerDegreeLon()
        lat += north / METERS_PER_DEGREE
    }

    private fun metersPerDegreeLon() = METERS_PER_DEGREE * cos(lat * PI / 180).coerceAtLeast(0.01)

    companion object {
        const val STANDING_MS = 0.6
        private const val METERS_PER_DEGREE = 111_195.0

        /** Android meint mit "accuracy" den Radius, in dem 68 % der Messungen liegen. */
        private const val SIGMA_PER_ACCURACY = 1.515
        private const val MIN_SIGMA_M = 1.5
        private const val ACCELERATION_NOISE = 2.0
        private const val GATE = 4.0
        private const val MAX_REJECTED = 3
        private const val MAX_GAP_S = 10.0
        private const val HOLD_RADIUS_M = 15.0
    }
}
