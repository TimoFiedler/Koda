package com.skodadash.ultra

/** Farbe der Route je nach Tempo: ein Farbton, je heller, desto schneller. Auch bei Farbenblindheit lesbar. */
object SpeedColor {
    data class Step(val below: Int, val color: Int, val label: String)

    val STEPS = listOf(
        Step(30, 0xFF2C62D6.toInt(), "0 – 30"),
        Step(50, 0xFF4A82EE.toInt(), "30 – 50"),
        Step(80, 0xFF6E9FF7.toInt(), "50 – 80"),
        Step(110, 0xFF93BAFB.toInt(), "80 – 110"),
        Step(140, 0xFFB8D3FD.toInt(), "110 – 140"),
        Step(Int.MAX_VALUE, 0xFFDFECFF.toInt(), "über 140")
    )

    fun of(speedKmh: Double): Int = STEPS[bandOf(speedKmh)].color
    fun bandOf(speedKmh: Double): Int = STEPS.indexOfFirst { speedKmh < it.below }

    /** Sekunden je Stufe aus gespeicherten Punkten, für Fahrten von vor Version 7.1. Lücken zählen nicht. */
    fun bandsOf(points: List<TripPoint>): List<Int> {
        val millis = LongArray(STEPS.size)
        points.zipWithNext { a, b -> if (b.time - a.time in 1..30_000) millis[bandOf((a.speedKmh + b.speedKmh) / 2)] += b.time - a.time }
        return if (millis.sum() == 0L) emptyList() else millis.map { (it / 1000).toInt() }
    }

    /** Abschnitte gleicher Farbe. Benachbarte teilen sich einen Punkt, damit die Linie keine Lücken hat. */
    fun segments(points: List<TripPoint>): List<Pair<Int, List<TripPoint>>> {
        val result = ArrayList<Pair<Int, MutableList<TripPoint>>>()
        points.zipWithNext { a, b ->
            val color = of((a.speedKmh + b.speedKmh) / 2)
            val open = result.lastOrNull()
            if (open != null && open.first == color) open.second.add(b) else result.add(color to mutableListOf(a, b))
        }
        return result
    }
}
