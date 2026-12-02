package dev.vibecoder.iconpackupdater.engine

import com.android.apksig.ApkVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class ApkAssemblerPipelineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun keystoreGeneratesValidSelfSignedCertAndPersists() {
        val ksFile = File(tempFolder.root, "test_signing.p12")
        val manager = SelfSignedKeystoreManager(ksFile)

        val first = manager.getOrCreateCredentials()
        first.certificate.checkValidity()
        first.certificate.verify(first.certificate.publicKey)

        val second = SelfSignedKeystoreManager(ksFile).getOrCreateCredentials()
        assertEquals(first.certificate.serialNumber, second.certificate.serialNumber)
        assertEquals(first.certificate.subjectX500Principal, second.certificate.subjectX500Principal)
    }

    @Test
    fun fullApkAssemblyPatchesVersionCodeAlignsAndPassesApksigVerifier() {
        // Locate pack_template.apk synced into app/src/main/assets
        val templateApk = listOf(
            File("src/main/assets/pack_template.apk"),
            File("app/src/main/assets/pack_template.apk"),
        ).firstOrNull { it.exists() }
        assertNotNull("pack_template.apk should exist in assets before running unit tests", templateApk)

        // Ensure template resource paths are un-shortened (not obfuscated by optimizeReleaseResources)
        ZipFile(templateApk!!).use { zf ->
            assertNotNull("Template must keep un-shortened ic_0000.png", zf.getEntry("res/drawable-nodpi-v4/ic_0000.png"))
            assertNotNull("Template must keep un-shortened ic_1499.png", zf.getEntry("res/drawable-nodpi-v4/ic_1499.png"))
            assertNotNull("Template must keep un-shortened ic_launcher.png", zf.getEntry("res/drawable-xxhdpi-v4/ic_launcher.png"))
            assertNotNull("Template must keep un-shortened res/raw/appfilter.xml", zf.getEntry("res/raw/appfilter.xml"))
            assertNotNull("Template must keep un-shortened res/raw/drawable.xml", zf.getEntry("res/raw/drawable.xml"))
        }

        val samplePng = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==",
        )
        val ksManager = SelfSignedKeystoreManager(File(tempFolder.root, "pack.p12"))
        val creds = ksManager.getOrCreateCredentials()

        val outputApk = File(tempFolder.root, "assembled_v42.apk")
        val workDir = File(tempFolder.root, "work")

        ApkAssembler.assembleAndSign(
            ApkAssembler.AssemblyRequest(
                templateApkFile = templateApk!!,
                outputSignedApkFile = outputApk,
                workDir = workDir,
                versionCode = 42,
                slotIcons = mapOf(
                    0 to samplePng,
                    1 to samplePng,
                    2 to samplePng,
                ),
                appfilterXml = """<?xml version="1.0" encoding="UTF-8"?>
<resources>
    <item component=":LAUNCHER_ACTION_APP_DRAWER" drawable="ic_0000" />
    <item component="ComponentInfo{com.example.one/com.example.one.Main}" drawable="ic_0001" />
    <item component="ComponentInfo{com.example.two/com.example.two.Main}" drawable="ic_0002" />
</resources>""",
                drawableXml = """<?xml version="1.0" encoding="UTF-8"?>
<resources>
    <item drawable="ic_0001" />
    <item drawable="ic_0002" />
</resources>""",
                launcherIconPng = samplePng,
                credentials = creds,
            ),
        )

        assertTrue("Output APK should exist", outputApk.exists() && outputApk.length() > 1000)

        // Verify manifest versionCode was patched to 42 and resources.arsc is STORED
        ZipFile(outputApk).use { zf ->
            val manifestEntry = zf.getEntry("AndroidManifest.xml")
            assertNotNull(manifestEntry)
            val manifestBytes = zf.getInputStream(manifestEntry).use { it.readBytes() }
            assertEquals(42, AxmlVersionPatcher.readVersionCode(manifestBytes))

            val arscEntry = zf.getEntry("resources.arsc")
            assertNotNull(arscEntry)
            assertEquals("resources.arsc must be STORED", ZipEntry.STORED, arscEntry.method)

            assertNotNull(zf.getEntry("assets/appfilter.xml"))
            assertNotNull(zf.getEntry("res/raw/appfilter.xml"))
            assertNotNull(zf.getEntry("assets/drawable.xml"))
            assertNotNull(zf.getEntry("res/raw/drawable.xml"))
            assertNotNull(zf.getEntry("res/drawable-nodpi-v4/ic_0000.png"))
            assertNotNull(zf.getEntry("res/drawable-nodpi-v4/ic_0001.png"))
            assertNotNull(zf.getEntry("res/drawable-nodpi-v4/ic_0002.png"))
            assertEquals(null, zf.getEntry("res/drawable-nodpi-v4/ic_0003.png"))
            assertTrue(
                "res/raw/appfilter.xml must contain our custom component mapping",
                zf.getInputStream(zf.getEntry("res/raw/appfilter.xml")).readBytes()
                    .decodeToString().contains("com.example.one"),
            )
        }

        // Verify official Google ApkVerifier accepts v1 + v2 + v3 signatures
        val verificationResult = ApkVerifier.Builder(outputApk)
            .setMinCheckedPlatformVersion(26)
            .build()
            .verify()

        assertTrue(
            "APK failed signature verification: ${verificationResult.allErrors}",
            verificationResult.isVerified,
        )
        assertTrue("APK must be v2 signed", verificationResult.isVerifiedUsingV2Scheme)
        assertTrue("APK must be v3 signed", verificationResult.isVerifiedUsingV3Scheme)
    }
}
