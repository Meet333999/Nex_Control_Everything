package com.nexusremote.tvapp.server

import android.util.Base64
import com.nexusremote.core.network.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM UDP Fast-Path receiver on port 48779 matching UdpFastPathClient:
 * Packet layout: [4B sessionId LE][4B seq LE][12B nonce][16B GCM tag][ciphertext]
 */
class TvUdpFastPathReceiver(
    private val scope: CoroutineScope,
    private val onDecryptedBinaryFrame: (sessionId: Int, frameBytes: ByteArray) -> Unit
) {
    data class UdpSessionCredentials(
        val sessionId: Long,
        val keyB64: String,
        val keyBytes: ByteArray
    )

    private val sessions = ConcurrentHashMap<Int, SecretKeySpec>()
    private val lastSequences = ConcurrentHashMap<Int, Int>()
    private val rng = SecureRandom()
    private val ackSeq = AtomicInteger(1)

    @Volatile private var socket: DatagramSocket? = null
    private var receiveJob: Job? = null

    val listenPort: Int = 48779

    fun registerSession(): UdpSessionCredentials {
        val keyBytes = ByteArray(32).also { rng.nextBytes(it) }
        var sessionId: Int
        do {
            sessionId = rng.nextInt() and 0x7FFFFFFF
        } while (sessionId == 0 || sessions.containsKey(sessionId))

        sessions[sessionId] = SecretKeySpec(keyBytes, "AES")
        lastSequences[sessionId] = -1
        return UdpSessionCredentials(
            sessionId = sessionId.toLong(),
            keyB64 = Base64.encodeToString(keyBytes, Base64.NO_WRAP),
            keyBytes = keyBytes
        )
    }

    fun unregisterSession(sessionId: Int) {
        sessions.remove(sessionId)
        lastSequences.remove(sessionId)
    }

    fun start() {
        if (receiveJob?.isActive == true) return
        receiveJob = scope.launch(Dispatchers.IO) {
            val rxBuf = ByteArray(2048)
            try {
                val sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(listenPort))
                }
                socket = sock

                while (isActive) {
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    sock.receive(pkt)
                    val len = pkt.length
                    // Minimum packet: 8B header + 12B nonce + 16B tag + >=1B payload = 37B
                    if (len < 37) continue

                    val sessionId = ByteBuffer.wrap(rxBuf, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    val seq = ByteBuffer.wrap(rxBuf, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    val key = sessions[sessionId] ?: continue

                    // Basic replay/out-of-order guard while tolerating minor UDP reordering
                    val lastSeq = lastSequences[sessionId] ?: -1
                    if (seq <= lastSeq - 64) continue
                    if (seq > lastSeq) lastSequences[sessionId] = seq

                    val nonce = rxBuf.copyOfRange(8, 20)
                    val cipherLen = len - 36
                    if (cipherLen <= 0) continue

                    // Java GCM expects ciphertext || tag
                    val cipherAndTag = ByteArray(cipherLen + 16)
                    System.arraycopy(rxBuf, 36, cipherAndTag, 0, cipherLen)
                    System.arraycopy(rxBuf, 20, cipherAndTag, cipherLen, 16)

                    val plain = runCatching {
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
                        cipher.updateAAD(rxBuf, 0, 8)
                        cipher.doFinal(cipherAndTag)
                    }.getOrNull() ?: continue

                    if (plain.size == 2 &&
                        plain[0] == ProtocolConstants.PROTOCOL_VERSION.toByte() &&
                        plain[1] == 0xFE.toByte()
                    ) {
                        sendProbeAck(sock, pkt, sessionId, key)
                    } else if (plain.size >= 4) {
                        onDecryptedBinaryFrame(sessionId, plain)
                    }
                }
            } catch (_: Throwable) {
                // Socket closed cleanly on stop()
            }
        }
    }

    private fun sendProbeAck(sock: DatagramSocket, incoming: DatagramPacket, sessionId: Int, key: SecretKeySpec) {
        runCatching {
            val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(sessionId)
                .putInt(ackSeq.getAndIncrement())
                .array()
            val nonce = ByteArray(12).also { rng.nextBytes(it) }
            val ackPlain = byteArrayOf(ProtocolConstants.PROTOCOL_VERSION.toByte(), 0xFF.toByte())

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
            cipher.updateAAD(header)
            val cipherAndTag = cipher.doFinal(ackPlain)
            val cipherLen = cipherAndTag.size - 16

            val out = ByteArray(8 + 12 + 16 + cipherLen)
            System.arraycopy(header, 0, out, 0, 8)
            System.arraycopy(nonce, 0, out, 8, 12)
            System.arraycopy(cipherAndTag, cipherLen, out, 20, 16)
            System.arraycopy(cipherAndTag, 0, out, 36, cipherLen)

            sock.send(DatagramPacket(out, out.size, incoming.socketAddress))
        }
    }

    fun stop() {
        receiveJob?.cancel()
        receiveJob = null
        runCatching { socket?.close() }
        socket = null
        sessions.clear()
        lastSequences.clear()
    }
}
