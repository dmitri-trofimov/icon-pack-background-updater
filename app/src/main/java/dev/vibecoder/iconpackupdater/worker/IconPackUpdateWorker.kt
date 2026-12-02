package dev.vibecoder.iconpackupdater.worker

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import dev.vibecoder.iconpackupdater.MainActivity
import dev.vibecoder.iconpackupdater.R
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.TriggerReason
import dev.vibecoder.iconpackupdater.engine.BuildRunOutcome
import dev.vibecoder.iconpackupdater.engine.IconPackBuildEngine
import dev.vibecoder.iconpackupdater.installer.BuildProgress
import dev.vibecoder.iconpackupdater.notification.NotificationChannels

class IconPackUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        AppLogger.init(applicationContext)
        val triggerName = inputData.getString(KEY_TRIGGER_REASON) ?: TriggerReason.MANUAL.name
        val trigger = runCatching { TriggerReason.valueOf(triggerName) }.getOrDefault(TriggerReason.MANUAL)
        val force = inputData.getBoolean(KEY_FORCE, false)
        AppLogger.i(TAG, "Worker started: id=$id trigger=${trigger.name} force=$force attempt=$runAttemptCount")

        runCatching { setForeground(createForegroundInfo("Preparing icon pack update…", 0, 0)) }
            .onFailure { AppLogger.w(TAG, "Could not promote worker to foreground (continuing normally)", it) }

        val engine = IconPackBuildEngine(applicationContext)
        val outcome = engine.runBuildAndInstall(
            trigger = trigger,
            force = force,
            onProgress = { progress ->
                val notif = when (progress) {
                    is BuildProgress.Scanning -> createForegroundInfo(progress.message, 0, 0)
                    is BuildProgress.RenderingIcons -> createForegroundInfo(
                        "Rendering icons (${progress.completed}/${progress.total})…",
                        progress.completed,
                        progress.total,
                    )
                    is BuildProgress.Packaging -> createForegroundInfo(progress.message, 0, 0)
                    is BuildProgress.Installing -> createForegroundInfo(
                        if (progress.silentExpected) "Installing update silently…" else "Submitting APK for install…",
                        0,
                        0,
                    )
                    BuildProgress.Idle -> null
                }
                if (notif != null) {
                    setForegroundAsync(notif)
                }
            },
        )

        return when (outcome) {
            is BuildRunOutcome.Submitted -> {
                AppLogger.i(TAG, "Worker finished (submitted): v${outcome.versionCode} icons=${outcome.iconCount} silentExpected=${outcome.silentExpected} dur=${outcome.durationMs}ms")
                Result.success()
            }
            is BuildRunOutcome.Skipped -> {
                AppLogger.i(TAG, "Worker finished (skipped): ${outcome.reason}")
                Result.success()
            }
            is BuildRunOutcome.Failed -> {
                AppLogger.w(TAG, "Worker finished (failed): ${outcome.error}")
                Result.failure()
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        createForegroundInfo("Updating icon pack…", 0, 0)

    private fun createForegroundInfo(text: String, progress: Int, max: Int): ForegroundInfo {
        NotificationChannels.ensureCreated(applicationContext)
        val openIntent = Intent(applicationContext, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            applicationContext,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(applicationContext, NotificationChannels.CHANNEL_BUILD)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("Icon Pack Background Updater")
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)

        if (max > 0) {
            builder.setProgress(max, progress, false)
        } else {
            builder.setProgress(0, 0, true)
        }

        val notification = builder.build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NotificationChannels.NOTIF_ID_BUILD,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(NotificationChannels.NOTIF_ID_BUILD, notification)
        }
    }

    companion object {
        private const val TAG = "IconPackUpdateWorker"
        const val KEY_TRIGGER_REASON = "trigger_reason"
        const val KEY_FORCE = "force"
    }
}
