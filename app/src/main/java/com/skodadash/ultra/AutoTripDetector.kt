package com.skodadash.ultra

/**
 * Entscheidet, wann eine Fahrt automatisch beginnt und endet. Ohne Android, damit es testbar ist.
 * Beendet nur Fahrten, die auch automatisch gestartet wurden.
 */
class AutoTripDetector(var thresholdKmh: Int) {
    enum class Action { NONE, START, STOP }

    var status = "Bereit"
        private set

    /** Die Messungen vor dem Start. Damit beginnt die Fahrt dort, wo das Auto losgefahren ist. */
    val approach: List<GpsSample> get() = moving.toList()

    private val moving = ArrayList<GpsSample>()
    private var driving = false
    private var startedAt = 0L
    private var lastMovingAt = 0L

    /** Übernimmt eine schon laufende Auto-Fahrt, etwa nach einem Neustart des Dienstes. */
    fun adopt(now: Long) {
        driving = true
        startedAt = now
        lastMovingAt = now
        status = "Fahrt läuft"
    }

    fun onSample(sample: GpsSample, tripRunning: Boolean, distance: DistanceFunction = ::haversineMeters): Action {
        val now = sample.time
        syncWith(tripRunning, now)
        val speedKmh = (sample.speedMs ?: return Action.NONE) * 3.6

        if (driving) {
            // Auch Stop-and-go unterhalb der Startschwelle ist Fahren
            if (speedKmh >= STANDING_BELOW_KMH) {
                lastMovingAt = now
                status = "Fahrt läuft - ${speedKmh.toInt()} km/h"
            } else {
                status = "Fahrt läuft - steht"
            }
            return Action.NONE
        }
        if (tripRunning) {
            moving.clear()
            status = "Fahrt läuft"
            return Action.NONE
        }
        // Zu ungenau oder zu lange her heißt: von vorne anfangen
        if (speedKmh < STANDING_BELOW_KMH || sample.accuracy > MAX_ACCURACY_M || moving.isNotEmpty() && now - moving.last().time > MAX_GAP_MS) moving.clear()
        if (speedKmh >= STANDING_BELOW_KMH && sample.accuracy <= MAX_ACCURACY_M) moving.add(sample)
        while (moving.size > MAX_APPROACH) moving.removeAt(0)
        if (!isDriving(distance)) {
            status = if (moving.isEmpty()) "Bereit" else "Bewegung erkannt"
            return Action.NONE
        }
        adopt(now)
        return Action.START
    }

    /**
     * Tempo allein reicht nicht: Springt die Position im Haus, meldet das GPS kurz hohes Tempo. Ein Auto ist
     * danach aber wirklich woanders, und zwar etwa so weit weg, wie es das Tempo erwarten lässt.
     */
    private fun isDriving(distance: DistanceFunction): Boolean {
        if (moving.count { it.speedMs!! * 3.6 >= thresholdKmh } < HITS_NEEDED) return false
        val first = moving.first()
        val last = moving.last()
        val straight = distance(first.lat, first.lon, last.lat, last.lon)
        val expected = moving.zipWithNext { a, b -> (a.speedMs!! + b.speedMs!!) / 2 * (b.time - a.time) / 1000.0 }.sum()
        return straight >= MIN_DISTANCE_M && straight >= 1.5 * last.accuracy && straight in expected * 0.4..expected * 2.0
    }

    /** Regelmäßig aufrufen: Im Stand kommen seltener GPS-Positionen. */
    fun onTick(now: Long, tripRunning: Boolean): Action {
        syncWith(tripRunning, now)
        if (!driving || !tripRunning || now - lastMovingAt <= STOP_AFTER_MS) return Action.NONE
        driving = false
        moving.clear()
        status = "Bereit"
        return Action.STOP
    }

    /** Fahrt wurde von Hand beendet oder konnte nicht starten. */
    private fun syncWith(tripRunning: Boolean, now: Long) {
        if (driving && !tripRunning && now - startedAt > START_GRACE_MS) {
            driving = false
            moving.clear()
            status = "Bereit"
        }
    }

    companion object {
        const val STANDING_BELOW_KMH = 5.0
        const val STOP_AFTER_MS = 120_000L
        private const val HITS_NEEDED = 4
        private const val MIN_DISTANCE_M = 40.0
        private const val MAX_ACCURACY_M = 30f
        private const val MAX_GAP_MS = 15_000L
        private const val MAX_APPROACH = 60

        /** So lange darf der Fahrten-Dienst zum Starten brauchen. */
        private const val START_GRACE_MS = 5_000L

        /**
         * Wie oft gemessen wird. Steht das Handy lange still, genügt seltenes Nachsehen, denn der
         * Bewegungssensor meldet sich von selbst.
         */
        fun intervalMs(moving: Boolean, sinceMotionMs: Long, hasMotionSensor: Boolean): Long = when {
            moving -> 1_000
            sinceMotionMs < 3 * 60_000 -> 3_000
            hasMotionSensor -> 30_000
            else -> 5_000
        }
    }
}
