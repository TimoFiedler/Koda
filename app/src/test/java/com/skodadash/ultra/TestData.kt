package com.skodadash.ultra

import org.json.JSONArray
import org.json.JSONObject

/** Erfundene Testdaten. Keine echten Fahrten, Schlüssel oder Fahrgestellnummern. */
class MapStore(vararg entries: Pair<String, String>) : KeyValueStore {
    val map = mutableMapOf(*entries)
    override fun getString(key: String) = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

fun trip(
    id: Long = 1_000L,
    startTime: Long = id,
    distanceMeters: Double = 10_000.0,
    durationSec: Long = 600,
    maxSpeedKmh: Double = 90.0,
    avgSpeedKmh: Double = 60.0,
    maxG: Double = 0.2,
    maxAccel: Double = 0.0,
    maxBrake: Double = 0.0,
    pointCount: Int = 0,
    isAuto: Boolean = false,
    points: List<TripPoint> = emptyList(),
    events: List<TripEvent> = emptyList(),
    score: Int = 0,
    customName: String = "",
    standingSec: Long? = null,
    stopCount: Int? = null
) = TripData(
    id = id, startTime = startTime, endTime = startTime + durationSec * 1000, distanceMeters = distanceMeters,
    durationSec = durationSec, maxSpeedKmh = maxSpeedKmh, avgSpeedKmh = avgSpeedKmh, maxG = maxG,
    maxAccel = maxAccel, maxBrake = maxBrake, pointCount = pointCount, isAuto = isAuto, points = points,
    events = events, score = score, customName = customName, standingSec = standingSec, stopCount = stopCount
)

fun event(type: String, value: Double = 2.0, time: Long = 0L) = TripEvent(type, time, value, 50.0, 8.0, 50.0)

fun points(count: Int, startTime: Long = 0L, stepMs: Long = 1000L) = List(count) { i ->
    TripPoint(lat = 50.0 + i * 0.0001, lon = 8.0, speedKmh = 40.0, time = startTime + i * stepMs, accuracy = 5f, altitude = 100.0)
}

/** Eine Fahrt genau so, wie Version 6.2 sie gespeichert hat. */
fun legacyTripJson(id: Long, points: List<TripPoint> = points(3, id), pointCount: Int = points.size): JSONObject = JSONObject().apply {
    put("id", id)
    put("startTime", id)
    put("endTime", id + 60_000)
    put("distanceMeters", 1234.5)
    put("durationSec", 60L)
    put("maxSpeedKmh", 88.0)
    put("avgSpeedKmh", 44.0)
    put("maxG", 0.3)
    put("maxAccel", 2.1)
    put("maxBrake", 2.2)
    put("pointCount", pointCount)
    put("isAuto", true)
    put("score", 77)
    put("ecoScore", 90)
    put("sportScore", 77)
    put("efficiencyScore", 80)
    put("notes", "Notiz mit \"Zitat\" und {Klammer}")
    put("customName", "Fahrt $id")
    put("tags", JSONArray(listOf("test")))
    put("points", JSONArray().apply {
        points.forEach { p ->
            put(JSONObject().apply {
                put("lat", p.lat); put("lon", p.lon); put("speedKmh", p.speedKmh)
                put("time", p.time); put("accuracy", p.accuracy.toDouble()); put("altitude", p.altitude)
            })
        }
    })
    put("events", JSONArray().put(JSONObject().apply {
        put("type", "BRAKE"); put("time", id + 5); put("value", 2.2)
        put("lat", 50.0); put("lon", 8.0); put("speedKmh", 40.0)
    }))
}
