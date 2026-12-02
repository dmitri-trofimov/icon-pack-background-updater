package dev.vibecoder.iconpackupdater.worker

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.TriggerReason
import dev.vibecoder.iconpackupdater.data.UpdaterSettings
import dev.vibecoder.iconpackupdater.service.PackageMonitorService
import java.util.concurrent.TimeUnit

object TriggerScheduler {

    private const val TAG = "TriggerScheduler"
    private const val UNIQUE_PERIODIC_SYNC_WORK = "ips_periodic_sync_check"
    private const val UNIQUE_BUILD_WORK = "ips_icon_pack_build"
    private const val UNIQUE_IMMEDIATE_CHECK_WORK = "ips_immediate_sync_check"

    fun syncSchedule(context: Context, settings: UpdaterSettings) {
        AppLogger.init(context.applicationContext)
        val wm = WorkManager.getInstance(context)

        if (settings.triggerOnAppChange || settings.triggerOnThemeChange) {
            val periodic = PeriodicWorkRequestBuilder<SyncCheckWorker>(
                repeatInterval = 15,
                repeatIntervalTimeUnit = TimeUnit.MINUTES,
            ).build()

            wm.enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_SYNC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                periodic,
            )
            AppLogger.i(TAG, "Ensured 15m periodic SyncCheckWorker (app=${settings.triggerOnAppChange}, theme=${settings.triggerOnThemeChange})")
        } else {
            wm.cancelUniqueWork(UNIQUE_PERIODIC_SYNC_WORK)
            AppLogger.i(TAG, "Cancelled periodic SyncCheckWorker (all auto-triggers off)")
        }

        syncMonitorService(context, settings)
    }

    fun syncMonitorService(context: Context, settings: UpdaterSettings) {
        val shouldRun = settings.instantMonitorEnabled &&
            (settings.triggerOnAppChange || settings.triggerOnThemeChange)
        val serviceIntent = Intent(context, PackageMonitorService::class.java)
        if (shouldRun) {
            runCatching { ContextCompat.startForegroundService(context, serviceIntent) }
                .onSuccess { AppLogger.i(TAG, "Requested PackageMonitorService start") }
                .onFailure { AppLogger.w(TAG, "Failed to start PackageMonitorService", it) }
        } else {
            runCatching { context.stopService(serviceIntent) }
                .onSuccess { stopped -> if (stopped) AppLogger.i(TAG, "Stopped PackageMonitorService") }
                .onFailure { AppLogger.w(TAG, "Failed to stop PackageMonitorService", it) }
        }
    }

    fun enqueueCheckNow(context: Context, debounceSeconds: Long = 3L) {
        AppLogger.init(context.applicationContext)
        AppLogger.i(TAG, "Enqueuing one-time SyncCheckWorker (debounce=${debounceSeconds}s)")
        val request = OneTimeWorkRequestBuilder<SyncCheckWorker>()
            .setInitialDelay(debounceSeconds, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_IMMEDIATE_CHECK_WORK,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun enqueueBuild(
        context: Context,
        trigger: TriggerReason,
        force: Boolean,
        debounceSeconds: Long = 0L,
    ) {
        AppLogger.init(context.applicationContext)
        AppLogger.i(TAG, "Enqueuing IconPackUpdateWorker: trigger=${trigger.name} force=$force debounce=${debounceSeconds}s")
        val input = Data.Builder()
            .putString(IconPackUpdateWorker.KEY_TRIGGER_REASON, trigger.name)
            .putBoolean(IconPackUpdateWorker.KEY_FORCE, force)
            .build()

        val builder = OneTimeWorkRequestBuilder<IconPackUpdateWorker>()
            .setInputData(input)

        if (debounceSeconds > 0L) {
            builder.setInitialDelay(debounceSeconds, TimeUnit.SECONDS)
        } else {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }

        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE_BUILD_WORK,
            ExistingWorkPolicy.REPLACE,
            builder.build(),
        )
    }
}
