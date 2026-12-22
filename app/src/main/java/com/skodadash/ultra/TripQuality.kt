package com.skodadash.ultra

/** Trennt echte Fahrten von Fehlmessungen, etwa wenn das GPS im Haus springt. */
object TripQuality {
    private const val MIN_AUTO_M = 300.0
    private const val MIN_MANUAL_M = 100.0

    fun isReal(trip: TripData): Boolean = trip.distanceMeters >= if (trip.isAuto) MIN_AUTO_M else MIN_MANUAL_M
}
