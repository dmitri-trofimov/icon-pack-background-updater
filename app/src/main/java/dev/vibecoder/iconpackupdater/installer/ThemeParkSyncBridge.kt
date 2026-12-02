package dev.vibecoder.iconpackupdater.installer

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.vibecoder.iconpackupdater.data.AppLogger
import kotlinx.coroutines.delay

/**
 * Triggers Samsung Good Lock Theme Park's exported `MyReceiver` after `IPS Auto Pack`
 * finishes updating so newly installed/updated apps automatically get their IPS-styled
 * icons in Samsung One UI Recents ("three lines" overview) without opening Theme Park.
 */
object ThemeParkSyncBridge {

    private const val TAG = "ThemeParkSyncBridge"
    const val THEME_PARK_PACKAGE = "com.samsung.android.themedesigner"
    private const val THEME_PARK_RECEIVER = "com.samsung.android.themedesigner.MyReceiver"
    private const val ACTION_EVENT_DELEGATE = "com.samsung.android.themedesigner.pending_intent"
    private const val EXTRA_ACTION_ORIGIN = "action_origin"

    private const val MAX_BATCH_PACKAGES = 25

    fun isThemeParkInstalled(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    THEME_PARK_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(THEME_PARK_PACKAGE, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    suspend fun notifyPackages(context: Context, packages: List<String>) {
        if (packages.isEmpty()) return
        if (!isThemeParkInstalled(context)) {
            AppLogger.i(TAG, "Theme Park not installed — skipping Recents icon sync")
            return
        }

        val unique = packages.distinct().take(MAX_BATCH_PACKAGES)
        // Brief settle delay so PackageManager finishes committing the new IPS Auto Pack APK
        delay(1000L)

        AppLogger.i(TAG, "Notifying Theme Park to refresh ${unique.size} package(s): $unique")
        for ((idx, pkg) in unique.withIndex()) {
            runCatching {
                val intent = Intent(ACTION_EVENT_DELEGATE).apply {
                    component = ComponentName(THEME_PARK_PACKAGE, THEME_PARK_RECEIVER)
                    data = Uri.parse("package:$pkg")
                    putExtra(EXTRA_ACTION_ORIGIN, Intent.ACTION_PACKAGE_ADDED)
                    addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                }
                context.sendBroadcast(intent)
                AppLogger.i(TAG, "Sent Theme Park refresh broadcast for $pkg (${idx + 1}/${unique.size})")
            }.onFailure { t ->
                AppLogger.w(TAG, "Failed to notify Theme Park for $pkg", t)
            }
            if (idx < unique.lastIndex) {
                delay(450L)
            }
        }
    }
}
