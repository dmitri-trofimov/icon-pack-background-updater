package dev.vibecoder.iconpackupdater.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.vibecoder.iconpackupdater.data.AppLogger
import dev.vibecoder.iconpackupdater.data.TriggerReason
import dev.vibecoder.iconpackupdater.data.UpdaterPreferences
import dev.vibecoder.iconpackupdater.installer.BuildProgress
import dev.vibecoder.iconpackupdater.installer.InstallEventBus
import dev.vibecoder.iconpackupdater.installer.InstallResultReceiver
import dev.vibecoder.iconpackupdater.installer.InstallSubmissionMetadata
import dev.vibecoder.iconpackupdater.installer.PackStatusInspector
import dev.vibecoder.iconpackupdater.installer.SilentPackInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

sealed interface BuildRunOutcome {
    data class Submitted(
        val versionCode: Int,
        val iconCount: Int,
        val silentExpected: Boolean,
        val durationMs: Long,
    ) : BuildRunOutcome

    data class Skipped(val reason: String) : BuildRunOutcome
    data class Failed(val error: String) : BuildRunOutcome
}

class IconPackBuildEngine(private val context: Context) {

    private val ipsClient = IpsProviderClient(context)
    private val scanner = InstalledAppsScanner(context)
    private val inspector = PackStatusInspector(context)
    private val prefs = UpdaterPreferences(context)
    private val installer = SilentPackInstaller(context)
    private val keystoreManager = SelfSignedKeystoreManager(
        File(context.filesDir, "keys/pack_signing.p12"),
    )

    suspend fun runBuildAndInstall(
        trigger: TriggerReason,
        force: Boolean = false,
        onProgress: (BuildProgress) -> Unit = {},
    ): BuildRunOutcome = buildMutex.withLock {
        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            val report: (BuildProgress) -> Unit = { p ->
                InstallEventBus.updateProgress(p)
                onProgress(p)
            }

            try {
                AppLogger.init(context.applicationContext)
                AppLogger.i(TAG, "Build started: trigger=${trigger.name} force=$force")
                report(BuildProgress.Scanning("Checking Icon Pack Studio…"))
                val env = inspector.inspect()
                AppLogger.i(
                    TAG,
                    "Env: ipsInstalled=${env.ipsInstalled} rev=${env.ipsRevision?.combinedKey} " +
                        "canInstall=${env.canRequestPackageInstalls} packInstalled=${env.packInstalled} " +
                        "packVer=${env.packVersionCode} ownedByUs=${env.packOwnedByUs} " +
                        "installer=${env.installerPackageName} batteryUnrestricted=${env.ignoringBatteryOptimizations}",
                )
                if (!env.ipsInstalled) {
                    val err = "Icon Pack Studio is not installed"
                    AppLogger.w(TAG, "Aborting build: $err")
                    prefs.recordFailure(0, 0, elapsed(startedAt), trigger.label, err)
                    report(BuildProgress.Idle)
                    return@withContext BuildRunOutcome.Failed(err)
                }

                val revision = env.ipsRevision
                if (revision == null) {
                    val err = "Could not query Icon Pack Studio theme revision. Open IPS once and apply a theme."
                    AppLogger.w(TAG, "Aborting build: $err")
                    prefs.recordFailure(0, 0, elapsed(startedAt), trigger.label, err)
                    report(BuildProgress.Idle)
                    return@withContext BuildRunOutcome.Failed(err)
                }

                if (!env.canRequestPackageInstalls) {
                    val err = "Grant 'Install unknown apps' permission first"
                    AppLogger.w(TAG, "Aborting build: $err")
                    prefs.recordFailure(0, 0, elapsed(startedAt), trigger.label, err)
                    report(BuildProgress.Idle)
                    return@withContext BuildRunOutcome.Failed(err)
                }

                report(BuildProgress.Scanning("Scanning installed apps…"))
                val scanStart = System.currentTimeMillis()
                val snapshot = scanner.scan()
                val persisted = prefs.getSnapshot()
                AppLogger.i(
                    TAG,
                    "Scanned ${snapshot.apps.size} launchable apps in ${elapsed(scanStart)}ms " +
                        "fp=${snapshot.fingerprint.take(12)} (lastFp=${persisted.sync.lastAppsFingerprint.take(12)})",
                )

                if (!force && env.packInstalled && env.packOwnedByUs) {
                    val revSame = persisted.sync.lastRevisionKey == revision.combinedKey
                    val appsSame = persisted.sync.lastAppsFingerprint == snapshot.fingerprint
                    if (revSame && appsSame) {
                        AppLogger.i(TAG, "Build skipped: revision and app fingerprint unchanged")
                        report(BuildProgress.Idle)
                        return@withContext BuildRunOutcome.Skipped("Already up to date")
                    }
                }

                val appsToRender = snapshot.apps.take(MAX_ICON_SLOTS)
                val revisionCacheDir = prepareRevisionCache(revision.combinedKey)

                val slotIcons = LinkedHashMap<Int, ByteArray>()
                val appfilterEntries = ArrayList<Pair<String, String>>(appsToRender.size + 1)
                val drawableEntries = ArrayList<String>(appsToRender.size)
                val previewCandidates = ArrayList<Pair<LaunchableApp, ByteArray>>()
                val failedApps = ArrayList<String>()

                var slotIndex = 1
                var cachedHits = 0
                var freshRendered = 0
                val total = appsToRender.size
                val renderStart = System.currentTimeMillis()

                for ((index, app) in appsToRender.withIndex()) {
                    if (index == 0 || index % 5 == 0 || index == total - 1) {
                        report(
                            BuildProgress.RenderingIcons(
                                completed = index,
                                total = total,
                                cachedCount = cachedHits,
                            ),
                        )
                    }

                    val cacheFile = File(revisionCacheDir, cacheFileName(app))
                    val pngBytes = if (cacheFile.exists() && cacheFile.length() > 16) {
                        cachedHits++
                        cacheFile.readBytes()
                    } else {
                        val rendered = ipsClient.renderAppIcon(
                            packageName = app.packageName,
                            activityName = app.activityName,
                            iconSizePx = IpsProviderClient.DEFAULT_ICON_SIZE_PX,
                        )
                        if (rendered != null) {
                            freshRendered++
                            runCatching { cacheFile.writeBytes(rendered) }
                        } else {
                            failedApps.add(app.packageName)
                        }
                        rendered
                    }

                    if (pngBytes != null) {
                        val drawableName = "ic_%04d".format(slotIndex)
                        slotIcons[slotIndex] = pngBytes
                        appfilterEntries.add(
                            "ComponentInfo{${app.packageName}/${app.activityName}}" to drawableName,
                        )
                        drawableEntries.add(drawableName)
                        if (previewCandidates.size < 12 || app.packageName in PREFERRED_PREVIEW_PACKAGES) {
                            previewCandidates.add(app to pngBytes)
                        }
                        slotIndex++
                    }
                }

                AppLogger.i(
                    TAG,
                    "Icon phase done in ${elapsed(renderStart)}ms: total=$total ok=${appfilterEntries.size} " +
                        "cached=$cachedHits rendered=$freshRendered failed=${failedApps.size}" +
                        if (failedApps.isNotEmpty()) " sampleFailed=${failedApps.take(5)}" else "",
                )

                report(
                    BuildProgress.RenderingIcons(
                        completed = total,
                        total = total,
                        cachedCount = cachedHits,
                    ),
                )

                if (slotIcons.isEmpty()) {
                    val err = "Icon Pack Studio returned 0 icons. Make sure a theme is active in IPS."
                    prefs.recordFailure(0, 0, elapsed(startedAt), trigger.label, err)
                    report(BuildProgress.Idle)
                    return@withContext BuildRunOutcome.Failed(err)
                }

                // Select up to 4 preview icons for launcher mosaic + dashboard card
                val selectedPreviews = pickPreviewIcons(previewCandidates)
                savePreviewIcons(selectedPreviews)
                val mosaicLauncherPng = buildMosaicIconPng(selectedPreviews) ?: selectedPreviews.firstOrNull()

                if (mosaicLauncherPng != null) {
                    slotIcons[0] = mosaicLauncherPng
                }

                val appfilterXml = buildAppfilterXml(
                    includeDrawerSlot = mosaicLauncherPng != null,
                    mappings = appfilterEntries,
                )
                val drawableXml = buildDrawableXml(drawableEntries)

                report(BuildProgress.Packaging("Assembling & signing APK…"))

                val templateApk = ensureTemplateExtracted()
                val nextVersionCode = maxOf(
                    env.packVersionCode + 1,
                    persisted.sync.lastInstalledVersionCode + 1,
                    1,
                )

                val buildsDir = File(context.filesDir, "builds").apply { mkdirs() }
                // Clean up older staged APKs
                buildsDir.listFiles()?.forEach { old -> runCatching { old.delete() } }

                val outputApk = File(buildsDir, "ips_auto_pack_v$nextVersionCode.apk")
                val workDir = File(context.cacheDir, "apk_build_work")

                val credentials = keystoreManager.getOrCreateCredentials()
                val packStart = System.currentTimeMillis()
                ApkAssembler.assembleAndSign(
                    ApkAssembler.AssemblyRequest(
                        templateApkFile = templateApk,
                        outputSignedApkFile = outputApk,
                        workDir = workDir,
                        versionCode = nextVersionCode,
                        slotIcons = slotIcons,
                        appfilterXml = appfilterXml,
                        drawableXml = drawableXml,
                        launcherIconPng = mosaicLauncherPng,
                        credentials = credentials,
                    ),
                )
                AppLogger.i(
                    TAG,
                    "Assembled & signed v$nextVersionCode in ${elapsed(packStart)}ms " +
                        "(size=${outputApk.length()}B, slots=${slotIcons.size})",
                )

                if (persisted.settings.saveCopyToDownloads) {
                    runCatching { copyApkToDownloads(outputApk, nextVersionCode) }
                        .onSuccess { AppLogger.i(TAG, "Copied APK to Download/IconPackUpdater/IPS-Auto-Pack-v$nextVersionCode.apk") }
                        .onFailure { AppLogger.w(TAG, "Failed to copy APK to Downloads", it) }
                }

                val currentPackageVersions = snapshot.apps.associate { it.packageName to it.versionCode }
                val previousPackageVersions = persisted.sync.lastPackageVersions
                val changedPackages = if (previousPackageVersions.isNotEmpty()) {
                    currentPackageVersions.entries
                        .filter { (pkg, ver) -> previousPackageVersions[pkg] != ver }
                        .map { it.key }
                } else {
                    emptyList()
                }
                if (changedPackages.isNotEmpty()) {
                    AppLogger.i(TAG, "Detected ${changedPackages.size} added/updated package(s): $changedPackages")
                }
                runCatching {
                    File(context.filesDir, InstallResultReceiver.PENDING_PKG_VERSIONS_FILE)
                        .writeText(Json.encodeToString(currentPackageVersions))
                }

                val durationMs = elapsed(startedAt)
                val silentExpected = env.packInstalled && env.packOwnedByUs
                report(BuildProgress.Installing(silentExpected = silentExpected))

                installer.submitInstall(
                    apkFile = outputApk,
                    metadata = InstallSubmissionMetadata(
                        versionCode = nextVersionCode,
                        iconCount = appfilterEntries.size,
                        revisionKey = revision.combinedKey,
                        appsFingerprint = snapshot.fingerprint,
                        triggerLabel = trigger.label,
                        buildDurationMs = durationMs,
                        expectedSilent = silentExpected,
                        apkPath = outputApk.absolutePath,
                        changedPackages = changedPackages,
                    ),
                )

                BuildRunOutcome.Submitted(
                    versionCode = nextVersionCode,
                    iconCount = appfilterEntries.size,
                    silentExpected = silentExpected,
                    durationMs = durationMs,
                )
            } catch (t: Throwable) {
                AppLogger.e(TAG, "Build pipeline failed after ${elapsed(startedAt)}ms", t)
                val err = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                prefs.recordFailure(0, 0, elapsed(startedAt), trigger.label, err)
                report(BuildProgress.Idle)
                BuildRunOutcome.Failed(err)
            }
        }
    }

    private fun prepareRevisionCache(revisionKey: String): File {
        val safeName = revisionKey.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "default" }
        val root = File(context.cacheDir, "icon_cache").apply { mkdirs() }
        root.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name != safeName) {
                child.deleteRecursively()
            }
        }
        return File(root, safeName).apply { mkdirs() }
    }

    private fun cacheFileName(app: LaunchableApp): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${app.packageName}|${app.activityName}|${app.versionCode}|${IpsProviderClient.DEFAULT_ICON_SIZE_PX}".toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) } + ".png"
    }

    private fun ensureTemplateExtracted(): File {
        val outFile = File(context.cacheDir, "pack_template_v1.apk")
        context.assets.open(TEMPLATE_ASSET_NAME).use { input ->
            val assetBytes = input.readBytes()
            if (!outFile.exists() || outFile.length() != assetBytes.size.toLong()) {
                outFile.writeBytes(assetBytes)
            }
        }
        return outFile
    }

    private fun pickPreviewIcons(candidates: List<Pair<LaunchableApp, ByteArray>>): List<ByteArray> {
        val preferred = candidates
            .filter { it.first.packageName in PREFERRED_PREVIEW_PACKAGES }
            .distinctBy { it.first.packageName }
            .map { it.second }
        if (preferred.size >= 4) return preferred.take(4)

        val fallback = candidates
            .filterNot { it.first.packageName in PREFERRED_PREVIEW_PACKAGES }
            .map { it.second }
        return (preferred + fallback).take(4)
    }

    private fun savePreviewIcons(previews: List<ByteArray>) {
        val dir = File(context.filesDir, PREVIEW_DIR_NAME).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        previews.forEachIndexed { idx, bytes ->
            runCatching { File(dir, "preview_$idx.png").writeBytes(bytes) }
        }
    }

    private fun buildMosaicIconPng(icons: List<ByteArray>): ByteArray? {
        if (icons.isEmpty()) return null
        val bitmaps = icons.mapNotNull {
            runCatching { BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull()
        }
        if (bitmaps.isEmpty()) return null

        val size = 256
        val result = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        try {
            if (bitmaps.size == 1) {
                canvas.drawBitmap(bitmaps[0], null, Rect(12, 12, size - 12, size - 12), paint)
            } else {
                val pad = 16
                val gap = 12
                val cell = (size - pad * 2 - gap) / 2
                val slots = listOf(
                    Rect(pad, pad, pad + cell, pad + cell),
                    Rect(pad + cell + gap, pad, pad + cell * 2 + gap, pad + cell),
                    Rect(pad, pad + cell + gap, pad + cell, pad + cell * 2 + gap),
                    Rect(pad + cell + gap, pad + cell + gap, pad + cell * 2 + gap, pad + cell * 2 + gap),
                )
                bitmaps.take(4).forEachIndexed { i, bmp ->
                    canvas.drawBitmap(bmp, null, slots[i], paint)
                }
            }
            val out = ByteArrayOutputStream()
            result.compress(Bitmap.CompressFormat.PNG, 100, out)
            return out.toByteArray()
        } finally {
            result.recycle()
            bitmaps.forEach { it.recycle() }
        }
    }

    private fun copyApkToDownloads(apkFile: File, versionCode: Int) {
        val fileName = "IPS-Auto-Pack-v$versionCode.apk"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/IconPackUpdater")
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return
            context.contentResolver.openOutputStream(uri)?.use { out ->
                apkFile.inputStream().use { it.copyTo(out) }
            }
        }
    }

    private fun buildAppfilterXml(
        includeDrawerSlot: Boolean,
        mappings: List<Pair<String, String>>,
    ): String {
        val sb = StringBuilder(mappings.size * 96 + 128)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<resources>\n")
        if (includeDrawerSlot) {
            sb.append("    <item component=\":LAUNCHER_ACTION_APP_DRAWER\" drawable=\"ic_0000\" />\n")
        }
        for ((component, drawable) in mappings) {
            sb.append("    <item component=\"")
            sb.append(escapeXml(component))
            sb.append("\" drawable=\"")
            sb.append(drawable)
            sb.append("\" />\n")
        }
        sb.append("</resources>\n")
        return sb.toString()
    }

    private fun buildDrawableXml(drawables: List<String>): String {
        val sb = StringBuilder(drawables.size * 32 + 96)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<resources>\n")
        for (name in drawables) {
            sb.append("    <item drawable=\"")
            sb.append(name)
            sb.append("\" />\n")
        }
        sb.append("</resources>\n")
        return sb.toString()
    }

    private fun escapeXml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun elapsed(startedAt: Long): Long = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)

    companion object {
        private const val TAG = "IconPackBuildEngine"
        private const val TEMPLATE_ASSET_NAME = "pack_template.apk"
        private const val MAX_ICON_SLOTS = 1499
        const val PREVIEW_DIR_NAME = "preview"

        private val buildMutex = Mutex()

        private val PREFERRED_PREVIEW_PACKAGES = setOf(
            "com.android.settings",
            "com.android.chrome",
            "com.android.vending",
            "com.sec.android.app.camera",
            "com.sec.android.gallery3d",
            "com.google.android.gm",
            "com.google.android.apps.maps",
            "com.google.android.youtube",
            "com.samsung.android.dialer",
            "com.samsung.android.messaging",
            "org.telegram.messenger",
            "com.whatsapp",
        )
    }
}
