package dev.vibecoder.iconpackupdater.installer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import dev.vibecoder.iconpackupdater.engine.InstalledAppsScanner
import dev.vibecoder.iconpackupdater.engine.IpsProviderClient
import dev.vibecoder.iconpackupdater.engine.IpsRevision

data class EnvironmentStatus(
    val ipsInstalled: Boolean,
    val ipsRevision: IpsRevision?,
    val canRequestPackageInstalls: Boolean,
    val ignoringBatteryOptimizations: Boolean,
    val notificationsGranted: Boolean,
    val packInstalled: Boolean,
    val packVersionCode: Int,
    val packOwnedByUs: Boolean,
    val installerPackageName: String?,
    val themeParkInstalled: Boolean = false,
) {
    /**
     * True when Android will allow `USER_ACTION_NOT_REQUIRED` silent background updates.
     */
    val silentUpdatesReady: Boolean
        get() = ipsInstalled && canRequestPackageInstalls && packInstalled && packOwnedByUs
}

class PackStatusInspector(private val context: Context) {

    private val ipsClient = IpsProviderClient(context)

    fun inspect(): EnvironmentStatus {
        val pm = context.packageManager
        val ipsInstalled = ipsClient.isIpsInstalled()
        val ipsRevision = if (ipsInstalled) ipsClient.getIconsRevision() else null
        val canInstall = pm.canRequestPackageInstalls()

        val powerManager = context.getSystemService(PowerManager::class.java)
        val ignoringBattery = powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val packInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    InstalledAppsScanner.GENERATED_PACK_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(InstalledAppsScanner.GENERATED_PACK_PACKAGE, 0)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }

        val packInstalled = packInfo != null
        val packVersionCode = if (packInfo != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packInfo.longVersionCode.toInt()
            } else {
                @Suppress("DEPRECATION")
                packInfo.versionCode
            }
        } else {
            0
        }

        val installerPkg = if (packInstalled) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val source = pm.getInstallSourceInfo(InstalledAppsScanner.GENERATED_PACK_PACKAGE)
                    source.installingPackageName ?: source.initiatingPackageName
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstallerPackageName(InstalledAppsScanner.GENERATED_PACK_PACKAGE)
                }
            }.getOrNull()
        } else {
            null
        }

        return EnvironmentStatus(
            ipsInstalled = ipsInstalled,
            ipsRevision = ipsRevision,
            canRequestPackageInstalls = canInstall,
            ignoringBatteryOptimizations = ignoringBattery,
            notificationsGranted = notifGranted,
            packInstalled = packInstalled,
            packVersionCode = packVersionCode,
            packOwnedByUs = packInstalled && installerPkg == context.packageName,
            installerPackageName = installerPkg,
            themeParkInstalled = ThemeParkSyncBridge.isThemeParkInstalled(context),
        )
    }
}
