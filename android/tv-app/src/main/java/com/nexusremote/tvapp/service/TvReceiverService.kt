package com.nexusremote.tvapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.nexusremote.tvapp.TvMainActivity
import com.nexusremote.tvapp.browser.BraveBrowserIntegration
import com.nexusremote.tvapp.server.TvIncomingEvent
import com.nexusremote.tvapp.server.TvLanBeaconServer
import com.nexusremote.tvapp.server.TvReceiverServer
import com.nexusremote.tvapp.server.TvTlsIdentity
import com.nexusremote.tvapp.server.TvTrustedDevicesStore
import com.nexusremote.tvapp.server.TvUdpFastPathReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Persistent foreground service keeping LAN discovery, TLS pairing/control server,
 * UDP fast-path receiver, and Phone/PC screen mirror receiver running continuously
 * even when the user switches away from TvMainActivity to other TV apps.
 */
class TvReceiverService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): TvReceiverService = this@TvReceiverService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var tlsIdentity: TvTlsIdentity
        private set
    lateinit var trustedStore: TvTrustedDevicesStore
        private set
    lateinit var udpFastPath: TvUdpFastPathReceiver
        private set
    lateinit var receiverServer: TvReceiverServer
        private set
    lateinit var lanBeacon: TvLanBeaconServer
        private set

    @Volatile
    var isActivityInForeground: Boolean = false

    private val _uiEvents = MutableSharedFlow<TvIncomingEvent>(extraBufferCapacity = 256)
    val uiEvents: SharedFlow<TvIncomingEvent> = _uiEvents.asSharedFlow()

    override fun onCreate() {
        super.onCreate()
        tlsIdentity = TvTlsIdentity(applicationContext)
        trustedStore = TvTrustedDevicesStore(applicationContext)
        udpFastPath = TvUdpFastPathReceiver(serviceScope) { _, frameBytes ->
            receiverServer.handleIncomingBinaryFrame(frameBytes)
        }
        receiverServer = TvReceiverServer(
            context = applicationContext,
            scope = serviceScope,
            identity = tlsIdentity,
            trustedStore = trustedStore,
            udpFastPath = udpFastPath
        )
        lanBeacon = TvLanBeaconServer(applicationContext, serviceScope, tlsIdentity)

        udpFastPath.start()
        receiverServer.start()
        lanBeacon.start()

        ensureNotificationChannel()
        val notif = buildNotification("Ready on Wi-Fi • PIN ${trustedStore.currentPairingPin()}")
        ServiceCompat.startForeground(
            this,
            NOTIF_ID,
            notif,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            } else {
                0
            }
        )

        observeEvents()
        observeMirrorWakeup()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun observeMirrorWakeup() {
        var wasMirrorActive = false
        serviceScope.launch {
            receiverServer.phoneMirrorActive.collect { active ->
                if (active && !wasMirrorActive && !isActivityInForeground) {
                    bringTvAppToFront(openMirror = true)
                }
                wasMirrorActive = active
            }
        }
    }

    private fun observeEvents() {
        serviceScope.launch {
            receiverServer.events.collect { ev ->
                when (ev) {
                    is TvIncomingEvent.OpenLink -> {
                        if (BraveBrowserIntegration.isPreferBraveEnabled(applicationContext) &&
                            BraveBrowserIntegration.openUrlInBrave(applicationContext, ev.url)
                        ) {
                            Toast.makeText(applicationContext, "Opened in Brave Browser", Toast.LENGTH_SHORT).show()
                        } else if (!isActivityInForeground) {
                            bringTvAppToFront(openUrl = ev.url)
                        } else {
                            _uiEvents.tryEmit(ev)
                        }
                    }
                    is TvIncomingEvent.FileReceived -> {
                        Toast.makeText(applicationContext, "Received on TV: ${ev.file.name}", Toast.LENGTH_SHORT).show()
                        _uiEvents.tryEmit(ev)
                    }
                    is TvIncomingEvent.MediaCommand -> {
                        handleSystemMediaCommand(ev)
                        _uiEvents.tryEmit(ev)
                    }
                    is TvIncomingEvent.MouseDelta -> {
                        val acc = TvRemoteAccessibilityService.instance
                        if (!isActivityInForeground && acc != null) {
                            acc.moveCursor(ev.dx, ev.dy)
                        } else {
                            _uiEvents.tryEmit(ev)
                        }
                    }
                    is TvIncomingEvent.MouseButton -> {
                        val acc = TvRemoteAccessibilityService.instance
                        if (!isActivityInForeground && acc != null) {
                            acc.handleMouseButton(ev.button, ev.action)
                        } else {
                            _uiEvents.tryEmit(ev)
                        }
                    }
                    is TvIncomingEvent.MouseScroll -> {
                        val acc = TvRemoteAccessibilityService.instance
                        if (!isActivityInForeground && acc != null) {
                            acc.handleScroll(ev.dy)
                        } else {
                            _uiEvents.tryEmit(ev)
                        }
                    }
                    is TvIncomingEvent.RemoteKey -> {
                        val acc = TvRemoteAccessibilityService.instance
                        if (!isActivityInForeground) {
                            if (acc != null) {
                                acc.performRemoteKey(ev.key)
                            } else if (ev.key.equals("home", ignoreCase = true) || ev.key.equals("menu", ignoreCase = true)) {
                                bringTvAppToFront()
                            }
                        } else {
                            _uiEvents.tryEmit(ev)
                        }
                    }
                    is TvIncomingEvent.KeyInput -> {
                        val acc = TvRemoteAccessibilityService.instance
                        if (!isActivityInForeground && acc != null) {
                            acc.handleTextInput(ev.textRune, ev.vkCode)
                        } else {
                            _uiEvents.tryEmit(ev)
                        }
                    }
                }
            }
        }
    }

    private fun handleSystemMediaCommand(ev: TvIncomingEvent.MediaCommand) {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        when (ev.action.lowercase()) {
            "vol_up" -> {
                if (!audio.isVolumeFixed) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                } else {
                    dispatchMediaKey(audio, KeyEvent.KEYCODE_VOLUME_UP)
                }
            }
            "vol_down" -> {
                if (!audio.isVolumeFixed) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                } else {
                    dispatchMediaKey(audio, KeyEvent.KEYCODE_VOLUME_DOWN)
                }
            }
            "mute" -> {
                if (!audio.isVolumeFixed) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                } else {
                    dispatchMediaKey(audio, KeyEvent.KEYCODE_VOLUME_MUTE)
                }
            }
            "play" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PAUSE)
            "play_pause" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_NEXT)
            "prev" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "stop" -> dispatchMediaKey(audio, KeyEvent.KEYCODE_MEDIA_STOP)
        }
    }

    private fun dispatchMediaKey(audio: AudioManager, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun bringTvAppToFront(openUrl: String? = null, openMirror: Boolean = false) {
        val intent = Intent(this, TvMainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            if (!openUrl.isNullOrBlank()) putExtra(TvMainActivity.EXTRA_OPEN_URL, openUrl)
            if (openMirror) putExtra(TvMainActivity.EXTRA_OPEN_MIRROR, true)
        }
        startActivity(intent)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(NotificationManager::class.java)
            if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
                mgr.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Nexus TV Receiver", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    private fun buildNotification(text: String): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, TvMainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Nexus Remote TV Active")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(launchIntent)
            .build()
    }

    override fun onDestroy() {
        lanBeacon.stop()
        receiverServer.stop()
        udpFastPath.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "nexus_tv_receiver"
        private const val NOTIF_ID = 48780
    }
}
