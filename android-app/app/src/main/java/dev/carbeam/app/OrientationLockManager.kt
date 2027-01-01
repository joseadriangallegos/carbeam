package dev.carbeam.app

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Forces system-wide landscape or portrait orientation AND keeps the screen awake
 * across all apps while projecting by attaching a 1x1 transparent, non-touchable
 * TYPE_APPLICATION_OVERLAY view with FLAG_KEEP_SCREEN_ON.
 */
object OrientationLockManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayView: View? = null
    @Volatile
    private var keepAwakeActive = false

    @Volatile
    var currentMode: OrientationMode = OrientationMode.AUTO
        private set

    fun hasOverlayPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isLocked(): Boolean = overlayView != null && currentMode != OrientationMode.AUTO

    fun setKeepScreenOn(context: Context, keepOn: Boolean) {
        keepAwakeActive = keepOn
        applyMode(context, currentMode)
    }

    fun applyMode(context: Context, mode: OrientationMode): Boolean {
        val appCtx = context.applicationContext
        val hasPerm = hasOverlayPermission(appCtx)
        ServerStateHolder.update { it.copy(hasOverlayPermission = hasPerm) }

        if ((mode != OrientationMode.AUTO || keepAwakeActive) && !hasPerm) {
            currentMode = OrientationMode.AUTO
            if (mode != OrientationMode.AUTO) {
                ServerStateHolder.update {
                    it.copy(
                        isForceLandscapeEnabled = false,
                        lastError = "Activa 'Mostrar sobre otras apps' para fijar orientación"
                    )
                }
            }
            return false
        }

        mainHandler.post {
            val wm = appCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            applyRootRotation(mode)
            if (mode == OrientationMode.AUTO && !keepAwakeActive) {
                overlayView?.let { v ->
                    runCatching { wm.removeViewImmediate(v) }
                }
                overlayView = null
                currentMode = OrientationMode.AUTO
                ServerStateHolder.update { it.copy(isForceLandscapeEnabled = false) }
                return@post
            }

            val requestedOrientation = when (mode) {
                OrientationMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                OrientationMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                OrientationMode.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }

            val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON

            val params = WindowManager.LayoutParams(
                1,
                1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                screenOrientation = requestedOrientation
            }

            val existing = overlayView
            runCatching {
                if (existing == null) {
                    val view = View(appCtx).apply { alpha = 0f }
                    wm.addView(view, params)
                    overlayView = view
                } else {
                    wm.updateViewLayout(existing, params)
                }
                currentMode = mode
                Log.i("CarBeamOrient", "Overlay updated: mode=$mode keepAwake=$keepAwakeActive")
                ServerStateHolder.update {
                    it.copy(
                        isForceLandscapeEnabled = (mode == OrientationMode.LANDSCAPE),
                        lastError = null
                    )
                }
            }.onFailure { err ->
                Log.w("CarBeamOrient", "Failed to apply orientation $mode: ${err.message}")
                ServerStateHolder.update {
                    it.copy(
                        isForceLandscapeEnabled = false,
                        lastError = "No se pudo fijar orientación: ${err.message}"
                    )
                }
            }
        }
        return true
    }

    fun setForceLandscape(context: Context, enable: Boolean): Boolean {
        return applyMode(context, if (enable) OrientationMode.LANDSCAPE else OrientationMode.AUTO)
    }

    fun releaseAll(context: Context) {
        keepAwakeActive = false
        applyRootRotation(OrientationMode.AUTO)
        applyMode(context, OrientationMode.AUTO)
    }

    private fun applyRootRotation(mode: OrientationMode) {
        Thread({
            runCatching {
                val cmd = when (mode) {
                    OrientationMode.LANDSCAPE -> "wm user-rotation lock 1"
                    OrientationMode.PORTRAIT -> "wm user-rotation lock 0"
                    OrientationMode.AUTO -> "wm user-rotation free"
                }
                Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
            }
        }, "CarBeamRootOrient").apply {
            isDaemon = true
            start()
        }
    }

    fun toggle(context: Context): Boolean {
        val next = if (currentMode == OrientationMode.LANDSCAPE) {
            OrientationMode.PORTRAIT
        } else {
            OrientationMode.LANDSCAPE
        }
        return applyMode(context, next)
    }
}
