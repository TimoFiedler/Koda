package com.skodadash.ultra

import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sqrt

data class GpsSample(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    /** m/s, null wenn das GPS keine Geschwindigkeit liefert */
    val speedMs: Double?,
    val altitude: Double?,
    val time: Long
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
    private var maxAccel = 0.0
    private var maxBrake = 0.0
    private var pointCount = 0
    private var warmupPoints = 0
    private var lastEventTime = 0L

    private val track = TrackBuffer(TripStorage.MAX_STORED_POINTS)
    private val events = ArrayList<TripEvent>()
    private var standstill = StandstillTracker()

    private var lastSample: GpsSample? = null
    private var filteredX = 0f
    private var filteredY = 0f
    private var filteredZ = 0f

    /** Verarbeitet eine GPS-Position. Liefert die Geschwindigkeit in km/h oder null, wenn sie verworfen wurde. */
    fun onLocation(sample: GpsSample): Double? {
        if (sample.accuracy > 30f) return null
        if (sample.lat == 0.0 && sample.lon == 0.0) return null

        // Erste 3 Punkte nicht zählen, das GPS springt beim Start
        warmupPoints++
        if (warmupPoints <= WARMUP_POINTS) {
            lastSample = sample
            return null
        }

        val speedKmh = (sample.speedMs ?: 0.0) * 3.6
        if (speedKmh >= 0 && speedKmh < 300) {
            if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh
            speedSum += speedKmh
            speedCount++
            if (speedKmh > 2.0) {
                movingSpeedSum += speedKmh
                movingCount++
            }
        }

        pointCount++
        track.last?.let { previous ->
            standstill.onSegment(sample.time - previous.time, distance(previous.lat, previous.lon, sample.lat, sample.lon))
        }
        track.add(TripPoint(sample.lat, sample.lon, speedKmh, sample.time, sample.accuracy, sample.altitude ?: 0.0))

        // Sprünge über 200 m (GPS-Fehler) und unter 1 m (Rauschen) nicht zählen
        lastSample?.let { last ->
            val meters = distance(last.lat, last.lon, sample.lat, sample.lon)
            if (meters in 1.0..200.0 && sample.accuracy < 20f && last.accuracy < 20f) distanceMeters += meters
        }
        lastSample = sample

        if (sample.time - lastEventTime > 4000 && speedKmh > 120) {
            addEvent("SPEED", sample.time, speedKmh, sample, speedKmh)
        }
        return speedKmh
    }

    /** Verarbeitet lineare Beschleunigung in m/s². */
    fun onAcceleration(x: Float, y: Float, z: Float, now: Long) {
        val sample = lastSample ?: return
        val speedKmh = (sample.speedMs ?: 0.0) * 3.6
        if (speedKmh < 10) return

        // Tiefpass gegen Rauschen
        filteredX = SMOOTHING * filteredX + (1 - SMOOTHING) * x
        filteredY = SMOOTHING * filteredY + (1 - SMOOTHING) * y
        filteredZ = SMOOTHING * filteredZ + (1 - SMOOTHING) * z

        val gForce = sqrt((filteredX * filteredX + filteredY * filteredY + filteredZ * filteredZ).toDouble()) / 9.81
        if (gForce > maxG) maxG = gForce

        val longitudinal = filteredY.toDouble()
        val lateral = filteredX.toDouble()
        // Höchstwerte laufend mitführen. Die Drossel darunter gilt nur für die Zahl der Ereignisse.
        if (longitudinal > ACCEL_LIMIT && longitudinal > maxAccel) maxAccel = longitudinal
        if (longitudinal < -ACCEL_LIMIT && -longitudinal > maxBrake) maxBrake = -longitudinal

        if (now - lastEventTime < 2000) return
        when {
            longitudinal > ACCEL_LIMIT ->
                addEvent(if (longitudinal > 3.5) "HARD_ACCEL" else "ACCEL", now, longitudinal, sample, speedKmh)
            longitudinal < -ACCEL_LIMIT ->
                addEvent(if (-longitudinal > 3.5) "HARD_BRAKE" else "BRAKE", now, -longitudinal, sample, speedKmh)
            abs(lateral) > 1.5 ->
                // Vorzeichen bleibt erhalten: negativ = links, positiv = rechts
                addEvent(if (abs(lateral) > 3.2) "SHARP_CORNER" else "CORNER", now, lateral, sample, speedKmh)
        }
    }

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
            maxAccel = maxAccel,
            maxBrake = maxBrake,
            pointCount = pointCount,
            isAuto = isAuto,
            points = track.points(),
            events = events.toList(),
            // Ohne GPS-Punkte ist keine Aussage über die Standzeit möglich
            standingSec = track.last?.let { standstill.standingSecondsAt(endTime - it.time) },
            stopCount = track.last?.let { standstill.stops }
        ).withScores()
    }

    fun toJson(now: Long): JSONObject = TripJson.metaToJson(finish(now)).apply {
        put("points", TripJson.pointsToJson(track.buffered()))
        put("recorder", JSONObject().apply {
            put("savedAt", now)
            put("stride", track.stride)
            put("speedSum", speedSum)
            put("speedCount", speedCount)
            put("movingSpeedSum", movingSpeedSum)
            put("movingCount", movingCount)
            put("standingMs", standstill.standingMs)
            put("openPhaseMs", standstill.openPhaseMs)
            put("stops", standstill.stops)
        })
    }

    private fun addEvent(type: String, now: Long, value: Double, at: GpsSample, speedKmh: Double) {
        events.add(TripEvent(type, now, value, at.lat, at.lon, speedKmh))
        lastEventTime = now
    }

    /** Eine unterbrochene Fahrt und wann sie zuletzt gesichert wurde. */
    data class Restored(val recorder: TripRecorder, val savedAt: Long)

    companion object {
        private const val WARMUP_POINTS = 3
        private const val ACCEL_LIMIT = 1.8
        private const val SMOOTHING = 0.8f

        @Throws(JSONException::class)
        fun fromJson(json: JSONObject, distance: DistanceFunction = ::haversineMeters): Restored {
            val trip = TripJson.fromJson(json)
            val state = json.getJSONObject("recorder")
            val recorder = TripRecorder(trip.startTime, trip.isAuto, distance).apply {
                distanceMeters = trip.distanceMeters
                maxSpeedKmh = trip.maxSpeedKmh
                maxG = trip.maxG
                maxAccel = trip.maxAccel
                maxBrake = trip.maxBrake
                pointCount = trip.pointCount
                events.addAll(trip.events)
                lastEventTime = trip.events.lastOrNull()?.time ?: 0L
                speedSum = state.optDouble("speedSum", 0.0)
                speedCount = state.optInt("speedCount")
                movingSpeedSum = state.optDouble("movingSpeedSum", 0.0)
                movingCount = state.optInt("movingCount")
                track.restore(trip.points, state.optLong("stride", 1))
                standstill = StandstillTracker(state.optLong("standingMs"), state.optInt("stops"), state.optLong("openPhaseMs"))
            }
            return Restored(recorder, state.getLong("savedAt"))
        }
    }
}
