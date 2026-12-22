package com.skodadash.ultra

/**
 * Entscheidet, wann eine Fahrt automatisch beginnt und endet. Ohne Android, damit es testbar ist.
 * Beendet nur Fahrten, die auch automatisch gestartet wurden.
 */
class AutoTripDetector(var thresholdKmh: Int) {
    enum class Action { NONE, START, STOP }

    var status = "Auto aktiv - wartet ab $thresholdKmh km/h"
        private set
    private var driving = false
    private var startedAt = 0L
    private var hits = 0
    private var lastMovingAt = 0L

    /** Übernimmt eine schon laufende Auto-Fahrt, etwa nach einem Neustart des Dienstes. */
    fun adopt(now: Long) {
        driving = true
        startedAt = now
        lastMovingAt = now
        status = "Fahrt läuft"
    }

    /** @param speedKmh vom GPS gemessen, null wenn es keine Geschwindigkeit liefert */
    fun onSpeed(speedKmh: Double?, now: Long, tripRunning: Boolean): Action {
        syncWith(tripRunning, now)
        if (speedKmh == null) return Action.NONE

        if (driving) {
            // Auch Stop-and-go unterhalb der Startschwelle ist Fahren
            if (speedKmh >= STANDING_BELOW_KMH) {
                lastMovingAt = now
                status = "Fahrt läuft - ${speedKmh.toInt()} km/h"
            } else {
                status = "Langsam ${speedKmh.toInt()} km/h - stoppt nach 2 Min Stillstand"
            }
            return Action.NONE
        }
        if (tripRunning) {
            hits = 0
            status = "Manuelle Fahrt läuft"
            return Action.NONE
        }
        if (speedKmh < thresholdKmh) {
            hits = 0
            status = waiting()
            return Action.NONE
        }
        hits++
        if (hits < HITS_NEEDED) {
            status = "Bewegung ${speedKmh.toInt()} km/h - Start in ${HITS_NEEDED - hits}"
            return Action.NONE
        }
        hits = 0
        adopt(now)
        return Action.START
    }

    /** Regelmäßig aufrufen: Im Stand kommen keine neuen GPS-Positionen. */
    fun onTick(now: Long, tripRunning: Boolean): Action {
        syncWith(tripRunning, now)
        if (!driving || !tripRunning || now - lastMovingAt <= STOP_AFTER_MS) return Action.NONE
        driving = false
        status = "Steht 2 Min - Fahrt beendet - wartet wieder"
        return Action.STOP
    }

    /** Fahrt wurde von Hand beendet oder konnte nicht starten. */
    private fun syncWith(tripRunning: Boolean, now: Long) {
        if (driving && !tripRunning && now - startedAt > START_GRACE_MS) {
            driving = false
            hits = 0
            status = waiting()
        }
    }

    private fun waiting() = "Auto aktiv - wartet ab $thresholdKmh km/h"

    companion object {
        const val STANDING_BELOW_KMH = 5.0
        const val STOP_AFTER_MS = 120_000L
        private const val HITS_NEEDED = 3

        /** So lange darf der Fahrten-Dienst zum Starten brauchen. */
        private const val START_GRACE_MS = 5_000L
    }
}
