package com.skodadash.ultra

object TrackThinner {
    /** Dünnt gleichmäßig auf höchstens [max] Einträge aus. Erster und letzter Eintrag bleiben erhalten. */
    fun <T> thin(items: List<T>, max: Int): List<T> {
        require(max >= 2) { "max muss mindestens 2 sein" }
        if (items.size <= max) return items
        val last = items.size - 1
        return List(max) { i -> items[(i.toLong() * last / (max - 1)).toInt()] }
    }
}

/**
 * Sammelt Punkte mit begrenztem Speicher über die ganze Fahrt. Wird es zu viel, fällt jeder zweite
 * Punkt weg und danach wird entsprechend seltener gespeichert. So bleibt der Abstand gleichmäßig
 * und der Anfang der Route geht nicht verloren.
 */
class TrackBuffer(private val maxPoints: Int) {
    private val kept = ArrayList<TripPoint>()
    private var seen = 0L

    var stride = 1L
        private set
    var last: TripPoint? = null
        private set

    fun add(point: TripPoint) {
        if (seen % stride == 0L) kept.add(point)
        seen++
        last = point
        if (kept.size >= maxPoints * 2) {
            val half = kept.filterIndexed { index, _ -> index % 2 == 0 }
            kept.clear()
            kept.addAll(half)
            stride *= 2
        }
    }

    /** Alle gepufferten Punkte inklusive des letzten, bis zu doppelt so viele wie am Ende gespeichert werden. */
    fun buffered(): List<TripPoint> {
        val end = last
        return if (end != null && kept.lastOrNull() !== end) kept + end else kept.toList()
    }

    fun points(): List<TripPoint> = TrackThinner.thin(buffered(), maxPoints)

    fun restore(points: List<TripPoint>, stride: Long) {
        kept.clear()
        kept.addAll(points)
        this.stride = stride.coerceAtLeast(1)
        seen = kept.size * this.stride
        last = points.lastOrNull()
    }
}
