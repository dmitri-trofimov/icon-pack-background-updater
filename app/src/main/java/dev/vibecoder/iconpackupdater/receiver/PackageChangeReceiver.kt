package dev.vibecoder.iconpackupdater.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.UpdaterPreferences
import dev.vibecoder.iconpackupdater.engine.InstalledAppsScanner
import dev.vibecoder.iconpackupdater.worker.TriggerScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class PackageChangeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appContext = context.applicationContext
        AppLogger.init(appContext)

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> {
                AppLogger.i(TAG, "Received $action — re-arming triggers")
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val settings = UpdaterPreferences(appContext).getSnapshot().settings
                        TriggerScheduler.syncSchedule(appContext, settings)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            Intent.ACTION_PACKAGE_ADDED,
            Intent.ACTION_PACKAGE_REMOVED,
            Intent.ACTION_PACKAGE_REPLACED,
            -> {
                val pkg = intent.data?.schemeSpecificPart ?: return
                if (pkg == appContext.packageName || pkg == InstalledAppsScanner.GENERATED_PACK_PACKAGE) {
                    AppLogger.i(TAG, "Ignoring self/pack broadcast $action for $pkg")
                    return
                }
                // Skip the REMOVE half of an app update (ACTION_PACKAGE_REPLACED follows immediately)
                if (action == Intent.ACTION_PACKAGE_REMOVED &&
                    intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                ) {
                    return
                }

                AppLogger.i(TAG, "Static broadcast $action for $pkg — scheduling debounced sync check")
                TriggerScheduler.enqueueCheckNow(appContext, debounceSeconds = 5L)
            }
        }
    }

    companion object {
        private const val TAG = "PackageChangeReceiver"
    }
}
