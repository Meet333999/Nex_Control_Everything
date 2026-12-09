package com.nexusremote.tvapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.core.content.ContextCompat
import androidx.room.Room
import com.nexusremote.core.network.NexusConnectionManager
import com.nexusremote.core.security.AndroidKeystoreIdentity
import com.nexusremote.core.storage.NexusRoomDatabase
import com.nexusremote.core.ui.theme.NexusColors
import com.nexusremote.core.ui.theme.NexusRemoteTheme
import com.nexusremote.discovery.LanDiscoveryClient
import com.nexusremote.filetransfer.FileTransferRepository
import com.nexusremote.tvapp.browser.BraveBrowserIntegration
import com.nexusremote.tvapp.server.TvIncomingEvent
import com.nexusremote.tvapp.service.TvReceiverService
import com.nexusremote.tvapp.service.TvRemoteAccessibilityService
import com.nexusremote.tvapp.ui.MirrorSourceMode
import com.nexusremote.tvapp.ui.TvAdBlockBrowserScreen
import com.nexusremote.tvapp.ui.TvFilesScreen
import com.nexusremote.tvapp.ui.TvHomeScreen
import com.nexusremote.tvapp.ui.TvMirrorScreen
import com.nexusremote.tvapp.ui.TvRemotePairScreen
import kotlinx.coroutines.delay

enum class TvRoute {
    HOME,
    MIRROR,
    FILES,
    BROWSER,
    REMOTE_PAIR
}

class TvMainActivity : ComponentActivity() {

    private lateinit var clientIdentity: AndroidKeystoreIdentity
    private lateinit var db: NexusRoomDatabase
    private lateinit var pcConnection: NexusConnectionManager
    private lateinit var lanDiscovery: LanDiscoveryClient
    private lateinit var pcFileRepo: FileTransferRepository

    private var activeDownTimeMs: Long = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private val boundServiceState = mutableStateOf<TvReceiverService?>(null)
    private val externalOpenUrl = mutableStateOf<String?>(null)
    private val externalOpenMirror = mutableStateOf(false)
    private var isBound = false

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val svc = (service as TvReceiverService.LocalBinder).getService()
            svc.isActivityInForeground = true
            boundServiceState.value = svc
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            boundServiceState.value = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        handleIntentExtras(intent)

        val svcIntent = Intent(applicationContext, TvReceiverService::class.java)
        ContextCompat.startForegroundService(applicationContext, svcIntent)
        isBound = bindService(svcIntent, serviceConn, Context.BIND_AUTO_CREATE)

        clientIdentity = AndroidKeystoreIdentity(applicationContext)
        db = Room.databaseBuilder(applicationContext, NexusRoomDatabase::class.java, "nexus_tv_db")
            .fallbackToDestructiveMigration()
            .build()
        pcConnection = NexusConnectionManager(clientIdentity, db.dao())
        lanDiscovery = LanDiscoveryClient(applicationContext, clientIdentity.deviceId, clientIdentity.deviceName)
        pcFileRepo = FileTransferRepository(applicationContext, pcConnection, db.dao())
        lanDiscovery.startDiscovery()

        setContent {
            NexusRemoteTheme {
                val svc = boundServiceState.value
                if (svc == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(NexusColors.Background),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = NexusColors.AccentBlue)
                    }
                    return@NexusRemoteTheme
                }

                val receiverServer = svc.receiverServer
                val tlsIdentity = svc.tlsIdentity
                val trustedStore = svc.trustedStore

                var currentRoute by remember { mutableStateOf(TvRoute.HOME) }
                var mirrorMode by remember { mutableStateOf(MirrorSourceMode.PHONE) }
                var pendingBrowserUrl by remember { mutableStateOf<String?>(null) }
                var mediaPlayPauseTick by remember { mutableIntStateOf(0) }

                var screenWidthPx by remember { mutableFloatStateOf(1920f) }
                var screenHeightPx by remember { mutableFloatStateOf(1080f) }
                var cursorX by remember { mutableFloatStateOf(960f) }
                var cursorY by remember { mutableFloatStateOf(540f) }
                var showCursor by remember { mutableStateOf(false) }
                var lastCursorActivityMs by remember { mutableLongStateOf(0L) }

                val connectedPhones by receiverServer.connectedClients.collectAsState()
                val phoneMirrorActive by receiverServer.phoneMirrorActive.collectAsState()
                val localFiles by receiverServer.localFiles.collectAsState()
                val pendingPairing by receiverServer.pendingPairing.collectAsState()
                val discoveredHosts by lanDiscovery.discoveredPcs.collectAsState()
                val pcStatus by pcConnection.status.collectAsState()
                val systemRemoteEnabled by TvRemoteAccessibilityService.isEnabledFlow.collectAsState()

                val extUrl = externalOpenUrl.value
                LaunchedEffect(extUrl) {
                    if (!extUrl.isNullOrBlank()) {
                        pendingBrowserUrl = extUrl
                        currentRoute = TvRoute.BROWSER
                        externalOpenUrl.value = null
                    }
                }

                val extMirror = externalOpenMirror.value
                LaunchedEffect(extMirror) {
                    if (extMirror) {
                        mirrorMode = MirrorSourceMode.PHONE
                        currentRoute = TvRoute.MIRROR
                        externalOpenMirror.value = false
                    }
                }

                LaunchedEffect(phoneMirrorActive) {
                    if (phoneMirrorActive && currentRoute != TvRoute.MIRROR) {
                        mirrorMode = MirrorSourceMode.PHONE
                        currentRoute = TvRoute.MIRROR
                    }
                }

                LaunchedEffect(lastCursorActivityMs, showCursor) {
                    if (showCursor) {
                        val stamp = lastCursorActivityMs
                        delay(10_000L)
                        if (lastCursorActivityMs == stamp) {
                            showCursor = false
                        }
                    }
                }

                // Collect incoming events while TvMainActivity is foregrounded
                LaunchedEffect(svc) {
                    svc.uiEvents.collect { ev ->
                        when (ev) {
                            is TvIncomingEvent.OpenLink -> {
                                if (BraveBrowserIntegration.isPreferBraveEnabled(this@TvMainActivity) &&
                                    BraveBrowserIntegration.openUrlInBrave(this@TvMainActivity, ev.url)
                                ) {
                                    Toast.makeText(this@TvMainActivity, "Opened in Brave Browser", Toast.LENGTH_SHORT).show()
                                } else {
                                    pendingBrowserUrl = ev.url
                                    currentRoute = TvRoute.BROWSER
                                }
                            }
                            is TvIncomingEvent.FileReceived -> {
                                Toast.makeText(
                                    this@TvMainActivity,
                                    "Received on TV: ${ev.file.name}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            is TvIncomingEvent.MouseDelta -> {
                                cursorX = (cursorX + ev.dx * 1.35f).coerceIn(4f, (screenWidthPx - 4f).coerceAtLeast(10f))
                                cursorY = (cursorY + ev.dy * 1.35f).coerceIn(4f, (screenHeightPx - 4f).coerceAtLeast(10f))
                                showCursor = true
                                lastCursorActivityMs = System.currentTimeMillis()
                            }
                            is TvIncomingEvent.MouseButton -> {
                                showCursor = true
                                lastCursorActivityMs = System.currentTimeMillis()
                                handleVirtualMouseButton(ev.button, ev.action, cursorX, cursorY)
                            }
                            is TvIncomingEvent.MouseScroll -> {
                                showCursor = true
                                lastCursorActivityMs = System.currentTimeMillis()
                                dispatchVirtualScroll(cursorX, cursorY, ev.dy)
                            }
                            is TvIncomingEvent.RemoteKey -> {
                                when (ev.key.lowercase()) {
                                    "home" -> {
                                        if (currentRoute == TvRoute.HOME) {
                                            val acc = TvRemoteAccessibilityService.instance
                                            if (acc != null) {
                                                acc.performRemoteKey("home")
                                            } else {
                                                runCatching {
                                                    startActivity(
                                                        Intent(Intent.ACTION_MAIN)
                                                            .addCategory(Intent.CATEGORY_HOME)
                                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                }
                                            }
                                        } else {
                                            currentRoute = TvRoute.HOME
                                        }
                                    }
                                    "back" -> {
                                        if (currentRoute == TvRoute.HOME) {
                                            moveTaskToBack(true)
                                        } else {
                                            onBackPressedDispatcher.onBackPressed()
                                        }
                                    }
                                    "up" -> dispatchTimestampedDpadKey(KeyEvent.KEYCODE_DPAD_UP)
                                    "down" -> dispatchTimestampedDpadKey(KeyEvent.KEYCODE_DPAD_DOWN)
                                    "left" -> dispatchTimestampedDpadKey(KeyEvent.KEYCODE_DPAD_LEFT)
                                    "right" -> dispatchTimestampedDpadKey(KeyEvent.KEYCODE_DPAD_RIGHT)
                                    "ok", "enter", "select" -> {
                                        val centerHandled = dispatchTimestampedDpadKey(KeyEvent.KEYCODE_DPAD_CENTER)
                                        if (!centerHandled) {
                                            dispatchTimestampedDpadKey(KeyEvent.KEYCODE_ENTER)
                                        }
                                    }
                                    "recents" -> {
                                        val acc = TvRemoteAccessibilityService.instance
                                        if (acc != null) {
                                            acc.performRemoteKey("recents")
                                        } else {
                                            currentRoute = TvRoute.REMOTE_PAIR
                                        }
                                    }
                                    "menu" -> currentRoute = TvRoute.REMOTE_PAIR
                                }
                            }
                            is TvIncomingEvent.MediaCommand -> {
                                when (ev.action.lowercase()) {
                                    "play", "pause", "play_pause" -> {
                                        if (currentRoute == TvRoute.BROWSER) {
                                            mediaPlayPauseTick++
                                        }
                                    }
                                }
                            }
                            is TvIncomingEvent.KeyInput -> {
                                handleRemoteKeyboardInput(ev)
                            }
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { sz ->
                            if (sz.width > 0 && sz.height > 0) {
                                screenWidthPx = sz.width.toFloat()
                                screenHeightPx = sz.height.toFloat()
                                if (!showCursor) {
                                    cursorX = screenWidthPx / 2f
                                    cursorY = screenHeightPx / 2f
                                }
                            }
                        }
                ) {
                    when (currentRoute) {
                        TvRoute.HOME -> TvHomeScreen(
                            hostName = tlsIdentity.hostName,
                            pairingPin = trustedStore.currentPairingPin(),
                            systemRemoteEnabled = systemRemoteEnabled,
                            localIps = trustedStore.collectLocalIpv4Addresses(),
                            connectedPhoneNames = connectedPhones.map { it.deviceName },
                            pcStatus = pcStatus,
                            receivedFileCount = localFiles.size,
                            onOpenScreenMirror = {
                                mirrorMode = MirrorSourceMode.PHONE
                                currentRoute = TvRoute.MIRROR
                            },
                            onOpenFileTransfer = { currentRoute = TvRoute.FILES },
                            onOpenAdBlockBrowser = { currentRoute = TvRoute.BROWSER },
                            onOpenRemoteControl = { currentRoute = TvRoute.REMOTE_PAIR }
                        )

                        TvRoute.MIRROR -> TvMirrorScreen(
                            receiver = receiverServer,
                            pcConnection = pcConnection,
                            discoveredHosts = discoveredHosts,
                            dao = db.dao(),
                            initialMode = mirrorMode,
                            onBack = { currentRoute = TvRoute.HOME }
                        )

                        TvRoute.FILES -> TvFilesScreen(
                            receiver = receiverServer,
                            pcConnection = pcConnection,
                            pcFileRepo = pcFileRepo,
                            discoveredHosts = discoveredHosts,
                            dao = db.dao(),
                            onBack = { currentRoute = TvRoute.HOME }
                        )

                        TvRoute.BROWSER -> TvAdBlockBrowserScreen(
                            requestedUrl = pendingBrowserUrl,
                            mediaPlayPauseTrigger = mediaPlayPauseTick,
                            onUrlConsumed = { pendingBrowserUrl = null },
                            onExitBrowser = { currentRoute = TvRoute.HOME }
                        )

                        TvRoute.REMOTE_PAIR -> TvRemotePairScreen(
                            receiver = receiverServer,
                            onBack = { currentRoute = TvRoute.HOME }
                        )
                    }

                    // Virtual Mouse Cursor Overlay driven by Phone Touchpad
                    if (showCursor) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val p = Path().apply {
                                moveTo(cursorX, cursorY)
                                lineTo(cursorX + 26f, cursorY + 18f)
                                lineTo(cursorX + 12f, cursorY + 20f)
                                lineTo(cursorX + 18f, cursorY + 34f)
                                lineTo(cursorX + 11f, cursorY + 36f)
                                lineTo(cursorX + 5f, cursorY + 22f)
                                lineTo(cursorX - 2f, cursorY + 28f)
                                close()
                            }
                            drawPath(p, color = Color.White)
                            drawPath(p, color = Color.Black, style = Stroke(width = 2.5f))
                        }
                    }

                    // Pairing Approval Dialog shown on TV screen
                    pendingPairing?.let { prompt ->
                        AlertDialog(
                            onDismissRequest = { receiverServer.resolvePairingDecision(false) },
                            title = { Text("Allow Remote Control?") },
                            text = {
                                Text("Device '${prompt.deviceName}' wants to pair with your TV for screen mirroring, file transfer, links, and remote control.")
                            },
                            confirmButton = {
                                Button(
                                    onClick = { receiverServer.resolvePairingDecision(true) },
                                    colors = ButtonDefaults.buttonColors(containerColor = NexusColors.AccentBlue)
                                ) {
                                    Text("Allow")
                                }
                            },
                            dismissButton = {
                                OutlinedButton(onClick = { receiverServer.resolvePairingDecision(false) }) {
                                    Text("Decline")
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntentExtras(intent)
    }

    private fun handleIntentExtras(intent: Intent?) {
        intent?.getStringExtra(EXTRA_OPEN_URL)?.takeIf { it.isNotBlank() }?.let {
            externalOpenUrl.value = it
        }
        if (intent?.getBooleanExtra(EXTRA_OPEN_MIRROR, false) == true) {
            externalOpenMirror.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        boundServiceState.value?.isActivityInForeground = true
    }

    override fun onPause() {
        boundServiceState.value?.isActivityInForeground = false
        super.onPause()
    }

    private fun handleVirtualMouseButton(button: Int, action: Int, x: Float, y: Float) {
        when (button) {
            1 -> {
                val now = SystemClock.uptimeMillis()
                when (action) {
                    1 -> {
                        activeDownTimeMs = now
                        injectTouch(activeDownTimeMs, now, MotionEvent.ACTION_DOWN, x, y)
                    }
                    2 -> {
                        val downTs = if (activeDownTimeMs > 0L) activeDownTimeMs else now
                        injectTouch(downTs, now, MotionEvent.ACTION_UP, x, y)
                        activeDownTimeMs = 0L
                    }
                    3 -> {
                        injectTouch(now, now, MotionEvent.ACTION_DOWN, x, y)
                        mainHandler.postDelayed({
                            injectTouch(now, now + 24L, MotionEvent.ACTION_UP, x, y)
                        }, 24L)
                    }
                    4 -> {
                        injectTouch(now, now, MotionEvent.ACTION_DOWN, x, y)
                        injectTouch(now, now + 15L, MotionEvent.ACTION_UP, x, y)
                        injectTouch(now + 60L, now + 60L, MotionEvent.ACTION_DOWN, x, y)
                        injectTouch(now + 60L, now + 75L, MotionEvent.ACTION_UP, x, y)
                    }
                }
            }
            2 -> if (action == 1 || action == 3) onBackPressedDispatcher.onBackPressed()
            3 -> if (action == 1 || action == 3) dispatchTimestampedDpadKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }
    }

    private fun injectTouch(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        window.decorView.dispatchTouchEvent(ev)
        ev.recycle()
    }

    private fun dispatchVirtualScroll(x: Float, y: Float, dy: Int) {
        val now = SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            setAxisValue(MotionEvent.AXIS_VSCROLL, (dy / 120f).coerceIn(-3f, 3f))
        })
        val ev = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_SCROLL,
            1, props, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_MOUSE, 0
        )
        window.decorView.dispatchGenericMotionEvent(ev)
        ev.recycle()
    }

    private fun dispatchTimestampedDpadKey(keyCode: Int): Boolean {
        val downTime = SystemClock.uptimeMillis()
        val downEvent = KeyEvent(
            downTime, downTime, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD
        )
        val upEvent = KeyEvent(
            downTime, downTime + 25L, KeyEvent.ACTION_UP, keyCode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD
        )
        val downHandled = window.decorView.dispatchKeyEvent(downEvent)
        mainHandler.postDelayed({
            window.decorView.dispatchKeyEvent(upEvent)
        }, 25L)
        return downHandled
    }

    private fun handleRemoteKeyboardInput(ev: TvIncomingEvent.KeyInput) {
        if (ev.action == 2) return
        val rune = ev.textRune
        if (!rune.isNullOrEmpty() && ev.vkCode == 0) {
            val kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            val events = kcm.getEvents(rune.toCharArray())
            if (events != null) {
                events.forEach { window.decorView.dispatchKeyEvent(it) }
            }
            return
        }
        val keyCode = when (ev.vkCode) {
            0x08 -> KeyEvent.KEYCODE_DEL
            0x09 -> KeyEvent.KEYCODE_TAB
            0x0D -> KeyEvent.KEYCODE_ENTER
            0x1B -> KeyEvent.KEYCODE_BACK
            0x20 -> KeyEvent.KEYCODE_SPACE
            0x25 -> KeyEvent.KEYCODE_DPAD_LEFT
            0x26 -> KeyEvent.KEYCODE_DPAD_UP
            0x27 -> KeyEvent.KEYCODE_DPAD_RIGHT
            0x28 -> KeyEvent.KEYCODE_DPAD_DOWN
            else -> 0
        }
        if (keyCode != 0) {
            dispatchTimestampedDpadKey(keyCode)
        } else if (!rune.isNullOrEmpty()) {
            val kcm = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
            kcm.getEvents(rune.toCharArray())?.forEach { window.decorView.dispatchKeyEvent(it) }
        }
    }

    override fun onDestroy() {
        boundServiceState.value?.isActivityInForeground = false
        if (isBound) {
            runCatching { unbindService(serviceConn) }
            isBound = false
        }
        lanDiscovery.stopDiscovery()
        pcConnection.disconnect()
        runCatching { db.close() }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_URL = "extra_open_url"
        const val EXTRA_OPEN_MIRROR = "extra_open_mirror"
    }
}
