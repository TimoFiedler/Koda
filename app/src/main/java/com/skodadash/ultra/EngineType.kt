package com.skodadash.ultra

enum class EngineType(val key: String, val label: String) {
    COMBUSTION("combustion", "Verbrenner"),
    ELECTRIC("electric", "Elektro"),
    HYBRID("hybrid", "Hybrid");

    companion object {
        /** Passt zum Standard-Modell SCALA. */
        val DEFAULT = COMBUSTION

        fun fromKey(key: String?): EngineType = entries.find { it.key == key } ?: DEFAULT
    }
}
