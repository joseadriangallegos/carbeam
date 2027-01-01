package dev.carbeam.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.hypot

class CarBeamAccessibilityService : AccessibilityService() {

    private val strokeLock = Any()
    private val strokePoints = mutableListOf<Pair<Float, Float>>()
    private var strokeStartMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ServerStateHolder.update { it.copy(isAccessibilityEnabled = true) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Used exclusively for gesture, text, and navigation injection.
    }

    override fun onInterrupt() {
        // Nothing to clean up on interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        ServerStateHolder.update { it.copy(isAccessibilityEnabled = false) }
        super.onDestroy()
    }

    fun handleNormalizedTouch(action: String, nx: Float, ny: Float) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        val maxX = (bounds.width() - 1).coerceAtLeast(1).toFloat()
        val maxY = (bounds.height() - 1).coerceAtLeast(1).toFloat()

        val px = (nx.coerceIn(0f, 1f) * maxX)
        val py = (ny.coerceIn(0f, 1f) * maxY)

        when (action) {
            "down" -> {
                synchronized(strokeLock) {
                    strokePoints.clear()
                    strokePoints.add(px to py)
                    strokeStartMs = SystemClock.uptimeMillis()
                }
            }
            "move" -> {
                synchronized(strokeLock) {
                    if (strokePoints.isEmpty()) {
                        strokePoints.add(px to py)
                        strokeStartMs = SystemClock.uptimeMillis()
                    } else {
                        val last = strokePoints.last()
                        if (hypot(px - last.first, py - last.second) >= 6f && strokePoints.size < 64) {
                            strokePoints.add(px to py)
                        }
                    }
                }
            }
            "up", "cancel" -> {
                val points: List<Pair<Float, Float>>
                val elapsed: Long
                synchronized(strokeLock) {
                    if (strokePoints.isEmpty()) {
                        strokePoints.add(px to py)
                        strokeStartMs = SystemClock.uptimeMillis()
                    } else {
                        val last = strokePoints.last()
                        if (hypot(px - last.first, py - last.second) >= 2f) {
                            strokePoints.add(px to py)
                        }
                    }
                    points = strokePoints.toList()
                    elapsed = (SystemClock.uptimeMillis() - strokeStartMs).coerceAtLeast(40L)
                    strokePoints.clear()
                }
                dispatchRecordedGesture(points, elapsed)
            }
        }
    }

    private fun dispatchRecordedGesture(points: List<Pair<Float, Float>>, elapsedMs: Long) {
        if (points.isEmpty()) return

        val first = points.first()
        val last = points.last()
        val totalDist = hypot(last.first - first.first, last.second - first.second)

        val path = Path().apply {
            moveTo(first.first, first.second)
            if (points.size > 1 && totalDist >= 10f) {
                for (i in 1 until points.size) {
                    lineTo(points[i].first, points[i].second)
                }
            }
        }

        val durationMs = if (totalDist < 10f) {
            elapsedMs.coerceIn(50L, 2500L)
        } else {
            elapsedMs.coerceIn(80L, 1200L)
        }

        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        runCatching { dispatchGesture(gesture, null, null) }
    }

    fun injectText(text: String, submit: Boolean = false): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (ok && submit) {
            focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        return ok
    }

    fun performNavAction(action: String): Boolean {
        val globalAction = when (action) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            else -> return false
        }
        return performGlobalAction(globalAction)
    }

    companion object {
        @Volatile
        var instance: CarBeamAccessibilityService? = null
            private set

        fun isEnabled(): Boolean = instance != null
    }
}
