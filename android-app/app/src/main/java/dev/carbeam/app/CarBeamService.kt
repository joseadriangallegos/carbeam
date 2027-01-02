package dev.carbeam.app

import android.app.Activity
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.RecognizerIntent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

class CarBeamService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var streamer: WebRtcStreamer? = null
    private var screenWakeLock: PowerManager.WakeLock? = null
    private var telemetryJob: Job? = null
    @Volatile
    private var lastViewportW = 0
    @Volatile
    private var lastViewportH = 0
    @Volatile
    private var realtimeDragEnabled = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_AUDIO -> {
                val enabled = intent.getBooleanExtra(EXTRA_AUDIO_TO_BROWSER, false)
                ServerStateHolder.update { it.copy(audioToBrowser = enabled) }
                streamer?.setAudioToBrowser(enabled)
                return START_STICKY
            }
            ACTION_UPDATE_AUDIO_QUALITY -> {
                val level = intent.getIntExtra(EXTRA_AUDIO_QUALITY, 3)
                streamer?.setAudioQuality(level)
                return START_STICKY
            }
            ACTION_UPDATE_MATCH_SCREEN -> {
                val enabled = intent.getBooleanExtra(EXTRA_MATCH_SCREEN, true)
                scope.launch {
                    if (enabled && lastViewportW > 0 && lastViewportH > 0) {
                        RootDisplayHelper.applyViewportAspect(lastViewportW, lastViewportH)
                    } else if (!enabled) {
                        RootDisplayHelper.resetDisplaySize()
                    }
                }
                return START_STICKY
            }
            ACTION_UPDATE_ORIENTATION -> {
                val mode = OrientationMode.fromPref(intent.getStringExtra(EXTRA_ORIENTATION_MODE))
                applyEffectiveOrientation(mode)
                return START_STICKY
            }
            ACTION_UPDATE_DIM_SCREEN -> {
                val enabled = intent.getBooleanExtra(EXTRA_DIM_SCREEN, true)
                scope.launch {
                    if (enabled && ServerStateHolder.state.value.isPeerConnected) {
                        RootPowerHelper.applyDimmedScreen()
                    } else if (!enabled) {
                        RootPowerHelper.restoreScreenBrightness()
                    }
                }
                return START_STICKY
            }
            ACTION_UPDATE_DENSITY -> {
                val dpi = intent.getIntExtra(EXTRA_DENSITY_DPI, 0)
                if (ServerStateHolder.state.value.isPeerConnected) {
                    scope.launch { RootDisplayHelper.applyDensity(dpi) }
                }
                return START_STICKY
            }
            ACTION_UPDATE_LANGUAGE -> {
                val webLang = intent.getStringExtra(EXTRA_LANGUAGE_CODE).orEmpty()
                streamer?.sendLanguage(webLang)
                return START_STICKY
            }
            ACTION_UPDATE_PERF_CONFIG -> {
                val cfg = QualityPrefs.load(applicationContext)
                realtimeDragEnabled = cfg.realtimeDrag
                streamer?.sendPerfConfig(cfg.lowLatencyVideo, cfg.adaptiveAudioBuffer)
                return START_STICKY
            }
            ACTION_START_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                startProjection(resultCode, resultData)
            }
        }
        return START_STICKY
    }

    private fun startProjection(resultCode: Int, resultData: Intent?) {
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            ServerStateHolder.update { it.copy(lastError = "Permiso de captura cancelado") }
            return
        }

        PairingPrefs.init(applicationContext)
        promoteForeground("Proyectando por WebRTC local (${PairingPrefs.PORTAL_URL.removePrefix("https://")})")
        acquireScreenWakeLock()

        val quality = QualityPrefs.load(applicationContext)
        realtimeDragEnabled = quality.realtimeDrag
        ServerStateHolder.update { it.copy(audioToBrowser = quality.audioToBrowser) }
        if (OrientationLockManager.hasOverlayPermission(applicationContext)) {
            OrientationLockManager.setKeepScreenOn(applicationContext, true)
            OrientationLockManager.applyMode(applicationContext, quality.orientationMode)
        }

        scope.launch {
            runCatching {
                RootLanHelper.applyIfRooted()
                streamer?.stop()
                val instance = WebRtcStreamer(
                    context = applicationContext,
                    scope = scope,
                    onControlMessage = { raw -> handleControlMessage(raw) },
                    onDimensionsChanged = { w, h ->
                        ServerStateHolder.update { it.copy(streamWidth = w, streamHeight = h) }
                    },
                    onPeerStateChanged = { connected ->
                        val prevConnected = ServerStateHolder.state.value.isPeerConnected
                        ServerStateHolder.update { it.copy(isPeerConnected = connected) }
                        if (connected) {
                            wakeUpDisplayIfAsleep()
                            startTelemetryLoop()
                            val cfg = QualityPrefs.load(applicationContext)
                            if (cfg.orientationMode != OrientationMode.AUTO) {
                                applyEffectiveOrientation(cfg.orientationMode)
                            }
                            if (cfg.dimPhoneScreen) {
                                scope.launch { RootPowerHelper.applyDimmedScreen() }
                            }
                            if (cfg.displayDensityDpi > 0) {
                                scope.launch { RootDisplayHelper.applyDensity(cfg.displayDensityDpi) }
                            }
                        } else if (prevConnected || lastViewportW > 0) {
                            lastViewportW = 0
                            lastViewportH = 0
                            ServerStateHolder.update { it.copy(connectedClientInfo = null) }
                            stopTelemetryLoop()
                            scope.launch {
                                RootDisplayHelper.resetDisplaySize()
                                RootPowerHelper.restoreScreenBrightness()
                            }
                            OrientationLockManager.applyMode(applicationContext, OrientationMode.AUTO)
                        }
                    },
                    onStopped = { reason ->
                        lastViewportW = 0
                        lastViewportH = 0
                        stopTelemetryLoop()
                        scope.launch {
                            RootDisplayHelper.resetDisplaySize()
                            RootPowerHelper.restoreScreenBrightness()
                        }
                        OrientationLockManager.applyMode(applicationContext, OrientationMode.AUTO)
                        ServerStateHolder.update {
                            it.copy(
                                isRunning = false,
                                isStreaming = false,
                                isPeerConnected = false,
                                streamStartedAtMs = null,
                                streamWidth = 0,
                                streamHeight = 0,
                                connectedClientInfo = null,
                                lastError = reason
                            )
                        }
                    }
                )
                instance.start(resultData, quality)
                streamer = instance

                ServerStateHolder.update {
                    it.copy(
                        isRunning = true,
                        isStreaming = true,
                        streamStartedAtMs = System.currentTimeMillis(),
                        streamWidth = instance.width,
                        streamHeight = instance.height,
                        lastError = null
                    )
                }
            }.onFailure { err ->
                ServerStateHolder.update {
                    it.copy(
                        isRunning = false,
                        isStreaming = false,
                        lastError = err.message ?: "Error al iniciar WebRTC"
                    )
                }
                stopSelf()
            }
        }
    }

    private fun handleControlMessage(raw: String) {
        runCatching {
            val json = JSONObject(raw)
            when (json.optString("type")) {
                "touch" -> {
                    val action = json.optString("action", "")
                    val x = json.optDouble("x", 0.0).toFloat()
                    val y = json.optDouble("y", 0.0).toFloat()
                    CarBeamAccessibilityService.instance?.handleNormalizedTouch(action, x, y, realtimeDragEnabled)
                }
                "pinch" -> {
                    val action = json.optString("action", "")
                    val x1 = json.optDouble("x1", 0.0).toFloat()
                    val y1 = json.optDouble("y1", 0.0).toFloat()
                    val x2 = json.optDouble("x2", 0.0).toFloat()
                    val y2 = json.optDouble("y2", 0.0).toFloat()
                    CarBeamAccessibilityService.instance?.handleNormalizedPinch(action, x1, y1, x2, y2)
                }
                "setAudioToBrowser" -> {
                    val enabled = json.optBoolean("enabled", false)
                    val updated = QualityPrefs.load(applicationContext).copy(audioToBrowser = enabled)
                    QualityPrefs.save(applicationContext, updated)
                    ServerStateHolder.update { it.copy(audioToBrowser = enabled) }
                    streamer?.setAudioToBrowser(enabled)
                }
                "viewport" -> {
                    wakeUpDisplayIfAsleep()
                    val w = json.optInt("width", 0)
                    val h = json.optInt("height", 0)
                    val clientName = json.optString("clientName", "").trim()
                    val renderer = json.optString("renderer", "").trim()
                    if (w > 0 && h > 0) {
                        lastViewportW = w
                        lastViewportH = h
                        if (clientName.isNotEmpty()) {
                            val info = buildString {
                                append(clientName)
                                append(" · ${w}×${h}")
                                if (renderer.isNotEmpty()) append(" · $renderer")
                            }
                            ServerStateHolder.update { it.copy(connectedClientInfo = info) }
                        }
                        val cfg = QualityPrefs.load(applicationContext)
                        if (cfg.orientationMode == OrientationMode.AUTO) {
                            applyEffectiveOrientation(OrientationMode.AUTO)
                        }
                        if (cfg.matchBrowserScreen) {
                            scope.launch { RootDisplayHelper.applyViewportAspect(w, h) }
                        }
                    }
                }
                "text" -> {
                    val value = json.optString("value", "")
                    val submit = json.optBoolean("submit", false)
                    if (value.isNotEmpty()) {
                        val injected = CarBeamAccessibilityService.instance?.injectText(value, submit) == true
                        if (!injected) {
                            // Root fallback via `input text` when focused field doesn't expose Accessibility text node
                            scope.launch {
                                runCatching {
                                    val escaped = value.replace(" ", "%s").replace("'", "")
                                    val cmd = if (submit) {
                                        "input text '$escaped'; input keyevent 66"
                                    } else {
                                        "input text '$escaped'"
                                    }
                                    Runtime.getRuntime().exec(arrayOf("su", "-c", cmd)).waitFor()
                                }
                            }
                        }
                    }
                }
                "nav" -> {
                    val action = json.optString("action", "")
                    when (action) {
                        "voice" -> {
                            runCatching {
                                val voiceIntent = Intent(RecognizerIntent.ACTION_VOICE_SEARCH_HANDS_FREE).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                applicationContext.startActivity(voiceIntent)
                            }.onFailure {
                                runCatching {
                                    val fallback = Intent(Intent.ACTION_VOICE_COMMAND).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    applicationContext.startActivity(fallback)
                                }
                            }
                        }
                        "dashboard", "favorites" -> {
                            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_FAVORITES)
                            }
                            applicationContext.startActivity(intent)
                        }
                        "all" -> {
                            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_ALL)
                            }
                            applicationContext.startActivity(intent)
                        }
                        "settings" -> {
                            val intent = Intent(applicationContext, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                putExtra(MainActivity.EXTRA_TAB, MainActivity.TAB_SETTINGS)
                            }
                            applicationContext.startActivity(intent)
                        }
                        else -> CarBeamAccessibilityService.instance?.performNavAction(action)
                    }
                }
            }
        }
    }

    private fun applyEffectiveOrientation(mode: OrientationMode) {
        if (!OrientationLockManager.hasOverlayPermission(applicationContext)) return
        val effective = when {
            mode != OrientationMode.AUTO -> mode
            lastViewportW > 0 && lastViewportH > 0 ->
                if (lastViewportW >= lastViewportH) OrientationMode.LANDSCAPE else OrientationMode.PORTRAIT
            else -> OrientationMode.AUTO
        }
        OrientationLockManager.applyMode(applicationContext, effective)
    }

    private fun promoteForeground(statusText: String) {
        createNotificationChannel()
        val notification = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireScreenWakeLock() {
        runCatching {
            if (screenWakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                    PowerManager.ACQUIRE_CAUSES_WAKEUP or
                    PowerManager.ON_AFTER_RELEASE,
                "CarBeam:KeepScreenAwake"
            )
            wl.setReferenceCounted(false)
            wl.acquire()
            screenWakeLock = wl
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeUpDisplayIfAsleep() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            if (!pm.isInteractive || km.isKeyguardLocked) {
                val pulse = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                        PowerManager.ACQUIRE_CAUSES_WAKEUP or
                        PowerManager.ON_AFTER_RELEASE,
                    "CarBeam:WakePulse"
                )
                pulse.acquire(4_000L)
                val wakeIntent = Intent(applicationContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(MainActivity.EXTRA_WAKE, true)
                }
                applicationContext.startActivity(wakeIntent)
                scope.launch {
                    runCatching {
                        Runtime.getRuntime().exec(
                            arrayOf("su", "-c", "input keyevent KEYCODE_WAKEUP")
                        ).waitFor()
                    }
                }
            }
            acquireScreenWakeLock()
        }
    }

    private fun releaseScreenWakeLock() {
        runCatching {
            if (screenWakeLock?.isHeld == true) {
                screenWakeLock?.release()
            }
            screenWakeLock = null
        }
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            delay(1500L)
            while (isActive) {
                sendBatteryTelemetry()
                delay(10_000L)
            }
        }
    }

    private fun stopTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = null
    }

    private fun sendBatteryTelemetry() {
        runCatching {
            val status = applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return
            val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
            val chargeState = status.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = chargeState == BatteryManager.BATTERY_STATUS_CHARGING ||
                chargeState == BatteryManager.BATTERY_STATUS_FULL
            val tempTenths = status.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
            val tempC = (tempTenths / 10.0)
            streamer?.sendControlJson(JSONObject().apply {
                put("type", "telemetry")
                put("batteryPct", pct)
                put("charging", charging)
                put("tempC", tempC)
            })
        }
    }

    override fun onDestroy() {
        stopTelemetryLoop()
        releaseScreenWakeLock()
        RootDisplayHelper.resetDisplaySize()
        RootPowerHelper.restoreScreenBrightness()
        OrientationLockManager.releaseAll(applicationContext)
        streamer?.stop()
        streamer = null
        scope.cancel()
        ServerStateHolder.update {
            it.copy(
                isRunning = false,
                isStreaming = false,
                isPeerConnected = false,
                streamStartedAtMs = null,
                streamWidth = 0,
                streamHeight = 0
            )
        }
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "CarBeam",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("CarBeam")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_carbeam_notif)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val ACTION_START_PROJECTION = "dev.carbeam.app.START_PROJECTION"
        const val ACTION_STOP = "dev.carbeam.app.STOP"
        const val ACTION_UPDATE_AUDIO = "dev.carbeam.app.UPDATE_AUDIO"
        const val ACTION_UPDATE_AUDIO_QUALITY = "dev.carbeam.app.UPDATE_AUDIO_QUALITY"
        const val ACTION_UPDATE_MATCH_SCREEN = "dev.carbeam.app.UPDATE_MATCH_SCREEN"
        const val ACTION_UPDATE_ORIENTATION = "dev.carbeam.app.UPDATE_ORIENTATION"
        const val ACTION_UPDATE_DIM_SCREEN = "dev.carbeam.app.UPDATE_DIM_SCREEN"
        const val ACTION_UPDATE_DENSITY = "dev.carbeam.app.UPDATE_DENSITY"
        const val ACTION_UPDATE_LANGUAGE = "dev.carbeam.app.UPDATE_LANGUAGE"
        const val ACTION_UPDATE_PERF_CONFIG = "dev.carbeam.app.UPDATE_PERF_CONFIG"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_AUDIO_TO_BROWSER = "audio_to_browser"
        const val EXTRA_AUDIO_QUALITY = "audio_quality"
        const val EXTRA_MATCH_SCREEN = "match_screen"
        const val EXTRA_ORIENTATION_MODE = "orientation_mode"
        const val EXTRA_DIM_SCREEN = "dim_screen"
        const val EXTRA_DENSITY_DPI = "density_dpi"
        const val EXTRA_LANGUAGE_CODE = "language_code"
        private const val CHANNEL_ID = "carbeam_service_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
