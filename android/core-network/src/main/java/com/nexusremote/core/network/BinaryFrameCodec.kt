package com.nexusremote.core.network

import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class BinaryFrameType(val code: Byte) {
    MOUSE_DELTA(0x01),
    MOUSE_BUTTON(0x02),
    MOUSE_SCROLL(0x03),
    MOUSE_ABS_TOUCH(0x04),
    KEY_EVENT(0x05),
    GAMEPAD_STATE(0x06),
    VIDEO_FRAME_PC_TO_PHONE(0x10),
    VIDEO_FRAME_PHONE_TO_PC(0x11);

    companion object {
        fun fromCode(code: Byte): BinaryFrameType? = entries.firstOrNull { it.code == code }
    }
}

data class VideoFramePacket(
    val direction: BinaryFrameType,
    val width: Int,
    val height: Int,
    val sequence: Int,
    val jpegBytes: ByteArray
)

object BinaryFrameCodec {
    fun encodeMouseDelta(dx: Short, dy: Short): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.PROTOCOL_VERSION.toByte())
            put(BinaryFrameType.MOUSE_DELTA.code)
            putShort(0)
            putShort(dx)
            putShort(dy)
        }.array()
    }

    fun encodeMouseButton(button: Int, action: Int): ByteArray {
        return byteArrayOf(
            ProtocolConstants.PROTOCOL_VERSION.toByte(),
            BinaryFrameType.MOUSE_BUTTON.code,
            0, 0,
            button.toByte(),
            action.toByte()
        )
    }

    fun encodeMouseScroll(dx: Short, dy: Short): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.PROTOCOL_VERSION.toByte())
            put(BinaryFrameType.MOUSE_SCROLL.code)
            putShort(0)
            putShort(dx)
            putShort(dy)
        }.array()
    }

    fun encodeMouseAbsTouch(normX: Int, normY: Int, action: Int): ByteArray {
        return ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.PROTOCOL_VERSION.toByte())
            put(BinaryFrameType.MOUSE_ABS_TOUCH.code)
            putShort(0)
            putShort(normX.coerceIn(0, 65535).toShort())
            putShort(normY.coerceIn(0, 65535).toShort())
            put(action.toByte())
        }.array()
    }

    fun encodeKeyEvent(vkCode: Int, modifiers: Int, action: Int, textRune: String? = null): ByteArray {
        val runeBytes = textRune?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
        val flags: Short = if (runeBytes.isNotEmpty()) 0x01 else 0x00
        return ByteBuffer.allocate(10 + runeBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.PROTOCOL_VERSION.toByte())
            put(BinaryFrameType.KEY_EVENT.code)
            putShort(flags)
            putShort(vkCode.toShort())
            putShort(modifiers.toShort())
            put(action.toByte())
            put(0)
            if (runeBytes.isNotEmpty()) put(runeBytes)
        }.array()
    }

    fun encodeGamepadState(
        buttonsMask: Int,
        lx: Short,
        ly: Short,
        rx: Short,
        ry: Short,
        lt: Int,
        rt: Int,
        seq: Int
    ): ByteArray {
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.PROTOCOL_VERSION.toByte())
            put(BinaryFrameType.GAMEPAD_STATE.code)
            putShort(0)
            putShort(buttonsMask.toShort())
            putShort(lx)
            putShort(ly)
            putShort(rx)
            putShort(ry)
            put(lt.coerceIn(0, 255).toByte())
            put(rt.coerceIn(0, 255).toByte())
            putInt(seq)
        }.array()
    }

    fun encodeVideoFrame(
        direction: BinaryFrameType,
        width: Int,
        height: Int,
        seq: Int,
        jpegBytes: ByteArray
    ): ByteArray {
        return ByteBuffer.allocate(16 + jpegBytes.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(ProtocolConstants.PROTOCOL_VERSION.toByte())
            put(direction.code)
            putShort(0)
            putInt(width)
            putInt(height)
            putInt(seq)
            put(jpegBytes)
        }.array()
    }

    fun decodeVideoFrame(bytes: ByteArray): VideoFramePacket? {
        if (bytes.size < 16 || bytes[0].toInt() != ProtocolConstants.PROTOCOL_VERSION) return null
        val type = BinaryFrameType.fromCode(bytes[1]) ?: return null
        if (type != BinaryFrameType.VIDEO_FRAME_PC_TO_PHONE && type != BinaryFrameType.VIDEO_FRAME_PHONE_TO_PC) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        bb.position(4)
        val w = bb.int
        val h = bb.int
        val seq = bb.int
        val payload = bytes.copyOfRange(16, bytes.size)
        return VideoFramePacket(type, w, h, seq, payload)
    }
}
