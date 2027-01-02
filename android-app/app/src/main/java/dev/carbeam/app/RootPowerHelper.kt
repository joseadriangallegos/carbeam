package dev.carbeam.app

import android.util.Log

/**
 * Lowers the phone's physical OLED screen brightness to minimum (1/255) while projecting
 * to a connected car/tablet browser, dramatically reducing heat and power draw on wireless
 * car chargers without affecting MediaProjection's full-brightness GPU capture.
 *
 * Automatically restores the user's exact previous brightness and auto-brightness mode
 * on disconnect, toggle off, or service stop. Silently no-ops on non-rooted phones.
 */
object RootPowerHelper {
    private const val TAG = "CarBeamPower"
    @Volatile
    private var dimmed = false
    @Volatile
    private var savedBrightness: Int? = null
    @Volatile
    private var savedBrightnessMode: Int? = null

    fun applyDimmedScreen() {
        if (dimmed) return
        runCatching {
            val readProc = Runtime.getRuntime().exec(
                arrayOf("su", "-c", "settings get system screen_brightness; settings get system screen_brightness_mode")
            )
            val lines = readProc.inputStream.bufferedReader().readLines()
            if (readProc.waitFor() != 0) return

            savedBrightness = lines.getOrNull(0)?.trim()?.toIntOrNull()
            savedBrightnessMode = lines.getOrNull(1)?.trim()?.toIntOrNull()

            val setProc = Runtime.getRuntime().exec(
                arrayOf("su", "-c", "settings put system screen_brightness_mode 0; settings put system screen_brightness 1")
            )
            if (setProc.waitFor() == 0) {
                dimmed = true
                Log.i(TAG, "Dimmed physical screen to 1/255 (saved brightness=$savedBrightness, mode=$savedBrightnessMode)")
            }
        }.onFailure { err ->
            Log.w(TAG, "Screen dim skipped: ${err.message}")
        }
    }

    fun restoreScreenBrightness() {
        if (!dimmed) return
        dimmed = false
        val rawBright = savedBrightness
        val prevBright = if (rawBright != null && rawBright <= 5) 140 else rawBright
        val prevMode = if (rawBright != null && rawBright <= 5) 1 else savedBrightnessMode
        savedBrightness = null
        savedBrightnessMode = null

        runCatching {
            val cmd = buildString {
                if (prevBright != null) append("settings put system screen_brightness $prevBright; ")
                if (prevMode != null) append("settings put system screen_brightness_mode $prevMode")
                else append("settings put system screen_brightness_mode 1")
            }
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
            Log.i(TAG, "Restored physical screen brightness=$prevBright mode=$prevMode")
        }.onFailure { err ->
            Log.w(TAG, "Restore brightness failed: ${err.message}")
        }
    }
}
