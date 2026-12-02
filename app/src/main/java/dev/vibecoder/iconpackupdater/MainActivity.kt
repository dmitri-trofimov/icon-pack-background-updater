package dev.vibecoder.iconpackupdater

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.vibecoder.iconpackupdater.engine.IpsProviderClient
import dev.vibecoder.iconpackupdater.installer.InstallEventBus
import dev.vibecoder.iconpackupdater.installer.InstallUiEvent
import dev.vibecoder.iconpackupdater.ui.UpdaterScreen
import dev.vibecoder.iconpackupdater.ui.UpdaterViewModel
import dev.vibecoder.iconpackupdater.ui.theme.UpdaterTheme

class MainActivity : ComponentActivity() {

    private val viewModel: UpdaterViewModel by viewModels()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.refreshEnvironment()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            UpdaterTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                val snackbarHostState = remember { SnackbarHostState() }

                LaunchedEffect(Unit) {
                    InstallEventBus.events.collect { event ->
                        when (event) {
                            is InstallUiEvent.UserConfirmationRequired -> {
                                runCatching { startActivity(event.confirmIntent) }
                            }
                            is InstallUiEvent.Completed -> {
                                viewModel.refreshEnvironment()
                                val mode = if (event.silent) "Silently updated" else "Installed"
                                snackbarHostState.showSnackbar(
                                    "$mode IPS Auto Pack v${event.versionCode} (${event.iconCount} icons)",
                                )
                            }
                            is InstallUiEvent.Failed -> {
                                viewModel.refreshEnvironment()
                                snackbarHostState.showSnackbar(event.message)
                            }
                        }
                    }
                }

                UpdaterScreen(
                    state = uiState,
                    snackbarHostState = snackbarHostState,
                    onRefresh = { viewModel.refreshEnvironment(autoSyncIfNeeded = false) },
                    onPrimaryAction = {
                        val env = uiState.env
                        when {
                            !env.ipsInstalled -> openIconPackStudio()
                            !env.canRequestPackageInstalls -> openUnknownAppSourcesSettings()
                            else -> viewModel.triggerManualUpdate()
                        }
                    },
                    onOpenUnknownSources = ::openUnknownAppSourcesSettings,
                    onRequestBatteryUnrestricted = ::requestIgnoreBatteryOptimizations,
                    onRequestNotifications = ::requestNotificationPermission,
                    onOpenIps = ::openIconPackStudio,
                    onToggleAppTrigger = viewModel::setTriggerOnAppChange,
                    onToggleThemeTrigger = viewModel::setTriggerOnThemeChange,
                    onToggleSyncThemePark = viewModel::setSyncThemePark,
                    onToggleInstantMonitor = { enabled ->
                        if (enabled && !uiState.env.notificationsGranted) {
                            requestNotificationPermission()
                        }
                        viewModel.setInstantMonitorEnabled(enabled)
                    },
                    onToggleSaveDownloads = viewModel::setSaveCopyToDownloads,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        InstallEventBus.isUiForeground = true
        viewModel.refreshEnvironment(autoSyncIfNeeded = false)
    }

    override fun onPause() {
        InstallEventBus.isUiForeground = false
        super.onPause()
    }

    private fun openUnknownAppSourcesSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }
    }

    @SuppressLint("BatteryLife")
    private fun requestIgnoreBatteryOptimizations() {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName"),
        )
        runCatching { startActivity(intent) }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openIconPackStudio() {
        val launch = packageManager.getLaunchIntentForPackage(IpsProviderClient.IPS_PACKAGE)
        if (launch != null) {
            runCatching { startActivity(launch) }
        } else {
            val market = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("market://details?id=${IpsProviderClient.IPS_PACKAGE}"),
            )
            runCatching { startActivity(market) }
        }
    }
}
