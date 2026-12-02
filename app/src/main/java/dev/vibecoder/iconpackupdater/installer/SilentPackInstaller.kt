package dev.vibecoder.iconpackupdater.installer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.engine.InstalledAppsScanner
import java.io.File

data class InstallSubmissionMetadata(
    val versionCode: Int,
    val iconCount: Int,
    val revisionKey: String,
    val appsFingerprint: String,
    val triggerLabel: String,
    val buildDurationMs: Long,
    val expectedSilent: Boolean,
    val apkPath: String,
    val changedPackages: List<String> = emptyList(),
)

class SilentPackInstaller(private val context: Context) {

    fun submitInstall(apkFile: File, metadata: InstallSubmissionMetadata): Int {
        require(apkFile.exists() && apkFile.length() > 0) {
            "Signed APK does not exist: ${apkFile.absolutePath}"
        }

        val packageInstaller = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(InstalledAppsScanner.GENERATED_PACK_PACKAGE)
            setSize(apkFile.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setRequestUpdateOwnership(true)
            }
        }

        val sessionId = packageInstaller.createSession(params)
        var committed = false

        try {
            packageInstaller.openSession(sessionId).use { session ->
                apkFile.inputStream().buffered(65536).use { input ->
                    session.openWrite("base.apk", 0, apkFile.length()).use { output ->
                        input.copyTo(output, bufferSize = 65536)
                        session.fsync(output)
                    }
                }

                val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                    action = InstallResultReceiver.ACTION_INSTALL_RESULT
                    putExtra(InstallResultReceiver.EXTRA_VERSION_CODE, metadata.versionCode)
                    putExtra(InstallResultReceiver.EXTRA_ICON_COUNT, metadata.iconCount)
                    putExtra(InstallResultReceiver.EXTRA_REVISION_KEY, metadata.revisionKey)
                    putExtra(InstallResultReceiver.EXTRA_APPS_FINGERPRINT, metadata.appsFingerprint)
                    putExtra(InstallResultReceiver.EXTRA_TRIGGER_LABEL, metadata.triggerLabel)
                    putExtra(InstallResultReceiver.EXTRA_DURATION_MS, metadata.buildDurationMs)
                    putExtra(InstallResultReceiver.EXTRA_EXPECTED_SILENT, metadata.expectedSilent)
                    putExtra(InstallResultReceiver.EXTRA_APK_PATH, metadata.apkPath)
                    putStringArrayListExtra(
                        InstallResultReceiver.EXTRA_CHANGED_PACKAGES,
                        ArrayList(metadata.changedPackages),
                    )
                }

                val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0

                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    pendingFlags,
                )

                AppLogger.i(
                    TAG,
                    "Committing PackageInstaller session=$sessionId v=${metadata.versionCode} " +
                        "size=${apkFile.length()}B expectedSilent=${metadata.expectedSilent} " +
                        "trigger=${metadata.triggerLabel}",
                )
                session.commit(pendingIntent.intentSender)
                committed = true
            }
        } catch (t: Throwable) {
            AppLogger.e(TAG, "Failed submitting PackageInstaller session=$sessionId (committed=$committed)", t)
            if (!committed) {
                runCatching { packageInstaller.abandonSession(sessionId) }
            }
            throw t
        }

        return sessionId
    }

    companion object {
        private const val TAG = "SilentPackInstaller"
    }
}
