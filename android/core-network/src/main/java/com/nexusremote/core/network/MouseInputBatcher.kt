package com.nexusremote.core.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Sub-pixel-accurate input coalescer that preserves fractional finger deltas across frames
 * and flushes at ~125 Hz (8 ms) or immediately before clicks.
 */
class MouseInputBatcher(
    private val scope: CoroutineScope,
    private val sendBinary: (ByteArray) -> Unit
) {
    private val gate = Any()
    private var accX = 0f
    private var accY = 0f
    private var flushJob: Job? = null

    fun start() {
        if (flushJob?.isActive == true) return
        flushJob = scope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(8)
                flushNow()
            }
        }
    }

    fun stop() {
        flushJob?.cancel()
        flushJob = null
        synchronized(gate) {
            accX = 0f
            accY = 0f
        }
    }

    fun enqueueDelta(dx: Float, dy: Float) {
        synchronized(gate) {
            accX += dx
            accY += dy
        }
    }

    fun flushNow() {
        val dxInt: Int
        val dyInt: Int
        synchronized(gate) {
            dxInt = accX.toInt()
            dyInt = accY.toInt()
            if (dxInt == 0 && dyInt == 0) return
            accX -= dxInt
            accY -= dyInt
        }
        val clampedDx = dxInt.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        val clampedDy = dyInt.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        sendBinary(BinaryFrameCodec.encodeMouseDelta(clampedDx, clampedDy))
    }
}
