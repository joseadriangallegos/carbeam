package dev.carbeam.app

import android.content.Context

enum class OrientationMode(val prefValue: String) {
    AUTO("auto"),
    LANDSCAPE("landscape"),
    PORTRAIT("portrait");

    companion object {
        fun fromPref(value: String?): OrientationMode =
            entries.firstOrNull { it.prefValue == value } ?: AUTO
    }
}

data class StreamQualityConfig(
    val maxLongEdge: Int = 1280,
    val fps: Int = 30,
    val bitRateMbps: Float = 3.5f,
    val orientationMode: OrientationMode = OrientationMode.AUTO,
    val audioToBrowser: Boolean = false,
    val audioQuality: Int = 3,
    val matchBrowserScreen: Boolean = true,
    val displayDensityDpi: Int = 0, // 0 = native, 280 = Media, 230 = Compacta
    val dimPhoneScreen: Boolean = true,
    val autoStartOnCharge: Boolean = false,
    val lowLatencyVideo: Boolean = true,
    val realtimeDrag: Boolean = true,
    val adaptiveAudioBuffer: Boolean = true
) {
    val bitRateBps: Int get() = (bitRateMbps * 1_000_000f).toInt()
}

object QualityPrefs {
    private const val PREFS_NAME = "carbeam_prefs"
    private const val KEY_LONG_EDGE = "max_long_edge"
    private const val KEY_FPS = "fps"
    private const val KEY_BITRATE_MBPS = "bitrate_mbps"
    private const val KEY_ORIENTATION = "orientation_mode_v2"
    private const val KEY_AUDIO_TO_BROWSER = "audio_to_browser"
    private const val KEY_AUDIO_QUALITY = "audio_quality"
    private const val KEY_MATCH_BROWSER_SCREEN = "match_browser_screen"
    private const val KEY_DISPLAY_DENSITY_DPI = "display_density_dpi"
    private const val KEY_DIM_PHONE_SCREEN = "dim_phone_screen"
    private const val KEY_AUTO_START_ON_CHARGE = "auto_start_on_charge"
    private const val KEY_LOW_LATENCY_VIDEO = "low_latency_video"
    private const val KEY_REALTIME_DRAG = "realtime_drag"
    private const val KEY_ADAPTIVE_AUDIO_BUFFER = "adaptive_audio_buffer"

    fun load(context: Context): StreamQualityConfig {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return StreamQualityConfig(
            maxLongEdge = prefs.getInt(KEY_LONG_EDGE, 1280),
            fps = prefs.getInt(KEY_FPS, 30),
            bitRateMbps = prefs.getFloat(KEY_BITRATE_MBPS, 3.5f),
            orientationMode = OrientationMode.fromPref(prefs.getString(KEY_ORIENTATION, null)),
            audioToBrowser = prefs.getBoolean(KEY_AUDIO_TO_BROWSER, false),
            audioQuality = prefs.getInt(KEY_AUDIO_QUALITY, 3).coerceIn(1, 3),
            matchBrowserScreen = prefs.getBoolean(KEY_MATCH_BROWSER_SCREEN, true),
            displayDensityDpi = prefs.getInt(KEY_DISPLAY_DENSITY_DPI, 0),
            dimPhoneScreen = prefs.getBoolean(KEY_DIM_PHONE_SCREEN, true),
            autoStartOnCharge = prefs.getBoolean(KEY_AUTO_START_ON_CHARGE, false),
            lowLatencyVideo = prefs.getBoolean(KEY_LOW_LATENCY_VIDEO, true),
            realtimeDrag = prefs.getBoolean(KEY_REALTIME_DRAG, true),
            adaptiveAudioBuffer = prefs.getBoolean(KEY_ADAPTIVE_AUDIO_BUFFER, true)
        )
    }

    fun save(context: Context, config: StreamQualityConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_LONG_EDGE, config.maxLongEdge)
            .putInt(KEY_FPS, config.fps)
            .putFloat(KEY_BITRATE_MBPS, config.bitRateMbps)
            .putString(KEY_ORIENTATION, config.orientationMode.prefValue)
            .putBoolean(KEY_AUDIO_TO_BROWSER, config.audioToBrowser)
            .putInt(KEY_AUDIO_QUALITY, config.audioQuality.coerceIn(1, 3))
            .putBoolean(KEY_MATCH_BROWSER_SCREEN, config.matchBrowserScreen)
            .putInt(KEY_DISPLAY_DENSITY_DPI, config.displayDensityDpi)
            .putBoolean(KEY_DIM_PHONE_SCREEN, config.dimPhoneScreen)
            .putBoolean(KEY_AUTO_START_ON_CHARGE, config.autoStartOnCharge)
            .putBoolean(KEY_LOW_LATENCY_VIDEO, config.lowLatencyVideo)
            .putBoolean(KEY_REALTIME_DRAG, config.realtimeDrag)
            .putBoolean(KEY_ADAPTIVE_AUDIO_BUFFER, config.adaptiveAudioBuffer)
            .apply()
    }
}
