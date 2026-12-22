package com.skodadash.ultra

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Erkennt Bremsen, Beschleunigen und Kurven aus Beschleunigungssensor, Gyroskop und GPS zusammen.
 *
 * Der Beschleunigungssensor ist schnell, weiß aber nicht, wo vorne ist. Das GPS kennt das Tempo, meldet sich
 * aber nur einmal pro Sekunde. Deshalb lernt die Klasse während der Fahrt aus beiden, in welche Richtung des
 * Handys das Auto fährt, egal wie es in der Halterung steckt. Bis dahin genügt das GPS allein.
 *
 * Jedes Manöver muss zum gemessenen Tempo passen. Wer nur das Handy in die Hand nimmt, bremst nicht.
 */
class MotionFusion {
    data class Maneuver(val type: String, val value: Double, val at: GpsSample)

    /** Beschleunigung in Fahrtrichtung in m/s², positiv = Gas. */
    var longitudinal = 0.0
        private set

    /** Querbeschleunigung in m/s², positiv = Rechtskurve. */
    var lateral = 0.0
        private set

    /** true, sobald die Lage des Handys im Auto gelernt ist. */
    var calibrated = false
        private set

    val gForce: Double get() = hypot(longitudinal, lateral) / GRAVITY

    // Lage des Handys
    private var up: Vector? = null
    private var calibrationUp: Vector? = null
    private var forwardSum = Vector.ZERO
    private var gpsEnergy = 0.0
    private var sensorEnergy = 0.0
    private var bias = 0.0

    // Beschleunigung zwischen zwei GPS-Messungen
    private var horizontal = Vector.ZERO
    private var intervalSum = Vector.ZERO
    private var intervalCount = 0
    private var lastLinearAt = 0L
    private var lastGyroAt = 0L
    private var hasGyro = false

    private val fixes = ArrayDeque<GpsSample>()
    private var gpsLongitudinal = 0.0
    private var gpsLateral = 0.0

    private val sensorAccel = Phase(Kind.ACCEL, start = 1.2, end = 0.7)
    private val sensorBrake = Phase(Kind.BRAKE, start = 1.2, end = 0.7)
    private val gpsAccel = Phase(Kind.ACCEL, start = 1.0, end = 0.5)
    private val gpsBrake = Phase(Kind.BRAKE, start = 1.0, end = 0.5)
    private val left = Phase(Kind.LEFT, start = 1.6, end = 0.9)
    private val right = Phase(Kind.RIGHT, start = 1.6, end = 0.9)

    private val phases = listOf(sensorAccel, sensorBrake, gpsAccel, gpsBrake, left, right)

    /** Beendete Abschnitte, die noch auf die Bestätigung durch das GPS warten. */
    private val candidates = ArrayList<Span>()

    /** Bestätigte Manöver, die noch mit einem direkt folgenden verschmelzen können. */
    private val confirmed = ArrayList<Span>()

    /** Schwerkraft-Sensor, zeigt im Koordinatensystem des Handys nach oben. */
    fun onGravity(x: Float, y: Float, z: Float) {
        val direction = Vector(x.toDouble(), y.toDouble(), z.toDouble()).normalized() ?: return
        up = direction
        // Handy umgesteckt: Die gelernte Fahrtrichtung gilt nicht mehr
        calibrationUp?.let { if (it dot direction < cos(MAX_TILT_DEG * PI / 180)) resetCalibration() }
    }

    fun onLinearAcceleration(x: Float, y: Float, z: Float, time: Long) {
        val up = up ?: return
        val raw = Vector(x.toDouble(), y.toDouble(), z.toDouble())
        // Nur die Fahrbahnebene zählt, Schlaglöcher gehen nach oben und unten
        val flat = raw - up * (raw dot up)
        intervalSum += flat
        intervalCount++
        val dt = ((time - lastLinearAt) / 1000.0).coerceIn(0.0, 0.5)
        lastLinearAt = time
        val share = 1 - exp(-dt / SENSOR_SMOOTHING_S)
        horizontal += (flat - horizontal) * share

        val forward = if (calibrated) forwardSum.normalized() else null
        if (forward == null) return
        longitudinal = (horizontal dot forward) - bias
        sensorBrake.update(-longitudinal, time)?.let(candidates::add)
        sensorAccel.update(longitudinal, time)?.let(candidates::add)
    }

    /** Drehrate in rad/s. Zusammen mit dem Tempo ergibt sie die Querbeschleunigung, ganz ohne Kalibrierung. */
    fun onGyroscope(x: Float, y: Float, z: Float, time: Long) {
        val up = up ?: return
        val speed = speedNow(time) ?: return
        hasGyro = true
        val dt = ((time - lastGyroAt) / 1000.0).coerceIn(0.0, 0.5)
        lastGyroAt = time
        // Gegen den Uhrzeigersinn ist positiv und heißt links
        val turnRate = -(Vector(x.toDouble(), y.toDouble(), z.toDouble()) dot up)
        val value = if (speed < MIN_CURVE_SPEED_MS) 0.0 else turnRate * speed
        lateral += (value - lateral) * (1 - exp(-dt / SENSOR_SMOOTHING_S))
        curve(lateral, turnRate * dt * 180 / PI, time)
    }

    /** Verarbeitet eine GPS-Messung und liefert die Manöver, die damit abgeschlossen sind. */
    fun onGps(sample: GpsSample): List<Maneuver> {
        val previous = fixes.lastOrNull()
        val speed = sample.speedMs
        val previousSpeed = previous?.speedMs
        val dt = if (previous == null) 0.0 else (sample.time - previous.time) / 1000.0
        if (previous == null || speed == null || previousSpeed == null || dt < 0.2 || dt > 3.0) {
            // Lücke: Offene Abschnitte lassen sich nicht mehr bestätigen
            val done = finish()
            fixes.clear()
            if (speed != null) fixes.addLast(sample)
            gpsLongitudinal = 0.0
            gpsLateral = 0.0
            clearInterval()
            return done
        }
        fixes.addLast(sample)
        while (sample.time - fixes.first().time > HISTORY_MS) fixes.removeFirst()

        val change = (speed - previousSpeed) / dt
        // Mehr schafft kein Straßenauto, das ist ein Messfehler
        if (abs(change) <= MAX_PLAUSIBLE) {
            learnForward(change, max(speed, previousSpeed))
            gpsLongitudinal = 0.4 * gpsLongitudinal + 0.6 * change
            // Das GPS-Tempo ändert sich zwischen den Messungen, der Abschnitt begann also bei der vorigen
            gpsBrake.update(-gpsLongitudinal, sample.time, previous.time)?.let(candidates::add)
            gpsAccel.update(gpsLongitudinal, sample.time, previous.time)?.let(candidates::add)
            if (!calibrated || sample.time - lastLinearAt > SENSOR_TIMEOUT_MS) longitudinal = gpsLongitudinal
        }
        if (!hasGyro || sample.time - lastGyroAt > SENSOR_TIMEOUT_MS) curveFromGps(previous, sample, (speed + previousSpeed) / 2, dt)
        clearInterval()
        return settle(sample.time, force = false)
    }

    /** Schließt alles Offene ab, am Fahrtende oder bei einer GPS-Lücke. */
    fun finish(): List<Maneuver> {
        val now = fixes.lastOrNull()?.time ?: return emptyList()
        phases.forEach { phase -> phase.close(now)?.let(candidates::add) }
        return settle(now, force = true)
    }

    private fun curveFromGps(from: GpsSample, to: GpsSample, speed: Double, dt: Double) {
        // Bei langsamer Fahrt ist die Richtung des GPS zu ungenau
        val turn = if (speed < 4 || from.bearingDeg == null || to.bearingDeg == null) 0.0 else turnBetween(from.bearingDeg, to.bearingDeg)
        val value = speed * turn * PI / 180 / dt
        gpsLateral = 0.35 * gpsLateral + 0.65 * (if (abs(value) > MAX_PLAUSIBLE) 0.0 else value)
        lateral = gpsLateral
        curve(gpsLateral, turn, to.time)
    }

    private fun curve(value: Double, turnDeg: Double, time: Long) {
        right.update(value, time, turn = turnDeg)?.let(candidates::add)
        left.update(-value, time, turn = -turnDeg)?.let(candidates::add)
    }

    /** Vergleicht, was GPS und Sensor im selben Zeitraum gemessen haben, und lernt daraus die Fahrtrichtung. */
    private fun learnForward(change: Double, speed: Double) {
        if (intervalCount < 5 || speed < 1.0) return
        val mean = intervalSum * (1.0 / intervalCount)
        if (calibrated) {
            val forward = forwardSum.normalized()
            // Dauerhafte Abweichung des Sensors langsam herausrechnen
            if (forward != null) bias += ((mean dot forward) - bias - change).coerceIn(-1.0, 1.0) * 0.03
        }
        if (abs(change) < 0.5) return
        forwardSum = forwardSum * FORGET + mean * change
        gpsEnergy = gpsEnergy * FORGET + change * change
        sensorEnergy = sensorEnergy * FORGET + (mean dot mean)
        val agreement = forwardSum.length / sqrt(gpsEnergy * sensorEnergy).coerceAtLeast(1e-9)
        val before = calibrated
        calibrated = gpsEnergy > MIN_ENERGY && agreement > if (before) 0.35 else 0.6
        if (calibrated && !before) calibrationUp = up
    }

    private fun resetCalibration() {
        calibrated = false
        calibrationUp = null
        forwardSum = Vector.ZERO
        gpsEnergy = 0.0
        sensorEnergy = 0.0
        bias = 0.0
        sensorAccel.cancel()
        sensorBrake.cancel()
    }

    /** Tempo jetzt: letzte GPS-Messung plus die Beschleunigung seitdem. */
    private fun speedNow(time: Long): Double? {
        val fix = fixes.lastOrNull() ?: return null
        val seconds = ((time - fix.time) / 1000.0).coerceIn(0.0, 1.5)
        return ((fix.speedMs ?: return null) + longitudinal * seconds).coerceAtLeast(0.0)
    }

    private fun settle(now: Long, force: Boolean): List<Maneuver> {
        val waiting = candidates.iterator()
        while (waiting.hasNext()) {
            val span = waiting.next()
            // Das GPS hinkt etwas hinterher, deshalb eine Messung nach dem Ende abwarten
            if (!force && now < span.end + GPS_DELAY_MS) continue
            waiting.remove()
            if (isReal(span)) merge(span)
        }
        // Meldet die andere Quelle dasselbe Manöver noch, warten: Sonst zählt es doppelt
        val pending = phases.filter { it.isOpen }.map { it.kind } + candidates.map { it.kind }
        val done = confirmed.filter { force || it.kind !in pending && now > it.end + MERGE_GAP_MS + GPS_DELAY_MS }
        confirmed.removeAll(done.toSet())
        return done.sortedBy { it.start }.map(::toManeuver)
    }

    private fun isReal(span: Span): Boolean = when (span.kind) {
        Kind.BRAKE, Kind.ACCEL -> {
            val before = speedAt(span.start - 300)
            val after = speedAt(span.end + GPS_DELAY_MS)
            val change = if (before == null || after == null) 0.0 else after - before
            if (span.kind == Kind.BRAKE) -change >= MIN_SPEED_CHANGE_MS else change >= MIN_SPEED_CHANGE_MS
        }
        Kind.LEFT, Kind.RIGHT -> span.turnDeg >= MIN_TURN_DEG
    }

    /** GPS und Sensor melden dasselbe Manöver, und beim Bremsen lässt man auch mal kurz locker. */
    private fun merge(span: Span) {
        val same = confirmed.find { it.kind == span.kind && span.start <= it.end + MERGE_GAP_MS && span.end >= it.start - MERGE_GAP_MS }
        if (same == null) {
            confirmed.add(span)
            return
        }
        confirmed.remove(same)
        val stronger = if (span.peak > same.peak) span else same
        confirmed.add(same.copy(start = minOf(same.start, span.start), end = maxOf(same.end, span.end), peak = stronger.peak, peakAt = stronger.peakAt))
    }

    private fun toManeuver(span: Span): Maneuver {
        val at = fixes.minByOrNull { abs(it.time - span.peakAt) }!!
        val hard = span.peak >= span.kind.hardFrom
        val value = if (span.kind == Kind.LEFT) -span.peak else span.peak
        return Maneuver(if (hard) span.kind.hard else span.kind.normal, value, at)
    }

    private fun speedAt(time: Long): Double? {
        val after = fixes.indexOfFirst { it.time >= time }
        if (after < 0) return fixes.lastOrNull()?.speedMs
        if (after == 0) return fixes.first().speedMs
        val a = fixes[after - 1]
        val b = fixes[after]
        val share = (time - a.time).toDouble() / (b.time - a.time)
        return a.speedMs!! + (b.speedMs!! - a.speedMs) * share
    }

    private fun clearInterval() {
        intervalSum = Vector.ZERO
        intervalCount = 0
    }

    private fun turnBetween(from: Double, to: Double): Double {
        val turn = (to - from) % 360
        return if (turn > 180) turn - 360 else if (turn < -180) turn + 360 else turn
    }

    private enum class Kind(val normal: String, val hard: String, val hardFrom: Double) {
        BRAKE("BRAKE", "HARD_BRAKE", 3.2),
        ACCEL("ACCEL", "HARD_ACCEL", 2.8),
        LEFT("CORNER", "SHARP_CORNER", 3.5),
        RIGHT("CORNER", "SHARP_CORNER", 3.5)
    }

    private data class Span(val kind: Kind, val start: Long, val end: Long, val peak: Double, val peakAt: Long, val turnDeg: Double)

    /** Abschnitt über der Startschwelle, bis der Wert unter die Endschwelle fällt. */
    private class Phase(val kind: Kind, private val start: Double, private val end: Double) {
        private var since = 0L
        private var peak = 0.0
        private var peakAt = 0L
        private var turned = 0.0
        val isOpen get() = since != 0L

        fun update(value: Double, time: Long, beganAt: Long = time, turn: Double = 0.0): Span? {
            if (since == 0L) {
                if (value < start) return null
                since = beganAt
                turned = 0.0
            }
            turned += turn
            if (value > peak) {
                peak = value
                peakAt = time
            }
            return if (value < end) close(time) else null
        }

        fun close(time: Long): Span? {
            val span = if (since == 0L) null else Span(kind, since, time, peak, peakAt, turned)
            cancel()
            return span
        }

        fun cancel() {
            since = 0
            peak = 0.0
        }
    }

    private data class Vector(val x: Double, val y: Double, val z: Double) {
        operator fun plus(o: Vector) = Vector(x + o.x, y + o.y, z + o.z)
        operator fun minus(o: Vector) = Vector(x - o.x, y - o.y, z - o.z)
        operator fun times(f: Double) = Vector(x * f, y * f, z * f)
        infix fun dot(o: Vector) = x * o.x + y * o.y + z * o.z
        val length get() = sqrt(this dot this)
        fun normalized(): Vector? = length.let { if (it < 1e-6) null else this * (1 / it) }

        companion object {
            val ZERO = Vector(0.0, 0.0, 0.0)
        }
    }

    private companion object {
        const val GRAVITY = 9.81
        const val SENSOR_SMOOTHING_S = 0.3
        const val SENSOR_TIMEOUT_MS = 1_500L
        const val MAX_TILT_DEG = 25.0
        const val MAX_PLAUSIBLE = 13.0
        const val FORGET = 0.985

        /** Reicht nach etwa drei bis vier normalen Brems- oder Anfahrvorgängen. */
        const val MIN_ENERGY = 12.0
        const val HISTORY_MS = 60_000L
        const val GPS_DELAY_MS = 700L
        const val MERGE_GAP_MS = 1_500L

        /** 7 km/h, darunter ist es Mitschwimmen im Verkehr. */
        const val MIN_SPEED_CHANGE_MS = 1.95
        const val MIN_TURN_DEG = 20.0
        const val MIN_CURVE_SPEED_MS = 2.5
    }
}
