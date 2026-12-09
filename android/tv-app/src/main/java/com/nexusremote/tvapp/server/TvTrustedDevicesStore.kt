package com.nexusremote.tvapp.server

import android.content.Context
import com.nexusremote.core.network.ProtocolConstants
import com.nexusremote.core.security.QrPairingPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

@Serializable
data class TrustedPhoneDevice(
    val deviceId: String,
    val deviceName: String,
    val publicKeySpkiB64: String,
    val pairedAtMs: Long
)

class TvTrustedDevicesStore(context: Context) {
    private val prefs = context.getSharedPreferences("nexus_tv_trusted_devices", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val rng = SecureRandom()

    private val _trustedDevices = MutableStateFlow(loadDevices())
    val trustedDevices: StateFlow<List<TrustedPhoneDevice>> = _trustedDevices.asStateFlow()

    @Volatile private var activePairingToken: String = generateToken()
    @Volatile private var activePairingExpiresAt: Long = nowUnix() + 300L

    private fun loadDevices(): List<TrustedPhoneDevice> {
        val raw = prefs.getString("devices_json", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<TrustedPhoneDevice>>(raw) }.getOrDefault(emptyList())
    }

    private fun saveDevices(list: List<TrustedPhoneDevice>) {
        prefs.edit().putString("devices_json", json.encodeToString(list)).apply()
        _trustedDevices.value = list
    }

    fun getDevice(deviceId: String): TrustedPhoneDevice? {
        return _trustedDevices.value.firstOrNull { it.deviceId == deviceId }
    }

    fun upsertDevice(device: TrustedPhoneDevice) {
        val updated = _trustedDevices.value.filterNot { it.deviceId == device.deviceId } + device
        saveDevices(updated)
    }

    fun revokeDevice(deviceId: String) {
        saveDevices(_trustedDevices.value.filterNot { it.deviceId == deviceId })
    }

    @Synchronized
    fun refreshPairingQr(identity: TvTlsIdentity): Pair<QrPairingPayload, String> {
        activePairingToken = generateToken()
        activePairingExpiresAt = nowUnix() + 300L
        val ips = collectLocalIpv4Addresses()
        val payload = QrPairingPayload(
            version = ProtocolConstants.PROTOCOL_VERSION,
            hostId = identity.hostId,
            hostName = identity.hostName,
            ips = ips.ifEmpty { listOf("127.0.0.1") },
            port = ProtocolConstants.CONTROL_PORT,
            certFingerprint = identity.certFingerprint,
            pairingToken = activePairingToken,
            expiresAtUnixSeconds = activePairingExpiresAt
        )
        return payload to json.encodeToString(payload)
    }

    @Synchronized
    fun currentPairingQr(identity: TvTlsIdentity): Pair<QrPairingPayload, String> {
        if (nowUnix() > activePairingExpiresAt - 30L) {
            return refreshPairingQr(identity)
        }
        val ips = collectLocalIpv4Addresses()
        val payload = QrPairingPayload(
            version = ProtocolConstants.PROTOCOL_VERSION,
            hostId = identity.hostId,
            hostName = identity.hostName,
            ips = ips.ifEmpty { listOf("127.0.0.1") },
            port = ProtocolConstants.CONTROL_PORT,
            certFingerprint = identity.certFingerprint,
            pairingToken = activePairingToken,
            expiresAtUnixSeconds = activePairingExpiresAt
        )
        return payload to json.encodeToString(payload)
    }

    @Synchronized
    fun isPairingTokenValid(token: String): Boolean {
        return token.isNotBlank() &&
            token == activePairingToken &&
            nowUnix() <= activePairingExpiresAt
    }

    fun collectLocalIpv4Addresses(): List<String> {
        return runCatching {
            val all = mutableListOf<Pair<Int, String>>()
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                val score = when {
                    name.startsWith("eth") -> 0
                    name.startsWith("wlan") || name.startsWith("wifi") -> 1
                    else -> 2
                }
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        addr.hostAddress?.let { all.add(score to it) }
                    }
                }
            }
            all.sortedBy { it.first }.map { it.second }.distinct()
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun currentPairingPin(): String {
        if (nowUnix() > activePairingExpiresAt - 30L) {
            activePairingToken = generateToken()
            activePairingExpiresAt = nowUnix() + 300L
        }
        return activePairingToken
    }

    private fun generateToken(): String {
        val digits = "0123456789"
        return buildString(6) {
            repeat(6) {
                append(digits[rng.nextInt(digits.length)])
            }
        }
    }

    private fun nowUnix(): Long = System.currentTimeMillis() / 1000L
}
