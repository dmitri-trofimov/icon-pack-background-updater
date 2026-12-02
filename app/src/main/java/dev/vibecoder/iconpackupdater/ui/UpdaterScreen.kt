package dev.vibecoder.iconpackupdater.ui

import android.graphics.Bitmap
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.vibecoder.iconpackupdater.data.BuildHistoryEntry
import dev.vibecoder.iconpackupdater.installer.BuildProgress
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdaterScreen(
    state: UpdaterUiState,
    snackbarHostState: SnackbarHostState,
    onRefresh: () -> Unit,
    onPrimaryAction: () -> Unit,
    onOpenUnknownSources: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenIps: () -> Unit,
    onToggleAppTrigger: (Boolean) -> Unit,
    onToggleThemeTrigger: (Boolean) -> Unit,
    onToggleSyncThemePark: (Boolean) -> Unit,
    onToggleInstantMonitor: (Boolean) -> Unit,
    onToggleSaveDownloads: (Boolean) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            MediumTopAppBar(
                title = {
                    Text(
                        text = "Icon Pack Updater",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh status",
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "hero") {
                HeroStatusCard(
                    state = state,
                    onPrimaryAction = onPrimaryAction,
                )
            }

            item(key = "setup") {
                SetupChecklistCard(
                    state = state,
                    onOpenUnknownSources = onOpenUnknownSources,
                    onRequestBatteryUnrestricted = onRequestBatteryUnrestricted,
                    onRequestNotifications = onRequestNotifications,
                    onOpenIps = onOpenIps,
                )
            }

            item(key = "triggers") {
                TriggersCard(
                    state = state,
                    onToggleAppTrigger = onToggleAppTrigger,
                    onToggleThemeTrigger = onToggleThemeTrigger,
                    onToggleSyncThemePark = onToggleSyncThemePark,
                    onToggleInstantMonitor = onToggleInstantMonitor,
                    onToggleSaveDownloads = onToggleSaveDownloads,
                )
            }

            item(key = "history") {
                HistoryCard(history = state.persisted.sync.history)
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun HeroStatusCard(
    state: UpdaterUiState,
    onPrimaryAction: () -> Unit,
) {
    val env = state.env
    val sync = state.persisted.sync
    val progress = state.progress
    val isBusy = progress !is BuildProgress.Idle

    val targetContainerColor = when {
        !env.ipsInstalled || sync.lastErrorMessage != null -> MaterialTheme.colorScheme.errorContainer
        env.silentUpdatesReady && !state.drift.hasAnyChange -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.tertiaryContainer
    }
    val targetContentColor = when {
        !env.ipsInstalled || sync.lastErrorMessage != null -> MaterialTheme.colorScheme.onErrorContainer
        env.silentUpdatesReady && !state.drift.hasAnyChange -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onTertiaryContainer
    }

    val containerColor by animateColorAsState(targetContainerColor, label = "heroContainer")
    val contentColor by animateColorAsState(targetContentColor, label = "heroContent")

    val headline = when {
        isBusy -> when (progress) {
            is BuildProgress.Scanning -> "Scanning…"
            is BuildProgress.RenderingIcons -> "Rendering icons"
            is BuildProgress.Packaging -> "Building APK…"
            is BuildProgress.Installing -> if (progress.silentExpected) "Updating silently…" else "Installing…"
            BuildProgress.Idle -> ""
        }
        !env.ipsInstalled -> "Icon Pack Studio missing"
        !env.canRequestPackageInstalls -> "Install permission needed"
        !env.packInstalled -> "Ready for first install"
        !env.packOwnedByUs -> "Reinstall pack to unlock silent mode"
        state.drift.hasAnyChange -> when {
            state.drift.appsChanged && state.drift.themeChanged -> "Apps & theme changed"
            state.drift.themeChanged -> "IPS theme changed"
            else -> "Installed apps changed"
        }
        else -> "Silent updates active"
    }

    val subtitle = buildString {
        if (env.packInstalled) {
            append("IPS Auto Pack v${env.packVersionCode}")
            if (sync.lastIconCount > 0) append(" • ${sync.lastIconCount} icons")
        } else {
            append("Generates dev.vibecoder.iconpackupdater.pack")
            if (state.drift.detectedAppCount > 0) append(" • ${state.drift.detectedAppCount} apps")
        }
        env.ipsRevision?.shortDisplay?.takeIf { it.isNotBlank() }?.let { rev ->
            append("\nTheme rev $rev")
        }
        if (sync.lastSuccessTimeMs > 0L) {
            val rel = DateUtils.getRelativeTimeSpanString(
                sync.lastSuccessTimeMs,
                System.currentTimeMillis(),
                DateUtils.MINUTE_IN_MILLIS,
            )
            append(" • Synced $rel")
        }
    }

    val buttonLabel = when {
        isBusy -> "Working…"
        !env.ipsInstalled -> "Open Icon Pack Studio"
        !env.canRequestPackageInstalls -> "Allow Unknown Apps"
        !env.packInstalled || !env.packOwnedByUs -> "Build & Install Icon Pack"
        state.drift.hasAnyChange -> "Sync Changes Silently"
        else -> "Rebuild & Update Now"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = RoundedCornerShape(28.dp),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                IconMosaicPreview(
                    bitmaps = state.previewBitmaps,
                    tint = contentColor,
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor.copy(alpha = 0.85f),
                    )
                }
            }

            if (sync.lastErrorMessage != null && !isBusy) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.35f),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = sync.lastErrorMessage,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }

            AnimatedVisibility(visible = isBusy) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (progress) {
                        is BuildProgress.RenderingIcons -> {
                            LinearProgressIndicator(
                                progress = { progress.fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                            )
                            Text(
                                text = "${progress.completed} / ${progress.total} icons (${progress.cachedCount} cached)",
                                style = MaterialTheme.typography.labelMedium,
                                color = contentColor.copy(alpha = 0.85f),
                            )
                        }
                        is BuildProgress.Scanning -> {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                            )
                            Text(
                                text = progress.message,
                                style = MaterialTheme.typography.labelMedium,
                                color = contentColor.copy(alpha = 0.85f),
                            )
                        }
                        is BuildProgress.Packaging -> {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                            )
                            Text(
                                text = progress.message,
                                style = MaterialTheme.typography.labelMedium,
                                color = contentColor.copy(alpha = 0.85f),
                            )
                        }
                        is BuildProgress.Installing -> {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(CircleShape),
                            )
                            Text(
                                text = if (progress.silentExpected) {
                                    "Applying silent PackageInstaller update…"
                                } else {
                                    "Opening one-time system install dialog…"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                color = contentColor.copy(alpha = 0.85f),
                            )
                        }
                        BuildProgress.Idle -> Unit
                    }
                }
            }

            Button(
                onClick = onPrimaryAction,
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
            ) {
                Icon(
                    imageVector = if (env.silentUpdatesReady) Icons.Rounded.Sync else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = buttonLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun IconMosaicPreview(
    bitmaps: List<Bitmap>,
    tint: Color,
) {
    // Nested corner radius: outer 20.dp - padding 8.dp = inner 12.dp (M3 rule)
    Surface(
        modifier = Modifier.size(72.dp),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
    ) {
        if (bitmaps.isEmpty()) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.GridView,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(32.dp),
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PreviewTile(bitmaps.getOrNull(0), Modifier.weight(1f))
                    PreviewTile(bitmaps.getOrNull(1), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PreviewTile(bitmaps.getOrNull(2), Modifier.weight(1f))
                    PreviewTile(bitmaps.getOrNull(3), Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun PreviewTile(bitmap: Bitmap?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun SetupChecklistCard(
    state: UpdaterUiState,
    onOpenUnknownSources: () -> Unit,
    onRequestBatteryUnrestricted: () -> Unit,
    onRequestNotifications: () -> Unit,
    onOpenIps: () -> Unit,
) {
    val env = state.env
    val allReady = env.silentUpdatesReady && env.ignoringBatteryOptimizations && env.notificationsGranted
    var expanded by remember(allReady) { mutableStateOf(!allReady) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (allReady) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = if (allReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary,
                    )
                    Text(
                        text = if (allReady) "All permissions & setup ready" else "Setup checklist",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse" else "Expand",
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ChecklistRow(
                        icon = Icons.Rounded.Palette,
                        title = "Icon Pack Studio",
                        subtitle = when {
                            !env.ipsInstalled -> "Not installed"
                            env.ipsRevision == null -> "Installed — open IPS once to apply a theme"
                            else -> "Connected (rev ${env.ipsRevision.shortDisplay})"
                        },
                        ok = env.ipsInstalled && env.ipsRevision != null,
                        actionLabel = if (!env.ipsInstalled || env.ipsRevision == null) "Open" else null,
                        onAction = onOpenIps,
                    )

                    ChecklistRow(
                        icon = Icons.Rounded.InstallMobile,
                        title = "Install unknown apps",
                        subtitle = if (env.canRequestPackageInstalls) {
                            "Granted"
                        } else {
                            "Required to install & update the generated pack"
                        },
                        ok = env.canRequestPackageInstalls,
                        actionLabel = if (!env.canRequestPackageInstalls) "Allow" else null,
                        onAction = onOpenUnknownSources,
                    )

                    ChecklistRow(
                        icon = Icons.Rounded.CheckCircle,
                        title = "Initial pack ownership",
                        subtitle = when {
                            env.packOwnedByUs -> "Installed by this app — silent updates unlocked"
                            env.packInstalled -> "Installed by ${env.installerPackageName ?: "another app"} — uninstall once"
                            else -> "Tap 'Build & Install Icon Pack' above once"
                        },
                        ok = env.packOwnedByUs,
                        actionLabel = null,
                        onAction = {},
                    )

                    ChecklistRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "Unrestricted battery (One UI)",
                        subtitle = if (env.ignoringBatteryOptimizations) {
                            "Unrestricted — won't be put to sleep"
                        } else {
                            "Recommended so Samsung doesn't pause background sync"
                        },
                        ok = env.ignoringBatteryOptimizations,
                        actionLabel = if (!env.ignoringBatteryOptimizations) "Allow" else null,
                        onAction = onRequestBatteryUnrestricted,
                    )

                    ChecklistRow(
                        icon = Icons.Rounded.Notifications,
                        title = "Notifications",
                        subtitle = if (env.notificationsGranted) {
                            "Allowed"
                        } else {
                            "Used for build progress & one-time install prompts"
                        },
                        ok = env.notificationsGranted,
                        actionLabel = if (!env.notificationsGranted) "Allow" else null,
                        onAction = onRequestNotifications,
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ok: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (actionLabel != null) {
            FilledTonalButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(actionLabel)
            }
        } else if (ok) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Ready",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun TriggersCard(
    state: UpdaterUiState,
    onToggleAppTrigger: (Boolean) -> Unit,
    onToggleThemeTrigger: (Boolean) -> Unit,
    onToggleSyncThemePark: (Boolean) -> Unit,
    onToggleInstantMonitor: (Boolean) -> Unit,
    onToggleSaveDownloads: (Boolean) -> Unit,
) {
    val settings = state.persisted.settings

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Auto-update triggers",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = 8.dp),
            )

            ToggleSettingRow(
                icon = Icons.Rounded.Apps,
                title = "When apps are installed or updated",
                subtitle = "Reuses cached icons for unchanged apps and updates only new ones",
                checked = settings.triggerOnAppChange,
                onCheckedChange = onToggleAppTrigger,
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            ToggleSettingRow(
                icon = Icons.Rounded.Palette,
                title = "When IPS theme changes",
                subtitle = "Monitors Icon Pack Studio revision via IconGeneratorProvider",
                checked = settings.triggerOnThemeChange,
                onCheckedChange = onToggleThemeTrigger,
            )

            if (state.env.themeParkInstalled) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 6.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                )

                ToggleSettingRow(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "Refresh Samsung Theme Park",
                    subtitle = "Automatically updates Recents icons for newly installed apps after rebuild",
                    checked = settings.syncThemePark,
                    onCheckedChange = onToggleSyncThemePark,
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            ToggleSettingRow(
                icon = Icons.Rounded.Bolt,
                title = "Instant background monitor",
                subtitle = "Reacts within ~5s using a silent notification. Off = checks every 15 min with no persistent notification",
                checked = settings.instantMonitorEnabled,
                onCheckedChange = onToggleInstantMonitor,
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 6.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            ToggleSettingRow(
                icon = Icons.Rounded.Download,
                title = "Also save APK to Downloads",
                subtitle = "Saves a backup copy in Download/IconPackUpdater/",
                checked = settings.saveCopyToDownloads,
                onCheckedChange = onToggleSaveDownloads,
            )
        }
    }
}

@Composable
private fun ToggleSettingRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun HistoryCard(history: List<BuildHistoryEntry>) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "Recent activity",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (history.isEmpty()) {
                Text(
                    text = "No builds yet. Build and install your icon pack once above, then background updates will appear here.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                history.take(8).forEachIndexed { idx, entry ->
                    if (idx > 0) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                    }
                    HistoryEntryRow(entry)
                }
            }
        }
    }
}

@Composable
private fun HistoryEntryRow(entry: BuildHistoryEntry) {
    val relTime = DateUtils.getRelativeTimeSpanString(
        entry.timestampMs,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
    ).toString()

    val durationSec = String.format(Locale.US, "%.1fs", entry.durationMs / 1000.0)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = if (entry.success) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = if (entry.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.trigger,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                if (entry.success && entry.silent) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = "Silent",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "$relTime • $durationSec",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
        }
    }
}
