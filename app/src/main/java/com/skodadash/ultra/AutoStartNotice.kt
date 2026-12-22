package com.skodadash.ultra

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/** Sagt Bescheid, wenn die Auto-Erkennung nicht von allein starten durfte. Antippen öffnet die App, die sie startet. */
object AutoStartNotice {
    private const val CHANNEL = "auto_start_notice"
    private const val NOTIFICATION_ID = 4

    fun show(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Hinweise", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager.notify(
            NOTIFICATION_ID,
            NotificationCompat.Builder(context, CHANNEL)
                .setContentTitle("Auto Erkennung ist nicht aktiv")
                .setContentText("Tippen zum Starten. Dauerhaft geht es mit Standort \"Immer zulassen\".")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        )
    }

    fun hide(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
}
