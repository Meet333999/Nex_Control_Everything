package com.nexusremote.core.security

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI

@Serializable
data class QrPairingPayload(
    @SerialName("v") val version: Int,
    val hostId: String,
    val hostName: String,
    val ips: List<String>,
    val port: Int,
    @SerialName("certFp") val certFingerprint: String,
    val pairingToken: String,
    @SerialName("expiresAt") val expiresAtUnixSeconds: Long
)

object QrPairingParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(rawQrText: String, nowUnixSeconds: Long = System.currentTimeMillis() / 1000L): Result<QrPairingPayload> {
        return runCatching {
            val payload = json.decodeFromString<QrPairingPayload>(rawQrText.trim())
            require(payload.version == 1) { "Unsupported protocol version ${payload.version}" }
            require(payload.ips.isNotEmpty()) { "QR payload has no host IP addresses" }
            require(payload.pairingToken.isNotBlank()) { "QR payload missing pairing token" }
            require(nowUnixSeconds <= payload.expiresAtUnixSeconds) { "Pairing QR code has expired. Regenerate it on your PC." }
            payload
        }
    }
}

object SafeUrlValidator {
    fun validateHttpUrl(rawUrl: String): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("URL cannot be empty"))
        val uri = runCatching { URI(trimmed) }.getOrElse {
            return Result.failure(IllegalArgumentException("Malformed URL"))
        }
        val scheme = uri.scheme?.lowercase() ?: ""
        if (scheme != "http" && scheme != "https") {
            return Result.failure(SecurityException("Blocked unsafe scheme '$scheme:'. Only http and https are allowed."))
        }
        if (uri.host.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("URL must include a valid host"))
        }
        return Result.success(uri.toASCIIString())
    }
}
