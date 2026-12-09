package com.nexusremote.core.network

import android.util.Base64
import com.nexusremote.core.security.AndroidKeystoreIdentity
import com.nexusremote.core.security.PinnedTlsClientFactory
import com.nexusremote.core.security.QrPairingPayload
import com.nexusremote.core.storage.LinkHistoryEntity
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.storage.PairedPcEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.util.concurrent.TimeUnit

data class ActiveHostSession(
    val hostId: String,
    val hostName: String,
    val ip: String,
    val port: Int,
    val certFingerprint: String,
    val sessionToken: String
)

class NexusConnectionManager(
    private val identity: AndroidKeystoreIdentity,
    private val dao: NexusDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = ControlEnvelope.json

    private val _status = MutableStateFlow(ConnectionStatus.PC_OFFLINE)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _activeHost = MutableStateFlow<ActiveHostSession?>(null)
    val activeHost: StateFlow<ActiveHostSession?> = _activeHost.asStateFlow()

    private val _permissions = MutableStateFlow(DevicePermissions())
    val permissions: StateFlow<DevicePermissions> = _permissions.asStateFlow()

    private val _mediaState = MutableStateFlow(MediaStatePayload())
    val mediaState: StateFlow<MediaStatePayload> = _mediaState.asStateFlow()

    private val _errorEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val errorEvents: SharedFlow<String> = _errorEvents.asSharedFlow()

    private val _videoFrames = MutableSharedFlow<VideoFramePacket>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val videoFrames: SharedFlow<VideoFramePacket> = _videoFrames.asSharedFlow()

    private val _linkAcks = MutableSharedFlow<LinkAckPayload>(extraBufferCapacity = 8)
    val linkAcks: SharedFlow<LinkAckPayload> = _linkAcks.asSharedFlow()

    private val udpFastPath = UdpFastPathClient(scope)
    val udpFastPathReady: StateFlow<Boolean> = udpFastPath.isReady

    val mouseBatcher = MouseInputBatcher(scope) { sendInputBinary(it) }

    private var okHttpClient: OkHttpClient? = null
    @Volatile private var webSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    @Volatile private var manualDisconnect = false
    private var pendingQrPair: QrPairingPayload? = null
    private var currentTarget: PairedPcEntity? = null

    fun getPinnedHttpClient(): OkHttpClient? = okHttpClient
    fun getDeviceId(): String = identity.deviceId

    fun pairWithQr(qr: QrPairingPayload) {
        if (qr.ips.isEmpty()) return
        pendingQrPair = qr
        _status.value = ConnectionStatus.CONNECTING

        scope.launch {
            val bestIp = selectFirstReachableIp(qr.ips, qr.port, qr.certFingerprint) ?: qr.ips.first()
            val target = PairedPcEntity(
                hostId = qr.hostId,
                hostName = qr.hostName,
                lastIp = bestIp,
                port = qr.port,
                certFingerprint = qr.certFingerprint,
                pairedAtMs = System.currentTimeMillis(),
                lastConnectedMs = System.currentTimeMillis()
            )
            connectInternal(target, isNewPair = true)
        }
    }

    fun pairWithPin(
        hostId: String,
        hostName: String,
        ip: String,
        port: Int,
        certFingerprint: String,
        pinCode: String
    ) {
        pairWithQr(
            QrPairingPayload(
                version = ProtocolConstants.PROTOCOL_VERSION,
                hostId = hostId,
                hostName = hostName,
                ips = listOf(ip.trim()),
                port = port,
                certFingerprint = certFingerprint,
                pairingToken = pinCode.trim(),
                expiresAtUnixSeconds = (System.currentTimeMillis() / 1000L) + 300L
            )
        )
    }

    fun connectToPairedPc(pc: PairedPcEntity, overrideIp: String? = null) {
        pendingQrPair = null
        val resolved = if (!overrideIp.isNullOrBlank() && overrideIp != pc.lastIp) pc.copy(lastIp = overrideIp) else pc
        connectInternal(resolved, isNewPair = false)
    }

    private suspend fun selectFirstReachableIp(ips: List<String>, port: Int, certFp: String): String? {
        if (ips.size == 1) return ips.first()
        val probeClient = PinnedTlsClientFactory.createPinnedClient(certFp, connectTimeoutSec = 2, readTimeoutSec = 2)
            .newBuilder()
            .callTimeout(2, TimeUnit.SECONDS)
            .build()

        val winner = CompletableDeferred<String?>()
        val jobs = ips.map { ip ->
            scope.launch {
                val ok = runCatching {
                    val req = Request.Builder().url("https://$ip:$port/health").get().build()
                    probeClient.newCall(req).execute().use { it.isSuccessful }
                }.getOrDefault(false)
                if (ok) winner.complete(ip)
            }
        }
        val picked = withTimeoutOrNull(2200) {
            winner.await()
        }
        jobs.forEach { it.cancel() }
        return picked
    }

    private fun connectInternal(target: PairedPcEntity, isNewPair: Boolean) {
        manualDisconnect = false
        reconnectJob?.cancel()
        udpFastPath.stop()
        val previousWs = webSocket
        webSocket = null
        previousWs?.close(1000, "Switching connection")

        currentTarget = target
        _status.value = ConnectionStatus.CONNECTING

        val client = PinnedTlsClientFactory.createPinnedClient(target.certFingerprint, connectTimeoutSec = 5, readTimeoutSec = 20)
        okHttpClient = client

        val request = Request.Builder()
            .url("wss://${target.lastIp}:${target.port}/ws")
            .build()

        val newWs = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(ws: WebSocket, text: String) {
                if (webSocket !== ws) return
                handleTextMessage(ws, target, isNewPair, text)
            }

            override fun onMessage(ws: WebSocket, bytes: ByteString) {
                if (webSocket !== ws) return
                val frame = BinaryFrameCodec.decodeVideoFrame(bytes.toByteArray()) ?: return
                _videoFrames.tryEmit(frame)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                ws.close(1000, null)
                if (webSocket !== ws) return
                if (!manualDisconnect) {
                    handleConnectionDrop(reason.ifBlank { "Session closed" })
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== ws) return
                if (!manualDisconnect) {
                    _errorEvents.tryEmit(t.message ?: "Connection failed")
                    handleConnectionDrop(t.message ?: "Network error")
                }
            }
        })
        webSocket = newWs
    }

    private fun handleTextMessage(ws: WebSocket, target: PairedPcEntity, isNewPair: Boolean, raw: String) {
        val env = runCatching { json.decodeFromString<ControlEnvelope>(raw) }.getOrNull() ?: return
        when (env.type) {
            "auth.challenge" -> {
                val ch = json.decodeFromString<AuthChallengePayload>(env.payload.toString())
                val qr = pendingQrPair
                if (isNewPair && qr != null) {
                    val req = ControlEnvelope.create(
                        "auth.pair_request",
                        PairRequestPayload(
                            deviceId = identity.deviceId,
                            deviceName = identity.deviceName,
                            publicKeySpkiB64 = identity.getPublicKeySpkiBase64(),
                            pairingToken = qr.pairingToken
                        )
                    )
                    ws.send(json.encodeToString(req))
                } else {
                    val nonceBytes = Base64.decode(ch.nonceB64, Base64.NO_WRAP)
                    val sigB64 = identity.signNonce(nonceBytes)
                    val hello = ControlEnvelope.create(
                        "auth.hello",
                        AuthHelloPayload(
                            deviceId = identity.deviceId,
                            deviceName = identity.deviceName,
                            nonceSignatureB64 = sigB64
                        )
                    )
                    ws.send(json.encodeToString(hello))
                }
            }

            "auth.pair_result" -> {
                val res = json.decodeFromString<PairResultPayload>(env.payload.toString())
                if (!res.approved || res.sessionToken.isNullOrBlank()) {
                    manualDisconnect = true
                    _status.value = ConnectionStatus.PC_ONLINE
                    _errorEvents.tryEmit(res.reason ?: "Pairing declined on PC.")
                    ws.close(1000, "Declined")
                    return
                }
                pendingQrPair = null
                val updated = target.copy(lastConnectedMs = System.currentTimeMillis())
                scope.launch { dao.upsertPairedPc(updated) }
                currentTarget = updated
                _permissions.value = res.grantedPermissions ?: DevicePermissions()
                _activeHost.value = ActiveHostSession(
                    updated.hostId, updated.hostName, updated.lastIp, updated.port, updated.certFingerprint, res.sessionToken
                )
                _status.value = ConnectionStatus.CONNECTED
                mouseBatcher.start()
                if (res.udpPort != null && res.udpSessionId != null && !res.udpKeyB64.isNullOrBlank()) {
                    udpFastPath.start(updated.lastIp, res.udpPort, res.udpSessionId.toInt(), res.udpKeyB64)
                }
            }

            "auth.welcome" -> {
                val welcome = json.decodeFromString<AuthWelcomePayload>(env.payload.toString())
                val updated = target.copy(hostName = welcome.hostName, lastConnectedMs = System.currentTimeMillis())
                scope.launch { dao.upsertPairedPc(updated) }
                currentTarget = updated
                _permissions.value = welcome.permissions
                _activeHost.value = ActiveHostSession(
                    updated.hostId, welcome.hostName, updated.lastIp, updated.port, updated.certFingerprint, welcome.sessionToken
                )
                _status.value = ConnectionStatus.CONNECTED
                mouseBatcher.start()
                if (welcome.udpPort != null && welcome.udpSessionId != null && !welcome.udpKeyB64.isNullOrBlank()) {
                    udpFastPath.start(updated.lastIp, welcome.udpPort, welcome.udpSessionId.toInt(), welcome.udpKeyB64)
                }
            }

            "sys.permissions_updated" -> {
                val upd = json.decodeFromString<PermissionsUpdatedPayload>(env.payload.toString())
                _permissions.value = upd.permissions
            }

            "sys.disconnect" -> {
                val dc = json.decodeFromString<DisconnectPayload>(env.payload.toString())
                manualDisconnect = true
                _errorEvents.tryEmit(dc.reason.ifBlank { "Disconnected by PC" })
                disconnect()
            }

            "media.state" -> {
                val st = json.decodeFromString<MediaStatePayload>(env.payload.toString())
                _mediaState.value = st
            }

            "tv.link_ack" -> {
                val ack = json.decodeFromString<LinkAckPayload>(env.payload.toString())
                _linkAcks.tryEmit(ack)
            }
        }
    }

    private fun handleConnectionDrop(reason: String) {
        mouseBatcher.stop()
        udpFastPath.stop()
        _activeHost.value = null
        val target = currentTarget
        if (target == null || pendingQrPair != null) {
            _status.value = ConnectionStatus.CONNECTION_LOST
            return
        }
        _status.value = ConnectionStatus.CONNECTION_LOST
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            var delayMs = 1200L
            for (attempt in 1..6) {
                if (manualDisconnect) return@launch
                _status.value = ConnectionStatus.RECONNECTING
                delay(delayMs)
                if (manualDisconnect) return@launch
                connectInternal(target, isNewPair = false)
                delay(3000)
                if (_status.value == ConnectionStatus.CONNECTED) return@launch
                delayMs = (delayMs * 2).coerceAtMost(12000L)
            }
            _status.value = ConnectionStatus.PC_OFFLINE
            _errorEvents.tryEmit("Unable to reconnect ($reason)")
        }
    }

    fun disconnect() {
        manualDisconnect = true
        reconnectJob?.cancel()
        mouseBatcher.stop()
        udpFastPath.stop()
        sendJson("sys.disconnect", mapOf("reason" to "User disconnected"))
        val ws = webSocket
        webSocket = null
        ws?.close(1000, "User disconnect")
        _activeHost.value = null
        _status.value = ConnectionStatus.PC_OFFLINE
    }

    fun sendRawText(text: String) {
        webSocket?.send(text)
    }

    inline fun <reified T> sendJson(type: String, payload: T) {
        val env = ControlEnvelope.create(type, payload)
        sendRawText(ControlEnvelope.json.encodeToString(env))
    }

    fun sendBinary(bytes: ByteArray) {
        webSocket?.send(bytes.toByteString())
    }

    fun sendInputBinary(bytes: ByteArray) {
        if (!udpFastPath.trySend(bytes)) {
            webSocket?.send(bytes.toByteString())
        }
    }

    fun sendMouseClick(button: Int, action: Int) {
        mouseBatcher.flushNow()
        sendInputBinary(BinaryFrameCodec.encodeMouseButton(button, action))
    }

    fun sendMouseScroll(dx: Short, dy: Short) =
        sendInputBinary(BinaryFrameCodec.encodeMouseScroll(dx, dy))

    fun sendAbsTouch(normX: Int, normY: Int, action: Int) =
        sendInputBinary(BinaryFrameCodec.encodeMouseAbsTouch(normX, normY, action))

    fun sendKey(vkCode: Int, modifiers: Int = 0, action: Int = 3, textRune: String? = null) =
        sendInputBinary(BinaryFrameCodec.encodeKeyEvent(vkCode, modifiers, action, textRune))

    fun sendMediaCommand(action: String, value: Double? = null) =
        sendJson("media.command", MediaCommandPayload(action, value))

    fun sendTvRemoteKey(key: String) =
        sendJson("tv.remote", TvRemotePayload(key))

    fun sendTvVideoControl(action: String, value: Double? = null) =
        sendJson("tv.video_control", TvVideoControlPayload(action, value))

    fun sendLink(url: String, title: String? = null) {
        val hostName = _activeHost.value?.hostName ?: "PC"
        sendJson("tv.link_send", TvLinkSendPayload(url, title))
        scope.launch {
            dao.insertLink(LinkHistoryEntity(url = url, hostName = hostName, timestampMs = System.currentTimeMillis()))
        }
    }

    fun sendClipboard(text: String) =
        sendJson("clipboard.push", ClipboardPushPayload(text))

    fun requestPcScreenStream(action: String, preset: String = "BALANCED", fps: Int? = null) =
        sendJson("stream.control", StreamControlPayload(direction = "pc_to_phone", action = action, preset = preset, fps = fps))
}
