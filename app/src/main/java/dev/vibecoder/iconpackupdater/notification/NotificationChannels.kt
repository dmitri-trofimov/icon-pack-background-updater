package dev.vibecoder.iconpackupdater.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

object NotificationChannels {
    const val CHANNEL_BUILD = "build_progress"
    const val CHANNEL_MONITOR = "background_monitor"
    const val CHANNEL_UPDATES = "pack_updates"

    const val NOTIF_ID_BUILD = 1001
    const val NOTIF_ID_MONITOR = 1002
    const val NOTIF_ID_INSTALL_PROMPT = 1003

    fun ensureCreated(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val buildChannel = NotificationChannel(
            CHANNEL_BUILD,
            "Icon pack builds",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Progress while rendering icons and assembling the APK"
            setShowBadge(false)
        }

        val monitorChannel = NotificationChannel(
            CHANNEL_MONITOR,
            "Instant background monitor",
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = "Optional silent notification for instant app-install detection"
            setShowBadge(false)
        }

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "Install confirmations & alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "One-time install prompt and error alerts"
        }

        nm.createNotificationChannels(listOf(buildChannel, monitorChannel, updatesChannel))
    }
}
