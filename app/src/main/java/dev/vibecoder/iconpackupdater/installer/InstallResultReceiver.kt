package dev.vibecoder.iconpackupdater.installer

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.vibecoder.iconpackupdater.R
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.UpdaterPreferences
import dev.vibecoder.iconpackupdater.notification.NotificationChannels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_INSTALL_RESULT) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        val versionCode = intent.getIntExtra(EXTRA_VERSION_CODE, 0)
        val iconCount = intent.getIntExtra(EXTRA_ICON_COUNT, 0)
        val revisionKey = intent.getStringExtra(EXTRA_REVISION_KEY).orEmpty()
        val appsFingerprint = intent.getStringExtra(EXTRA_APPS_FINGERPRINT).orEmpty()
        val triggerLabel = intent.getStringExtra(EXTRA_TRIGGER_LABEL).orEmpty().ifBlank { "Update" }
        val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
        val expectedSilent = intent.getBooleanExtra(EXTRA_EXPECTED_SILENT, false)
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        val changedPackages = intent.getStringArrayListExtra(EXTRA_CHANGED_PACKAGES).orEmpty()

        AppLogger.init(context.applicationContext)
        AppLogger.i(
            TAG,
            "Install callback: status=$status msg='$statusMessage' v=$versionCode " +
                "icons=$iconCount expectedSilent=$expectedSilent uiFg=${InstallEventBus.isUiForeground} " +
                "trigger=$triggerLabel changedPkgs=${changedPackages.size}",
        )

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }

                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (InstallEventBus.isUiForeground) {
                        AppLogger.i(TAG, "Emitting UserConfirmationRequired to foreground UI")
                        InstallEventBus.emitEvent(InstallUiEvent.UserConfirmationRequired(confirmIntent))
                    } else {
                        AppLogger.w(TAG, "User confirmation required in background — posting notification")
                        postInstallPromptNotification(context, confirmIntent, versionCode, iconCount)
                    }
                } else {
                    AppLogger.w(TAG, "STATUS_PENDING_USER_ACTION had null EXTRA_INTENT")
                }
                InstallEventBus.updateProgress(BuildProgress.Idle)
            }

            PackageInstaller.STATUS_SUCCESS -> {
                val pendingResult = goAsync()
                val appContext = context.applicationContext
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val prefs = UpdaterPreferences(appContext)
                        val pendingVersionsFile = File(appContext.filesDir, PENDING_PKG_VERSIONS_FILE)
                        val packageVersionsJson = if (pendingVersionsFile.exists()) {
                            runCatching { pendingVersionsFile.readText() }.getOrNull().also {
                                runCatching { pendingVersionsFile.delete() }
                            }
                        } else {
                            null
                        }
                        val msg = if (expectedSilent) {
                            "Silently updated to v$versionCode ($iconCount icons)"
                        } else {
                            "Installed v$versionCode ($iconCount icons)"
                        }
                        prefs.recordSuccess(
                            versionCode = versionCode,
                            revisionKey = revisionKey,
                            appsFingerprint = appsFingerprint,
                            packageVersionsJson = packageVersionsJson,
                            iconCount = iconCount,
                            durationMs = durationMs,
                            silent = expectedSilent,
                            trigger = triggerLabel,
                            message = msg,
                        )
                        if (apkPath.isNotBlank()) {
                            runCatching { File(apkPath).delete() }
                        }
                        // Cancel any pending user-action notification
                        NotificationManagerCompat.from(appContext)
                            .cancel(NotificationChannels.NOTIF_ID_INSTALL_PROMPT)
                        InstallEventBus.emitEvent(
                            InstallUiEvent.Completed(
                                versionCode = versionCode,
                                silent = expectedSilent,
                                iconCount = iconCount,
                            ),
                        )

                        // Notify Samsung Theme Park to refresh Recents icons for newly added/updated apps
                        val settings = prefs.getSnapshot().settings
                        if (settings.syncThemePark && changedPackages.isNotEmpty()) {
                            ThemeParkSyncBridge.notifyPackages(appContext, changedPackages)
                        }
                    } finally {
                        InstallEventBus.updateProgress(BuildProgress.Idle)
                        pendingResult.finish()
                    }
                }
            }

            else -> {
                val readableError = buildErrorMessage(status, statusMessage)
                AppLogger.e(TAG, "Install failed: $readableError (status=$status raw='$statusMessage')")
                val pendingResult = goAsync()
                val appContext = context.applicationContext
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        UpdaterPreferences(appContext).recordFailure(
                            versionCode = versionCode,
                            iconCount = iconCount,
                            durationMs = durationMs,
                            trigger = triggerLabel,
                            errorMessage = readableError,
                        )
                        if (apkPath.isNotBlank()) {
                            runCatching { File(apkPath).delete() }
                        }
                        InstallEventBus.emitEvent(InstallUiEvent.Failed(readableError))
                    } finally {
                        InstallEventBus.updateProgress(BuildProgress.Idle)
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun postInstallPromptNotification(
        context: Context,
        confirmIntent: Intent,
        versionCode: Int,
        iconCount: Int,
    ) {
        NotificationChannels.ensureCreated(context)
        val pi = PendingIntent.getActivity(
            context,
            NotificationChannels.NOTIF_ID_INSTALL_PROMPT,
            confirmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("Confirm icon pack install")
            .setContentText("Tap once to install IPS Auto Pack v$versionCode ($iconCount icons). Future updates will be silent.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Tap once to install IPS Auto Pack v$versionCode ($iconCount icons). Once installed by this app, future updates happen silently in the background.",
                ),
            )
            .setContentIntent(pi)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        runCatching {
            NotificationManagerCompat.from(context)
                .notify(NotificationChannels.NOTIF_ID_INSTALL_PROMPT, notification)
        }
    }

    private fun buildErrorMessage(status: Int, rawMessage: String): String {
        val base = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation was cancelled"
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Installation blocked by system"
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "Package conflict (signature mismatch — uninstall existing IPS Auto Pack first)"
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Incompatible APK"
            PackageInstaller.STATUS_FAILURE_INVALID -> "Invalid APK structure"
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Insufficient storage space"
            else -> "Installation failed (code $status)"
        }
        return if (rawMessage.isNotBlank()) "$base: $rawMessage" else base
    }

    companion object {
        private const val TAG = "InstallResultReceiver"
        const val ACTION_INSTALL_RESULT = "dev.vibecoder.iconpackupdater.ACTION_INSTALL_RESULT"

        const val EXTRA_VERSION_CODE = "extra_version_code"
        const val EXTRA_ICON_COUNT = "extra_icon_count"
        const val EXTRA_REVISION_KEY = "extra_revision_key"
        const val EXTRA_APPS_FINGERPRINT = "extra_apps_fingerprint"
        const val EXTRA_TRIGGER_LABEL = "extra_trigger_label"
        const val EXTRA_DURATION_MS = "extra_duration_ms"
        const val EXTRA_EXPECTED_SILENT = "extra_expected_silent"
        const val EXTRA_APK_PATH = "extra_apk_path"
        const val EXTRA_CHANGED_PACKAGES = "extra_changed_packages"
        const val PENDING_PKG_VERSIONS_FILE = "pending_pkg_versions.json"
    }
}
