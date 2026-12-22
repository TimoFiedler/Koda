package com.skodadash.ultra

import org.json.JSONException
import org.json.JSONObject
import kotlin.math.sqrt

data class GpsSample(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    /** m/s, null wenn das GPS keine Geschwindigkeit liefert */
    val speedMs: Double?,
    val altitude: Double?,
    /** Zeitpunkt der Messung, nicht des Empfangs */
    val time: Long,
    /** Fahrtrichtung in Grad, 0 = Norden, 90 = Osten */
    val bearingDeg: Double? = null,
    val speedAccuracyMs: Double? = null
)

/** Momentaufnahme für die Anzeige während der Fahrt. */
data class LiveTrip(
    val startTime: Long,
    val isAuto: Boolean,
    val speedKmh: Double,
    val distanceMeters: Double,
    val maxSpeedKmh: Double,
    val movingAverageKmh: Double,
    val accuracyMeters: Float?,
    val altitude: Double?,
    val bearingDeg: Double?,
    val gForce: Double,
    val longitudinal: Double,
    val lateral: Double,
    val track: List<TripPoint>
)

/**
 * Rechenkern einer laufenden Fahrt, ohne Android. Der Zustand lässt sich jederzeit mit [toJson]
 * sichern und mit [fromJson] fortsetzen, falls Android den Dienst beendet.
 */
class TripRecorder(
    val startTime: Long,
    val isAuto: Boolean,
    private val distance: DistanceFunction = ::haversineMeters
) {
    var distanceMeters = 0.0
        private set
    private var maxSpeedKmh = 0.0
    private var speedSum = 0.0
    private var speedCount = 0
    private var movingSpeedSum = 0.0
    private var movingCount = 0
    private var maxG = 0.0
    private var pointCount = 0

    /** Letzter Moment, in dem das Auto gefahren ist. */
    var lastMovingAt = startTime
        private set

    private val track = TrackBuffer(TripStorage.MAX_STORED_POINTS)
    private val events = ArrayList<TripEvent>()
    private var standstill = StandstillTracker()
    private val filter = PositionFilter()
    private val maneuvers = ManeuverDetector()

    /** Letzte verwendete Messung, mit geglätteter Position. */
    private var last: GpsSample? = null
    private var lastSpeedEvent = 0L
    private var filteredX = 0f
    private var filteredY = 0f
    private var filteredZ = 0f
    private var currentG = 0.0

    /** Verarbeitet eine GPS-Position. Liefert die Geschwindigkeit in km/h oder null, wenn sie verworfen wurde. */
    fun onLocation(sample: GpsSample): Double? {
        if (sample.lat == 0.0 && sample.lon == 0.0) return null
        // Am Anfang auf ein gutes Signal warten, sonst beginnt die Route am falschen Ort
        val limit = if (last == null && sample.time - startTime < WAIT_FOR_GOOD_FIX_MS) START_ACCURACY_M else MAX_ACCURACY_M
        if (sample.accuracy > limit) return null
        if (last != null && sample.time <= last!!.time) return null

        val fix = filter.update(sample) ?: return null
        val speedMs = sample.speedMs?.takeIf { it in 0.0..MAX_SPEED_MS }
        val current = sample.copy(lat = fix.lat, lon = fix.lon, speedMs = speedMs)

        last?.let { previous -> addSegment(previous, current) }
        last = current

        val speedKmh = (speedMs ?: 0.0) * 3.6
        if (speedMs != null) countSpeed(speedKmh)
        if (speedKmh >= StandstillTracker.STANDING_BELOW_KMH) lastMovingAt = current.time
        pointCount++

        // Im Stand entstehen keine neuen Punkte, der letzte bleibt aber für das Fahrtende gemerkt
        val previousPoint = track.last
        if (previousPoint == null || distance(previousPoint.lat, previousPoint.lon, current.lat, current.lon) >= MIN_POINT_DISTANCE_M) {
            track.add(TripPoint(current.lat, current.lon, speedKmh, current.time, current.accuracy, current.altitude ?: 0.0))
        }

        maneuvers.update(current).forEach(::addManeuver)
        if (speedKmh > 120 && current.time - lastSpeedEvent > SPEED_EVENT_INTERVAL_MS) {
            events.add(TripEvent("SPEED", current.time, speedKmh, current.lat, current.lon, speedKmh))
            lastSpeedEvent = current.time
        }
        return speedKmh
    }

    private fun addSegment(from: GpsSample, to: GpsSample) {
        val durationMs = to.time - from.time
        val seconds = durationMs / 1000.0
        val straight = distance(from.lat, from.lon, to.lat, to.lon)
        val meters = when {
            // Tempo mal Zeit ist genauer als der Abstand zweier wackelnder Positionen
            seconds <= MAX_SPEED_GAP_S && from.speedMs != null && to.speedMs != null ->
                (moving(from.speedMs) + moving(to.speedMs)) / 2 * seconds
            // Lücke, zum Beispiel ein Tunnel: Luftlinie zählen, wenn sie größer als die Messfehler und fahrbar ist
            straight > maxOf(from.accuracy, to.accuracy) && straight / seconds <= MAX_SPEED_MS -> straight
            else -> 0.0
        }
        distanceMeters += meters
        standstill.onSegment(durationMs, meters)
    }

    private fun moving(speedMs: Double) = if (speedMs < PositionFilter.STANDING_MS) 0.0 else speedMs

    private fun countSpeed(speedKmh: Double) {
        if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh
        speedSum += speedKmh
        speedCount++
        if (speedKmh > 2.0) {
            movingSpeedSum += speedKmh
            movingCount++
        }
    }

    private fun addManeuver(m: ManeuverDetector.Maneuver) {
        events.add(TripEvent(m.type, m.at.time, m.value, m.at.lat, m.at.lon, (m.at.speedMs ?: 0.0) * 3.6))
    }

    /**
     * Verarbeitet den Beschleunigungssensor in m/s². [gravity] zeigt nach unten und nimmt Schlaglöcher heraus:
     * Es zählt nur, was in der Ebene der Straße passiert, egal wie das Handy liegt.
     */
    fun onAcceleration(x: Float, y: Float, z: Float, gravity: FloatArray?) {
        val speedKmh = (last?.speedMs ?: 0.0) * 3.6
        var horizontalX = x
        var horizontalY = y
        var horizontalZ = z
        if (gravity != null) {
            val square = gravity[0] * gravity[0] + gravity[1] * gravity[1] + gravity[2] * gravity[2]
            if (square > 1f) {
                val along = (x * gravity[0] + y * gravity[1] + z * gravity[2]) / square
                horizontalX -= along * gravity[0]
                horizontalY -= along * gravity[1]
                horizontalZ -= along * gravity[2]
            }
        }
        filteredX = SMOOTHING * filteredX + (1 - SMOOTHING) * horizontalX
        filteredY = SMOOTHING * filteredY + (1 - SMOOTHING) * horizontalY
        filteredZ = SMOOTHING * filteredZ + (1 - SMOOTHING) * horizontalZ
        currentG = sqrt((filteredX * filteredX + filteredY * filteredY + filteredZ * filteredZ).toDouble()) / 9.81
        // Im Stand bewegt höchstens jemand das Handy
        if (speedKmh >= 10 && currentG > maxG) maxG = currentG
    }

    fun live(): LiveTrip {
        val current = last
        return LiveTrip(
            startTime = startTime,
            isAuto = isAuto,
            speedKmh = (current?.speedMs ?: 0.0) * 3.6,
            distanceMeters = distanceMeters,
            maxSpeedKmh = maxSpeedKmh,
            movingAverageKmh = if (movingCount > 0) movingSpeedSum / movingCount else 0.0,
            accuracyMeters = current?.accuracy,
            altitude = current?.altitude,
            bearingDeg = current?.bearingDeg,
            gForce = currentG,
            longitudinal = maneuvers.longitudinal,
            lateral = maneuvers.lateral,
            track = track.buffered()
        )
    }

    /** Fahrtende beim Einparken statt nach der Wartezeit der Auto-Erkennung. */
    fun finishWhenParked(now: Long): TripData = finish((lastMovingAt + PARKING_MS).coerceAtMost(now))

    fun finish(endTime: Long): TripData {
        val durationSec = ((endTime - startTime) / 1000).coerceAtLeast(0)
        val avgSpeed = when {
            durationSec > 0 && distanceMeters > 100 -> (distanceMeters / 1000.0) / (durationSec / 3600.0)
            movingCount > 0 -> movingSpeedSum / movingCount
            speedCount > 0 -> speedSum / speedCount
            else -> 0.0
        }
        return TripData(
            id = startTime,
            startTime = startTime,
            endTime = endTime,
            distanceMeters = distanceMeters,
            durationSec = durationSec,
            maxSpeedKmh = maxSpeedKmh,
            avgSpeedKmh = avgSpeed,
            maxG = maxG,
            maxAccel = maneuvers.maxAccel,
            maxBrake = maneuvers.maxBrake,
            pointCount = pointCount,
            isAuto = isAuto,
            points = track.points(),
            events = events.toList(),
            // Ohne GPS-Punkte ist keine Aussage über die Standzeit möglich
            standingSec = last?.let { standstill.standingSecondsAt(endTime - it.time) },
            stopCount = last?.let { standstill.stops }
        ).withScores()
    }

    fun toJson(now: Long): JSONObject = TripJson.metaToJson(finish(now)).apply {
        put("points", TripJson.pointsToJson(track.buffered()))
        put("recorder", JSONObject().apply {
            put("savedAt", now)
            put("stride", track.stride)
            put("lastMovingAt", lastMovingAt)
            put("speedSum", speedSum)
            put("speedCount", speedCount)
            put("movingSpeedSum", movingSpeedSum)
            put("movingCount", movingCount)
            put("standingMs", standstill.standingMs)
            put("openPhaseMs", standstill.openPhaseMs)
            put("stops", standstill.stops)
            last?.let { put("lastFix", TripJson.pointsToJson(listOf(TripPoint(it.lat, it.lon, (it.speedMs ?: 0.0) * 3.6, it.time, it.accuracy, it.altitude ?: 0.0)))) }
        })
    }

    /** Eine unterbrochene Fahrt und wann sie zuletzt gesichert wurde. */
    data class Restored(val recorder: TripRecorder, val savedAt: Long)

    companion object {
        const val MAX_ACCURACY_M = 50f
        private const val START_ACCURACY_M = 20f
        private const val WAIT_FOR_GOOD_FIX_MS = 30_000L
        private const val MAX_SPEED_MS = 83.0
        private const val MAX_SPEED_GAP_S = 5.0
        private const val MIN_POINT_DISTANCE_M = 2.0
        private const val SPEED_EVENT_INTERVAL_MS = 4_000L
        private const val PARKING_MS = 5_000L
        private const val SMOOTHING = 0.85f

        @Throws(JSONException::class)
        fun fromJson(json: JSONObject, distance: DistanceFunction = ::haversineMeters): Restored {
            val trip = TripJson.fromJson(json)
            val state = json.getJSONObject("recorder")
            val recorder = TripRecorder(trip.startTime, trip.isAuto, distance).apply {
                distanceMeters = trip.distanceMeters
                maxSpeedKmh = trip.maxSpeedKmh
                maxG = trip.maxG
                maneuvers.maxAccel = trip.maxAccel
                maneuvers.maxBrake = trip.maxBrake
                pointCount = trip.pointCount
                events.addAll(trip.events)
                lastSpeedEvent = trip.events.lastOrNull { it.type == "SPEED" }?.time ?: 0L
                speedSum = state.optDouble("speedSum", 0.0)
                speedCount = state.optInt("speedCount")
                movingSpeedSum = state.optDouble("movingSpeedSum", 0.0)
                movingCount = state.optInt("movingCount")
                lastMovingAt = state.optLong("lastMovingAt", trip.startTime)
                track.restore(trip.points, state.optLong("stride", 1))
                // Ohne Tempo: Über die Unterbrechung hinweg zählt die Luftlinie
                last = (state.optJSONArray("lastFix")?.let(TripJson::pointsFromJson)?.firstOrNull() ?: trip.points.lastOrNull())
                    ?.let { GpsSample(it.lat, it.lon, it.accuracy, null, null, it.time) }
                standstill = StandstillTracker(state.optLong("standingMs"), state.optInt("stops"), state.optLong("openPhaseMs"))
            }
            return Restored(recorder, state.getLong("savedAt"))
        }
    }
}
