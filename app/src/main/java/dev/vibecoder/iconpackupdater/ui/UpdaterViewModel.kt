package dev.vibecoder.iconpackupdater.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.vibecoder.iconpackupdater.data.PersistedUpdaterState
import dev.vibecoder.iconpackupdater.data.TriggerReason
import dev.vibecoder.iconpackupdater.data.UpdaterPreferences
import dev.vibecoder.iconpackupdater.engine.IconPackBuildEngine
import dev.vibecoder.iconpackupdater.engine.InstalledAppsScanner
import dev.vibecoder.iconpackupdater.installer.BuildProgress
import dev.vibecoder.iconpackupdater.installer.EnvironmentStatus
import dev.vibecoder.iconpackupdater.installer.InstallEventBus
import dev.vibecoder.iconpackupdater.installer.PackStatusInspector
import dev.vibecoder.iconpackupdater.worker.TriggerScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PendingDrift(
    val appsChanged: Boolean = false,
    val themeChanged: Boolean = false,
    val detectedAppCount: Int = 0,
) {
    val hasAnyChange: Boolean get() = appsChanged || themeChanged
}

data class UpdaterUiState(
    val env: EnvironmentStatus = EnvironmentStatus(
        ipsInstalled = false,
        ipsRevision = null,
        canRequestPackageInstalls = false,
        ignoringBatteryOptimizations = false,
        notificationsGranted = true,
        packInstalled = false,
        packVersionCode = 0,
        packOwnedByUs = false,
        installerPackageName = null,
    ),
    val persisted: PersistedUpdaterState = PersistedUpdaterState(),
    val progress: BuildProgress = BuildProgress.Idle,
    val drift: PendingDrift = PendingDrift(),
    val previewBitmaps: List<Bitmap> = emptyList(),
)

class UpdaterViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefs = UpdaterPreferences(appContext)
    private val inspector = PackStatusInspector(appContext)
    private val scanner = InstalledAppsScanner(appContext)

    private val envFlow = MutableStateFlow(inspector.inspect())
    private val driftFlow = MutableStateFlow(PendingDrift())
    private val previewsFlow = MutableStateFlow<List<Bitmap>>(emptyList())

    val uiState: StateFlow<UpdaterUiState> = combine(
        envFlow,
        prefs.stateFlow,
        InstallEventBus.progress,
        driftFlow,
        previewsFlow,
    ) { env, persisted, progress, drift, previews ->
        UpdaterUiState(
            env = env,
            persisted = persisted,
            progress = progress,
            drift = drift,
            previewBitmaps = previews,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = UpdaterUiState(env = envFlow.value),
    )

    init {
        refreshEnvironment()
    }

    fun refreshEnvironment(autoSyncIfNeeded: Boolean = false) {
        viewModelScope.launch {
            val env = withContext(Dispatchers.IO) { inspector.inspect() }
            envFlow.value = env

            val previews = withContext(Dispatchers.IO) { loadPreviewBitmaps() }
            previewsFlow.value = previews

            val persisted = prefs.getSnapshot()
            val snapshot = withContext(Dispatchers.IO) { scanner.scan() }

            val appsChanged = persisted.sync.lastAppsFingerprint.isNotEmpty() &&
                persisted.sync.lastAppsFingerprint != snapshot.fingerprint
            val themeChanged = persisted.sync.lastRevisionKey.isNotEmpty() &&
                env.ipsRevision != null &&
                persisted.sync.lastRevisionKey != env.ipsRevision.combinedKey

            driftFlow.value = PendingDrift(
                appsChanged = appsChanged,
                themeChanged = themeChanged,
                detectedAppCount = snapshot.apps.size,
            )

            TriggerScheduler.syncSchedule(appContext, persisted.settings)

            if (autoSyncIfNeeded && env.silentUpdatesReady && InstallEventBus.progress.value is BuildProgress.Idle) {
                val shouldAppTrigger = appsChanged && persisted.settings.triggerOnAppChange
                val shouldThemeTrigger = themeChanged && persisted.settings.triggerOnThemeChange
                val reason = when {
                    shouldAppTrigger && shouldThemeTrigger -> TriggerReason.APP_AND_THEME_CHANGED
                    shouldThemeTrigger -> TriggerReason.THEME_CHANGED
                    shouldAppTrigger -> TriggerReason.APP_CHANGED
                    else -> null
                }
                if (reason != null) {
                    TriggerScheduler.enqueueBuild(
                        context = appContext,
                        trigger = reason,
                        force = false,
                        debounceSeconds = 0L,
                    )
                }
            }
        }
    }

    fun triggerManualUpdate() {
        val env = envFlow.value
        val reason = if (!env.packInstalled || !env.packOwnedByUs) {
            TriggerReason.INITIAL_SETUP
        } else {
            TriggerReason.MANUAL
        }
        TriggerScheduler.enqueueBuild(
            context = appContext,
            trigger = reason,
            force = true,
            debounceSeconds = 0L,
        )
    }

    fun setTriggerOnAppChange(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setTriggerOnAppChange(enabled)
            val updated = prefs.getSnapshot().settings
            TriggerScheduler.syncSchedule(appContext, updated)
        }
    }

    fun setTriggerOnThemeChange(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setTriggerOnThemeChange(enabled)
            val updated = prefs.getSnapshot().settings
            TriggerScheduler.syncSchedule(appContext, updated)
        }
    }

    fun setSyncThemePark(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setSyncThemePark(enabled)
        }
    }

    fun setInstantMonitorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setInstantMonitorEnabled(enabled)
            val updated = prefs.getSnapshot().settings
            TriggerScheduler.syncSchedule(appContext, updated)
        }
    }

    fun setSaveCopyToDownloads(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setSaveCopyToDownloads(enabled)
        }
    }

    private fun loadPreviewBitmaps(): List<Bitmap> {
        val dir = File(appContext.filesDir, IconPackBuildEngine.PREVIEW_DIR_NAME)
        if (!dir.exists()) return emptyList()
        return (0 until 4).mapNotNull { idx ->
            val file = File(dir, "preview_$idx.png")
            if (file.exists() && file.length() > 16) {
                runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
            } else {
                null
            }
        }
    }
}
