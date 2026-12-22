package com.skodadash.ultra

import android.content.Context

/** Fahrten der letzten Tage in Kurzform für das Widget, das nicht alle Dateien lesen soll. */
class TripSummary(private val store: KeyValueStore) {
    data class Week(val meters: Double, val trips: Int, val lastStart: Long?)

    fun save(trips: List<TripData>, now: Long = System.currentTimeMillis()) =
        store.putString(KEY, trips.filter { it.startTime > now - WEEK_MS }.joinToString(";") { "${it.startTime},${it.distanceMeters.toLong()}" })

    fun week(now: Long = System.currentTimeMillis()): Week {
        val recent = store.getString(KEY).orEmpty().split(";").mapNotNull { entry ->
            val (time, meters) = entry.split(",").takeIf { it.size == 2 } ?: return@mapNotNull null
            (time.toLongOrNull() ?: return@mapNotNull null) to (meters.toDoubleOrNull() ?: return@mapNotNull null)
        }.filter { it.first > now - WEEK_MS }
        return Week(recent.sumOf { it.second }, recent.size, recent.maxOfOrNull { it.first })
    }

    companion object {
        private const val KEY = "recent"
        private const val WEEK_MS = 7 * 86_400_000L

        fun get(context: Context) = TripSummary(PrefsStore(context.applicationContext.getSharedPreferences("trip_summary", Context.MODE_PRIVATE)))

        fun update(context: Context, trips: List<TripData>) {
            get(context).save(trips)
            SkodaWidgetProvider.updateAll(context)
        }
    }
}
