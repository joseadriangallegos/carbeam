package dev.carbeam.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.hypot

class CarBeamAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val strokeLock = Any()

    // Classic mode (record & dispatch on finger up)
    private val strokePoints = mutableListOf<Pair<Float, Float>>()
    private var strokeStartMs: Long = 0L

    // Real-time continuous drag mode (API 26+ willContinue = true)
    private var rtActiveStroke: GestureDescription.StrokeDescription? = null
    private var rtInFlight: Boolean = false
    private var rtLastX: Float = 0f
    private var rtLastY: Float = 0f
    private var rtPendingX: Float = 0f
    private var rtPendingY: Float = 0f
    private var rtHasPendingMove: Boolean = false
    private var rtPendingEnd: Boolean = false

    // Real-time 2-finger pinch-to-zoom mode (API 26+ dual continued strokes)
    private var pinchStroke1: GestureDescription.StrokeDescription? = null
    private var pinchStroke2: GestureDescription.StrokeDescription? = null
    private var pinchInFlight: Boolean = false
    private var pinchLastX1: Float = 0f
    private var pinchLastY1: Float = 0f
    private var pinchLastX2: Float = 0f
    private var pinchLastY2: Float = 0f
    private var pinchPendingX1: Float = 0f
    private var pinchPendingY1: Float = 0f
    private var pinchPendingX2: Float = 0f
    private var pinchPendingY2: Float = 0f
    private var pinchHasPendingMove: Boolean = false
    private var pinchPendingEnd: Boolean = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        ServerStateHolder.update { it.copy(isAccessibilityEnabled = true) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Used exclusively for gesture, text, and navigation injection.
    }

    override fun onInterrupt() {
        resetRealtimeState()
    }

    override fun onDestroy() {
        resetRealtimeState()
        if (instance === this) {
            instance = null
        }
        ServerStateHolder.update { it.copy(isAccessibilityEnabled = false) }
        super.onDestroy()
    }

    fun handleNormalizedTouch(action: String, nx: Float, ny: Float, realtimeDrag: Boolean = true) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        val maxX = (bounds.width() - 1).coerceAtLeast(1).toFloat()
        val maxY = (bounds.height() - 1).coerceAtLeast(1).toFloat()

        val px = (nx.coerceIn(0f, 1f) * maxX)
        val py = (ny.coerceIn(0f, 1f) * maxY)

        if (realtimeDrag && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            handleRealtimeTouch(action, px, py)
        } else {
            handleClassicTouch(action, px, py)
        }
    }

    private fun resetRealtimeState() {
        synchronized(strokeLock) {
            rtActiveStroke = null
            rtInFlight = false
            rtHasPendingMove = false
            rtPendingEnd = false
        }
    }

    private fun resetPinchState() {
        synchronized(strokeLock) {
            pinchStroke1 = null
            pinchStroke2 = null
            pinchInFlight = false
            pinchHasPendingMove = false
            pinchPendingEnd = false
        }
    }

    fun handleNormalizedPinch(action: String, nx1: Float, ny1: Float, nx2: Float, ny2: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        val maxX = (bounds.width() - 1).coerceAtLeast(1).toFloat()
        val maxY = (bounds.height() - 1).coerceAtLeast(1).toFloat()

        val px1 = nx1.coerceIn(0f, 1f) * maxX
        val py1 = ny1.coerceIn(0f, 1f) * maxY
        val px2 = nx2.coerceIn(0f, 1f) * maxX
        val py2 = ny2.coerceIn(0f, 1f) * maxY

        when (action) {
            "start" -> {
                resetRealtimeState()
                synchronized(strokeLock) {
                    pinchStroke1 = null
                    pinchStroke2 = null
                    pinchInFlight = true
                    pinchLastX1 = px1
                    pinchLastY1 = py1
                    pinchLastX2 = px2
                    pinchLastY2 = py2
                    pinchPendingX1 = px1
                    pinchPendingY1 = py1
                    pinchPendingX2 = px2
                    pinchPendingY2 = py2
                    pinchHasPendingMove = false
                    pinchPendingEnd = false
                }
                val s1 = GestureDescription.StrokeDescription(Path().apply { moveTo(px1, py1) }, 0L, 18L, true)
                val s2 = GestureDescription.StrokeDescription(Path().apply { moveTo(px2, py2) }, 0L, 18L, true)
                dispatchPinchSegment(s1, s2, isEnding = false)
            }
            "move" -> {
                var nextPair: Pair<GestureDescription.StrokeDescription, GestureDescription.StrokeDescription>? = null
                synchronized(strokeLock) {
                    if (pinchStroke1 == null && !pinchInFlight) return
                    pinchPendingX1 = px1
                    pinchPendingY1 = py1
                    pinchPendingX2 = px2
                    pinchPendingY2 = py2
                    pinchHasPendingMove = true
                    if (!pinchInFlight && pinchStroke1 != null && pinchStroke2 != null) {
                        val d1 = hypot(px1 - pinchLastX1, py1 - pinchLastY1)
                        val d2 = hypot(px2 - pinchLastX2, py2 - pinchLastY2)
                        if (d1 >= 2f || d2 >= 2f) {
                            val p1 = Path().apply { moveTo(pinchLastX1, pinchLastY1); lineTo(px1, py1) }
                            val p2 = Path().apply { moveTo(pinchLastX2, pinchLastY2); lineTo(px2, py2) }
                            nextPair = pinchStroke1!!.continueStroke(p1, 0L, 18L, true) to
                                pinchStroke2!!.continueStroke(p2, 0L, 18L, true)
                            pinchLastX1 = px1; pinchLastY1 = py1
                            pinchLastX2 = px2; pinchLastY2 = py2
                            pinchHasPendingMove = false
                            pinchInFlight = true
                        }
                    }
                }
                nextPair?.let { (s1, s2) -> dispatchPinchSegment(s1, s2, isEnding = false) }
            }
            "end" -> {
                var nextPair: Pair<GestureDescription.StrokeDescription, GestureDescription.StrokeDescription>? = null
                synchronized(strokeLock) {
                    pinchPendingX1 = px1
                    pinchPendingY1 = py1
                    pinchPendingX2 = px2
                    pinchPendingY2 = py2
                    pinchPendingEnd = true
                    if (!pinchInFlight && pinchStroke1 != null && pinchStroke2 != null) {
                        val p1 = Path().apply { moveTo(pinchLastX1, pinchLastY1); lineTo(px1, py1) }
                        val p2 = Path().apply { moveTo(pinchLastX2, pinchLastY2); lineTo(px2, py2) }
                        nextPair = pinchStroke1!!.continueStroke(p1, 0L, 16L, false) to
                            pinchStroke2!!.continueStroke(p2, 0L, 16L, false)
                        pinchInFlight = true
                        pinchPendingEnd = false
                        pinchHasPendingMove = false
                    }
                }
                nextPair?.let { (s1, s2) -> dispatchPinchSegment(s1, s2, isEnding = true) }
            }
        }
    }

    private fun dispatchPinchSegment(
        s1: GestureDescription.StrokeDescription,
        s2: GestureDescription.StrokeDescription,
        isEnding: Boolean
    ) {
        val gesture = GestureDescription.Builder().addStroke(s1).addStroke(s2).build()
        val ok = runCatching {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (isEnding) {
                            resetPinchState()
                            return
                        }
                        var nextPair: Pair<GestureDescription.StrokeDescription, GestureDescription.StrokeDescription>? = null
                        var nextEnding = false
                        synchronized(strokeLock) {
                            pinchStroke1 = s1
                            pinchStroke2 = s2
                            if (pinchPendingEnd) {
                                val p1 = Path().apply { moveTo(pinchLastX1, pinchLastY1); lineTo(pinchPendingX1, pinchPendingY1) }
                                val p2 = Path().apply { moveTo(pinchLastX2, pinchLastY2); lineTo(pinchPendingX2, pinchPendingY2) }
                                nextPair = s1.continueStroke(p1, 0L, 16L, false) to s2.continueStroke(p2, 0L, 16L, false)
                                nextEnding = true
                                pinchPendingEnd = false
                                pinchHasPendingMove = false
                                pinchInFlight = true
                            } else if (pinchHasPendingMove && (
                                    hypot(pinchPendingX1 - pinchLastX1, pinchPendingY1 - pinchLastY1) >= 2f ||
                                    hypot(pinchPendingX2 - pinchLastX2, pinchPendingY2 - pinchLastY2) >= 2f
                                )
                            ) {
                                val p1 = Path().apply { moveTo(pinchLastX1, pinchLastY1); lineTo(pinchPendingX1, pinchPendingY1) }
                                val p2 = Path().apply { moveTo(pinchLastX2, pinchLastY2); lineTo(pinchPendingX2, pinchPendingY2) }
                                nextPair = s1.continueStroke(p1, 0L, 18L, true) to s2.continueStroke(p2, 0L, 18L, true)
                                pinchLastX1 = pinchPendingX1; pinchLastY1 = pinchPendingY1
                                pinchLastX2 = pinchPendingX2; pinchLastY2 = pinchPendingY2
                                pinchHasPendingMove = false
                                pinchInFlight = true
                            } else {
                                pinchInFlight = false
                            }
                        }
                        nextPair?.let { (ns1, ns2) -> dispatchPinchSegment(ns1, ns2, isEnding = nextEnding) }
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        resetPinchState()
                    }
                },
                mainHandler
            )
        }.getOrDefault(false)

        if (!ok) {
            resetPinchState()
        }
    }

    private fun handleRealtimeTouch(action: String, px: Float, py: Float) {
        when (action) {
            "down" -> {
                synchronized(strokeLock) {
                    rtActiveStroke = null
                    rtInFlight = true
                    rtLastX = px
                    rtLastY = py
                    rtPendingX = px
                    rtPendingY = py
                    rtHasPendingMove = false
                    rtPendingEnd = false
                }
                val startPath = Path().apply { moveTo(px, py) }
                val stroke = GestureDescription.StrokeDescription(startPath, 0L, 18L, true)
                dispatchRealtimeSegment(stroke, isEnding = false)
            }
            "move" -> {
                var toDispatch: GestureDescription.StrokeDescription? = null
                synchronized(strokeLock) {
                    if (rtActiveStroke == null && !rtInFlight) return
                    rtPendingX = px
                    rtPendingY = py
                    rtHasPendingMove = true
                    if (!rtInFlight && rtActiveStroke != null) {
                        val dist = hypot(px - rtLastX, py - rtLastY)
                        if (dist >= 3f) {
                            val movePath = Path().apply {
                                moveTo(rtLastX, rtLastY)
                                lineTo(px, py)
                            }
                            toDispatch = rtActiveStroke!!.continueStroke(movePath, 0L, 18L, true)
                            rtLastX = px
                            rtLastY = py
                            rtHasPendingMove = false
                            rtInFlight = true
                        }
                    }
                }
                toDispatch?.let { dispatchRealtimeSegment(it, isEnding = false) }
            }
            "up", "cancel" -> {
                var toDispatch: GestureDescription.StrokeDescription? = null
                synchronized(strokeLock) {
                    rtPendingX = px
                    rtPendingY = py
                    rtPendingEnd = true
                    if (!rtInFlight && rtActiveStroke != null) {
                        val endPath = Path().apply {
                            moveTo(rtLastX, rtLastY)
                            if (hypot(px - rtLastX, py - rtLastY) >= 2f) {
                                lineTo(px, py)
                            }
                        }
                        toDispatch = rtActiveStroke!!.continueStroke(endPath, 0L, 16L, false)
                        rtInFlight = true
                        rtPendingEnd = false
                        rtHasPendingMove = false
                    }
                }
                toDispatch?.let { dispatchRealtimeSegment(it, isEnding = true) }
            }
        }
    }

    private fun dispatchRealtimeSegment(
        stroke: GestureDescription.StrokeDescription,
        isEnding: Boolean
    ) {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = runCatching {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (isEnding) {
                            resetRealtimeState()
                            return
                        }
                        var nextStroke: GestureDescription.StrokeDescription? = null
                        var nextEnding = false
                        synchronized(strokeLock) {
                            rtActiveStroke = stroke
                            if (rtPendingEnd) {
                                val endPath = Path().apply {
                                    moveTo(rtLastX, rtLastY)
                                    if (hypot(rtPendingX - rtLastX, rtPendingY - rtLastY) >= 2f) {
                                        lineTo(rtPendingX, rtPendingY)
                                    }
                                }
                                nextStroke = stroke.continueStroke(endPath, 0L, 16L, false)
                                nextEnding = true
                                rtPendingEnd = false
                                rtHasPendingMove = false
                                rtInFlight = true
                            } else if (rtHasPendingMove && hypot(rtPendingX - rtLastX, rtPendingY - rtLastY) >= 3f) {
                                val movePath = Path().apply {
                                    moveTo(rtLastX, rtLastY)
                                    lineTo(rtPendingX, rtPendingY)
                                }
                                nextStroke = stroke.continueStroke(movePath, 0L, 18L, true)
                                rtLastX = rtPendingX
                                rtLastY = rtPendingY
                                rtHasPendingMove = false
                                rtInFlight = true
                            } else {
                                rtInFlight = false
                            }
                        }
                        nextStroke?.let { dispatchRealtimeSegment(it, isEnding = nextEnding) }
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        resetRealtimeState()
                    }
                },
                mainHandler
            )
        }.getOrDefault(false)

        if (!ok) {
            resetRealtimeState()
        }
    }

    private fun handleClassicTouch(action: String, px: Float, py: Float) {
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
