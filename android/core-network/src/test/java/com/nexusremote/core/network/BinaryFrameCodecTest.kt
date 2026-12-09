package com.nexusremote.core.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BinaryFrameCodecTest {
    @Test
    fun mouseDelta_encodesLittleEndian() {
        val bytes = BinaryFrameCodec.encodeMouseDelta(-25, 140)
        assertEquals(8, bytes.size)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1.toByte(), bb.get())
        assertEquals(BinaryFrameType.MOUSE_DELTA.code, bb.get())
        bb.short // flags
        assertEquals((-25).toShort(), bb.short)
        assertEquals(140.toShort(), bb.short)
    }

    @Test
    fun videoFrame_roundTrips() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val encoded = BinaryFrameCodec.encodeVideoFrame(BinaryFrameType.VIDEO_FRAME_PC_TO_PHONE, 1280, 720, 42, payload)
        val decoded = BinaryFrameCodec.decodeVideoFrame(encoded)
        assertNotNull(decoded)
        assertEquals(1280, decoded!!.width)
        assertEquals(720, decoded.height)
        assertEquals(42, decoded.sequence)
        assertArrayEquals(payload, decoded.jpegBytes)
    }
}
