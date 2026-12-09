package com.nexusremote.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MouseInputBatcherTest {
    @Test
    fun subPixelDeltas_accumulateWithoutLoss() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val emitted = mutableListOf<Pair<Short, Short>>()
        val batcher = MouseInputBatcher(scope) { bytes ->
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            bb.position(4)
            emitted.add(bb.short to bb.short)
        }

        batcher.enqueueDelta(0.4f, 0.3f)
        batcher.flushNow()
        assertEquals(0, emitted.size)

        batcher.enqueueDelta(0.4f, 0.3f)
        batcher.flushNow()
        assertEquals(0, emitted.size)

        batcher.enqueueDelta(0.4f, 0.5f) // totals: 1.2f, 1.1f -> emits (1, 1) and keeps (0.2f, 0.1f)
        batcher.flushNow()
        assertEquals(1, emitted.size)
        assertEquals(1.toShort() to 1.toShort(), emitted[0])

        scope.cancel()
    }
}
