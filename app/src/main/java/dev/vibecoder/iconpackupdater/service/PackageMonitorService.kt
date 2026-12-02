package dev.vibecoder.iconpackupdater.service

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.vibecoder.iconpackupdater.MainActivity
import dev.vibecoder.iconpackupdater.R
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.engine.InstalledAppsScanner
import dev.vibecoder.iconpackupdater.notification.NotificationChannels
import dev.vibecoder.iconpackupdater.worker.TriggerScheduler

/**
 * Optional lightweight foreground monitor service that dynamically listens to:
 * - `ACTION_PACKAGE_ADDED`, `ACTION_PACKAGE_REMOVED`, `ACTION_PACKAGE_REPLACED`
 *   (delivering instant app-change detection on Android 14–17 where static receivers are throttled)
 * - `ACTION_USER_PRESENT` (fast `getIconsRevision` check on unlock so IPS theme edits sync quickly)
 */
class PackageMonitorService : Service() {

    private var receiversRegistered = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action ?: return
            val pkg = intent.data?.schemeSpecificPart ?: return
            if (pkg == packageName || pkg == InstalledAppsScanner.GENERATED_PACK_PACKAGE) return
            if (action == Intent.ACTION_PACKAGE_REMOVED &&
                intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            ) {
                return
            }

            AppLogger.i(TAG, "Instant monitor detected $action for $pkg")
            TriggerScheduler.enqueueCheckNow(applicationContext, debounceSeconds = 5L)
        }
    }

    private val unlockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                AppLogger.i(TAG, "Screen unlocked (ACTION_USER_PRESENT) — scheduling sync check")
                TriggerScheduler.enqueueCheckNow(applicationContext, debounceSeconds = 2L)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(applicationContext)
        AppLogger.i(TAG, "Service onCreate")
        NotificationChannels.ensureCreated(this)

        val openPi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(this, NotificationChannels.CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("Watching for app & icon changes")
            .setContentText("Updates IPS Auto Pack silently in the background")
            .setContentIntent(openPi)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NotificationChannels.NOTIF_ID_MONITOR, notification, fgsType)

        registerReceivers()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLogger.i(TAG, "Service onStartCommand (startId=$startId)")
        return START_STICKY
    }

    override fun onDestroy() {
        AppLogger.i(TAG, "Service onDestroy")
        unregisterReceivers()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerReceivers() {
        if (receiversRegistered) return

        val pkgFilter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val unlockFilter = IntentFilter(Intent.ACTION_USER_PRESENT)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, pkgFilter, Context.RECEIVER_EXPORTED)
            registerReceiver(unlockReceiver, unlockFilter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(packageReceiver, pkgFilter)
            @Suppress("DEPRECATION")
            registerReceiver(unlockReceiver, unlockFilter)
        }
        receiversRegistered = true
        AppLogger.i(TAG, "Dynamic package & unlock receivers registered")
    }

    private fun unregisterReceivers() {
        if (!receiversRegistered) return
        runCatching { unregisterReceiver(packageReceiver) }
        runCatching { unregisterReceiver(unlockReceiver) }
        receiversRegistered = false
    }

    companion object {
        private const val TAG = "PackageMonitorService"
    }
}
