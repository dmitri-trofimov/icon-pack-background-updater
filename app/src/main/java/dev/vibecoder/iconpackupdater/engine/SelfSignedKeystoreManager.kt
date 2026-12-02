package dev.vibecoder.iconpackupdater.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class SigningCredentials(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
)

/**
 * Generates and persists a unique per-device RSA-2048 signing key and self-signed X.509 v3
 * certificate in a PKCS#12 keystore inside app-private storage.
 */
class SelfSignedKeystoreManager(
    private val keystoreFile: File,
) {
    private val lock = Any()

    fun getOrCreateCredentials(): SigningCredentials = synchronized(lock) {
        if (keystoreFile.exists() && keystoreFile.length() > 0) {
            return@synchronized loadCredentials()
        }
        val credentials = generateFreshCredentials()
        saveCredentials(credentials)
        credentials
    }

    private fun loadCredentials(): SigningCredentials {
        val ks = KeyStore.getInstance(KEYSTORE_TYPE)
        keystoreFile.inputStream().use { ks.load(it, KEYSTORE_PASSWORD) }
        val key = ks.getKey(KEY_ALIAS, KEYSTORE_PASSWORD) as PrivateKey
        val cert = ks.getCertificate(KEY_ALIAS) as X509Certificate
        return SigningCredentials(key, cert)
    }

    private fun saveCredentials(credentials: SigningCredentials) {
        keystoreFile.parentFile?.mkdirs()
        val ks = KeyStore.getInstance(KEYSTORE_TYPE)
        ks.load(null, KEYSTORE_PASSWORD)
        ks.setKeyEntry(
            KEY_ALIAS,
            credentials.privateKey,
            KEYSTORE_PASSWORD,
            arrayOf(credentials.certificate),
        )
        val tmp = File(keystoreFile.parentFile, "${keystoreFile.name}.tmp")
        tmp.outputStream().use { ks.store(it, KEYSTORE_PASSWORD) }
        if (!tmp.renameTo(keystoreFile)) {
            tmp.copyTo(keystoreFile, overwrite = true)
            tmp.delete()
        }
    }

    private fun generateFreshCredentials(): SigningCredentials {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val nowMs = System.currentTimeMillis()
        val notBefore = Date(nowMs - 24L * 60L * 60L * 1000L) // 1 day in the past to avoid clock skew
        val notAfter = Date(nowMs + 30L * 365L * 24L * 60L * 60L * 1000L) // +30 years

        val serial = BigInteger(120, SecureRandom()).abs().max(BigInteger.ONE)

        val versionExplicit0 = derExplicitTag(0, derInteger(BigInteger.valueOf(2))) // X.509 v3
        val serialDer = derInteger(serial)
        val algId = derSha256WithRsaAlgId()
        val nameDer = derCommonName("Icon Pack Background Updater")
        val validityDer = derSequence(derTime(notBefore), derTime(notAfter))
        val spkiDer = keyPair.public.encoded // Already DER-encoded SubjectPublicKeyInfo

        val tbsCertDer = derSequence(
            versionExplicit0,
            serialDer,
            algId,
            nameDer,
            validityDer,
            nameDer,
            spkiDer,
        )

        val signer = Signature.getInstance("SHA256withRSA")
        signer.initSign(keyPair.private)
        signer.update(tbsCertDer)
        val signatureBytes = signer.sign()

        val certDer = derSequence(
            tbsCertDer,
            algId,
            derBitString(signatureBytes),
        )

        val factory = CertificateFactory.getInstance("X.509")
        val cert = factory.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        return SigningCredentials(keyPair.private, cert)
    }

    // ---- Minimal RFC 5280 ASN.1 DER helpers ----

    private fun derSha256WithRsaAlgId(): ByteArray {
        // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL
        val oid = byteArrayOf(
            0x06, 0x09,
            0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B,
        )
        val derNull = byteArrayOf(0x05, 0x00)
        return derSequence(oid, derNull)
    }

    private fun derCommonName(cn: String): ByteArray {
        // OID 2.5.4.3 (id-at-commonName)
        val cnOid = byteArrayOf(0x06, 0x03, 0x55, 0x04, 0x03)
        val utf8Value = derTag(0x0C, cn.toByteArray(Charsets.UTF_8))
        val atv = derSequence(cnOid, utf8Value)
        val rdn = derTag(0x31, atv) // SET
        return derSequence(rdn)
    }

    private fun derTime(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val yearFmt = SimpleDateFormat("yyyy", Locale.US).apply { timeZone = utc }
        val year = yearFmt.format(date).toInt()
        return if (year in 1950..2049) {
            val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
            derTag(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII)) // UTCTime
        } else {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply { timeZone = utc }
            derTag(0x18, fmt.format(date).toByteArray(Charsets.US_ASCII)) // GeneralizedTime
        }
    }

    private fun derInteger(value: BigInteger): ByteArray = derTag(0x02, value.toByteArray())

    private fun derBitString(bytes: ByteArray): ByteArray {
        val content = ByteArray(bytes.size + 1)
        content[0] = 0x00 // 0 unused bits
        System.arraycopy(bytes, 0, content, 1, bytes.size)
        return derTag(0x03, content)
    }

    private fun derExplicitTag(tagNumber: Int, inner: ByteArray): ByteArray =
        derTag(0xA0 or tagNumber, inner)

    private fun derSequence(vararg items: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        for (item in items) body.write(item)
        return derTag(0x30, body.toByteArray())
    }

    private fun derTag(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = content.size
        when {
            len < 0x80 -> out.write(len)
            len <= 0xFF -> {
                out.write(0x81)
                out.write(len)
            }
            len <= 0xFFFF -> {
                out.write(0x82)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len ushr 16) and 0xFF)
                out.write((len ushr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(content)
        return out.toByteArray()
    }

    companion object {
        private const val KEYSTORE_TYPE = "PKCS12"
        private const val KEY_ALIAS = "ips_auto_pack"
        private val KEYSTORE_PASSWORD = "ipbu_local_signing_key".toCharArray()
    }
}
