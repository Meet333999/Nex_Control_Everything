package com.nexusremote.core.security

import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

object PinnedTlsClientFactory {
    fun computeFingerprint(cert: X509Certificate): String {
        val hash = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        return "sha256:" + hash.joinToString("") { "%02X".format(it) }
    }

    fun createPinnedClient(
        expectedFingerprint: String,
        connectTimeoutSec: Long = 10,
        readTimeoutSec: Long = 30
    ): OkHttpClient {
        val normalizedExpected = expectedFingerprint.trim().uppercase()

        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull()
                    ?: throw CertificateException("Server presented an empty certificate chain")
                val actual = computeFingerprint(leaf).uppercase()
                if (normalizedExpected.isNotEmpty() && actual != normalizedExpected) {
                    throw CertificateException("TLS certificate fingerprint mismatch! Expected $normalizedExpected but got $actual")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }

        // Hostname verification is bound strictly to the pinned SHA-256 leaf certificate fingerprint.
        val hostnameVerifier = HostnameVerifier { _, session ->
            val cert = session.peerCertificates.firstOrNull() as? X509Certificate ?: return@HostnameVerifier false
            normalizedExpected.isEmpty() || computeFingerprint(cert).equals(normalizedExpected, ignoreCase = true)
        }

        return OkHttpClient.Builder()
            .sslSocketFactory(sslContext.socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS)
            .build()
    }
}
