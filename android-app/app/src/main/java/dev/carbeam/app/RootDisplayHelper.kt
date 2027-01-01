package dev.carbeam.app

import android.util.Log
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Dynamically adapts the Android display aspect ratio to match the connected browser viewport
 * (iPad, Tesla, PC) using `su -c "wm size WxH"`, keeping the phone's native short-side pixel count
 * so DPI and icon sizes stay crisp with zero black bars.
 *
 * Always resets via `wm size reset` on disconnect or service stop. Silently no-ops on non-rooted phones.
 */
object RootDisplayHelper {
    private const val TAG = "CarBeamDisplay"
    @Volatile
    private var lastAppliedSize: String? = null
    @Volatile
    private var lastAppliedDensity: Int? = null
    @Volatile
    private var noCutoutEnabled: Boolean = false
    @Volatile
    private var cachedPhysicalShortSide: Int? = null

    internal fun computeTargetDisplaySize(physicalShortSide: Int, viewportW: Int, viewportH: Int): String? {
        if (physicalShortSide < 320 || viewportW < 200 || viewportH < 200) return null
        val rawAspect = max(viewportW, viewportH).toFloat() / min(viewportW, viewportH).toFloat()
        val aspect = rawAspect.coerceIn(1.05f, 2.25f)
        val alignedShort = (physicalShortSide / 16) * 16
        val alignedLong = ((alignedShort * aspect) / 16f).roundToInt().coerceAtLeast(alignedShort / 16) * 16
        return "${alignedShort}x${alignedLong}"
    }

    fun applyViewportAspect(viewportW: Int, viewportH: Int) {
        if (viewportW < 200 || viewportH < 200) return
        val shortSide = getPhysicalShortSide() ?: return
        val rawAspect = max(viewportW, viewportH).toFloat() / min(viewportW, viewportH).toFloat()
        val aspect = rawAspect.coerceIn(1.05f, 2.25f)
        val target = computeTargetDisplaySize(shortSide, viewportW, viewportH) ?: return
        if (target == lastAppliedSize) return

        runCatching {
            val cmd = buildString {
                append("wm size $target")
                if (!noCutoutEnabled) {
                    append("; cmd overlay enable com.android.internal.display.cutout.emulation.noCutout")
                }
            }
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            if (proc.waitFor() == 0) {
                lastAppliedSize = target
                noCutoutEnabled = true
                Log.i(TAG, "Applied display override $target (+noCutout) for viewport ${viewportW}x${viewportH} (aspect=${"%.2f".format(aspect)})")
            }
        }.onFailure { err ->
            Log.w(TAG, "wm size override skipped: ${err.message}")
        }
    }

    fun applyDensity(dpi: Int) {
        val target = if (dpi in 160..480) dpi else null
        if (target == lastAppliedDensity) return
        runCatching {
            val cmd = if (target != null) "wm density $target" else "wm density reset"
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            if (proc.waitFor() == 0) {
                lastAppliedDensity = target
                Log.i(TAG, "Applied display density: ${target ?: "reset"}")
            }
        }.onFailure { err ->
            Log.w(TAG, "wm density override skipped: ${err.message}")
        }
    }

    fun resetDisplaySize() {
        if (lastAppliedSize == null && lastAppliedDensity == null && !noCutoutEnabled) return
        lastAppliedSize = null
        lastAppliedDensity = null
        noCutoutEnabled = false
        runCatching {
            val proc = Runtime.getRuntime().exec(
                arrayOf("su", "-c", "wm size reset; wm density reset; cmd overlay disable com.android.internal.display.cutout.emulation.noCutout")
            )
            proc.waitFor()
            Log.i(TAG, "Reset display size, density, and cutout overlay to physical native")
        }.onFailure { err ->
            Log.w(TAG, "wm size reset failed: ${err.message}")
        }
    }

    private fun getPhysicalShortSide(): Int? {
        cachedPhysicalShortSide?.let { return it }
        return runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "wm size"))
            val out = proc.inputStream.bufferedReader().readText()
            if (proc.waitFor() != 0) return null
            val match = Regex("""Physical size:\s*(\d+)x(\d+)""").find(out) ?: return null
            val w = match.groupValues[1].toInt()
            val h = match.groupValues[2].toInt()
            min(w, h).also { cachedPhysicalShortSide = it }
        }.getOrNull()
    }
}
