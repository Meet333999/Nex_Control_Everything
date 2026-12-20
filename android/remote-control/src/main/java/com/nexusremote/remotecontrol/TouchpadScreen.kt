package com.nexusremote.remotecontrol

import android.view.MotionEvent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.components.NexusChip
import com.nexusremote.core.ui.components.NexusStatusPill
import com.nexusremote.core.ui.theme.NexusColors
import kotlin.math.abs

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TouchpadScreen(
    connection: NexusConnectionManager,
    initialSensitivity: Float = 1.4f,
    initialScrollSpeed: Float = 1.0f,
    onSensitivityChanged: (Float) -> Unit = {},
    onScrollSpeedChanged: (Float) -> Unit = {}
) {
    val udpReady by connection.udpFastPathReady.collectAsState()
    var sensitivity by remember { mutableFloatStateOf(initialSensitivity) }
    var scrollSpeed by remember { mutableFloatStateOf(initialScrollSpeed) }
    var showSettings by remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }

    var activePointerId by remember { mutableIntStateOf(-1) }
    var lastX by remember { mutableFloatStateOf(0f) }
    var lastY by remember { mutableFloatStateOf(0f) }
    var downX by remember { mutableFloatStateOf(0f) }
    var downY by remember { mutableFloatStateOf(0f) }
    var downTimeMs by remember { mutableLongStateOf(0L) }
    var lastTapTimeMs by remember { mutableLongStateOf(0L) }
    var maxPointers by remember { mutableIntStateOf(1) }
    var totalMoved by remember { mutableFloatStateOf(0f) }
    var remScrollX by remember { mutableFloatStateOf(0f) }
    var remScrollY by remember { mutableFloatStateOf(0f) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isDragging) "Touchpad • Dragging" else "Touchpad",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                NexusStatusPill(
                    label = if (udpReady) "UDP Fast" else "WSS",
                    color = if (udpReady) NexusColors.Success else NexusColors.Info
                )
            }
            NexusChip(
                label = if (showSettings) "Done" else "Tuning",
                icon = Icons.Default.Tune,
                selected = showSettings,
                onClick = { showSettings = !showSettings }
            )
        }

        if (showSettings) {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Cursor Sensitivity", style = MaterialTheme.typography.labelMedium)
                    Text(String.format("%.1fx", sensitivity), style = MaterialTheme.typography.labelMedium, color = NexusColors.AccentBlue)
                }
                Slider(
                    value = sensitivity,
                    onValueChange = {
                        sensitivity = it
                        onSensitivityChanged(it)
                    },
                    valueRange = 0.4f..4.0f,
                    colors = SliderDefaults.colors(thumbColor = NexusColors.AccentBlue, activeTrackColor = NexusColors.AccentBlue)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Two-Finger Scroll Speed", style = MaterialTheme.typography.labelMedium)
                    Text(String.format("%.1fx", scrollSpeed), style = MaterialTheme.typography.labelMedium, color = NexusColors.AccentViolet)
                }
                Slider(
                    value = scrollSpeed,
                    onValueChange = {
                        scrollSpeed = it
                        onScrollSpeedChanged(it)
                    },
                    valueRange = 0.4f..3.0f,
                    colors = SliderDefaults.colors(thumbColor = NexusColors.AccentViolet, activeTrackColor = NexusColors.AccentViolet)
                )
            }
        }

        val padShape = RoundedCornerShape(16.dp)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(NexusColors.Surface, padShape)
                .border(
                    BorderStroke(1.dp, if (isDragging) NexusColors.AccentBlue else NexusColors.Border),
                    padShape
                )
                .drawBehind {
                    // Lightweight subtle corner ticks and right scroll rail hint (zero allocations)
                    val tick = 18.dp.toPx()
                    val pad = 16.dp.toPx()
                    val stroke = 2.dp.toPx()
                    val tickColor = if (isDragging) NexusColors.AccentBlue else NexusColors.Border
                    // Top-left
                    drawLine(tickColor, Offset(pad, pad), Offset(pad + tick, pad), stroke)
                    drawLine(tickColor, Offset(pad, pad), Offset(pad, pad + tick), stroke)
                    // Top-right
                    drawLine(tickColor, Offset(size.width - pad, pad), Offset(size.width - pad - tick, pad), stroke)
                    drawLine(tickColor, Offset(size.width - pad, pad), Offset(size.width - pad, pad + tick), stroke)
                    // Bottom-left
                    drawLine(tickColor, Offset(pad, size.height - pad), Offset(pad + tick, size.height - pad), stroke)
                    drawLine(tickColor, Offset(pad, size.height - pad), Offset(pad, size.height - pad - tick), stroke)
                    // Bottom-right
                    drawLine(tickColor, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - tick, size.height - pad), stroke)
                    drawLine(tickColor, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - tick), stroke)
                    // Faint center crosshair
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val cross = 8.dp.toPx()
                    drawLine(NexusColors.BorderSubtle, Offset(cx - cross, cy), Offset(cx + cross, cy), 1.5f)
                    drawLine(NexusColors.BorderSubtle, Offset(cx, cy - cross), Offset(cx, cy + cross), 1.5f)
                }
                .pointerInteropFilter { event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            activePointerId = event.getPointerId(0)
                            lastX = event.x
                            lastY = event.y
                            downX = event.x
                            downY = event.y
                            downTimeMs = System.currentTimeMillis()
                            maxPointers = 1
                            totalMoved = 0f
                            remScrollX = 0f
                            remScrollY = 0f
                            true
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            maxPointers = maxOf(maxPointers, event.pointerCount)
                            val idx = event.findPointerIndex(activePointerId)
                            if (idx >= 0) {
                                lastX = event.getX(idx)
                                lastY = event.getY(idx)
                            }
                            true
                        }
                        MotionEvent.ACTION_POINTER_UP -> {
                            val liftedId = event.getPointerId(event.actionIndex)
                            if (liftedId == activePointerId) {
                                val nextIdx = if (event.actionIndex == 0) 1 else 0
                                if (nextIdx < event.pointerCount) {
                                    activePointerId = event.getPointerId(nextIdx)
                                    lastX = event.getX(nextIdx)
                                    lastY = event.getY(nextIdx)
                                }
                            }
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val idx = event.findPointerIndex(activePointerId).let { if (it >= 0) it else 0 }
                            val cx = event.getX(idx)
                            val cy = event.getY(idx)
                            val dx = cx - lastX
                            val dy = cy - lastY
                            lastX = cx
                            lastY = cy
                            totalMoved += abs(dx) + abs(dy)

                            if (event.pointerCount >= 2) {
                                remScrollY += dy * scrollSpeed * 4.0f
                                remScrollX += dx * scrollSpeed * 2.5f
                                val sy = remScrollY.toInt().coerceIn(-600, 600)
                                val sx = remScrollX.toInt().coerceIn(-600, 600)
                                if (sy != 0 || sx != 0) {
                                    remScrollY -= sy
                                    remScrollX -= sx
                                    connection.sendMouseScroll(sx.toShort(), sy.toShort())
                                }
                            } else {
                                if (!isDragging && totalMoved < 14f && (System.currentTimeMillis() - downTimeMs) > 420L) {
                                    isDragging = true
                                    connection.sendMouseClick(1, 1) // Left Down
                                }
                                val scaledDx = (dx * sensitivity).coerceIn(-250f, 250f)
                                val scaledDy = (dy * sensitivity).coerceIn(-250f, 250f)
                                connection.mouseBatcher.enqueueDelta(scaledDx, scaledDy)
                            }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            activePointerId = -1
                            connection.mouseBatcher.flushNow()
                            if (isDragging) {
                                isDragging = false
                                connection.sendMouseClick(1, 2) // Left Up
                            } else {
                                val elapsed = System.currentTimeMillis() - downTimeMs
                                val dist = abs(event.x - downX) + abs(event.y - downY)
                                if (elapsed < 260L && dist < 24f) {
                                    if (maxPointers >= 2) {
                                        connection.sendMouseClick(2, 3) // Right click
                                    } else {
                                        val now = System.currentTimeMillis()
                                        if (now - lastTapTimeMs < 280L) {
                                            connection.sendMouseClick(1, 4) // Double click
                                            lastTapTimeMs = 0L
                                        } else {
                                            connection.sendMouseClick(1, 3) // Left click
                                            lastTapTimeMs = now
                                        }
                                    }
                                }
                            }
                            true
                        }
                        else -> false
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    imageVector = Icons.Default.Mouse,
                    contentDescription = null,
                    tint = NexusColors.TextMuted.copy(alpha = 0.5f)
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "1-Finger Move • Tap • Hold to Drag",
                    color = NexusColors.TextMuted,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "2-Finger Scroll • 2-Finger Tap = Right Click",
                    color = NexusColors.TextMuted.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { connection.sendMouseClick(1, 3) },
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("Left Click", maxLines = 1) }
            Button(
                onClick = { connection.sendMouseClick(3, 3) },
                modifier = Modifier.width(68.dp).height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("Mid", maxLines = 1) }
            Button(
                onClick = { connection.sendMouseClick(2, 3) },
                modifier = Modifier.weight(1f).height(52.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = NexusColors.SurfaceElevated)
            ) { Text("Right Click", maxLines = 1) }
        }
    }
}
