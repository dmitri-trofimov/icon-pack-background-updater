package dev.vibecoder.iconpackupdater.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val Context.updaterDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "icon_pack_updater_prefs",
)

enum class TriggerReason(val label: String) {
    MANUAL("Manual"),
    APP_CHANGED("Apps changed"),
    THEME_CHANGED("IPS theme changed"),
    APP_AND_THEME_CHANGED("Apps & theme changed"),
    INITIAL_SETUP("Initial setup"),
}

@Serializable
data class BuildHistoryEntry(
    val timestampMs: Long,
    val trigger: String,
    val success: Boolean,
    val silent: Boolean,
    val versionCode: Int,
    val iconCount: Int,
    val durationMs: Long,
    val message: String,
)

data class UpdaterSettings(
    val triggerOnAppChange: Boolean = true,
    val triggerOnThemeChange: Boolean = true,
    val syncThemePark: Boolean = true,
    val instantMonitorEnabled: Boolean = false,
    val saveCopyToDownloads: Boolean = false,
)

data class SyncSnapshotState(
    val lastInstalledVersionCode: Int = 0,
    val lastRevisionKey: String = "",
    val lastAppsFingerprint: String = "",
    val lastPackageVersions: Map<String, Long> = emptyMap(),
    val lastIconCount: Int = 0,
    val lastSuccessTimeMs: Long = 0L,
    val lastInstallWasSilent: Boolean = false,
    val lastErrorMessage: String? = null,
    val history: List<BuildHistoryEntry> = emptyList(),
)

data class PersistedUpdaterState(
    val settings: UpdaterSettings = UpdaterSettings(),
    val sync: SyncSnapshotState = SyncSnapshotState(),
)

class UpdaterPreferences(private val context: Context) {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    val stateFlow: Flow<PersistedUpdaterState> = context.updaterDataStore.data.map { prefs ->
        val rawHistory = prefs[KEY_HISTORY_JSON].orEmpty()
        val history = if (rawHistory.isBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<BuildHistoryEntry>>(rawHistory) }
                .getOrDefault(emptyList())
        }

        val rawPkgVersions = prefs[KEY_LAST_PACKAGE_VERSIONS].orEmpty()
        val pkgVersions = if (rawPkgVersions.isBlank()) {
            emptyMap()
        } else {
            runCatching { json.decodeFromString<Map<String, Long>>(rawPkgVersions) }
                .getOrDefault(emptyMap())
        }

        PersistedUpdaterState(
            settings = UpdaterSettings(
                triggerOnAppChange = prefs[KEY_TRIGGER_APP_CHANGE] ?: true,
                triggerOnThemeChange = prefs[KEY_TRIGGER_THEME_CHANGE] ?: true,
                syncThemePark = prefs[KEY_SYNC_THEME_PARK] ?: true,
                instantMonitorEnabled = prefs[KEY_INSTANT_MONITOR] ?: false,
                saveCopyToDownloads = prefs[KEY_SAVE_DOWNLOADS] ?: false,
            ),
            sync = SyncSnapshotState(
                lastInstalledVersionCode = prefs[KEY_LAST_VERSION_CODE] ?: 0,
                lastRevisionKey = prefs[KEY_LAST_REVISION].orEmpty(),
                lastAppsFingerprint = prefs[KEY_LAST_APPS_FINGERPRINT].orEmpty(),
                lastPackageVersions = pkgVersions,
                lastIconCount = prefs[KEY_LAST_ICON_COUNT] ?: 0,
                lastSuccessTimeMs = prefs[KEY_LAST_SUCCESS_TIME] ?: 0L,
                lastInstallWasSilent = prefs[KEY_LAST_SILENT] ?: false,
                lastErrorMessage = prefs[KEY_LAST_ERROR]?.takeIf { it.isNotBlank() },
                history = history,
            ),
        )
    }

    suspend fun getSnapshot(): PersistedUpdaterState = stateFlow.first()

    suspend fun setTriggerOnAppChange(enabled: Boolean) {
        context.updaterDataStore.edit { it[KEY_TRIGGER_APP_CHANGE] = enabled }
    }

    suspend fun setTriggerOnThemeChange(enabled: Boolean) {
        context.updaterDataStore.edit { it[KEY_TRIGGER_THEME_CHANGE] = enabled }
    }

    suspend fun setSyncThemePark(enabled: Boolean) {
        context.updaterDataStore.edit { it[KEY_SYNC_THEME_PARK] = enabled }
    }

    suspend fun setInstantMonitorEnabled(enabled: Boolean) {
        context.updaterDataStore.edit { it[KEY_INSTANT_MONITOR] = enabled }
    }

    suspend fun setSaveCopyToDownloads(enabled: Boolean) {
        context.updaterDataStore.edit { it[KEY_SAVE_DOWNLOADS] = enabled }
    }

    suspend fun recordSuccess(
        versionCode: Int,
        revisionKey: String,
        appsFingerprint: String,
        packageVersionsJson: String? = null,
        iconCount: Int,
        durationMs: Long,
        silent: Boolean,
        trigger: String,
        message: String,
    ) {
        context.updaterDataStore.edit { prefs ->
            val now = System.currentTimeMillis()
            prefs[KEY_LAST_VERSION_CODE] = versionCode
            prefs[KEY_LAST_REVISION] = revisionKey
            prefs[KEY_LAST_APPS_FINGERPRINT] = appsFingerprint
            if (!packageVersionsJson.isNullOrBlank()) {
                prefs[KEY_LAST_PACKAGE_VERSIONS] = packageVersionsJson
            }
            prefs[KEY_LAST_ICON_COUNT] = iconCount
            prefs[KEY_LAST_SUCCESS_TIME] = now
            prefs[KEY_LAST_SILENT] = silent
            prefs.remove(KEY_LAST_ERROR)

            val updated = prependHistory(
                prefs[KEY_HISTORY_JSON],
                BuildHistoryEntry(
                    timestampMs = now,
                    trigger = trigger,
                    success = true,
                    silent = silent,
                    versionCode = versionCode,
                    iconCount = iconCount,
                    durationMs = durationMs,
                    message = message,
                ),
            )
            prefs[KEY_HISTORY_JSON] = updated
        }
    }

    suspend fun recordFailure(
        versionCode: Int,
        iconCount: Int,
        durationMs: Long,
        trigger: String,
        errorMessage: String,
    ) {
        context.updaterDataStore.edit { prefs ->
            val now = System.currentTimeMillis()
            prefs[KEY_LAST_ERROR] = errorMessage

            val updated = prependHistory(
                prefs[KEY_HISTORY_JSON],
                BuildHistoryEntry(
                    timestampMs = now,
                    trigger = trigger,
                    success = false,
                    silent = false,
                    versionCode = versionCode,
                    iconCount = iconCount,
                    durationMs = durationMs,
                    message = errorMessage,
                ),
            )
            prefs[KEY_HISTORY_JSON] = updated
        }
    }

    private fun prependHistory(existingRaw: String?, entry: BuildHistoryEntry): String {
        val current = if (existingRaw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { json.decodeFromString<List<BuildHistoryEntry>>(existingRaw) }
                .getOrDefault(emptyList())
        }
        val next = (listOf(entry) + current).take(MAX_HISTORY_ITEMS)
        return json.encodeToString(next)
    }

    companion object {
        private const val MAX_HISTORY_ITEMS = 20

        private val KEY_TRIGGER_APP_CHANGE = booleanPreferencesKey("trigger_app_change")
        private val KEY_TRIGGER_THEME_CHANGE = booleanPreferencesKey("trigger_theme_change")
        private val KEY_SYNC_THEME_PARK = booleanPreferencesKey("sync_theme_park")
        private val KEY_INSTANT_MONITOR = booleanPreferencesKey("instant_monitor")
        private val KEY_SAVE_DOWNLOADS = booleanPreferencesKey("save_downloads")

        private val KEY_LAST_VERSION_CODE = intPreferencesKey("last_version_code")
        private val KEY_LAST_REVISION = stringPreferencesKey("last_revision")
        private val KEY_LAST_APPS_FINGERPRINT = stringPreferencesKey("last_apps_fingerprint")
        private val KEY_LAST_PACKAGE_VERSIONS = stringPreferencesKey("last_package_versions")
        private val KEY_LAST_ICON_COUNT = intPreferencesKey("last_icon_count")
        private val KEY_LAST_SUCCESS_TIME = longPreferencesKey("last_success_time")
        private val KEY_LAST_SILENT = booleanPreferencesKey("last_silent")
        private val KEY_LAST_ERROR = stringPreferencesKey("last_error")
        private val KEY_HISTORY_JSON = stringPreferencesKey("history_json")
    }
}
