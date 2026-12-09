package com.nexusremote.gamecontroller

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.unit.dp
import com.nexusremote.core.network.BinaryFrameCodec
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.storage.GamepadProfileEntity
import com.nexusremote.core.storage.NexusDao
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.theme.NexusColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.hypot

@Composable
fun GameControllerScreen(
    connection: NexusConnectionManager,
    dao: NexusDao
) {
    val scope = rememberCoroutineScope()
    val profiles by dao.observeGamepadProfiles().collectAsState(initial = emptyList())
    var selectedLayout by remember { mutableStateOf("Xbox 360 Standard") }
    var sensitivity by remember { mutableFloatStateOf(1.0f) }
    var showProfileMenu by remember { mutableStateOf(false) }
    var showEditor by remember { mutableStateOf(false) }

    var buttonsMask by remember { mutableIntStateOf(0) }
    var lx by remember { mutableFloatStateOf(0f) }
    var ly by remember { mutableFloatStateOf(0f) }
    var rx by remember { mutableFloatStateOf(0f) }
    var ry by remember { mutableFloatStateOf(0f) }
    var lt by remember { mutableIntStateOf(0) }
    var rt by remember { mutableIntStateOf(0) }
    var seq by remember { mutableIntStateOf(1) }

    // 60Hz low-latency gamepad state transmitter while active
    LaunchedEffect(Unit) {
        var lastSnapshot = ""
        while (isActive) {
            val sLx = (lx * sensitivity * 32767f).toInt().coerceIn(-32767, 32767).toShort()
            val sLy = (-ly * sensitivity * 32767f).toInt().coerceIn(-32767, 32767).toShort()
            val sRx = (rx * sensitivity * 32767f).toInt().coerceIn(-32767, 32767).toShort()
            val sRy = (-ry * sensitivity * 32767f).toInt().coerceIn(-32767, 32767).toShort()
            val snap = "$buttonsMask|$sLx|$sLy|$sRx|$sRy|$lt|$rt"
            if (snap != lastSnapshot) {
                lastSnapshot = snap
                connection.sendInputBinary(
                    BinaryFrameCodec.encodeGamepadState(buttonsMask, sLx, sLy, sRx, sRy, lt, rt, seq++)
                )
            }
            delay(16)
        }
    }

    fun setBit(bit: Int, pressed: Boolean) {
        buttonsMask = if (pressed) buttonsMask or (1 shl bit) else buttonsMask and (1 shl bit).inv()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                OutlinedButton(onClick = { showProfileMenu = true }) {
                    Text(selectedLayout)
                }
                DropdownMenu(expanded = showProfileMenu, onDismissRequest = { showProfileMenu = false }) {
                    listOf("Xbox 360 Standard", "Racing Wheel", "FPS Precision").forEach { preset ->
                        DropdownMenuItem(
                            text = { Text(preset) },
                            onClick = {
                                selectedLayout = preset
                                sensitivity = if (preset == "FPS Precision") 1.25f else 1.0f
                                showProfileMenu = false
                            }
                        )
                    }
                    profiles.forEach { p ->
                        DropdownMenuItem(
                            text = { Text("Saved: ${p.name}") },
                            onClick = {
                                selectedLayout = p.name
                                sensitivity = p.sensitivity
                                showProfileMenu = false
                            }
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { showEditor = !showEditor }) {
                    Text(if (showEditor) "Done" else "Customize")
                }
                Button(onClick = {
                    scope.launch {
                        dao.upsertGamepadProfile(
                            GamepadProfileEntity(
                                id = selectedLayout.lowercase().replace(" ", "_"),
                                name = selectedLayout,
                                layoutJson = """{"layout":"$selectedLayout"}""",
                                sensitivity = sensitivity
                            )
                        )
                    }
                }) { Text("Save Profile") }
            }
        }

        if (showEditor) {
            NexusCard(modifier = Modifier.fillMaxWidth()) {
                Text("Stick Sensitivity (${String.format("%.2fx", sensitivity)})", style = MaterialTheme.typography.labelMedium)
                Slider(value = sensitivity, onValueChange = { sensitivity = it }, valueRange = 0.5f..1.8f)
                Text("Note: Xbox 360 virtual controller requires ViGEmBus driver on Windows.", style = MaterialTheme.typography.labelSmall)
            }
        }

        // Shoulder & Trigger row
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HoldButton("LT", Modifier.weight(1f)) { lt = if (it) 255 else 0 }
            HoldButton("LB", Modifier.weight(1f)) { setBit(4, it) }
            HoldButton("Back", Modifier.weight(0.8f)) { setBit(7, it) }
            HoldButton("Start", Modifier.weight(0.8f)) { setBit(6, it) }
            HoldButton("RB", Modifier.weight(1f)) { setBit(5, it) }
            HoldButton("RT", Modifier.weight(1f)) { rt = if (it) 255 else 0 }
        }

        // Main Gamepad Controls (Left Stick + D-pad | Right Stick + ABXY)
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                AnalogStickPad(
                    label = "LS",
                    onMove = { x, y -> lx = x; ly = y }
                )
                // D-Pad
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    HoldButton("▲", Modifier.size(44.dp)) { setBit(8, it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                        HoldButton("◀", Modifier.size(44.dp)) { setBit(10, it) }
                        HoldButton("▶", Modifier.size(44.dp)) { setBit(11, it) }
                    }
                    HoldButton("▼", Modifier.size(44.dp)) { setBit(9, it) }
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                // ABXY Diamond
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    HoldButton("Y", Modifier.size(48.dp), NexusColors.Warning) { setBit(3, it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        HoldButton("X", Modifier.size(48.dp), NexusColors.AccentBlue) { setBit(2, it) }
                        HoldButton("B", Modifier.size(48.dp), NexusColors.Error) { setBit(1, it) }
                    }
                    HoldButton("A", Modifier.size(48.dp), NexusColors.Success) { setBit(0, it) }
                }
                AnalogStickPad(
                    label = "RS",
                    onMove = { x, y -> rx = x; ry = y }
                )
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun HoldButton(
    label: String,
    modifier: Modifier = Modifier,
    accent: Color = NexusColors.SurfaceElevated,
    onPressedChange: (Boolean) -> Unit
) {
    var pressed by remember { mutableStateOf(false) }
    Button(
        onClick = {},
        modifier = modifier.pointerInteropFilter { ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = true
                    onPressedChange(true)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pressed = false
                    onPressedChange(false)
                    true
                }
                else -> false
            }
        },
        shape = CircleShape,
        contentPadding = PaddingValues(0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (pressed) NexusColors.AccentBlue else accent
        )
    ) {
        Text(label)
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AnalogStickPad(
    label: String,
    onMove: (Float, Float) -> Unit
) {
    var knobX by remember { mutableFloatStateOf(0f) }
    var knobY by remember { mutableFloatStateOf(0f) }

    Box(
        modifier = Modifier
            .size(132.dp)
            .pointerInteropFilter { ev ->
                val radius = 150f
                val cx = 180f
                val cy = 180f
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        val dx = ev.x - cx
                        val dy = ev.y - cy
                        val dist = hypot(dx, dy).coerceAtLeast(1f)
                        val clamped = minOf(dist, radius)
                        val nx = (dx / dist) * (clamped / radius)
                        val ny = (dy / dist) * (clamped / radius)
                        knobX = nx
                        knobY = ny
                        onMove(nx, ny)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        knobX = 0f
                        knobY = 0f
                        onMove(0f, 0f)
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val r = size.minDimension / 2f - 8f
            drawCircle(color = NexusColors.SurfaceElevated, radius = r, center = center)
            drawCircle(color = NexusColors.Border, radius = r, center = center, style = Stroke(width = 3f))
            val knobCenter = Offset(center.x + knobX * r * 0.65f, center.y + knobY * r * 0.65f)
            drawCircle(color = NexusColors.AccentBlue, radius = r * 0.36f, center = knobCenter)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = NexusColors.TextSecondary)
    }
}
