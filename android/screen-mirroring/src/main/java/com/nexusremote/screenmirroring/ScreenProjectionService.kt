package com.nexusremote.screenmirroring

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.nexusremote.core.network.BinaryFrameCodec
import com.nexusremote.core.network.BinaryFrameType
import com.nexusremote.core.network.NexusConnectionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream

object PhoneProjectionBridge {
    var connectionManager: NexusConnectionManager? = null

    private val _isProjecting = MutableStateFlow(false)
    val isProjecting: StateFlow<Boolean> = _isProjecting.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _targetFps = MutableStateFlow(15)
    val targetFps: StateFlow<Int> = _targetFps.asStateFlow()

    private val _maxHeight = MutableStateFlow(720)
    val maxHeight: StateFlow<Int> = _maxHeight.asStateFlow()

    internal fun setProjecting(v: Boolean) { _isProjecting.value = v }
    fun setPaused(v: Boolean) { _isPaused.value = v }
    fun setQuality(height: Int, fps: Int) {
        _maxHeight.value = height
        _targetFps.value = fps
    }
}

class ScreenProjectionService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var handlerThread: HandlerThread? = null
    private var sequence = 0
    private var lastSentMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED) ?: Activity.RESULT_CANCELED
        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjection = mgr.getMediaProjection(resultCode, data)
        startCapture()
        return START_NOT_STICKY
    }

    private fun startCapture() {
        val metrics = resources.displayMetrics
        val targetH = PhoneProjectionBridge.maxHeight.value
        val scale = targetH.toFloat() / metrics.heightPixels.coerceAtLeast(1)
        val width = ((metrics.widthPixels * scale).toInt().coerceAtLeast(320)) and 1.inv()
        val height = targetH and 1.inv()

        handlerThread = HandlerThread("NexusScreenProj").apply { start() }
        val handler = Handler(handlerThread!!.looper)
        val streamBuf = ByteArrayOutputStream(64 * 1024)

        imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val img = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (PhoneProjectionBridge.isPaused.value) return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                val minInterval = 1000L / PhoneProjectionBridge.targetFps.value.coerceIn(5, 30)
                if (now - lastSentMs < minInterval) return@setOnImageAvailableListener
                lastSentMs = now

                val plane = img.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * width
                val bmp = Bitmap.createBitmap(width + rowPadding / pixelStride, height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(buffer)
                val cropped = if (rowPadding > 0) Bitmap.createBitmap(bmp, 0, 0, width, height) else bmp
                if (cropped !== bmp) bmp.recycle()

                streamBuf.reset()
                cropped.compress(Bitmap.CompressFormat.JPEG, 60, streamBuf)
                cropped.recycle()

                val framePacket = BinaryFrameCodec.encodeVideoFrame(
                    BinaryFrameType.VIDEO_FRAME_PHONE_TO_PC,
                    width,
                    height,
                    sequence++,
                    streamBuf.toByteArray()
                )
                PhoneProjectionBridge.connectionManager?.sendBinary(framePacket)
            } finally {
                img.close()
            }
        }, handler)

        virtualDisplay = mediaProjection?.createVirtualDisplay(
            "NexusPhoneMirror",
            width,
            height,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            handler
        )
        PhoneProjectionBridge.setProjecting(true)
    }

    override fun onDestroy() {
        PhoneProjectionBridge.setProjecting(false)
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        handlerThread?.quitSafely()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        val ch = NotificationChannel(CHANNEL_ID, "Phone Screen Mirroring", NotificationManager.IMPORTANCE_LOW)
        mgr.createNotificationChannel(ch)
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("NEXUS REMOTE")
            .setContentText("Mirroring phone screen to Windows PC")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START = "com.nexusremote.action.START_PROJ"
        const val ACTION_STOP = "com.nexusremote.action.STOP_PROJ"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL_ID = "nexus_projection"
        private const val NOTIF_ID = 4802
    }
}
