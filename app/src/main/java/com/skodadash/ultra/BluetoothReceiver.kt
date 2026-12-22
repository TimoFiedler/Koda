package com.skodadash.ultra

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.IntentCompat

/** Startet und beendet Fahrten, wenn sich das Handy mit dem Auto verbindet. */
class BluetoothReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        val action = BluetoothTrigger.onEvent(connected, device?.address, carAddress(context), TripService.isRunning, TripService.isAutoStarted)
        when (action) {
            BluetoothTrigger.Action.START -> {
                val started = TripControl.hasBackgroundLocation(context) && TripControl.startTrip(context, auto = true)
                if (!started) AutoStartNotice.show(context)
            }
            BluetoothTrigger.Action.STOP -> TripControl.stopTrip(context, parked = true)
            BluetoothTrigger.Action.NONE -> Unit
        }
    }

    companion object {
        private const val KEY_ADDRESS = "car_bluetooth_address"
        private const val KEY_NAME = "car_bluetooth_name"

        // Der Empfänger muss sofort antworten, deshalb liegt die Adresse nicht im DataStore
        private fun prefs(context: Context) = context.getSharedPreferences("settings_cache", Context.MODE_PRIVATE)
        fun carAddress(context: Context): String = prefs(context).getString(KEY_ADDRESS, "").orEmpty()
        fun carName(context: Context): String = prefs(context).getString(KEY_NAME, "").orEmpty()
        fun setCar(context: Context, address: String, name: String) =
            prefs(context).edit().putString(KEY_ADDRESS, address).putString(KEY_NAME, name).apply()
    }
}
