package com.nexusremote.tvapp.server

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.nexusremote.core.network.AuthChallengePayload
import com.nexusremote.core.network.AuthHelloPayload
import com.nexusremote.core.network.AuthWelcomePayload
import com.nexusremote.core.network.BinaryFrameType
import com.nexusremote.core.network.ClipboardPushPayload
import com.nexusremote.core.network.ControlEnvelope
import com.nexusremote.core.network.DevicePermissions
import com.nexusremote.core.network.LinkAckPayload
import com.nexusremote.core.network.MediaCommandPayload
import com.nexusremote.core.network.MediaStatePayload
import com.nexusremote.core.network.PairRequestPayload
import com.nexusremote.core.network.PairResultPayload
import com.nexusremote.core.network.PingPongPayload
import com.nexusremote.core.network.ProtocolConstants
import com.nexusremote.core.network.StreamControlPayload
import com.nexusremote.core.network.TvLinkSendPayload
import com.nexusremote.core.network.TvRemotePayload
import com.nexusremote.core.network.TvVideoControlPayload
import com.nexusremote.core.security.SafeUrlValidator
import com.nexusremote.filetransfer.AllowedFolderDto
import com.nexusremote.filetransfer.FileEntryDto
import com.nexusremote.filetransfer.UploadCompleteResponse
import com.nexusremote.filetransfer.UploadInitRequest
import com.nexusremote.filetransfer.UploadInitResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.ServerSocket
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLServerSocket

sealed interface TvIncomingEvent {
    data class OpenLink(val url: String, val title: String?) : TvIncomingEvent
    data class RemoteKey(val key: String) : TvIncomingEvent
    data class MediaCommand(val action: String, val value: Double?) : TvIncomingEvent
    data class MouseDelta(val dx: Int, val dy: Int) : TvIncomingEvent
    data class MouseButton(val button: Int, val action: Int) : TvIncomingEvent
    data class MouseScroll(val dx: Int, val dy: Int) : TvIncomingEvent
    data class KeyInput(val vkCode: Int, val modifiers: Int, val action: Int, val textRune: String?) : TvIncomingEvent
    data class FileReceived(val file: File) : TvIncomingEvent
}

data class PendingPairingPrompt(
    val id: String,
    val deviceName: String,
    val deviceId: String,
    val decision: CompletableDeferred<Boolean>
)

data class ConnectedPhoneSession(
    val sessionId: String,
    val deviceId: String,
    val deviceName: String,
    val remoteIp: String,
    val udpSessionId: Int
)

/**
 * Embedded TLS 1.3/1.2 HTTP/1.1 + RFC 6455 WebSocket host server running inside Android TV.
 * Allows any paired Nexus Remote Phone app to mirror its screen to TV, send files to TV,
 * push URLs into the TV's Ad-Blocking Browser, and control the TV remotely.
 */
class TvReceiverServer(
    context: Context,
    private val scope: CoroutineScope,
    val identity: TvTlsIdentity,
    val trustedStore: TvTrustedDevicesStore,
    val udpFastPath: TvUdpFastPathReceiver
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val rng = SecureRandom()

    val receivedRootDir = File(context.filesDir, "tv_received").apply { mkdirs() }

    private val activeTokens = ConcurrentHashMap<String, String>() // sessionToken -> deviceId
    private val activeClients = ConcurrentHashMap<String, ConnectedPhoneSession>()
    private val uploadTransfers = ConcurrentHashMap<String, UploadTransferState>()
    private val decodingMirrorFrame = AtomicBoolean(false)

    private val _connectedClients = MutableStateFlow<List<ConnectedPhoneSession>>(emptyList())
    val connectedClients: StateFlow<List<ConnectedPhoneSession>> = _connectedClients.asStateFlow()

    private val _pendingPairing = MutableStateFlow<PendingPairingPrompt?>(null)
    val pendingPairing: StateFlow<PendingPairingPrompt?> = _pendingPairing.asStateFlow()

    private val _phoneMirrorFrame = MutableStateFlow<Bitmap?>(null)
    val phoneMirrorFrame: StateFlow<Bitmap?> = _phoneMirrorFrame.asStateFlow()

    private val _phoneMirrorActive = MutableStateFlow(false)
    val phoneMirrorActive: StateFlow<Boolean> = _phoneMirrorActive.asStateFlow()

    private val _localFiles = MutableStateFlow<List<File>>(emptyList())
    val localFiles: StateFlow<List<File>> = _localFiles.asStateFlow()

    private val _events = MutableSharedFlow<TvIncomingEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<TvIncomingEvent> = _events.asSharedFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    private data class UploadTransferState(
        val id: String,
        val fileName: String,
        val expectedSha256: String,
        val totalSize: Long,
        val partFile: File,
        val finalFile: File
    )

    init {
        refreshLocalFiles()
    }

    fun refreshLocalFiles() {
        _localFiles.value = receivedRootDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(ProtocolConstants.TEMP_PART_EXTENSION) }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun resolvePairingDecision(approved: Boolean) {
        val current = _pendingPairing.value ?: return
        current.decision.complete(approved)
        _pendingPairing.value = null
    }

    fun stopPhoneMirrorDisplay() {
        _phoneMirrorActive.value = false
        _phoneMirrorFrame.value = null
    }

    fun handleIncomingBinaryFrame(frameBytes: ByteArray) {
        if (frameBytes.size < 4) return
        when (BinaryFrameType.fromCode(frameBytes[1])) {
            BinaryFrameType.MOUSE_DELTA -> {
                if (frameBytes.size < 8) return
                val buf = ByteBuffer.wrap(frameBytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN)
                val dx = buf.short.toInt()
                val dy = buf.short.toInt()
                _events.tryEmit(TvIncomingEvent.MouseDelta(dx, dy))
            }
            BinaryFrameType.MOUSE_BUTTON -> {
                if (frameBytes.size < 6) return
                val button = frameBytes[4].toInt() and 0xFF
                val action = frameBytes[5].toInt() and 0xFF
                _events.tryEmit(TvIncomingEvent.MouseButton(button, action))
            }
            BinaryFrameType.MOUSE_SCROLL -> {
                if (frameBytes.size < 8) return
                val buf = ByteBuffer.wrap(frameBytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN)
                val dx = buf.short.toInt()
                val dy = buf.short.toInt()
                _events.tryEmit(TvIncomingEvent.MouseScroll(dx, dy))
            }
            BinaryFrameType.KEY_EVENT -> {
                if (frameBytes.size < 10) return
                val buf = ByteBuffer.wrap(frameBytes, 4, 6).order(ByteOrder.LITTLE_ENDIAN)
                val vk = buf.short.toInt() and 0xFFFF
                val mods = buf.short.toInt() and 0xFFFF
                val action = buf.get().toInt() and 0xFF
                val textRune = if (frameBytes.size > 10) {
                    String(frameBytes, 10, frameBytes.size - 10, Charsets.UTF_8)
                } else null
                _events.tryEmit(TvIncomingEvent.KeyInput(vk, mods, action, textRune))
            }
            BinaryFrameType.VIDEO_FRAME_PHONE_TO_PC,
            BinaryFrameType.VIDEO_FRAME_PC_TO_PHONE -> {
                if (frameBytes.size <= 16) return
                if (!decodingMirrorFrame.compareAndSet(false, true)) return
                val jpegBytes = frameBytes.copyOfRange(16, frameBytes.size)
                scope.launch(Dispatchers.Default) {
                    try {
                        val bmp = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size)
                        if (bmp != null) {
                            _phoneMirrorActive.value = true
                            _phoneMirrorFrame.value = bmp
                        }
                    } finally {
                        decodingMirrorFrame.set(false)
                    }
                }
            }
            else -> Unit
        }
    }

    fun start() {
        if (acceptJob?.isActive == true) return
        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val sock = identity.sslServerSocketFactory.createServerSocket(ProtocolConstants.CONTROL_PORT).apply {
                    reuseAddress = true
                }
                if (sock is SSLServerSocket) {
                    sock.enabledProtocols = sock.supportedProtocols.filter {
                        it == "TLSv1.3" || it == "TLSv1.2"
                    }.toTypedArray().ifEmpty { sock.enabledProtocols }
                }
                serverSocket = sock

                while (isActive) {
                    val clientSock = sock.accept()
                    launch(Dispatchers.IO) {
                        clientSock.use { s ->
                            val remoteIp = s.inetAddress?.hostAddress ?: "unknown"
                            val ins = BufferedInputStream(s.getInputStream())
                            val outs = s.getOutputStream()
                            serveConnection(ins, outs, remoteIp)
                        }
                    }
                }
            } catch (_: Throwable) {
                // Closed on stop
            }
        }
    }

    private suspend fun serveConnection(ins: BufferedInputStream, outs: OutputStream, remoteIp: String) {
        val request = readHttpRequest(ins) ?: return
        val headers = request.headers
        val upgrade = headers["upgrade"]?.lowercase()
        if (upgrade == "websocket" && request.path.startsWith("/ws")) {
            val wsKey = headers["sec-websocket-key"] ?: return
            val acceptKey = computeWebSocketAccept(wsKey)
            val handshake = buildString {
                append("HTTP/1.1 101 Switching Protocols\r\n")
                append("Upgrade: websocket\r\n")
                append("Connection: Upgrade\r\n")
                append("Sec-WebSocket-Accept: $acceptKey\r\n")
                append("\r\n")
            }
            outs.write(handshake.toByteArray(Charsets.US_ASCII))
            outs.flush()
            handleWebSocketSession(ins, outs, remoteIp)
            return
        }

        handleHttpRequest(request, ins, outs)
    }

    private suspend fun handleWebSocketSession(ins: InputStream, outs: OutputStream, remoteIp: String) {
        val nonce = ByteArray(32).also { rng.nextBytes(it) }
        val nonceB64 = Base64.encodeToString(nonce, Base64.NO_WRAP)
        sendWsText(outs, json.encodeToString(ControlEnvelope.create("auth.challenge", AuthChallengePayload(nonceB64))))

        var authenticated = false
        var sessionId = ""
        var sessionToken = ""
        var udpSessionId = 0

        try {
            while (true) {
                val frame = readWsFrame(ins) ?: break
                when (frame.opcode) {
                    0x08 -> {
                        sendWsControl(outs, 0x08, ByteArray(0))
                        break
                    }
                    0x09 -> sendWsControl(outs, 0x0A, frame.payload)
                    0x0A -> Unit
                    0x02 -> {
                        if (authenticated) {
                            handleIncomingBinaryFrame(frame.payload)
                        }
                    }
                    0x01 -> {
                        val text = String(frame.payload, Charsets.UTF_8)
                        val env = runCatching { json.decodeFromString<ControlEnvelope>(text) }.getOrNull() ?: continue

                        if (!authenticated) {
                            when (env.type) {
                                "auth.pair_request" -> {
                                    val req = json.decodeFromJsonElement<PairRequestPayload>(env.payload)
                                    val tokenOk = trustedStore.isPairingTokenValid(req.pairingToken)
                                    if (!tokenOk) {
                                        sendWsText(
                                            outs,
                                            json.encodeToString(
                                                ControlEnvelope.create(
                                                    "auth.pair_result",
                                                    PairResultPayload(approved = false, reason = "Invalid or expired QR pairing token")
                                                )
                                            )
                                        )
                                        continue
                                    }

                                    val promptId = UUID.randomUUID().toString()
                                    val deferred = CompletableDeferred<Boolean>()
                                    _pendingPairing.value = PendingPairingPrompt(
                                        id = promptId,
                                        deviceName = req.deviceName,
                                        deviceId = req.deviceId,
                                        decision = deferred
                                    )
                                    val approved = withTimeoutOrNull(45_000L) { deferred.await() } ?: false
                                    if (_pendingPairing.value?.id == promptId) {
                                        _pendingPairing.value = null
                                    }

                                    if (!approved) {
                                        sendWsText(
                                            outs,
                                            json.encodeToString(
                                                ControlEnvelope.create(
                                                    "auth.pair_result",
                                                    PairResultPayload(approved = false, reason = "Declined on TV")
                                                )
                                            )
                                        )
                                        continue
                                    }

                                    trustedStore.upsertDevice(
                                        TrustedPhoneDevice(
                                            deviceId = req.deviceId,
                                            deviceName = req.deviceName,
                                            publicKeySpkiB64 = req.publicKeySpkiB64,
                                            pairedAtMs = System.currentTimeMillis()
                                        )
                                    )
                                    val udpCreds = udpFastPath.registerSession()
                                    udpSessionId = udpCreds.sessionId.toInt()
                                    sessionToken = generateSessionToken()
                                    sessionId = UUID.randomUUID().toString().replace("-", "")
                                    activeTokens[sessionToken] = req.deviceId
                                    authenticated = true
                                    registerClient(ConnectedPhoneSession(sessionId, req.deviceId, req.deviceName, remoteIp, udpSessionId))

                                    sendWsText(
                                        outs,
                                        json.encodeToString(
                                            ControlEnvelope.create(
                                                "auth.pair_result",
                                                PairResultPayload(
                                                    approved = true,
                                                    sessionToken = sessionToken,
                                                    expiresAtUnixSeconds = (System.currentTimeMillis() / 1000L) + 30L * 86400L,
                                                    grantedPermissions = DevicePermissions(),
                                                    udpPort = udpFastPath.listenPort,
                                                    udpSessionId = udpCreds.sessionId,
                                                    udpKeyB64 = udpCreds.keyB64
                                                )
                                            )
                                        )
                                    )
                                }
                                "auth.hello" -> {
                                    val req = json.decodeFromJsonElement<AuthHelloPayload>(env.payload)
                                    val trusted = trustedStore.getDevice(req.deviceId)
                                    val sigOk = trusted != null && TvTlsIdentity.verifyEcdsaSignature(
                                        trusted.publicKeySpkiB64,
                                        nonce,
                                        req.nonceSignatureB64
                                    )
                                    if (!sigOk) {
                                        sendWsText(
                                            outs,
                                            json.encodeToString(
                                                ControlEnvelope.create(
                                                    "auth.pair_result",
                                                    PairResultPayload(approved = false, reason = "Unknown or revoked phone")
                                                )
                                            )
                                        )
                                        break
                                    }

                                    val udpCreds = udpFastPath.registerSession()
                                    udpSessionId = udpCreds.sessionId.toInt()
                                    sessionToken = generateSessionToken()
                                    sessionId = UUID.randomUUID().toString().replace("-", "")
                                    activeTokens[sessionToken] = req.deviceId
                                    authenticated = true
                                    registerClient(ConnectedPhoneSession(sessionId, req.deviceId, req.deviceName, remoteIp, udpSessionId))

                                    sendWsText(
                                        outs,
                                        json.encodeToString(
                                            ControlEnvelope.create(
                                                "auth.welcome",
                                                AuthWelcomePayload(
                                                    sessionId = sessionId,
                                                    sessionToken = sessionToken,
                                                    hostName = identity.hostName,
                                                    permissions = DevicePermissions(),
                                                    serverCapabilities = listOf("input", "screen", "files", "tv", "browser"),
                                                    udpPort = udpFastPath.listenPort,
                                                    udpSessionId = udpCreds.sessionId,
                                                    udpKeyB64 = udpCreds.keyB64
                                                )
                                            )
                                        )
                                    )
                                }
                            }
                        } else {
                            handleAuthenticatedTextEnvelope(env, outs)
                        }
                    }
                }
            }
        } finally {
            if (sessionToken.isNotBlank()) activeTokens.remove(sessionToken)
            if (udpSessionId != 0) udpFastPath.unregisterSession(udpSessionId)
            if (sessionId.isNotBlank()) unregisterClient(sessionId)
        }
    }

    private fun handleAuthenticatedTextEnvelope(env: ControlEnvelope, outs: OutputStream) {
        when (env.type) {
            "sys.ping" -> {
                val ping = json.decodeFromJsonElement<PingPongPayload>(env.payload)
                sendWsText(
                    outs,
                    json.encodeToString(
                        ControlEnvelope.create(
                            "sys.pong",
                            PingPongPayload(clientTs = ping.clientTs, serverTs = System.currentTimeMillis())
                        )
                    )
                )
            }
            "tv.remote" -> {
                val payload = json.decodeFromJsonElement<TvRemotePayload>(env.payload)
                _events.tryEmit(TvIncomingEvent.RemoteKey(payload.key))
            }
            "tv.link_send" -> {
                val payload = json.decodeFromJsonElement<TvLinkSendPayload>(env.payload)
                val validated = SafeUrlValidator.validateHttpUrl(payload.url)
                if (validated.isSuccess) {
                    val safeUrl = validated.getOrThrow()
                    _events.tryEmit(TvIncomingEvent.OpenLink(safeUrl, payload.title))
                    sendWsText(
                        outs,
                        json.encodeToString(
                            ControlEnvelope.create(
                                "tv.link_ack",
                                LinkAckPayload(accepted = true, opened = true, message = "Opened in TV Ad-Block Browser")
                            )
                        )
                    )
                } else {
                    sendWsText(
                        outs,
                        json.encodeToString(
                            ControlEnvelope.create(
                                "tv.link_ack",
                                LinkAckPayload(
                                    accepted = false,
                                    opened = false,
                                    message = validated.exceptionOrNull()?.message ?: "Unsafe URL"
                                )
                            )
                        )
                    )
                }
            }
            "media.command" -> {
                val payload = json.decodeFromJsonElement<MediaCommandPayload>(env.payload)
                _events.tryEmit(TvIncomingEvent.MediaCommand(payload.action, payload.value))
            }
            "tv.video_control" -> {
                val payload = json.decodeFromJsonElement<TvVideoControlPayload>(env.payload)
                _events.tryEmit(TvIncomingEvent.MediaCommand(payload.action, payload.value))
            }
            "media.get_state" -> {
                sendWsText(
                    outs,
                    json.encodeToString(
                        ControlEnvelope.create(
                            "media.state",
                            MediaStatePayload(title = identity.hostName, artist = "Android TV")
                        )
                    )
                )
            }
            "clipboard.push" -> {
                val payload = json.decodeFromJsonElement<ClipboardPushPayload>(env.payload)
                if (payload.text.isNotBlank()) {
                    _events.tryEmit(TvIncomingEvent.KeyInput(vkCode = 0, modifiers = 0, action = 3, textRune = payload.text))
                }
            }
            "stream.control" -> {
                val payload = json.decodeFromJsonElement<StreamControlPayload>(env.payload)
                if ((payload.direction == "phone_to_pc" || payload.direction == "pc_to_phone") && payload.action == "stop") {
                    stopPhoneMirrorDisplay()
                }
            }
        }
    }

    private fun handleHttpRequest(request: HttpRequestHeader, ins: InputStream, outs: OutputStream) {
        if (request.path == "/health") {
            val healthJson = """{"status":"ok","role":"android-tv","hostId":"${identity.hostId}","hostName":"${identity.hostName.replace("\"", "")}","osVersion":"Android TV","wsPort":${ProtocolConstants.CONTROL_PORT},"certFingerprint":"${identity.certFingerprint}"}"""
            writeHttpJson(outs, 200, healthJson)
            return
        }

        val bearer = request.headers["authorization"]?.removePrefix("Bearer ")?.trim().orEmpty()
        if (bearer.isBlank() || !activeTokens.containsKey(bearer)) {
            writeHttpJson(outs, 401, """{"error":"unauthorized"}""")
            return
        }

        val path = request.path.substringBefore('?')
        val query = parseQueryParams(request.path)

        when {
            request.method == "GET" && path == "/api/v1/files/roots" -> {
                val roots = listOf(
                    AllowedFolderDto(
                        id = "tv_downloads",
                        displayName = "TV Received Files",
                        fullPath = receivedRootDir.absolutePath,
                        readOnly = false
                    )
                )
                writeHttpJson(outs, 200, json.encodeToString(roots))
            }
            request.method == "GET" && path == "/api/v1/files/list" -> {
                val rel = query["path"].orEmpty()
                val filter = query["q"].orEmpty().lowercase()
                val dir = resolveSafeFile(rel) ?: run {
                    writeHttpJson(outs, 403, """{"error":"forbidden"}""")
                    return
                }
                val entries = dir.listFiles().orEmpty()
                    .filter { !it.name.endsWith(ProtocolConstants.TEMP_PART_EXTENSION) }
                    .filter { filter.isEmpty() || it.name.lowercase().contains(filter) }
                    .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
                    .map { file ->
                        val relPath = file.relativeTo(receivedRootDir).path.replace('\\', '/')
                        FileEntryDto(
                            name = file.name,
                            relativePath = relPath,
                            isDirectory = file.isDirectory,
                            sizeBytes = if (file.isDirectory) 0L else file.length(),
                            lastModifiedUtc = Instant.ofEpochMilli(file.lastModified()).toString()
                        )
                    }
                writeHttpJson(outs, 200, json.encodeToString(entries))
            }
            request.method == "GET" && path == "/api/v1/files/download" -> {
                val rel = query["path"].orEmpty()
                val file = resolveSafeFile(rel)
                if (file == null || !file.exists() || file.isDirectory) {
                    writeHttpJson(outs, 404, """{"error":"not_found"}""")
                    return
                }
                val total = file.length()
                val rangeHeader = request.headers["range"]
                var start = 0L
                if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    start = rangeHeader.removePrefix("bytes=").substringBefore('-').toLongOrNull()?.coerceIn(0L, total) ?: 0L
                }
                val len = (total - start).coerceAtLeast(0L)
                val sha = computeSha256(file)
                val statusLine = if (start > 0L) "206 Partial Content" else "200 OK"
                val hdr = buildString {
                    append("HTTP/1.1 $statusLine\r\n")
                    append("Content-Type: application/octet-stream\r\n")
                    append("Content-Length: $len\r\n")
                    append("X-Content-Sha256: $sha\r\n")
                    if (start > 0L) append("Content-Range: bytes $start-${total - 1}/$total\r\n")
                    append("Connection: close\r\n\r\n")
                }
                outs.write(hdr.toByteArray(Charsets.US_ASCII))
                RandomAccessFile(file, "r").use { raf ->
                    raf.seek(start)
                    val buf = ByteArray(65536)
                    var remaining = len
                    while (remaining > 0) {
                        val r = raf.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                        if (r <= 0) break
                        outs.write(buf, 0, r)
                        remaining -= r
                    }
                }
                outs.flush()
            }
            request.method == "POST" && path == "/api/v1/files/upload/init" -> {
                val contentLength = request.headers["content-length"]?.toIntOrNull()?.coerceIn(0, 65536) ?: 0
                val bodyStr = String(readExactBytes(ins, contentLength), Charsets.UTF_8)
                val req = json.decodeFromString<UploadInitRequest>(bodyStr)
                val safeName = File(req.fileName).name.ifBlank { "file_${System.currentTimeMillis()}" }
                val targetDir = resolveSafeFile(req.relativeDir) ?: receivedRootDir
                targetDir.mkdirs()

                var finalFile = File(targetDir, safeName)
                if (finalFile.exists()) {
                    when (req.conflictPolicy.lowercase()) {
                        "skip" -> {
                            writeHttpJson(outs, 200, json.encodeToString(UploadInitResponse(status = "skipped")))
                            return
                        }
                        "rename" -> finalFile = uniqueFile(targetDir, safeName)
                        "replace" -> finalFile.delete()
                        else -> {
                            writeHttpJson(outs, 200, json.encodeToString(UploadInitResponse(status = "conflict")))
                            return
                        }
                    }
                }

                val partFile = File(targetDir, "${finalFile.name}${ProtocolConstants.TEMP_PART_EXTENSION}")
                val resumeOffset = if (partFile.exists()) partFile.length().coerceAtMost(req.totalSize) else 0L
                val transferId = UUID.randomUUID().toString()
                uploadTransfers[transferId] = UploadTransferState(
                    id = transferId,
                    fileName = finalFile.name,
                    expectedSha256 = req.expectedSha256.lowercase(),
                    totalSize = req.totalSize,
                    partFile = partFile,
                    finalFile = finalFile
                )
                writeHttpJson(
                    outs,
                    200,
                    json.encodeToString(
                        UploadInitResponse(
                            transferId = transferId,
                            resumeOffset = resumeOffset,
                            status = "ready",
                            resolvedFileName = finalFile.name
                        )
                    )
                )
            }
            request.method == "PUT" && path == "/api/v1/files/upload/chunk" -> {
                val transferId = query["transferId"].orEmpty()
                val offset = query["offset"]?.toLongOrNull() ?: 0L
                val state = uploadTransfers[transferId] ?: run {
                    writeHttpJson(outs, 404, """{"error":"unknown_transfer"}""")
                    return
                }
                val contentLength = request.headers["content-length"]?.toLongOrNull() ?: 0L
                RandomAccessFile(state.partFile, "rw").use { raf ->
                    raf.seek(offset)
                    val buf = ByteArray(65536)
                    var remaining = contentLength
                    while (remaining > 0) {
                        val r = ins.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                        if (r <= 0) break
                        raf.write(buf, 0, r)
                        remaining -= r
                    }
                }
                writeHttpJson(outs, 200, """{"ok":true}""")
            }
            request.method == "POST" && path == "/api/v1/files/upload/complete" -> {
                val transferId = query["transferId"].orEmpty()
                val state = uploadTransfers.remove(transferId) ?: run {
                    writeHttpJson(outs, 404, """{"error":"unknown_transfer"}""")
                    return
                }
                val actualSha = computeSha256(state.partFile).lowercase()
                val verified = state.expectedSha256.isBlank() || actualSha == state.expectedSha256
                if (!verified) {
                    state.partFile.delete()
                    writeHttpJson(outs, 400, """{"error":"sha256_mismatch"}""")
                    return
                }
                if (state.finalFile.exists()) state.finalFile.delete()
                if (!state.partFile.renameTo(state.finalFile)) {
                    state.partFile.inputStream().use { src ->
                        FileOutputStream(state.finalFile).use { dst -> src.copyTo(dst) }
                    }
                    state.partFile.delete()
                }
                refreshLocalFiles()
                _events.tryEmit(TvIncomingEvent.FileReceived(state.finalFile))
                writeHttpJson(
                    outs,
                    200,
                    json.encodeToString(
                        UploadCompleteResponse(
                            verified = true,
                            finalPath = state.finalFile.absolutePath,
                            actualSha256 = actualSha,
                            totalBytes = state.finalFile.length()
                        )
                    )
                )
            }
            else -> writeHttpJson(outs, 404, """{"error":"not_found"}""")
        }
    }

    private fun resolveSafeFile(relativePath: String): File? {
        val clean = relativePath.trimStart('/', '\\')
        val candidate = if (clean.isEmpty()) receivedRootDir else File(receivedRootDir, clean)
        val rootCanon = receivedRootDir.canonicalPath
        val candCanon = candidate.canonicalPath
        return if (candCanon == rootCanon || candCanon.startsWith(rootCanon + File.separator)) candidate else null
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val stem = name.substringBeforeLast('.', name)
        val ext = if ('.' in name) ".${name.substringAfterLast('.')}" else ""
        var i = 1
        while (candidate.exists()) {
            candidate = File(dir, "$stem ($i)$ext")
            i++
        }
        return candidate
    }

    private fun computeSha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        file.inputStream().use { ins ->
            while (true) {
                val r = ins.read(buf)
                if (r <= 0) break
                md.update(buf, 0, r)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun registerClient(session: ConnectedPhoneSession) {
        activeClients[session.sessionId] = session
        _connectedClients.value = activeClients.values.toList()
    }

    private fun unregisterClient(sessionId: String) {
        activeClients.remove(sessionId)
        _connectedClients.value = activeClients.values.toList()
        if (activeClients.isEmpty()) {
            stopPhoneMirrorDisplay()
        }
    }

    private fun generateSessionToken(): String {
        val bytes = ByteArray(32).also { rng.nextBytes(it) }
        return Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        activeTokens.clear()
        activeClients.clear()
        _connectedClients.value = emptyList()
        stopPhoneMirrorDisplay()
    }

    // ---- Low-level HTTP/1.1 & RFC 6455 WebSocket helpers ----

    private data class HttpRequestHeader(
        val method: String,
        val path: String,
        val headers: Map<String, String>
    )

    private data class WsFrame(val opcode: Int, val payload: ByteArray)

    private fun readHttpRequest(ins: InputStream): HttpRequestHeader? {
        val lines = mutableListOf<String>()
        while (true) {
            val line = readAsciiLine(ins) ?: return null
            if (line.isEmpty()) break
            lines.add(line)
            if (lines.size > 128) return null
        }
        if (lines.isEmpty()) return null
        val firstParts = lines[0].split(' ')
        if (firstParts.size < 2) return null
        val headers = LinkedHashMap<String, String>()
        for (i in 1 until lines.size) {
            val colon = lines[i].indexOf(':')
            if (colon > 0) {
                headers[lines[i].substring(0, colon).trim().lowercase()] = lines[i].substring(colon + 1).trim()
            }
        }
        return HttpRequestHeader(firstParts[0].uppercase(), firstParts[1], headers)
    }

    private fun readAsciiLine(ins: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = ins.read()
            if (b == -1) return if (buf.size() == 0) null else String(buf.toByteArray(), Charsets.US_ASCII)
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.US_ASCII)
            }
            buf.write(b)
        }
    }

    private fun computeWebSocketAccept(clientKey: String): String {
        val concat = "$clientKey" + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val sha1 = MessageDigest.getInstance("SHA-1").digest(concat.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(sha1, Base64.NO_WRAP)
    }

    private fun readWsFrame(ins: InputStream): WsFrame? {
        var firstOpcode = -1
        val combined = ByteArrayOutputStream()
        while (true) {
            val b0 = ins.read()
            if (b0 == -1) return null
            val b1 = ins.read()
            if (b1 == -1) return null

            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                val ext = readExactBytes(ins, 2)
                len = (((ext[0].toInt() and 0xFF) shl 8) or (ext[1].toInt() and 0xFF)).toLong()
            } else if (len == 127L) {
                val ext = readExactBytes(ins, 8)
                len = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).long
            }
            if (len < 0 || len > 16L * 1024L * 1024L) return null

            val maskKey = if (masked) readExactBytes(ins, 4) else null
            val payload = readExactBytes(ins, len.toInt())
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                }
            }

            if (opcode >= 0x08) {
                return WsFrame(opcode, payload)
            }
            if (firstOpcode == -1) firstOpcode = opcode
            combined.write(payload)
            if (fin) {
                return WsFrame(firstOpcode, combined.toByteArray())
            }
        }
    }

    @Synchronized
    private fun sendWsText(outs: OutputStream, text: String) {
        sendWsFrameInternal(outs, 0x01, text.toByteArray(Charsets.UTF_8))
    }

    @Synchronized
    private fun sendWsControl(outs: OutputStream, opcode: Int, payload: ByteArray) {
        sendWsFrameInternal(outs, opcode, payload)
    }

    private fun sendWsFrameInternal(outs: OutputStream, opcode: Int, payload: ByteArray) {
        runCatching {
            val header = ByteArrayOutputStream()
            header.write(0x80 or (opcode and 0x0F))
            val len = payload.size
            when {
                len < 126 -> header.write(len)
                len <= 65535 -> {
                    header.write(126)
                    header.write((len ushr 8) and 0xFF)
                    header.write(len and 0xFF)
                }
                else -> {
                    header.write(127)
                    header.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(len.toLong()).array())
                }
            }
            outs.write(header.toByteArray())
            outs.write(payload)
            outs.flush()
        }
    }

    private fun readExactBytes(ins: InputStream, count: Int): ByteArray {
        val out = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val r = ins.read(out, offset, count - offset)
            if (r <= 0) throw EOFException("Unexpected stream EOF")
            offset += r
        }
        return out
    }

    private fun writeHttpJson(outs: OutputStream, statusCode: Int, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val statusText = when (statusCode) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            else -> "Error"
        }
        val hdr = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        outs.write(hdr.toByteArray(Charsets.US_ASCII))
        outs.write(bytes)
        outs.flush()
    }

    private fun parseQueryParams(rawPath: String): Map<String, String> {
        val qIdx = rawPath.indexOf('?')
        if (qIdx == -1 || qIdx == rawPath.lastIndex) return emptyMap()
        val result = mutableMapOf<String, String>()
        rawPath.substring(qIdx + 1).split('&').forEach { pair ->
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                result[k] = v
            }
        }
        return result
    }
}
