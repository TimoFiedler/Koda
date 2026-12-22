package com.skodadash.ultra

/** Suche und Kategorie für die Fahrtenliste. */
data class TripFilter(val query: String = "", val category: TripCategory? = null) {
    fun apply(trips: List<TripData>): List<TripData> {
        val words = query.trim().lowercase().split(" ").filter { it.isNotEmpty() }
        return trips.filter { trip ->
            (category == null || trip.category == category) && words.all { it in searchText(trip) }
        }.sortedByDescending { it.startTime }
    }

    private fun searchText(trip: TripData) =
        listOf(trip.customName.ifEmpty { StatsHelper.suggestTripName(trip) }, trip.notes, trip.category.label, TripFormat.date(trip.startTime))
            .joinToString(" ").lowercase()
}
