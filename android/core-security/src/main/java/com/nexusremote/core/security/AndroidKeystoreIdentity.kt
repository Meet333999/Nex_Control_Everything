package com.nexusremote.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidKeystoreIdentity(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("nexus_identity_vault", Context.MODE_PRIVATE)

    val deviceId: String by lazy { getOrCreateEncryptedDeviceId() }
    val deviceName: String = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    init {
        ensureSigningKeyPair()
        ensureAesMasterKey()
    }

    fun getPublicKeySpkiBase64(): String {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val cert = ks.getCertificate(SIGNING_ALIAS)
            ?: error("Device signing certificate missing from Android Keystore")
        return Base64.encodeToString(cert.publicKey.encoded, Base64.NO_WRAP)
    }

    fun signNonce(nonceBytes: ByteArray): String {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val privateKey = ks.getKey(SIGNING_ALIAS, null) as PrivateKey
        val sig = Signature.getInstance("SHA256withECDSA").apply {
            initSign(privateKey)
            update(nonceBytes)
        }
        return Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
    }

    private fun getOrCreateEncryptedDeviceId(): String {
        val sealedB64 = prefs.getString("sealed_device_id", null)
        if (sealedB64 != null) {
            runCatching {
                val raw = decryptWithKeystoreAes(Base64.decode(sealedB64, Base64.NO_WRAP))
                return String(raw, Charsets.UTF_8)
            }
        }
        val freshId = UUID.randomUUID().toString()
        val sealed = encryptWithKeystoreAes(freshId.toByteArray(Charsets.UTF_8))
        prefs.edit().putString("sealed_device_id", Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
        return freshId
    }

    fun encryptWithKeystoreAes(plaintext: ByteArray): ByteArray {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val secretKey = ks.getKey(AES_ALIAS, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return byteArrayOf(iv.size.toByte()) + iv + ciphertext
    }

    fun decryptWithKeystoreAes(sealed: ByteArray): ByteArray {
        require(sealed.size > 2) { "Invalid sealed payload" }
        val ivLen = sealed[0].toInt() and 0xFF
        val iv = sealed.copyOfRange(1, 1 + ivLen)
        val ciphertext = sealed.copyOfRange(1 + ivLen, sealed.size)
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val secretKey = ks.getKey(AES_ALIAS, null) as SecretKey
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun ensureSigningKeyPair() {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (ks.containsAlias(SIGNING_ALIAS)) return

        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            SIGNING_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        kpg.generateKeyPair()
    }

    private fun ensureAesMasterKey() {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (ks.containsAlias(AES_ALIAS)) return

        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            AES_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        kg.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val SIGNING_ALIAS = "nexus_device_identity_ec256"
        private const val AES_ALIAS = "nexus_vault_aes256"

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
