package dev.vibecoder.iconpackupdater.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.TriggerReason
import dev.vibecoder.iconpackupdater.data.UpdaterPreferences
import dev.vibecoder.iconpackupdater.engine.InstalledAppsScanner
import dev.vibecoder.iconpackupdater.installer.PackStatusInspector

/**
 * Lightweight (~50ms) periodic detector that checks whether:
 * 1. Installed launchable apps changed (install / update / uninstall), and/or
 * 2. Icon Pack Studio's active theme revision changed (`getIconsRevision`).
 *
 * When a change is detected and silent updates are ready, enqueues `IconPackUpdateWorker`.
 */
class SyncCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        AppLogger.init(applicationContext)
        val startedAt = System.currentTimeMillis()
        val prefs = UpdaterPreferences(applicationContext)
        val persisted = prefs.getSnapshot()
        val settings = persisted.settings

        if (!settings.triggerOnAppChange && !settings.triggerOnThemeChange) {
            AppLogger.i(TAG, "Tick skipped: both auto-triggers disabled")
            return Result.success()
        }

        val inspector = PackStatusInspector(applicationContext)
        val env = inspector.inspect()

        // Only auto-trigger background rebuilds once initial setup is complete (silent updates ready)
        if (!env.silentUpdatesReady) {
            AppLogger.i(
                TAG,
                "Tick skipped: silentUpdatesReady=false (ips=${env.ipsInstalled} " +
                    "canInstall=${env.canRequestPackageInstalls} packInstalled=${env.packInstalled} " +
                    "ownedByUs=${env.packOwnedByUs})",
            )
            return Result.success()
        }

        val revision = env.ipsRevision
        if (revision == null) {
            AppLogger.w(TAG, "Tick skipped: getIconsRevision() returned null")
            return Result.success()
        }

        val themeChanged = settings.triggerOnThemeChange &&
            persisted.sync.lastRevisionKey.isNotEmpty() &&
            persisted.sync.lastRevisionKey != revision.combinedKey

        var appsCount = -1
        var currentFp = ""
        val appsChanged = if (settings.triggerOnAppChange && persisted.sync.lastAppsFingerprint.isNotEmpty()) {
            val snapshot = InstalledAppsScanner(applicationContext).scan()
            appsCount = snapshot.apps.size
            currentFp = snapshot.fingerprint
            currentFp != persisted.sync.lastAppsFingerprint
        } else {
            false
        }

        val reason = when {
            appsChanged && themeChanged -> TriggerReason.APP_AND_THEME_CHANGED
            themeChanged -> TriggerReason.THEME_CHANGED
            appsChanged -> TriggerReason.APP_CHANGED
            else -> null
        }

        val elapsedMs = System.currentTimeMillis() - startedAt
        if (reason != null) {
            AppLogger.i(
                TAG,
                "Tick detected $reason in ${elapsedMs}ms " +
                    "(rev=${persisted.sync.lastRevisionKey.take(10)}->${revision.combinedKey.take(10)}, " +
                    "apps=$appsCount fp=${persisted.sync.lastAppsFingerprint.take(10)}->${currentFp.take(10)})",
            )
            TriggerScheduler.enqueueBuild(
                context = applicationContext,
                trigger = reason,
                force = false,
                debounceSeconds = 2L,
            )
        } else {
            AppLogger.i(
                TAG,
                "Tick: no changes in ${elapsedMs}ms (rev=${revision.shortDisplay}, apps=$appsCount)",
            )
        }

        return Result.success()
    }

    companion object {
        private const val TAG = "SyncCheckWorker"
    }
}
