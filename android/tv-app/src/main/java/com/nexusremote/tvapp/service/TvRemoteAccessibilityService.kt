package com.nexusremote.tvapp.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Optional user-enabled Android AccessibilityService allowing Nexus Remote TV to work
 * OUTSIDE the Nexus TV app (TV Home Launcher, YouTube, Netflix, Settings, etc.):
 * - System-wide Back, Home, Recents, Quick Settings
 * - Spatial D-pad navigation & OK click / tap gesture across external apps
 * - System-wide virtual mouse cursor overlay (TYPE_ACCESSIBILITY_OVERLAY, API 22+, zero extra overlay permission)
 * - Touchpad tap, double-click, drag, right-click (= Back), and scroll gestures via dispatchGesture (API 24+)
 * - Text insertion into editable search boxes via ACTION_SET_TEXT
 */
class TvRemoteAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var cursorView: OverlayCursorView? = null
    private var screenW = 1920f
    private var screenH = 1080f
    private var cursorX = 960f
    private var cursorY = 540f
    private var cursorVisible = false
    private var dragStartX = -1f
    private var dragStartY = -1f

    private val hideCursorRunnable = Runnable {
        cursorVisible = false
        cursorView?.visibility = View.GONE
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isEnabledFlow.value = true

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager?.defaultDisplay?.getRealMetrics(dm)
        if (dm.widthPixels > 0 && dm.heightPixels > 0) {
            screenW = dm.widthPixels.toFloat()
            screenH = dm.heightPixels.toFloat()
            cursorX = screenW / 2f
            cursorY = screenH / 2f
        }

        attachCursorOverlay()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Focus tracking reads rootInActiveWindow on demand when remote commands arrive
    }

    override fun onInterrupt() {
        // Required override
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        detachCursorOverlay()
        if (instance === this) instance = null
        _isEnabledFlow.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        detachCursorOverlay()
        if (instance === this) instance = null
        _isEnabledFlow.value = false
        super.onDestroy()
    }

    private fun attachCursorOverlay() {
        mainHandler.post {
            if (cursorView != null) return@post
            runCatching {
                val view = OverlayCursorView(this)
                view.visibility = View.GONE
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                }
                windowManager?.addView(view, params)
                cursorView = view
            }
        }
    }

    private fun detachCursorOverlay() {
        mainHandler.removeCallbacks(hideCursorRunnable)
        val view = cursorView ?: return
        cursorView = null
        mainHandler.post {
            runCatching { windowManager?.removeViewImmediate(view) }
        }
    }

    fun moveCursor(dx: Int, dy: Int) {
        mainHandler.post {
            cursorX = (cursorX + dx * 1.4f).coerceIn(4f, (screenW - 4f).coerceAtLeast(10f))
            cursorY = (cursorY + dy * 1.4f).coerceIn(4f, (screenH - 4f).coerceAtLeast(10f))
            showCursorOverlay()
        }
    }

    private fun showCursorOverlay() {
        cursorVisible = true
        cursorView?.let { v ->
            if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
            v.updateCursor(cursorX, cursorY)
        }
        mainHandler.removeCallbacks(hideCursorRunnable)
        mainHandler.postDelayed(hideCursorRunnable, 10_000L)
    }

    fun performRemoteKey(key: String) {
        mainHandler.post {
            when (key.lowercase()) {
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "menu" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "up" -> navigateSpatial(Direction.UP)
                "down" -> navigateSpatial(Direction.DOWN)
                "left" -> navigateSpatial(Direction.LEFT)
                "right" -> navigateSpatial(Direction.RIGHT)
                "ok", "enter", "select" -> clickFocusedOrCursor()
            }
        }
    }

    fun handleMouseButton(button: Int, action: Int) {
        mainHandler.post {
            showCursorOverlay()
            when (button) {
                1 -> {
                    when (action) {
                        1 -> {
                            dragStartX = cursorX
                            dragStartY = cursorY
                        }
                        2 -> {
                            val sx = dragStartX
                            val sy = dragStartY
                            dragStartX = -1f
                            dragStartY = -1f
                            if (sx >= 0f && sy >= 0f && (abs(cursorX - sx) > 8f || abs(cursorY - sy) > 8f)) {
                                dispatchSwipeGesture(sx, sy, cursorX, cursorY, 240L)
                            } else {
                                dispatchTapGesture(cursorX, cursorY)
                            }
                        }
                        3 -> dispatchTapGesture(cursorX, cursorY)
                        4 -> {
                            dispatchTapGesture(cursorX, cursorY)
                            mainHandler.postDelayed({ dispatchTapGesture(cursorX, cursorY) }, 85L)
                        }
                    }
                }
                2 -> if (action == 1 || action == 3) performGlobalAction(GLOBAL_ACTION_BACK)
                3 -> if (action == 1 || action == 3) dispatchSystemMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            }
        }
    }

    fun handleScroll(dy: Int) {
        mainHandler.post {
            showCursorOverlay()
            val deltaY = (dy.coerceIn(-360, 360) * 1.4f)
            if (abs(deltaY) < 4f) return@post
            val targetY = (cursorY + deltaY).coerceIn(20f, screenH - 20f)
            dispatchSwipeGesture(cursorX, cursorY, cursorX, targetY, 150L)
        }
    }

    fun handleTextInput(textRune: String?, vkCode: Int) {
        mainHandler.post {
            val root = rootInActiveWindow ?: return@post
            val editable = findFocusedEditableNode(root)
            if (editable != null) {
                val existing = editable.text?.toString().orEmpty()
                when {
                    vkCode == 0x08 -> {
                        if (existing.isNotEmpty()) {
                            val args = Bundle().apply {
                                putCharSequence(
                                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                    existing.dropLast(1)
                                )
                            }
                            editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        }
                    }
                    vkCode == 0x0D -> clickFocusedOrCursor()
                    !textRune.isNullOrEmpty() -> {
                        val args = Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                existing + textRune
                            )
                        }
                        editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }
                }
                return@post
            }

            if (vkCode == 0x0D) {
                clickFocusedOrCursor()
            } else if (vkCode == 0x1B) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        }
    }

    private enum class Direction { UP, DOWN, LEFT, RIGHT }

    private fun navigateSpatial(dir: Direction) {
        val root = rootInActiveWindow
        if (root == null) {
            fallbackDirectionalSwipe(dir)
            return
        }

        val currentFocused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Rect>>()
        collectFocusableNodes(root, candidates)
        if (candidates.isEmpty()) {
            fallbackDirectionalSwipe(dir)
            return
        }

        if (currentFocused == null) {
            candidates.firstOrNull()?.first?.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            return
        }

        val curRect = Rect()
        currentFocused.getBoundsInScreen(curRect)
        val cx = curRect.centerX().toFloat()
        val cy = curRect.centerY().toFloat()

        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Float.MAX_VALUE

        for ((node, r) in candidates) {
            if (r == curRect) continue
            val nx = r.centerX().toFloat()
            val ny = r.centerY().toFloat()
            val dx = nx - cx
            val dy = ny - cy

            val inDirection = when (dir) {
                Direction.UP -> dy < -8f
                Direction.DOWN -> dy > 8f
                Direction.LEFT -> dx < -8f
                Direction.RIGHT -> dx > 8f
            }
            if (!inDirection) continue

            val score = when (dir) {
                Direction.UP, Direction.DOWN -> abs(dy) + abs(dx) * 2.2f
                Direction.LEFT, Direction.RIGHT -> abs(dx) + abs(dy) * 2.2f
            }
            if (score < bestScore) {
                bestScore = score
                bestNode = node
            }
        }

        if (bestNode != null) {
            val focusedOk = bestNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            if (!focusedOk) {
                bestNode.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
            }
        } else {
            fallbackDirectionalSwipe(dir)
        }
    }

    private fun clickFocusedOrCursor() {
        val root = rootInActiveWindow
        val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: root?.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)

        if (focused != null) {
            var cur: AccessibilityNodeInfo? = focused
            var steps = 0
            while (cur != null && steps < 4) {
                if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return
                }
                cur = cur.parent
                steps++
            }
            val bounds = Rect()
            focused.getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                dispatchTapGesture(bounds.centerX().toFloat(), bounds.centerY().toFloat())
                return
            }
        }

        val tx = if (cursorVisible) cursorX else screenW / 2f
        val ty = if (cursorVisible) cursorY else screenH / 2f
        dispatchTapGesture(tx, ty)
    }

    private fun collectFocusableNodes(
        node: AccessibilityNodeInfo,
        out: MutableList<Pair<AccessibilityNodeInfo, Rect>>
    ) {
        if (!node.isVisibleToUser) return
        if (node.isFocusable || node.isClickable) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 4 && r.height() > 4) {
                out.add(node to r)
            }
        }
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child -> collectFocusableNodes(child, out) }
        }
    }

    private fun findFocusedEditableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isEditable && node.isFocused) return node
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                findFocusedEditableNode(child)?.let { return it }
            }
        }
        return null
    }

    private fun fallbackDirectionalSwipe(dir: Direction) {
        val cx = screenW / 2f
        val cy = screenH / 2f
        val distX = screenW * 0.18f
        val distY = screenH * 0.22f
        when (dir) {
            Direction.UP -> dispatchSwipeGesture(cx, cy - distY / 2f, cx, cy + distY / 2f, 160L)
            Direction.DOWN -> dispatchSwipeGesture(cx, cy + distY / 2f, cx, cy - distY / 2f, 160L)
            Direction.LEFT -> dispatchSwipeGesture(cx - distX / 2f, cy, cx + distX / 2f, cy, 160L)
            Direction.RIGHT -> dispatchSwipeGesture(cx + distX / 2f, cy, cx - distX / 2f, cy, 160L)
        }
    }

    private fun dispatchTapGesture(x: Float, y: Float) {
        val path = Path().apply { moveTo(x.coerceIn(1f, screenW - 1f), y.coerceIn(1f, screenH - 1f)) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 40L)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchSwipeGesture(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long) {
        val path = Path().apply {
            moveTo(x1.coerceIn(1f, screenW - 1f), y1.coerceIn(1f, screenH - 1f))
            lineTo(x2.coerceIn(1f, screenW - 1f), y2.coerceIn(1f, screenH - 1f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchSystemMediaKey(keyCode: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private class OverlayCursorView(context: Context) : View(context) {
        private var cx = 960f
        private var cy = 540f
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        private val arrowPath = Path()

        fun updateCursor(x: Float, y: Float) {
            cx = x
            cy = y
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            arrowPath.reset()
            arrowPath.moveTo(cx, cy)
            arrowPath.lineTo(cx + 28f, cy + 20f)
            arrowPath.lineTo(cx + 13f, cy + 22f)
            arrowPath.lineTo(cx + 19f, cy + 38f)
            arrowPath.lineTo(cx + 11f, cy + 40f)
            arrowPath.lineTo(cx + 5f, cy + 24f)
            arrowPath.lineTo(cx - 2f, cy + 30f)
            arrowPath.close()
            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)
        }
    }

    companion object {
        @Volatile
        var instance: TvRemoteAccessibilityService? = null

        private val _isEnabledFlow = MutableStateFlow(false)
        val isEnabledFlow: StateFlow<Boolean> = _isEnabledFlow.asStateFlow()
    }
}
