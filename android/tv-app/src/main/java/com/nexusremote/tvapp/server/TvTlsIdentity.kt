package com.nexusremote.tvapp.server

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Date
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory

/**
 * Generates and persists the TV receiver's TLS 1.3/1.2 ECDSA P-256 server certificate and
 * unique hostId, matching PinnedTlsClientFactory's SHA-256 fingerprint pinning format.
 */
class TvTlsIdentity(context: Context) {

    val hostId: String
    val hostName: String
    val certFingerprint: String
    val sslServerSocketFactory: SSLServerSocketFactory

    private val prefs = context.getSharedPreferences("nexus_tv_identity", Context.MODE_PRIVATE)
    private val keyStoreFile = File(context.filesDir, "nexus_tv_tls.p12")

    init {
        val existingId = prefs.getString("host_id", null)
        hostId = existingId ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString("host_id", it).apply()
        }

        val model = Build.MODEL?.trim().orEmpty().ifEmpty { "Android TV" }
        hostName = prefs.getString("host_name", null) ?: "$model (Nexus TV)".also {
            prefs.edit().putString("host_name", it).apply()
        }

        val p12Password = loadOrCreateWrappedP12Password()
        val keyStore = loadOrCreateKeyStore(p12Password)
        val cert = keyStore.getCertificate(TLS_ALIAS) as X509Certificate
        certFingerprint = computeSha256Fingerprint(cert)

        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(keyStore, p12Password)

        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(kmf.keyManagers, null, SecureRandom())
        sslServerSocketFactory = sslContext.serverSocketFactory
    }

    private fun loadOrCreateKeyStore(password: CharArray): KeyStore {
        val ks = KeyStore.getInstance("PKCS12")
        if (keyStoreFile.exists()) {
            try {
                FileInputStream(keyStoreFile).use { ks.load(it, password) }
                val cert = ks.getCertificate(TLS_ALIAS) as? X509Certificate
                if (cert != null && cert.notAfter.after(Date())) {
                    return ks
                }
            } catch (_: Throwable) {
                keyStoreFile.delete()
            }
        }

        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), SecureRandom())
        val keyPair = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 24L * 3600L * 1000L)
        val notAfter = Date(now + 10L * 365L * 24L * 3600L * 1000L)
        val serial = BigInteger(128, SecureRandom()).abs().max(BigInteger.ONE)
        val subject = X500Name("CN=NexusRemoteTV-$hostId,O=NexusRemote")

        val builder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            keyPair.public
        )
        val signer = JcaContentSignerBuilder("SHA256withECDSA").build(keyPair.private)
        val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

        ks.load(null, null)
        ks.setKeyEntry(TLS_ALIAS, keyPair.private, password, arrayOf(cert))
        FileOutputStream(keyStoreFile).use { ks.store(it, password) }
        return ks
    }

    private fun loadOrCreateWrappedP12Password(): CharArray {
        val wrappedB64 = prefs.getString("wrapped_p12_pw", null)
        val ivB64 = prefs.getString("wrapped_p12_iv", null)
        if (!wrappedB64.isNullOrBlank() && !ivB64.isNullOrBlank()) {
            runCatching {
                val aesKey = getOrCreateMasterKey()
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)))
                val plain = cipher.doFinal(Base64.decode(wrappedB64, Base64.NO_WRAP))
                return String(plain, Charsets.UTF_8).toCharArray()
            }
        }

        val rawPwBytes = ByteArray(24).also { SecureRandom().nextBytes(it) }
        val pwString = Base64.encodeToString(rawPwBytes, Base64.NO_WRAP)

        runCatching {
            val aesKey = getOrCreateMasterKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, aesKey)
            val encrypted = cipher.doFinal(pwString.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString("wrapped_p12_pw", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                .putString("wrapped_p12_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .apply()
        }
        return pwString.toCharArray()
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val androidKs = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = androidKs.getKey(MASTER_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                MASTER_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    companion object {
        private const val TLS_ALIAS = "nexus_tv_ecdsa_tls"
        private const val MASTER_KEY_ALIAS = "nexus_tv_p12_wrap_key"

        fun computeSha256Fingerprint(cert: X509Certificate): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            val hex = digest.joinToString("") { "%02X".format(it) }
            return "sha256:$hex"
        }

        fun verifyEcdsaSignature(publicKeySpkiB64: String, dataBytes: ByteArray, signatureDerB64: String): Boolean {
            return runCatching {
                val spkiBytes = Base64.decode(publicKeySpkiB64, Base64.NO_WRAP)
                val sigBytes = Base64.decode(signatureDerB64, Base64.NO_WRAP)
                val keySpec = X509EncodedKeySpec(spkiBytes)
                val pubKey = KeyFactory.getInstance("EC").generatePublic(keySpec)
                val verifier = Signature.getInstance("SHA256withECDSA")
                verifier.initVerify(pubKey)
                verifier.update(dataBytes)
                verifier.verify(sigBytes)
            }.getOrDefault(false)
        }
    }
}
