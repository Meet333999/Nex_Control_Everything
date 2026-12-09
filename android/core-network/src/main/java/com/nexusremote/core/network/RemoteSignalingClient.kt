package com.nexusremote.core.network

import android.util.Base64
import com.nexusremote.core.security.AndroidKeystoreIdentity
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.storage.PairedPcEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class RemoteSignalingClient(
    private val identity: AndroidKeystoreIdentity,
    private val dao: NexusDao
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val _status = MutableStateFlow("Remote Idle")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private var ws: WebSocket? = null

    fun pairWithRemoteCode(signalingUrl: String, code: String) {
        connect(signalingUrl, mode = "pair", code = code, hostId = null)
    }

    fun connectToRemoteHost(signalingUrl: String, hostId: String) {
        connect(signalingUrl, mode = "auth", code = null, hostId = hostId)
    }

    private fun connect(signalingUrl: String, mode: String, code: String?, hostId: String?) {
        val url = signalingUrl.trim()
        if (!url.startsWith("wss://") && !url.startsWith("ws://")) {
            _events.tryEmit("Remote signaling URL must start with wss:// or ws://")
            return
        }
        ws?.close(1000, "Reconnecting")
        _status.value = "Connecting to remote signaling..."

        val req = Request.Builder().url(url).build()
        ws = client.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { Json.decodeFromString<JsonObject>(text) }.getOrNull() ?: return
                val type = obj["type"]?.jsonPrimitive?.content ?: return
                when (type) {
                    "auth.challenge" -> {
                        val nonceB64 = obj["nonceB64"]?.jsonPrimitive?.content ?: return
                        if (mode == "pair" && !code.isNullOrBlank()) {
                            val msg = JSONObject()
                                .put("type", "client.pair_with_code")
                                .put("code", code.trim())
                                .put("deviceId", identity.deviceId)
                                .put("publicKeySpkiB64", identity.getPublicKeySpkiBase64())
                            webSocket.send(msg.toString())
                        } else if (mode == "auth" && !hostId.isNullOrBlank()) {
                            val sig = identity.signNonce(Base64.decode(nonceB64, Base64.NO_WRAP))
                            val msg = JSONObject()
                                .put("type", "client.auth_hello")
                                .put("hostId", hostId)
                                .put("deviceId", identity.deviceId)
                                .put("nonceSignatureB64", sig)
                            webSocket.send(msg.toString())
                        }
                    }

                    "client.pair_result" -> {
                        val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                        if (ok) {
                            val hId = obj["hostId"]?.jsonPrimitive?.content ?: ""
                            val hName = obj["hostName"]?.jsonPrimitive?.content ?: "Remote PC"
                            val fp = obj["certFingerprint"]?.jsonPrimitive?.content ?: ""
                            scope.launch {
                                dao.upsertPairedPc(
                                    PairedPcEntity(
                                        hostId = hId,
                                        hostName = hName,
                                        lastIp = url,
                                        port = ProtocolConstants.CONTROL_PORT,
                                        certFingerprint = fp,
                                        pairedAtMs = System.currentTimeMillis(),
                                        lastConnectedMs = System.currentTimeMillis()
                                    )
                                )
                            }
                            _status.value = "Paired Remotely: $hName"
                            _events.tryEmit("Paired remotely with $hName")
                        } else {
                            val reason = obj["reason"]?.jsonPrimitive?.content ?: "Remote pairing failed"
                            _status.value = reason
                            _events.tryEmit(reason)
                        }
                    }

                    "client.auth_result" -> {
                        val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
                        val online = obj["hostOnline"]?.jsonPrimitive?.booleanOrNull == true
                        _status.value = when {
                            !ok -> "Remote auth rejected"
                            online -> "Remote Host Online (Ready)"
                            else -> "Remote Host Offline"
                        }
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _status.value = "Remote signaling error"
                _events.tryEmit(t.message ?: "Remote signaling connection failed")
            }
        })
    }

    fun sendRelayAction(action: String, key: String) {
        val msg = JSONObject()
            .put("type", "relay.envelope")
            .put("action", action)
            .put("key", key)
        ws?.send(msg.toString())
    }

    fun disconnect() {
        ws?.close(1000, "Closed")
        ws = null
        _status.value = "Remote Idle"
    }
}
