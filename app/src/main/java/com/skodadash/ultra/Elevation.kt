package com.skodadash.ultra

object Elevation {
    /**
     * Höhenmeter bergauf. GPS-Höhen schwanken stark, deshalb zählt ein Anstieg erst ab 8 m.
     * @return null, wenn das GPS keine Höhe geliefert hat
     */
    fun ascent(points: List<TripPoint>): Double? {
        val heights = points.map { it.altitude }.filter { it != 0.0 }
        if (heights.size < 2) return null
        var low = heights.first()
        var sum = 0.0
        for (height in heights) {
            if (height < low) low = height
            if (height - low >= MIN_CLIMB_M) {
                sum += height - low
                low = height
            }
        }
        return sum
    }

    private const val MIN_CLIMB_M = 8.0
}
