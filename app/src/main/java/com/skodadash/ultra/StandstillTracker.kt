package com.skodadash.ultra

/** Ermittelt Standzeit und Stopps aus Zeitabstand und Strecke zwischen zwei Messpunkten. */
class StandstillTracker(
    var standingMs: Long = 0,
    var stops: Int = 0,
    var openPhaseMs: Long = 0
) {
    fun onSegment(durationMs: Long, meters: Double) {
        if (durationMs <= 0) return
        val kmh = meters / (durationMs / 1000.0) * 3.6
        if (kmh < STANDING_BELOW_KMH) {
            openPhaseMs += durationMs
        } else {
            closePhase()
        }
    }

    /** Standzeit inklusive der Zeit vom letzten Messpunkt bis zum Fahrtende. Parken zählt nicht als Stopp. */
    fun standingSecondsAt(endOfTripGapMs: Long): Long {
        val open = openPhaseMs + endOfTripGapMs.coerceAtLeast(0)
        return (standingMs + if (open >= MIN_PHASE_MS) open else 0) / 1000
    }

    private fun closePhase() {
        if (openPhaseMs >= MIN_PHASE_MS) {
            standingMs += openPhaseMs
            stops++
        }
        openPhaseMs = 0
    }

    companion object {
        const val STANDING_BELOW_KMH = 5.0
        const val MIN_PHASE_MS = 5_000L
    }
}
