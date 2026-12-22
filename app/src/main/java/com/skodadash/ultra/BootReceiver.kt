package com.skodadash.ultra

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.IOException

/** Startet die Auto-Erkennung nach einem Neustart des Handys oder einem Update der App. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                if (!SettingsRepository(app).getAutoTripEnabled()) return@launch
                // Ohne "Immer zulassen" verbietet Android 14 hier jeden Standort-Dienst
                val started = TripControl.hasBackgroundLocation(app) && TripControl.startAuto(app)
                if (!started) AutoStartNotice.show(app)
            } catch (e: IOException) {
                Log.e("BootReceiver", "Einstellungen nicht lesbar", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON"
        )
    }
}
