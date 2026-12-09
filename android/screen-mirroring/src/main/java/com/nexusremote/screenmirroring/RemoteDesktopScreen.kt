package com.nexusremote.screenmirroring

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nexusremote.core.network.BinaryFrameType
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.ui.components.NexusCard
import com.nexusremote.core.ui.theme.NexusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun RemoteDesktopScreen(
    connection: NexusConnectionManager,
    initialPreset: String = "BALANCED",
    lowPowerMode: Boolean = false,
    onExitFullscreen: (() -> Unit)? = null
) {
    var preset by remember { mutableStateOf(if (lowPowerMode) "LOW" else initialPreset) }
    var isPaused by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var trackpadMode by remember { mutableStateOf(false) }
    var showQualityMenu by remember { mutableStateOf(false) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var frameWidth by remember { mutableIntStateOf(1280) }
    var frameHeight by remember { mutableIntStateOf(720) }
    var scale by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var viewSize by remember { mutableStateOf(IntSize(1, 1)) }
    var slowFrameStreak by remember { mutableIntStateOf(0) }

    // Touch gesture state
    var downX by remember { mutableFloatStateOf(0f) }
    var downY by remember { mutableFloatStateOf(0f) }
    var lastX by remember { mutableFloatStateOf(0f) }
    var lastY by remember { mutableFloatStateOf(0f) }
    var downTimeMs by remember { mutableLongStateOf(0L) }
    var lastMoveSendMs by remember { mutableLongStateOf(0L) }
    var lastPinchDist by remember { mutableFloatStateOf(0f) }
    var maxPointers by remember { mutableIntStateOf(1) }
    var totalMoved by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(preset) {
        connection.requestPcScreenStream("start", preset = preset)
    }

    DisposableEffect(Unit) {
        onDispose {
            connection.requestPcScreenStream("stop")
        }
    }

    // Decode incoming JPEG frames off the main thread so Compose touch input never stalls
    LaunchedEffect(Unit) {
        connection.videoFrames.collect { frame ->
            if (frame.direction != BinaryFrameType.VIDEO_FRAME_PC_TO_PHONE) return@collect
            val t0 = System.currentTimeMillis()
            val decoded = withContext(Dispatchers.Default) {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                BitmapFactory.decodeByteArray(frame.jpegBytes, 0, frame.jpegBytes.size, opts)
            }
            if (decoded != null) {
                frameWidth = frame.width.coerceAtLeast(1)
                frameHeight = frame.height.coerceAtLeast(1)
                bitmap = decoded
            }
            val decodeMs = System.currentTimeMillis() - t0
            if (preset == "AUTO" || preset == "HIGH") {
                if (decodeMs > 60L) {
                    slowFrameStreak++
                    if (slowFrameStreak >= 8) {
                        slowFrameStreak = 0
                        preset = if (preset == "HIGH") "BALANCED" else "LOW"
                        connection.requestPcScreenStream("quality", preset = preset)
                    }
                } else {
                    slowFrameStreak = 0
                }
            }
        }
    }

    fun mapTouchToNormalizedDesktop(touchX: Float, touchY: Float): Pair<Int, Int> {
        val boxW = viewSize.width.coerceAtLeast(1).toFloat()
        val boxH = viewSize.height.coerceAtLeast(1).toFloat()
        val imgAspect = frameWidth.toFloat() / frameHeight.toFloat().coerceAtLeast(1f)
        val boxAspect = boxW / boxH

        val fittedW: Float
        val fittedH: Float
        if (boxAspect > imgAspect) {
            fittedH = boxH
            fittedW = fittedH * imgAspect
        } else {
            fittedW = boxW
            fittedH = fittedW / imgAspect
        }

        val cx = boxW / 2f + panX
        val cy = boxH / 2f + panY
        val scaledW = fittedW * scale
        val scaledH = fittedH * scale
        val left = cx - scaledW / 2f
        val top = cy - scaledH / 2f

        val normX = (((touchX - left) / scaledW) * 65535f).toInt().coerceIn(0, 65535)
        val normY = (((touchY - top) / scaledH) * 65535f).toInt().coerceIn(0, 65535)
        return normX to normY
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (!isFullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NexusColors.Surface)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        OutlinedButton(onClick = { showQualityMenu = true }) { Text(preset) }
                        DropdownMenu(expanded = showQualityMenu, onDismissRequest = { showQualityMenu = false }) {
                            listOf("LOW" to "Low (480p 15fps)", "BALANCED" to "Balanced (720p 30fps)", "HIGH" to "High (1080p 30fps)", "AUTO" to "Auto Adaptive").forEach { (id, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        preset = id
                                        connection.requestPcScreenStream("quality", preset = id)
                                        showQualityMenu = false
                                    }
                                )
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        isPaused = !isPaused
                        connection.requestPcScreenStream(if (isPaused) "pause" else "resume")
                    }) { Text(if (isPaused) "Resume" else "Pause") }
                    OutlinedButton(onClick = { trackpadMode = !trackpadMode }) {
                        Text(if (trackpadMode) "Trackpad" else "Touch")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (scale > 1.05f) {
                        OutlinedButton(onClick = { scale = 1f; panX = 0f; panY = 0f }) { Text("Reset") }
                    }
                    Button(
                        onClick = { isFullscreen = true },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                    ) { Text("Full") }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .onSizeChanged { viewSize = it }
                .pointerInteropFilter { ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.x
                            downY = ev.y
                            lastX = ev.x
                            lastY = ev.y
                            downTimeMs = System.currentTimeMillis()
                            maxPointers = 1
                            totalMoved = 0f
                            lastPinchDist = 0f
                            if (!trackpadMode) {
                                val (nx, ny) = mapTouchToNormalizedDesktop(ev.x, ev.y)
                                connection.sendAbsTouch(nx, ny, 0)
                            }
                            true
                        }
                        MotionEvent.ACTION_POINTER_DOWN -> {
                            maxPointers = maxOf(maxPointers, ev.pointerCount)
                            if (ev.pointerCount >= 2) {
                                lastPinchDist = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))
                                lastX = (ev.getX(0) + ev.getX(1)) / 2f
                                lastY = (ev.getY(0) + ev.getY(1)) / 2f
                            }
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (ev.pointerCount >= 2) {
                                val dist = hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))
                                val midX = (ev.getX(0) + ev.getX(1)) / 2f
                                val midY = (ev.getY(0) + ev.getY(1)) / 2f
                                if (lastPinchDist > 10f && dist > 10f) {
                                    scale = (scale * (dist / lastPinchDist)).coerceIn(1f, 3.5f)
                                    if (scale <= 1.02f) {
                                        panX = 0f
                                        panY = 0f
                                    } else {
                                        panX += midX - lastX
                                        panY += midY - lastY
                                    }
                                }
                                lastPinchDist = dist
                                lastX = midX
                                lastY = midY
                            } else {
                                val dx = ev.x - lastX
                                val dy = ev.y - lastY
                                lastX = ev.x
                                lastY = ev.y
                                totalMoved += abs(dx) + abs(dy)

                                if (trackpadMode) {
                                    connection.mouseBatcher.enqueueDelta(dx * 1.5f, dy * 1.5f)
                                } else {
                                    val now = System.currentTimeMillis()
                                    if (now - lastMoveSendMs >= 12L) {
                                        lastMoveSendMs = now
                                        val (nx, ny) = mapTouchToNormalizedDesktop(ev.x, ev.y)
                                        connection.sendAbsTouch(nx, ny, 0)
                                    }
                                }
                            }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            connection.mouseBatcher.flushNow()
                            if (maxPointers == 1) {
                                val elapsed = System.currentTimeMillis() - downTimeMs
                                val dist = abs(ev.x - downX) + abs(ev.y - downY)
                                if (dist < 24f) {
                                    if (!trackpadMode) {
                                        val (nx, ny) = mapTouchToNormalizedDesktop(ev.x, ev.y)
                                        val action = if (elapsed > 450L) 3 else 1
                                        if (action == 3) {
                                            connection.sendAbsTouch(nx, ny, 3) // Right-click
                                        } else {
                                            connection.sendAbsTouch(nx, ny, 1) // Left down
                                            connection.sendAbsTouch(nx, ny, 2) // Left up
                                        }
                                    } else {
                                        connection.sendMouseClick(if (elapsed > 450L) 2 else 1, 3)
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
            val bmp = bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "PC Screen",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = panX,
                            translationY = panY
                        )
                )
            } else {
                Text("Waiting for PC screen stream...", color = NexusColors.TextSecondary)
            }

            if (isFullscreen) {
                OutlinedButton(
                    onClick = {
                        isFullscreen = false
                        onExitFullscreen?.invoke()
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                ) { Text("Exit Full") }
            }
        }
    }
}

@Composable
fun PhoneMirrorControlScreen(connection: NexusConnectionManager) {
    val context = LocalContext.current
    val isProjecting by PhoneProjectionBridge.isProjecting.collectAsState()
    val isPaused by PhoneProjectionBridge.isPaused.collectAsState()
    val fps by PhoneProjectionBridge.targetFps.collectAsState()
    val maxHeight by PhoneProjectionBridge.maxHeight.collectAsState()

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            PhoneProjectionBridge.connectionManager = connection
            val svcIntent = Intent(context, ScreenProjectionService::class.java).apply {
                action = ScreenProjectionService.ACTION_START
                putExtra(ScreenProjectionService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenProjectionService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(context, svcIntent)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Phone Screen Mirroring to PC", style = MaterialTheme.typography.titleLarge)

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                if (isProjecting) "Status: Mirroring active (${maxHeight}p @ ${fps}fps)" else "Status: Ready to project phone screen",
                style = MaterialTheme.typography.titleMedium,
                color = if (isProjecting) NexusColors.Success else NexusColors.TextPrimary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Android requires explicit MediaProjection consent before sharing your display. Protected apps (FLAG_SECURE) remain hidden automatically.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!isProjecting) {
                    Button(
                        onClick = {
                            val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            projectionLauncher.launch(mgr.createScreenCaptureIntent())
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("Start Mirroring") }
                } else {
                    OutlinedButton(
                        onClick = { PhoneProjectionBridge.setPaused(!isPaused) },
                        modifier = Modifier.weight(1f)
                    ) { Text(if (isPaused) "Resume" else "Pause") }
                    Button(
                        onClick = {
                            context.startService(
                                Intent(context, ScreenProjectionService::class.java).apply {
                                    action = ScreenProjectionService.ACTION_STOP
                                }
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = NexusColors.Error),
                        modifier = Modifier.weight(1f)
                    ) { Text("Stop") }
                }
            }
        }

        NexusCard(modifier = Modifier.fillMaxWidth()) {
            Text("Quality & Frame Rate", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { PhoneProjectionBridge.setQuality(480, 15) },
                    modifier = Modifier.weight(1f)
                ) { Text("480p 15fps") }
                OutlinedButton(
                    onClick = { PhoneProjectionBridge.setQuality(720, 24) },
                    modifier = Modifier.weight(1f)
                ) { Text("720p 24fps") }
            }
        }
    }
}
