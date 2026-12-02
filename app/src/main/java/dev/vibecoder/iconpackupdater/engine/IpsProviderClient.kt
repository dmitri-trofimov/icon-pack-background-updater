package dev.vibecoder.iconpackupdater.engine

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import dev.vibecoder.iconpackupdater.data.AppLogger
import org.json.JSONObject

data class IpsRevision(
    val homeScreenRevision: String,
    val drawerRevision: String,
) {
    val combinedKey: String
        get() = "${drawerRevision}_${homeScreenRevision}"

    val shortDisplay: String
        get() = drawerRevision.take(8).ifEmpty { homeScreenRevision.take(8) }
}

/**
 * Client for Icon Pack Studio's exported `IconGeneratorProvider`
 * (`content://ginlemon.iconpackstudio.iconprovider`).
 */
class IpsProviderClient(private val context: Context) {

    fun isIpsInstalled(): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    IPS_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(IPS_PACKAGE, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun getIconsRevision(): IpsRevision? {
        return try {
            val bundle = context.contentResolver.call(
                PROVIDER_BASE_URI,
                METHOD_GET_ICONS_REVISION,
                null,
                null,
            ) ?: return null
            val homeRev = bundle.getString(KEY_HOME_REVISION).orEmpty()
            val drawerRev = bundle.getString(KEY_DRAWER_REVISION).orEmpty()
            if (homeRev.isEmpty() && drawerRev.isEmpty()) return null
            IpsRevision(homeScreenRevision = homeRev, drawerRevision = drawerRev)
        } catch (t: Throwable) {
            AppLogger.w(TAG, "getIconsRevision failed", t)
            null
        }
    }

    /**
     * Queries IPS to render a PNG icon for the given app activity using the currently active theme.
     */
    fun renderAppIcon(
        packageName: String,
        activityName: String,
        iconSizePx: Int = DEFAULT_ICON_SIZE_PX,
        userId: Int = 0,
    ): ByteArray? {
        val configJson = buildAppConfigJson(
            packageName = packageName,
            activityName = activityName,
            iconSizePx = iconSizePx,
            userId = userId,
        )

        val fileUriString = try {
            context.contentResolver.query(
                ICON_QUERY_URI,
                null,
                null,
                arrayOf(configJson),
                null,
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val col = cursor.getColumnIndex(COL_FILE_URI)
                if (col < 0) return@use null
                cursor.getString(col)?.takeIf { it.isNotBlank() }
            }
        } catch (t: Throwable) {
            AppLogger.w(TAG, "Icon query failed for $packageName/$activityName", t)
            null
        } ?: return null

        return try {
            context.contentResolver.openInputStream(Uri.parse(fileUriString))?.use { input ->
                val bytes = input.readBytes()
                if (bytes.size >= 8) bytes else null
            }
        } catch (t: Throwable) {
            AppLogger.w(TAG, "Reading icon stream failed for $packageName/$activityName ($fileUriString)", t)
            null
        }
    }

    companion object {
        private const val TAG = "IpsProviderClient"
        const val IPS_PACKAGE = "ginlemon.iconpackstudio"
        private const val AUTHORITY = "ginlemon.iconpackstudio.iconprovider"
        private val PROVIDER_BASE_URI: Uri = Uri.parse("content://$AUTHORITY")
        private val ICON_QUERY_URI: Uri = Uri.parse("content://$AUTHORITY/icon/")

        private const val METHOD_GET_ICONS_REVISION = "getIconsRevision"
        private const val KEY_HOME_REVISION = "homeScreenRevision"
        private const val KEY_DRAWER_REVISION = "drawerRevision"
        private const val COL_FILE_URI = "fileuri"

        const val DEFAULT_ICON_SIZE_PX = 192

        internal fun buildAppConfigJson(
            packageName: String,
            activityName: String,
            iconSizePx: Int = DEFAULT_ICON_SIZE_PX,
            userId: Int = 0,
        ): String {
            val inner = JSONObject().apply {
                put("userid", userId)
                put("size", iconSizePx.toDouble())
                put("action", -1)
                put("isBubble", false)
                put("placement", "")
                put("layout2", -1)
                put("inputFileName", "")
                put("packageName", packageName)
                put("activityName", activityName)
            }
            return JSONObject().apply {
                put("version", "1")
                put("modelName", "AppConfig")
                put("config", inner)
            }.toString()
        }
    }
}
