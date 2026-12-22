package com.skodadash.ultra

/** Farbe der Route je nach Tempo. */
object SpeedColor {
    data class Step(val below: Int, val color: Int, val label: String)

    val STEPS = listOf(
        Step(30, 0xFF7FB4FF.toInt(), "bis 30"),
        Step(50, 0xFF4FD8C4.toInt(), "50"),
        Step(80, 0xFF78FAAE.toInt(), "80"),
        Step(110, 0xFFFFD166.toInt(), "110"),
        Step(140, 0xFFFF9F45.toInt(), "140"),
        Step(Int.MAX_VALUE, 0xFFFF5D5D.toInt(), "mehr")
    )

    fun of(speedKmh: Double): Int = STEPS.first { speedKmh < it.below }.color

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
