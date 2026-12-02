package dev.vibecoder.iconpackupdater.engine

import com.android.apksig.ApkSigner
import java.io.BufferedOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Builds a properly 4-byte zipaligned, APK-Signature-Scheme v1/v2/v3 signed icon pack APK
 * from the compiled `pack_template.apk`.
 */
object ApkAssembler {

    private val ICON_SLOT_REGEX = Regex("""^(res/drawable-nodpi(?:-v\d+)?/)ic_(\d{4})\.png$""")
    private val LAUNCHER_ICON_REGEX = Regex("""^res/drawable-[a-z0-9-]+/ic_launcher\.png$""")

    data class AssemblyRequest(
        val templateApkFile: File,
        val outputSignedApkFile: File,
        val workDir: File,
        val versionCode: Int,
        val slotIcons: Map<Int, ByteArray>,
        val appfilterXml: String,
        val drawableXml: String,
        val launcherIconPng: ByteArray?,
        val credentials: SigningCredentials,
    )

    fun assembleAndSign(request: AssemblyRequest): File {
        request.workDir.mkdirs()
        request.outputSignedApkFile.parentFile?.mkdirs()

        val alignedUnsignedApk = File(request.workDir, "aligned_unsigned.apk")
        if (alignedUnsignedApk.exists()) alignedUnsignedApk.delete()

        val appfilterBytes = request.appfilterXml.toByteArray(Charsets.UTF_8)
        val drawableBytes = request.drawableXml.toByteArray(Charsets.UTF_8)

        var iconSlotPrefix = "res/drawable-nodpi-v4/"
        val writtenEntries = HashSet<String>()

        ZipFile(request.templateApkFile).use { templateZip ->
            // Discover the exact compiled resource prefix (e.g. "res/drawable-nodpi-v4/")
            val entriesList = templateZip.entries().toList()
            for (entry in entriesList) {
                val match = ICON_SLOT_REGEX.matchEntire(entry.name)
                if (match != null) {
                    iconSlotPrefix = match.groupValues[1]
                    break
                }
            }

            val countingOut = CountingOutputStream(BufferedOutputStream(alignedUnsignedApk.outputStream(), 65536))
            ZipOutputStream(countingOut).use { zipOut ->
                zipOut.setLevel(6)

                for (entry in entriesList) {
                    val name = entry.name
                    if (entry.isDirectory) continue

                    // Strip existing signature metadata from template
                    if (name.startsWith("META-INF/")) continue

                    // Skip template's placeholder icon slots; we write only used slots below
                    if (ICON_SLOT_REGEX.matches(name)) continue

                    when {
                        name == "AndroidManifest.xml" -> {
                            val original = templateZip.getInputStream(entry).use { it.readBytes() }
                            val patched = AxmlVersionPatcher.patchVersionCode(original, request.versionCode)
                            writeDeflatedEntry(zipOut, name, patched)
                            writtenEntries.add(name)
                        }

                        name == "resources.arsc" -> {
                            // Android 11+ requires resources.arsc to be STORED and 4-byte aligned
                            val raw = templateZip.getInputStream(entry).use { it.readBytes() }
                            writeStoredAlignedEntry(zipOut, countingOut, name, raw, alignment = 4)
                            writtenEntries.add(name)
                        }

                        name == "assets/appfilter.xml" || name == "res/raw/appfilter.xml" -> {
                            writeDeflatedEntry(zipOut, name, appfilterBytes)
                            writtenEntries.add(name)
                        }

                        name == "assets/drawable.xml" || name == "res/raw/drawable.xml" -> {
                            writeDeflatedEntry(zipOut, name, drawableBytes)
                            writtenEntries.add(name)
                        }

                        LAUNCHER_ICON_REGEX.matches(name) && request.launcherIconPng != null -> {
                            writeStoredAlignedEntry(zipOut, countingOut, name, request.launcherIconPng, alignment = 4)
                            writtenEntries.add(name)
                        }

                        else -> {
                            val raw = templateZip.getInputStream(entry).use { it.readBytes() }
                            if (entry.method == ZipEntry.STORED) {
                                writeStoredAlignedEntry(zipOut, countingOut, name, raw, alignment = 4)
                            } else {
                                writeDeflatedEntry(zipOut, name, raw)
                            }
                            writtenEntries.add(name)
                        }
                    }
                }

                // Ensure XML files exist even if template structure changes
                for (path in listOf("assets/appfilter.xml", "res/raw/appfilter.xml")) {
                    if (writtenEntries.add(path)) {
                        writeDeflatedEntry(zipOut, path, appfilterBytes)
                    }
                }
                for (path in listOf("assets/drawable.xml", "res/raw/drawable.xml")) {
                    if (writtenEntries.add(path)) {
                        writeDeflatedEntry(zipOut, path, drawableBytes)
                    }
                }

                // Write all generated icon PNGs (STORED + 4-byte aligned for fast zero-copy loading)
                for ((slotIndex, pngBytes) in request.slotIcons.toSortedMap()) {
                    val entryName = "${iconSlotPrefix}ic_%04d.png".format(slotIndex)
                    writeStoredAlignedEntry(zipOut, countingOut, entryName, pngBytes, alignment = 4)
                }
            }
        }

        // Sign with Google apksig (APK Signature Scheme v1 + v2 + v3)
        val signerConfig = ApkSigner.SignerConfig.Builder(
            "IPS_AUTO_PACK",
            request.credentials.privateKey,
            listOf(request.credentials.certificate),
        ).build()

        val tempSigned = File(request.workDir, "signed_tmp.apk")
        if (tempSigned.exists()) tempSigned.delete()

        ApkSigner.Builder(listOf(signerConfig))
            .setInputApk(alignedUnsignedApk)
            .setOutputApk(tempSigned)
            .setMinSdkVersion(26)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setCreatedBy("Icon Pack Background Updater")
            .build()
            .sign()

        alignedUnsignedApk.delete()

        if (request.outputSignedApkFile.exists()) {
            request.outputSignedApkFile.delete()
        }
        if (!tempSigned.renameTo(request.outputSignedApkFile)) {
            tempSigned.copyTo(request.outputSignedApkFile, overwrite = true)
            tempSigned.delete()
        }

        return request.outputSignedApkFile
    }

    private fun writeDeflatedEntry(zipOut: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name).apply {
            method = ZipEntry.DEFLATED
            time = FIXED_ZIP_TIME_MS
        }
        zipOut.putNextEntry(entry)
        zipOut.write(data)
        zipOut.closeEntry()
    }

    private fun writeStoredAlignedEntry(
        zipOut: ZipOutputStream,
        countingOut: CountingOutputStream,
        name: String,
        data: ByteArray,
        alignment: Int,
    ) {
        zipOut.flush()
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val crc = CRC32().apply { update(data) }.value

        val unpaddedDataOffset = countingOut.bytesWritten + 30L + nameBytes.size
        val padding = ((alignment - (unpaddedDataOffset % alignment)) % alignment).toInt()

        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = data.size.toLong()
            compressedSize = data.size.toLong()
            this.crc = crc
            time = FIXED_ZIP_TIME_MS
            if (padding > 0) {
                extra = ByteArray(padding)
            }
        }
        zipOut.putNextEntry(entry)
        zipOut.write(data)
        zipOut.closeEntry()
    }

    private class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            out.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
            bytesWritten += len
        }
    }

    // Deterministic timestamp (2025-01-01 00:00:00 UTC)
    private const val FIXED_ZIP_TIME_MS = 1735689600000L
}
