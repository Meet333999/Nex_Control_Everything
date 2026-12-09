package com.nexusremote.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.util.UUID

object ProtocolConstants {
    const val PROTOCOL_VERSION = 1
    const val DISCOVERY_MULTICAST_ADDR = "239.255.77.77"
    const val DISCOVERY_PORT = 48777
    const val CONTROL_PORT = 48778
    const val DEFAULT_CHUNK_SIZE = 128 * 1024
    const val TEMP_PART_EXTENSION = ".nexuspart"
}

enum class ConnectionStatus(val label: String) {
    PC_OFFLINE("PC Offline"),
    PC_ONLINE("PC Online"),
    CONNECTING("Connecting..."),
    CONNECTED("Connected"),
    CONNECTION_LOST("Connection Lost"),
    RECONNECTING("Reconnecting...")
}

@Serializable
data class DevicePermissions(
    val allowMouse: Boolean = true,
    val allowKeyboard: Boolean = true,
    val allowScreenView: Boolean = true,
    val allowPhoneMirror: Boolean = true,
    val allowFileBrowse: Boolean = true,
    val allowFileTransfer: Boolean = true,
    val allowMediaControl: Boolean = true,
    val allowGamepad: Boolean = true
)

@Serializable
data class DiscoveryBeacon(
    val proto: Int = 1,
    val type: String = "",
    val hostId: String = "",
    val hostName: String = "",
    val osVersion: String = "",
    val wsPort: Int = ProtocolConstants.CONTROL_PORT,
    val certFingerprint: String = "",
    val pairingRequired: Boolean = true,
    val capabilities: List<String> = emptyList()
)

@Serializable
data class DiscoveryProbe(
    val proto: Int = 1,
    val type: String = "NEXUS_PROBE",
    val deviceId: String,
    val deviceName: String
)

@Serializable
data class ControlEnvelope(
    @SerialName("v") val version: Int = ProtocolConstants.PROTOCOL_VERSION,
    val id: String = UUID.randomUUID().toString().replace("-", ""),
    val type: String,
    @SerialName("ts") val timestampMs: Long = System.currentTimeMillis(),
    val payload: JsonElement
) {
    companion object {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        inline fun <reified T> create(type: String, payload: T): ControlEnvelope {
            return ControlEnvelope(
                type = type,
                payload = json.encodeToJsonElement(payload)
            )
        }
    }
}

@Serializable
data class AuthChallengePayload(val nonceB64: String)

@Serializable
data class PairRequestPayload(
    val deviceId: String,
    val deviceName: String,
    val publicKeySpkiB64: String,
    val pairingToken: String
)

@Serializable
data class PairResultPayload(
    val approved: Boolean,
    val sessionToken: String? = null,
    @SerialName("expiresAt") val expiresAtUnixSeconds: Long? = null,
    val grantedPermissions: DevicePermissions? = null,
    val reason: String? = null,
    val udpPort: Int? = null,
    val udpSessionId: Long? = null,
    val udpKeyB64: String? = null
)

@Serializable
data class AuthHelloPayload(
    val deviceId: String,
    val deviceName: String,
    val nonceSignatureB64: String,
    val clientVersion: String = "1.0.0"
)

@Serializable
data class AuthWelcomePayload(
    val sessionId: String,
    val sessionToken: String,
    val hostName: String,
    val permissions: DevicePermissions,
    val serverCapabilities: List<String> = emptyList(),
    val udpPort: Int? = null,
    val udpSessionId: Long? = null,
    val udpKeyB64: String? = null
)

@Serializable
data class PingPongPayload(val clientTs: Long, val serverTs: Long = 0)

@Serializable
data class MediaCommandPayload(val action: String, val value: Double? = null)

@Serializable
data class MediaStatePayload(
    val title: String = "No active media",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val volume: Int = 100,
    val muted: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0
)

@Serializable
data class TvRemotePayload(val key: String)

@Serializable
data class TvVideoControlPayload(val action: String, val value: Double? = null, val itemId: String? = null)

@Serializable
data class TvLinkSendPayload(val url: String, val title: String? = null)

@Serializable
data class LinkAckPayload(val accepted: Boolean, val opened: Boolean, val message: String)

@Serializable
data class ClipboardPushPayload(val text: String)

@Serializable
data class StreamControlPayload(
    val direction: String,
    val action: String,
    val preset: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val fps: Int? = null,
    val bitrateKbps: Int? = null
)

@Serializable
data class PermissionsUpdatedPayload(val permissions: DevicePermissions)

@Serializable
data class DisconnectPayload(val reason: String = "")
