package dev.vibecoder.iconpackupdater.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

data class LaunchableApp(
    val packageName: String,
    val activityName: String,
    val versionCode: Long,
    val label: String,
) {
    val componentKey: String
        get() = "$packageName/$activityName"
}

data class InstalledAppsSnapshot(
    val apps: List<LaunchableApp>,
    val fingerprint: String,
)

/**
 * Scans all launchable activities on the device (excluding our generated pack itself)
 * and produces a stable SHA-256 fingerprint to detect installs, updates, or removals.
 */
class InstalledAppsScanner(private val context: Context) {

    fun scan(): InstalledAppsSnapshot {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val versionCache = HashMap<String, Long>()
        val dedup = LinkedHashMap<String, LaunchableApp>()

        for (ri in resolved) {
            val ai = ri.activityInfo ?: continue
            val pkg = ai.packageName ?: continue
            val cls = ai.name ?: continue

            if (pkg in EXCLUDED_PACKAGES) continue

            val key = "$pkg/$cls"
            if (dedup.containsKey(key)) continue

            val versionCode = versionCache.getOrPut(pkg) { queryVersionCode(pm, pkg) }
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)

            dedup[key] = LaunchableApp(
                packageName = pkg,
                activityName = cls,
                versionCode = versionCode,
                label = label,
            )
        }

        val sorted = dedup.values.sortedWith(
            compareBy<LaunchableApp>({ it.packageName }, { it.activityName }),
        )

        val digest = MessageDigest.getInstance("SHA-256")
        for (app in sorted) {
            digest.update("${app.packageName}/${app.activityName}:${app.versionCode}\n".toByteArray())
        }
        val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }

        return InstalledAppsSnapshot(apps = sorted, fingerprint = fingerprint)
    }

    private fun queryVersionCode(pm: PackageManager, pkg: String): Long {
        return try {
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
        } catch (_: Throwable) {
            0L
        }
    }

    companion object {
        const val GENERATED_PACK_PACKAGE = "dev.vibecoder.iconpackupdater.pack"
        private val EXCLUDED_PACKAGES = setOf(
            GENERATED_PACK_PACKAGE,
            "ginlemon.iconpackstudio.exported",
        )
    }
}
