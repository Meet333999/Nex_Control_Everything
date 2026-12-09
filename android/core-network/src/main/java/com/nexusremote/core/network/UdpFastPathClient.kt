package com.nexusremote.core.network

import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM encrypted UDP fast-path client matching Windows UdpFastPathServer:
 * [4B sessionId LE][4B seq LE][12B nonce][ciphertext + 16B GCM tag]
 * Note: Java AES/GCM outputs ciphertext followed by 16-byte tag; Windows UdpFastPathServer expects
 * [16B tag][ciphertext], so we swap tag and ciphertext cleanly to match .NET AesGcm.
 */
class UdpFastPathClient(private val scope: CoroutineScope) {
    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val seqCounter = AtomicInteger(1)
    private val rng = SecureRandom()

    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var targetAddress: InetAddress? = null
    @Volatile private var targetPort: Int = 0
    @Volatile private var sessionId: Int = 0
    @Volatile private var secretKey: SecretKeySpec? = null
    private var probeJob: Job? = null

    fun start(hostIp: String, udpPort: Int, sessionId: Int, keyB64: String) {
        stop()
        if (udpPort <= 0 || sessionId == 0 || keyB64.isBlank()) return
        val keyBytes = runCatching { Base64.decode(keyB64, Base64.NO_WRAP) }.getOrNull() ?: return
        if (keyBytes.size != 32) return

        probeJob = scope.launch(Dispatchers.IO) {
            try {
                val addr = InetAddress.getByName(hostIp)
                val sock = DatagramSocket().apply { soTimeout = 1500 }
                socket = sock
                targetAddress = addr
                targetPort = udpPort
                this@UdpFastPathClient.sessionId = sessionId
                secretKey = SecretKeySpec(keyBytes, "AES")
                seqCounter.set(1)

                // Send encrypted probe [0x01, 0xFE] and await [0x01, 0xFF] ack
                val probePlain = byteArrayOf(ProtocolConstants.PROTOCOL_VERSION.toByte(), 0xFE.toByte())
                val rxBuf = ByteArray(128)
                repeat(3) {
                    if (!isActive) return@launch
                    sendEncryptedInternal(probePlain)
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    val ok = runCatching {
                        sock.receive(pkt)
                        pkt.length >= 38
                    }.getOrDefault(false)
                    if (ok) {
                        _isReady.value = true
                        return@launch
                    }
                }
            } catch (_: Throwable) {
                _isReady.value = false
            }
        }
    }

    fun trySend(plainPayload: ByteArray): Boolean {
        if (!_isReady.value) return false
        return runCatching {
            sendEncryptedInternal(plainPayload)
            true
        }.getOrDefault(false)
    }

    private fun sendEncryptedInternal(plainPayload: ByteArray) {
        val sock = socket ?: return
        val addr = targetAddress ?: return
        val key = secretKey ?: return
        val seq = seqCounter.getAndIncrement()

        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(sessionId)
            .putInt(seq)
            .array()

        val nonce = ByteArray(12)
        rng.nextBytes(nonce)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        cipher.updateAAD(header)
        val cipherAndTag = cipher.doFinal(plainPayload)
        val cipherLen = cipherAndTag.size - 16

        // Pack as: [8B header][12B nonce][16B tag][ciphertext]
        val packetBytes = ByteArray(8 + 12 + 16 + cipherLen)
        System.arraycopy(header, 0, packetBytes, 0, 8)
        System.arraycopy(nonce, 0, packetBytes, 8, 12)
        System.arraycopy(cipherAndTag, cipherLen, packetBytes, 20, 16)
        System.arraycopy(cipherAndTag, 0, packetBytes, 36, cipherLen)

        sock.send(DatagramPacket(packetBytes, packetBytes.size, addr, targetPort))
    }

    fun stop() {
        _isReady.value = false
        probeJob?.cancel()
        probeJob = null
        runCatching { socket?.close() }
        socket = null
        secretKey = null
    }
}
