package com.skodadash.ultra

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Wandelt Fahrten in JSON und zurück. Liest auch das alte Format bis Version 6.2. */
object TripJson {

    /** Kopfdaten und Ereignisse, ohne die Route. */
    fun metaToJson(trip: TripData): JSONObject = JSONObject().apply {
        put("id", trip.id)
        put("startTime", trip.startTime)
        trip.endTime?.let { put("endTime", it) }
        put("distanceMeters", finite(trip.distanceMeters))
        put("durationSec", trip.durationSec)
        put("maxSpeedKmh", finite(trip.maxSpeedKmh))
        put("avgSpeedKmh", finite(trip.avgSpeedKmh))
        put("maxG", finite(trip.maxG))
        put("maxAccel", finite(trip.maxAccel))
        put("maxBrake", finite(trip.maxBrake))
        put("pointCount", trip.pointCount)
        put("isAuto", trip.isAuto)
        put("score", trip.score)
        put("ecoScore", trip.ecoScore)
        put("sportScore", trip.sportScore)
        put("efficiencyScore", trip.efficiencyScore)
        put("notes", trip.notes)
        put("customName", trip.customName)
        put("tags", JSONArray(trip.tags))
        trip.standingSec?.let { put("standingSec", it) }
        trip.stopCount?.let { put("stopCount", it) }
        if (trip.speedBands.isNotEmpty()) put("speedBands", JSONArray(trip.speedBands))
        if (trip.category != TripCategory.NONE) put("category", trip.category.key)
        if (trip.preview.isNotEmpty()) {
            put("preview", JSONArray().apply { trip.preview.forEach { put(JSONArray().put(finite(it.lat)).put(finite(it.lon))) } })
        }
        put("events", JSONArray().apply {
            trip.events.forEach { e ->
                put(JSONObject().apply {
                    put("type", e.type)
                    put("time", e.time)
                    put("value", finite(e.value))
                    put("lat", finite(e.lat))
                    put("lon", finite(e.lon))
                    put("speedKmh", finite(e.speedKmh))
                })
            }
        })
    }

    /** Punkte als kurze Arrays [lat, lon, km/h, Zeit, Genauigkeit, Höhe]. */
    fun pointsToJson(points: List<TripPoint>): JSONArray = JSONArray().apply {
        points.forEach { p ->
            put(JSONArray().apply {
                put(finite(p.lat))
                put(finite(p.lon))
                put(finite(p.speedKmh))
                put(p.time)
                put(finite(p.accuracy.toDouble()))
                put(finite(p.altitude))
            })
        }
    }

    /**
     * Liest eine Fahrt. Nur id und startTime sind Pflicht. Ein einzelner kaputter Punkt oder ein
     * kaputtes Ereignis kostet nicht die ganze Fahrt.
     */
    @Throws(JSONException::class)
    fun fromJson(o: JSONObject): TripData {
        val trip = TripData(
            id = o.getLong("id"),
            startTime = o.getLong("startTime"),
            endTime = if (o.isNull("endTime")) null else o.optLong("endTime"),
            distanceMeters = o.doubleOrNull("distanceMeters") ?: 0.0,
            durationSec = o.optLong("durationSec", 0),
            maxSpeedKmh = o.doubleOrNull("maxSpeedKmh") ?: 0.0,
            avgSpeedKmh = o.doubleOrNull("avgSpeedKmh") ?: 0.0,
            maxG = o.doubleOrNull("maxG") ?: 0.0,
            maxAccel = o.doubleOrNull("maxAccel") ?: 0.0,
            maxBrake = o.doubleOrNull("maxBrake") ?: 0.0,
            pointCount = o.optInt("pointCount", 0),
            isAuto = o.optBoolean("isAuto", false),
            points = o.optJSONArray("points")?.let(::pointsFromJson).orEmpty(),
            events = o.optJSONArray("events")?.let(::eventsFromJson).orEmpty(),
            score = o.optInt("score", 0),
            ecoScore = o.optInt("ecoScore", 0),
            sportScore = o.optInt("sportScore", o.optInt("score", 0)),
            efficiencyScore = o.optInt("efficiencyScore", 0),
            notes = o.opt("notes") as? String ?: "",
            tags = o.optJSONArray("tags")?.let { tags -> (0 until tags.length()).mapNotNull { tags.opt(it) as? String } }.orEmpty(),
            customName = o.opt("customName") as? String ?: "",
            standingSec = if (o.isNull("standingSec")) null else o.optLong("standingSec"),
            stopCount = if (o.isNull("stopCount")) null else o.optInt("stopCount"),
            category = TripCategory.fromKey(o.textOrNull("category")),
            preview = o.optJSONArray("preview")?.let(::previewFromJson).orEmpty(),
            speedBands = o.optJSONArray("speedBands")?.let { bands -> (0 until bands.length()).map { bands.optInt(it) } }
                ?.takeIf { it.size == SpeedColor.STEPS.size }.orEmpty()
        )
        // Sehr alte Fahrten haben noch keine Punktzahl
        return if (trip.score == 0 && trip.distanceMeters > 0) trip.withScores() else trip
    }

    fun pointsFromJson(array: JSONArray): List<TripPoint> = (0 until array.length()).mapNotNull { i ->
        when (val raw = array.opt(i)) {
            is JSONArray -> {
                val lat = raw.optDouble(0)
                val lon = raw.optDouble(1)
                if (!lat.isFinite() || !lon.isFinite()) null
                else TripPoint(lat, lon, raw.optDouble(2, 0.0), raw.optLong(3), raw.optDouble(4, 0.0).toFloat(), raw.optDouble(5, 0.0))
            }
            is JSONObject -> {
                val lat = raw.doubleOrNull("lat")
                val lon = raw.doubleOrNull("lon")
                if (lat == null || lon == null) null
                else TripPoint(
                    lat, lon,
                    raw.doubleOrNull("speedKmh") ?: 0.0,
                    raw.optLong("time"),
                    (raw.doubleOrNull("accuracy") ?: 0.0).toFloat(),
                    raw.doubleOrNull("altitude") ?: 0.0
                )
            }
            else -> null
        }
    }

    private fun previewFromJson(array: JSONArray): List<GeoPosition> = (0 until array.length()).mapNotNull { i ->
        val pair = array.optJSONArray(i) ?: return@mapNotNull null
        GeoPosition(pair.optDouble(0), pair.optDouble(1)).takeIf { it.lat.isFinite() && it.lon.isFinite() }
    }

    private fun eventsFromJson(array: JSONArray): List<TripEvent> = (0 until array.length()).mapNotNull { i ->
        val e = array.optJSONObject(i) ?: return@mapNotNull null
        val type = e.textOrNull("type")
        val lat = e.doubleOrNull("lat")
        val lon = e.doubleOrNull("lon")
        if (type == null || lat == null || lon == null) null
        else TripEvent(type, e.optLong("time"), e.doubleOrNull("value") ?: 0.0, lat, lon, e.doubleOrNull("speedKmh") ?: 0.0)
    }

    /** JSON kennt kein NaN, JSONObject wirft dann beim Speichern. */
    private fun finite(value: Double): Double = if (value.isFinite()) value else 0.0
}
