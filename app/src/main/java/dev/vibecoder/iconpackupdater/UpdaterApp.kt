package dev.vibecoder.iconpackupdater

import android.app.Application
import android.os.Build
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.UpdaterPreferences
import dev.vibecoder.iconpackupdater.notification.NotificationChannels
import dev.vibecoder.iconpackupdater.worker.TriggerScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class UpdaterApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        AppLogger.i(
            "UpdaterApp",
            "Process started: v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), " +
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
        )
        NotificationChannels.ensureCreated(this)
        appScope.launch {
            val settings = UpdaterPreferences(this@UpdaterApp).getSnapshot().settings
            AppLogger.i("UpdaterApp", "Loaded settings: $settings")
            TriggerScheduler.syncSchedule(this@UpdaterApp, settings)
        }
    }
}
