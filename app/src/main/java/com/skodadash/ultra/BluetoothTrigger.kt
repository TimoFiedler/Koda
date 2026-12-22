package com.skodadash.ultra

/**
 * Entscheidet, was beim Verbinden und Trennen des Autoradios passiert. Das ist genauer und sparsamer als
 * das Warten auf Bewegung.
 */
object BluetoothTrigger {
    enum class Action { NONE, START, STOP }

    fun onEvent(connected: Boolean, address: String?, carAddress: String, tripRunning: Boolean, tripIsAuto: Boolean): Action = when {
        carAddress.isEmpty() || !address.equals(carAddress, ignoreCase = true) -> Action.NONE
        connected && !tripRunning -> Action.START
        // Von Hand gestartete Fahrten beendet nur der Nutzer
        !connected && tripRunning && tripIsAuto -> Action.STOP
        else -> Action.NONE
    }
}
