package dev.carbeam.app

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.lifecycle.lifecycleScope
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var activeTabState = mutableIntStateOf(TAB_FAVORITES)
    private var appsRefreshTick = mutableIntStateOf(0)
    private var autoPromptAttempted = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            launchScreenCapturePrompt()
        }

    private var pendingAudioEnableCallback: (() -> Unit)? = null

    private val audioPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                pendingAudioEnableCallback?.invoke()
            }
            pendingAudioEnableCallback = null
        }

    private val screenCaptureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                val intent = Intent(this, CarBeamService::class.java).apply {
                    action = CarBeamService.ACTION_START_PROJECTION
                    putExtra(CarBeamService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(CarBeamService.EXTRA_RESULT_DATA, result.data)
                }
                ContextCompat.startForegroundService(this, intent)
                activeTabState.intValue = TAB_FAVORITES
            } else {
                ServerStateHolder.update {
                    it.copy(lastError = getString(R.string.err_projection_cancelled))
                }
            }
        }

    private fun generatePairingCode() {
        val code = PairingPrefs.generateEphemeralCode()
        val secret = PairingPrefs.getOrCreateDeviceSecret(this)
        ServerStateHolder.update { it.copy(lastError = null) }

        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                val resp = WebRtcStreamer.postSignal(
                    org.json.JSONObject().apply {
                        put("action", "pair_register")
                        put("code", code)
                        put("deviceId", secret)
                    }
                )
                if (resp?.optBoolean("ok", false) == true) {
                    val ttlSec = resp.optInt("ttl", 60)
                    ServerStateHolder.update {
                        it.copy(
                            pairingCode = code,
                            pairingExpiresAtMs = System.currentTimeMillis() + ttlSec * 1000L,
                            lastError = null
                        )
                    }
                } else {
                    val msg = resp?.optString("error").orEmpty().ifBlank { getString(R.string.err_generate_code) }
                    ServerStateHolder.update { it.copy(lastError = msg) }
                }
            }.onFailure { err ->
                ServerStateHolder.update {
                    it.copy(lastError = getString(R.string.err_pairing_offline, err.message ?: ""))
                }
            }
        }
    }

    private fun revokePairedBrowsers() {
        PairingPrefs.rotateDeviceSecret(this)
        ServerStateHolder.update {
            it.copy(
                pairingCode = null,
                pairingExpiresAtMs = 0L,
                lastError = getString(R.string.msg_browsers_revoked)
            )
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LanguagePrefs.wrapContext(newBase))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(EXTRA_TAB, activeTabState.intValue)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            activeTabState.intValue = savedInstanceState.getInt(EXTRA_TAB, TAB_FAVORITES)
            autoPromptAttempted = true
        }
        PairingPrefs.init(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        enableImmersiveMode()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        installImmersiveInsetsGuard()

        val savedQuality = QualityPrefs.load(this)
        if (OrientationLockManager.hasOverlayPermission(this)) {
            if (ServerStateHolder.state.value.isPeerConnected) {
                OrientationLockManager.applyMode(this, savedQuality.orientationMode)
            } else {
                OrientationLockManager.applyMode(this, OrientationMode.AUTO)
            }
        }

        handleTabIntent(intent)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = CockpitTheme.Bg) {
                    var quality by remember { mutableStateOf(QualityPrefs.load(this)) }
                    val serverState by ServerStateHolder.state.collectAsState()
                    val selectedTab by activeTabState
                    val refreshTick by appsRefreshTick
                    val apps = remember { mutableStateListOf<CarAppShortcut>() }
                    var favorites by remember { mutableStateOf(AppOrderPrefs.loadFavorites(this)) }
                    var appPairs by remember { mutableStateOf(AppOrderPrefs.loadAppPairs(this)) }
                    var portalUrl by remember { mutableStateOf(PairingPrefs.getPortalUrl(this)) }
                    var languageTag by remember { mutableStateOf(LanguagePrefs.load(this)) }
                    var runningApps by remember { mutableStateOf<Set<String>>(emptySet()) }
                    var updateInfo by remember { mutableStateOf<ReleaseUpdateInfo?>(null) }
                    var updateCheckDone by remember { mutableStateOf(false) }
                    var upToDateNotice by remember { mutableStateOf(false) }
                    var loadingApps by remember { mutableStateOf(true) }

                    LaunchedEffect(serverState.audioToBrowser) {
                        if (serverState.isStreaming && quality.audioToBrowser != serverState.audioToBrowser) {
                            quality = quality.copy(audioToBrowser = serverState.audioToBrowser)
                        }
                    }

                    LaunchedEffect(Unit) {
                        val rooted = withContext(Dispatchers.IO) {
                            runCatching {
                                val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
                                val out = proc.inputStream.bufferedReader().readText()
                                proc.waitFor() == 0 && out.contains("uid=0")
                            }.getOrDefault(false)
                        }
                        ServerStateHolder.update { it.copy(isRooted = rooted) }
                    }

                    LaunchedEffect(refreshTick) {
                        val loaded = withContext(Dispatchers.IO) { loadAllLauncherApps() }
                        apps.clear()
                        apps.addAll(loaded)
                        loadingApps = false
                    }

                    LaunchedEffect(serverState.isRooted, refreshTick) {
                        if (!serverState.isRooted) {
                            runningApps = emptySet()
                            return@LaunchedEffect
                        }
                        val known = apps.map { it.packageName }.toSet()
                        val active = withContext(Dispatchers.IO) {
                            RootAppManager.queryRunningPackages(known)
                        }
                        runningApps = active
                    }

                    LaunchedEffect(selectedTab) {
                        if (selectedTab == MainActivity.TAB_SETTINGS && !updateCheckDone) {
                            updateCheckDone = true
                            updateInfo = withContext(Dispatchers.IO) {
                                UpdateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)
                            }
                        }
                    }

                    CarBeamCockpit(
                        selectedTab = selectedTab,
                        onSelectTab = { activeTabState.intValue = it },
                        shortcuts = apps,
                        favorites = favorites,
                        runningApps = runningApps,
                        onCloseApp = { pkg ->
                            runningApps = runningApps - pkg
                            lifecycleScope.launch(Dispatchers.IO) {
                                RootAppManager.forceStopApp(pkg)
                            }
                        },
                        onCloseAllApps = {
                            val toClose = runningApps.toList()
                            runningApps = emptySet()
                            lifecycleScope.launch(Dispatchers.IO) {
                                toClose.forEach { RootAppManager.forceStopApp(it) }
                            }
                        },
                        appPairs = appPairs,
                        portalUrl = portalUrl,
                        onUpdatePortalUrl = { raw ->
                            portalUrl = PairingPrefs.setPortalUrl(this, raw)
                        },
                        updateInfo = updateInfo,
                        upToDateNotice = upToDateNotice,
                        onCheckUpdates = {
                            lifecycleScope.launch {
                                upToDateNotice = false
                                val found = withContext(Dispatchers.IO) {
                                    UpdateChecker.checkLatestRelease(BuildConfig.VERSION_NAME)
                                }
                                updateInfo = found
                                if (found == null) upToDateNotice = true
                            }
                        },
                        onOpenUpdateUrl = { url ->
                            runCatching {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        },
                        languageTag = languageTag,
                        onLanguageChange = { newTag ->
                            if (newTag != languageTag) {
                                languageTag = newTag
                                notifyLanguage(newTag)
                                LanguagePrefs.apply(this, newTag)
                            }
                        },
                        loadingApps = loadingApps,
                        onToggleFavorite = { pkg ->
                            val updated = if (pkg in favorites) favorites - pkg else favorites + pkg
                            favorites = updated
                            AppOrderPrefs.saveFavorites(this, updated)
                        },
                        onAddAppPair = { pair ->
                            val updated = (appPairs + pair).distinctBy { it.id }
                            appPairs = updated
                            AppOrderPrefs.saveAppPairs(this, updated)
                        },
                        onRemoveAppPair = { pair ->
                            val updated = appPairs.filterNot { it.id == pair.id }
                            appPairs = updated
                            AppOrderPrefs.saveAppPairs(this, updated)
                        },
                        onLaunchAppPair = { pair ->
                            RootSplitScreenHelper.launchSplitPair(this, pair.leftPackage, pair.rightPackage)
                        },
                        onMoveApp = { fromPkg, toPkg ->
                            val fromIdx = apps.indexOfFirst { it.packageName == fromPkg }
                            val toIdx = apps.indexOfFirst { it.packageName == toPkg }
                            if (fromIdx in apps.indices && toIdx in apps.indices && fromIdx != toIdx) {
                                val item = apps.removeAt(fromIdx)
                                apps.add(toIdx, item)
                            }
                        },
                        onSaveAppOrder = {
                            AppOrderPrefs.saveOrder(this, apps.map { it.packageName })
                        },
                        quality = quality,
                        onQualityChange = { updated ->
                            val orientationChanged = updated.orientationMode != quality.orientationMode
                            val audioChanged = updated.audioToBrowser != quality.audioToBrowser
                            val audioQualityChanged = updated.audioQuality != quality.audioQuality
                            val matchScreenChanged = updated.matchBrowserScreen != quality.matchBrowserScreen
                            val densityChanged = updated.displayDensityDpi != quality.displayDensityDpi
                            val dimScreenChanged = updated.dimPhoneScreen != quality.dimPhoneScreen
                            val perfChanged = updated.lowLatencyVideo != quality.lowLatencyVideo ||
                                updated.realtimeDrag != quality.realtimeDrag ||
                                updated.adaptiveAudioBuffer != quality.adaptiveAudioBuffer
                            if (audioChanged && updated.audioToBrowser) {
                                val hasRec = ContextCompat.checkSelfPermission(
                                    this,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!hasRec) {
                                    pendingAudioEnableCallback = {
                                        quality = updated
                                        QualityPrefs.save(this, updated)
                                        notifyAudioToBrowser(true)
                                    }
                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    return@CarBeamCockpit
                                }
                            }
                            quality = updated
                            QualityPrefs.save(this, updated)
                            if (orientationChanged) {
                                if (ServerStateHolder.state.value.isPeerConnected) {
                                    notifyOrientationMode(updated.orientationMode)
                                } else {
                                    OrientationLockManager.applyMode(this, OrientationMode.AUTO)
                                }
                            }
                            if (audioChanged) {
                                notifyAudioToBrowser(updated.audioToBrowser)
                            }
                            if (audioQualityChanged) {
                                notifyAudioQuality(updated.audioQuality)
                            }
                            if (matchScreenChanged) {
                                notifyMatchBrowserScreen(updated.matchBrowserScreen)
                            }
                            if (densityChanged) {
                                notifyDisplayDensity(updated.displayDensityDpi)
                            }
                            if (dimScreenChanged) {
                                notifyDimPhoneScreen(updated.dimPhoneScreen)
                            }
                            if (perfChanged) {
                                notifyPerfConfig()
                            }
                        },
                        onLaunchApp = { pkg -> launchPackage(pkg) },
                        onToggleProjection = {
                            val running = ServerStateHolder.state.value.isRunning ||
                                ServerStateHolder.state.value.isStreaming
                            if (running) stopCarBeamService() else requestNotificationThenCapture()
                        },
                        onRequestPairingCode = { generatePairingCode() },
                        onRevokePaired = { revokePairedBrowsers() },
                        onOpenAccessibility = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenOverlayPermission = {
                            startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:$packageName")
                                )
                            )
                        }
                    )
                }
            }
        }

        if (!autoPromptAttempted && !ServerStateHolder.state.value.isStreaming) {
            autoPromptAttempted = true
            requestNotificationThenCapture()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTabIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        enableImmersiveMode()
        appsRefreshTick.intValue++
        ServerStateHolder.update {
            it.copy(
                isAccessibilityEnabled = CarBeamAccessibilityService.isEnabled(),
                hasOverlayPermission = OrientationLockManager.hasOverlayPermission(this),
                isForceLandscapeEnabled = OrientationLockManager.isLocked()
            )
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) enableImmersiveMode()
    }

    private fun enableImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val lp = window.attributes
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.attributes = lp
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun installImmersiveInsetsGuard() {
        window.decorView.post { enableImmersiveMode() }
        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { view, insets ->
            if (insets.isVisible(WindowInsetsCompat.Type.statusBars()) ||
                insets.isVisible(WindowInsetsCompat.Type.navigationBars())
            ) {
                view.post { enableImmersiveMode() }
            }
            ViewCompat.onApplyWindowInsets(view, insets)
        }
    }

    private fun handleTabIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_WAKE, false) == true) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                if (km.isKeyguardLocked) {
                    runCatching { km.requestDismissKeyguard(this, null) }
                }
            }
        }
        val tab = intent?.getIntExtra(EXTRA_TAB, -1) ?: -1
        if (tab == TAB_FAVORITES || tab == TAB_ALL || tab == TAB_SETTINGS) {
            activeTabState.intValue = tab
        }
    }

    private fun launchPackage(packageName: String) {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launchIntent)
    }

    private fun requestNotificationThenCapture() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        launchScreenCapturePrompt()
    }

    private fun launchScreenCapturePrompt() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        screenCaptureLauncher.launch(intent)
    }

    private fun notifyAudioToBrowser(enabled: Boolean) {
        ServerStateHolder.update { it.copy(audioToBrowser = enabled) }
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_AUDIO
            putExtra(CarBeamService.EXTRA_AUDIO_TO_BROWSER, enabled)
        }
        startService(intent)
    }

    private fun notifyAudioQuality(level: Int) {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_AUDIO_QUALITY
            putExtra(CarBeamService.EXTRA_AUDIO_QUALITY, level)
        }
        startService(intent)
    }

    private fun notifyMatchBrowserScreen(enabled: Boolean) {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_MATCH_SCREEN
            putExtra(CarBeamService.EXTRA_MATCH_SCREEN, enabled)
        }
        startService(intent)
    }

    private fun notifyOrientationMode(mode: OrientationMode) {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_ORIENTATION
            putExtra(CarBeamService.EXTRA_ORIENTATION_MODE, mode.prefValue)
        }
        startService(intent)
    }

    private fun notifyDimPhoneScreen(enabled: Boolean) {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_DIM_SCREEN
            putExtra(CarBeamService.EXTRA_DIM_SCREEN, enabled)
        }
        startService(intent)
    }

    private fun notifyDisplayDensity(dpi: Int) {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_DENSITY
            putExtra(CarBeamService.EXTRA_DENSITY_DPI, dpi)
        }
        startService(intent)
    }

    private fun notifyLanguage(tag: String) {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_LANGUAGE
            putExtra(CarBeamService.EXTRA_LANGUAGE_CODE, LanguagePrefs.toWebCode(tag))
        }
        startService(intent)
    }

    private fun notifyPerfConfig() {
        if (!ServerStateHolder.state.value.isStreaming) return
        val intent = Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_UPDATE_PERF_CONFIG
        }
        startService(intent)
    }

    private fun stopCarBeamService() {
        startService(Intent(this, CarBeamService::class.java).apply {
            action = CarBeamService.ACTION_STOP
        })
    }

    private fun loadAllLauncherApps(): List<CarAppShortcut> {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)

        val byPackage = LinkedHashMap<String, CarAppShortcut>()
        for (ri in activities) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == packageName || byPackage.containsKey(pkg)) continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            val icon = runCatching { drawableToImageBitmap(ri.loadIcon(pm)) }.getOrNull()
            byPackage[pkg] = CarAppShortcut(pkg, label, icon)
        }

        val savedOrder = AppOrderPrefs.loadOrder(this)
        val defaultPriority = listOf(
            "com.waze",
            "com.google.android.apps.maps",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.apple.android.music",
            "com.google.android.youtube",
            "com.google.android.dialer",
            "com.whatsapp",
            "org.telegram.messenger",
            "com.android.chrome"
        )

        val ordered = mutableListOf<CarAppShortcut>()
        val priorityList = if (savedOrder.isNotEmpty()) savedOrder else defaultPriority

        for (pkg in priorityList) {
            byPackage.remove(pkg)?.let { ordered.add(it) }
        }

        // Remaining apps sorted alphabetically
        val remaining = byPackage.values.sortedBy { it.label.lowercase(Locale.getDefault()) }
        ordered.addAll(remaining)
        return ordered
    }

    private fun drawableToImageBitmap(drawable: Drawable): ImageBitmap {
        val size = 112
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        return bmp.asImageBitmap()
    }

    companion object {
        const val EXTRA_TAB = "carbeam_tab"
        const val EXTRA_WAKE = "carbeam_wake"
        const val TAB_FAVORITES = 0
        const val TAB_APPS = 0
        const val TAB_ALL = 1
        const val TAB_SETTINGS = 2
    }
}

private object CockpitTheme {
    val Bg = Color(0xFF070A0F)
    val Rail = Color(0xFF0D121B)
    val Tile = Color(0xFF131926)
    val TileSelected = Color(0xFF1A2538)
    val Border = Color(0xFF1F293B)
    val BorderActive = Color(0xFF3B82F6)
    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val Accent = Color(0xFF3B82F6)
    val Green = Color(0xFF22C55E)
    val GreenSoft = Color(0xFF102A1C)
    val Amber = Color(0xFFF59E0B)
    val AmberSoft = Color(0xFF2B2110)
    val Red = Color(0xFFEF4444)
}

@Composable
private fun CarBeamCockpit(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    shortcuts: List<CarAppShortcut>,
    favorites: Set<String>,
    runningApps: Set<String>,
    onCloseApp: (String) -> Unit,
    onCloseAllApps: () -> Unit,
    appPairs: List<AppPairShortcut>,
    portalUrl: String,
    onUpdatePortalUrl: (String) -> Unit,
    updateInfo: ReleaseUpdateInfo?,
    upToDateNotice: Boolean,
    onCheckUpdates: () -> Unit,
    onOpenUpdateUrl: (String) -> Unit,
    languageTag: String,
    onLanguageChange: (String) -> Unit,
    loadingApps: Boolean,
    onToggleFavorite: (String) -> Unit,
    onAddAppPair: (AppPairShortcut) -> Unit,
    onRemoveAppPair: (AppPairShortcut) -> Unit,
    onLaunchAppPair: (AppPairShortcut) -> Unit,
    onMoveApp: (fromPkg: String, toPkg: String) -> Unit,
    onSaveAppOrder: () -> Unit,
    quality: StreamQualityConfig,
    onQualityChange: (StreamQualityConfig) -> Unit,
    onLaunchApp: (String) -> Unit,
    onToggleProjection: () -> Unit,
    onRequestPairingCode: () -> Unit,
    onRevokePaired: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlayPermission: () -> Unit
) {
    val state by ServerStateHolder.state.collectAsState()
    var timeText by remember { mutableStateOf("") }
    var dateText by remember { mutableStateOf("") }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var warmupTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(state.isPeerConnected) {
        if (state.isPeerConnected) {
            repeat(24) {
                warmupTick++
                delay(50L)
            }
        }
    }

    LaunchedEffect(Unit) {
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val dateFmt = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
        while (true) {
            val current = System.currentTimeMillis()
            nowMs = current
            val date = Date(current)
            timeText = timeFmt.format(date)
            dateText = dateFmt.format(date).replaceFirstChar { it.uppercase() }
            delay(1_000L)
        }
    }

    val liveDurationText = remember(state.isStreaming, state.streamStartedAtMs, nowMs) {
        val started = state.streamStartedAtMs
        if (!state.isStreaming || started == null) {
            null
        } else {
            val totalSec = ((nowMs - started) / 1000L).coerceAtLeast(0L)
            val hrs = totalSec / 3600
            val mins = (totalSec % 3600) / 60
            val secs = totalSec % 60
            if (hrs > 0) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
            else String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }

    val isWide = LocalConfiguration.current.screenWidthDp >= 600

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF0E1525), CockpitTheme.Bg)
                )
            )
    ) {
        // Full-width main stage (Favorites, All Apps, or Settings)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = if (isWide) 20.dp else 14.dp, vertical = 14.dp)
        ) {
            when (selectedTab) {
                MainActivity.TAB_FAVORITES -> {
                    val favList = remember(shortcuts.toList(), favorites) {
                        shortcuts.filter { it.packageName in favorites }
                    }
                    val appMap = remember(shortcuts.toList()) {
                        shortcuts.associateBy { it.packageName }
                    }
                    if (!loadingApps && favList.isEmpty() && appPairs.isEmpty()) {
                        EmptyFavoritesStage(onGoToAll = { onSelectTab(MainActivity.TAB_ALL) })
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (appPairs.isNotEmpty()) {
                                AppPairsStrip(
                                    pairs = appPairs,
                                    appMap = appMap,
                                    onLaunchPair = onLaunchAppPair
                                )
                            }
                            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                                AppsGridStage(
                                    shortcuts = favList,
                                    favorites = favorites,
                                    showFavoriteStar = false,
                                    loadingApps = loadingApps,
                                    onLaunchApp = onLaunchApp,
                                    onToggleFavorite = onToggleFavorite,
                                    onMoveApp = onMoveApp,
                                    onSaveAppOrder = onSaveAppOrder
                                )
                            }
                            if (runningApps.isNotEmpty()) {
                                RunningAppsBar(
                                    runningPackages = runningApps,
                                    appMap = appMap,
                                    onCloseApp = onCloseApp,
                                    onCloseAll = onCloseAllApps
                                )
                            }
                        }
                    }
                }
                MainActivity.TAB_ALL -> {
                    val appMap = remember(shortcuts.toList()) {
                        shortcuts.associateBy { it.packageName }
                    }
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            AppsGridStage(
                                shortcuts = shortcuts,
                                favorites = favorites,
                                showFavoriteStar = true,
                                loadingApps = loadingApps,
                                onLaunchApp = onLaunchApp,
                                onToggleFavorite = onToggleFavorite,
                                onMoveApp = onMoveApp,
                                onSaveAppOrder = onSaveAppOrder
                            )
                        }
                        if (runningApps.isNotEmpty()) {
                            RunningAppsBar(
                                runningPackages = runningApps,
                                appMap = appMap,
                                onCloseApp = onCloseApp,
                                onCloseAll = onCloseAllApps
                            )
                        }
                    }
                }
                else -> {
                    SettingsCockpitStage(
                        isWide = isWide,
                        state = state,
                        nowMs = nowMs,
                        shortcuts = shortcuts,
                        appPairs = appPairs,
                        portalUrl = portalUrl,
                        updateInfo = updateInfo,
                        upToDateNotice = upToDateNotice,
                        languageTag = languageTag,
                        quality = quality,
                        onQualityChange = onQualityChange,
                        onUpdatePortalUrl = onUpdatePortalUrl,
                        onCheckUpdates = onCheckUpdates,
                        onOpenUpdateUrl = onOpenUpdateUrl,
                        onLanguageChange = onLanguageChange,
                        onAddAppPair = onAddAppPair,
                        onRemoveAppPair = onRemoveAppPair,
                        onToggleProjection = onToggleProjection,
                        onRequestPairingCode = onRequestPairingCode,
                        onRevokePaired = onRevokePaired,
                        onOpenAccessibility = onOpenAccessibility,
                        onOpenOverlayPermission = onOpenOverlayPermission
                    )
                }
            }
        }

        // Show compact in-app footer ONLY when no browser is connected (avoids duplicating the web dock)
        if (!state.isPeerConnected) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(CockpitTheme.Border)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CockpitTheme.Rail)
                    .padding(
                        start = if (isWide) 20.dp else 14.dp,
                        end = if (isWide) 20.dp else 14.dp,
                        top = 8.dp,
                        bottom = 14.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactTabPill(
                    label = stringResource(R.string.tab_favorites),
                    selected = selectedTab == MainActivity.TAB_FAVORITES,
                    onClick = { onSelectTab(MainActivity.TAB_FAVORITES) }
                )
                CompactTabPill(
                    label = stringResource(R.string.tab_apps),
                    selected = selectedTab == MainActivity.TAB_ALL,
                    onClick = { onSelectTab(MainActivity.TAB_ALL) }
                )
                CompactTabPill(
                    label = stringResource(R.string.tab_settings),
                    selected = selectedTab == MainActivity.TAB_SETTINGS,
                    onClick = { onSelectTab(MainActivity.TAB_SETTINGS) }
                )
                Spacer(Modifier.weight(1f))
                LiveBadge(isStreaming = state.isStreaming, liveDurationText = liveDurationText)
            }
        }
        // Invisible 1dp pulse for 1.2s after peer connects so VirtualDisplay emits frames for WebRTC ramp-up
        if (warmupTick > 0) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .background(Color.White.copy(alpha = if (warmupTick % 2 == 0) 0.01f else 0.02f))
            )
        }
    }
}

@Composable
private fun LiveBadge(isStreaming: Boolean, liveDurationText: String?) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (isStreaming) CockpitTheme.GreenSoft else CockpitTheme.Tile)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isStreaming) CockpitTheme.Green else CockpitTheme.TextSecondary)
        )
        Text(
            text = if (liveDurationText != null) "LIVE  $liveDurationText" else stringResource(R.string.status_standby),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = if (isStreaming) CockpitTheme.Green else CockpitTheme.TextSecondary
        )
    }
}

@Composable
private fun CompactTabPill(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) CockpitTheme.TileSelected else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) CockpitTheme.BorderActive else CockpitTheme.Border)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) CockpitTheme.TextPrimary else CockpitTheme.TextSecondary
        )
    }
}

@Composable
private fun RailTabButton(
    label: String,
    icon: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) CockpitTheme.TileSelected else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) CockpitTheme.BorderActive else CockpitTheme.Border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = icon,
                fontSize = 18.sp,
                color = if (selected) CockpitTheme.Accent else CockpitTheme.TextSecondary
            )
            Text(
                text = label,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) CockpitTheme.TextPrimary else CockpitTheme.TextSecondary
            )
        }
    }
}

@Composable
private fun EmptyFavoritesStage(onGoToAll: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = CockpitTheme.Tile,
            border = BorderStroke(1.dp, CockpitTheme.Border)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("★", fontSize = 40.sp, color = CockpitTheme.Amber)
                Text(
                    text = stringResource(R.string.empty_favorites_title),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CockpitTheme.TextPrimary
                )
                Text(
                    text = stringResource(R.string.empty_favorites_desc),
                    fontSize = 14.sp,
                    color = CockpitTheme.TextSecondary,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onGoToAll),
                    shape = RoundedCornerShape(14.dp),
                    color = CockpitTheme.Accent
                ) {
                    Text(
                        text = stringResource(R.string.empty_favorites_btn),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun AppsGridStage(
    shortcuts: List<CarAppShortcut>,
    favorites: Set<String>,
    showFavoriteStar: Boolean,
    loadingApps: Boolean,
    onLaunchApp: (String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onMoveApp: (fromPkg: String, toPkg: String) -> Unit,
    onSaveAppOrder: () -> Unit
) {
    if (loadingApps && shortcuts.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.loading_apps), color = CockpitTheme.TextSecondary, fontSize = 15.sp)
        }
        return
    }

    val gridState = rememberLazyGridState()
    val latestShortcuts by rememberUpdatedState(shortcuts)
    val latestOnMoveApp by rememberUpdatedState(onMoveApp)
    val latestOnSaveAppOrder by rememberUpdatedState(onSaveAppOrder)

    var draggingPkg by remember { mutableStateOf<String?>(null) }
    var dragPointerPos by remember { mutableStateOf(Offset.Zero) }
    var dragGrabOffset by remember { mutableStateOf(Offset.Zero) }
    var lastSwapMs by remember { mutableLongStateOf(0L) }

    fun findTargetIndexForPointer(pointer: Offset, currentIdx: Int): Int? {
        val visible = gridState.layoutInfo.visibleItemsInfo
        if (visible.isEmpty()) return null

        val firstItem = visible.minByOrNull { it.index } ?: return null
        val lastItem = visible.maxByOrNull { it.index } ?: return null

        // Above first row -> snap to first slot
        if (pointer.y < firstItem.offset.y) {
            return if (firstItem.index != currentIdx) firstItem.index else null
        }

        // Below last row -> snap to end of list
        if (pointer.y > lastItem.offset.y + lastItem.size.height) {
            return if (lastItem.index != currentIdx) lastItem.index else null
        }

        // Empty space to the right of the last item on the last row -> snap to end of list
        if (pointer.y >= lastItem.offset.y && pointer.x > lastItem.offset.x + lastItem.size.width) {
            return if (lastItem.index != currentIdx) lastItem.index else null
        }

        // Otherwise pick the nearest visible tile center (seamlessly covers inter-row & inter-column gaps)
        val nearest = visible.minByOrNull { item ->
            val cx = item.offset.x + item.size.width / 2f
            val cy = item.offset.y + item.size.height / 2f
            val dx = pointer.x - cx
            val dy = pointer.y - cy
            dx * dx + dy * dy
        } ?: return null

        return if (nearest.index != currentIdx) nearest.index else null
    }

    fun checkAndSwapIfOverTarget() {
        val pkg = draggingPkg ?: return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastSwapMs < 75L) return

        val list = latestShortcuts
        val currentIdx = list.indexOfFirst { it.packageName == pkg }
        if (currentIdx < 0) return

        val targetIdx = findTargetIndexForPointer(dragPointerPos, currentIdx) ?: return
        val toPkg = list.getOrNull(targetIdx)?.packageName ?: return
        if (toPkg != pkg) {
            latestOnMoveApp(pkg, toPkg)
            lastSwapMs = now
        }
    }

    // Smooth 60 FPS continuous auto-scroll while holding a dragged tile near top/bottom edge
    LaunchedEffect(draggingPkg != null) {
        if (draggingPkg == null) return@LaunchedEffect
        val edgeZonePx = 160f
        val maxStepPx = 28f
        while (draggingPkg != null) {
            val viewportHeight = gridState.layoutInfo.viewportSize.height.toFloat()
            if (viewportHeight > 0f) {
                val y = dragPointerPos.y
                val scrollDelta = when {
                    y < edgeZonePx -> {
                        val intensity = ((edgeZonePx - y) / edgeZonePx).coerceIn(0.2f, 1f)
                        -maxStepPx * intensity
                    }
                    y > viewportHeight - edgeZonePx -> {
                        val intensity = ((y - (viewportHeight - edgeZonePx)) / edgeZonePx).coerceIn(0.2f, 1f)
                        maxStepPx * intensity
                    }
                    else -> 0f
                }

                if (scrollDelta != 0f) {
                    val consumed = gridState.scrollBy(scrollDelta)
                    if (consumed != 0f) {
                        checkAndSwapIfOverTarget()
                    }
                }
            }
            delay(16L)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 116.dp),
            contentPadding = PaddingValues(4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset ->
                            val hit = gridState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                startOffset.x >= item.offset.x &&
                                    startOffset.x <= item.offset.x + item.size.width &&
                                    startOffset.y >= item.offset.y &&
                                    startOffset.y <= item.offset.y + item.size.height
                            }
                            if (hit != null) {
                                val pkg = latestShortcuts.getOrNull(hit.index)?.packageName
                                if (pkg != null) {
                                    draggingPkg = pkg
                                    dragPointerPos = startOffset
                                    dragGrabOffset = Offset(
                                        x = startOffset.x - hit.offset.x,
                                        y = startOffset.y - hit.offset.y
                                    )
                                    lastSwapMs = 0L
                                }
                            }
                        },
                        onDragEnd = {
                            if (draggingPkg != null) {
                                draggingPkg = null
                                latestOnSaveAppOrder()
                            }
                        },
                        onDragCancel = {
                            draggingPkg = null
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (draggingPkg == null) return@detectDragGesturesAfterLongPress
                            dragPointerPos += dragAmount
                            checkAndSwapIfOverTarget()
                        }
                    )
                }
        ) {
            itemsIndexed(shortcuts, key = { _, app -> app.packageName }) { _, app ->
                val isDragging = draggingPkg == app.packageName
                val liveItem = if (isDragging) {
                    gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == app.packageName }
                } else null
                Surface(
                    modifier = Modifier
                        .then(if (!isDragging) Modifier.animateItem() else Modifier)
                        .zIndex(if (isDragging) 10f else 0f)
                        .graphicsLayer {
                            if (isDragging && liveItem != null) {
                                translationX = dragPointerPos.x - dragGrabOffset.x - liveItem.offset.x
                                translationY = dragPointerPos.y - dragGrabOffset.y - liveItem.offset.y
                                scaleX = 1.07f
                                scaleY = 1.07f
                                shadowElevation = 24f
                            }
                        }
                        .clip(RoundedCornerShape(18.dp))
                        .clickable(enabled = draggingPkg == null) { onLaunchApp(app.packageName) },
                    shape = RoundedCornerShape(18.dp),
                    color = if (isDragging) CockpitTheme.TileSelected else CockpitTheme.Tile,
                    border = BorderStroke(
                        width = if (isDragging) 2.dp else 1.dp,
                        color = if (isDragging) CockpitTheme.BorderActive else CockpitTheme.Border
                    )
                ) {
                    val isFav = app.packageName in favorites
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (app.icon != null) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = app.label,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = app.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = CockpitTheme.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center
                            )
                        }
                        if (showFavoriteStar) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(5.dp)
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isFav) CockpitTheme.AmberSoft else Color(0x66070A0F)
                                    )
                                    .clickable { onToggleFavorite(app.packageName) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (isFav) "★" else "☆",
                                    fontSize = 15.sp,
                                    color = if (isFav) CockpitTheme.Amber else CockpitTheme.TextSecondary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RunningAppsBar(
    runningPackages: Set<String>,
    appMap: Map<String, CarAppShortcut>,
    onCloseApp: (String) -> Unit,
    onCloseAll: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = CockpitTheme.Rail,
        border = BorderStroke(1.dp, CockpitTheme.Border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(CockpitTheme.Green)
                )
                Text(
                    text = stringResource(R.string.label_running_apps),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CockpitTheme.TextSecondary
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                runningPackages.forEach { pkg ->
                    val app = appMap[pkg]
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onCloseApp(pkg) },
                        shape = RoundedCornerShape(999.dp),
                        color = CockpitTheme.Tile,
                        border = BorderStroke(1.dp, CockpitTheme.Border)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 7.dp, end = 9.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (app?.icon != null) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = app.label,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(5.dp))
                                )
                            }
                            Text(
                                text = app?.label ?: pkg,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = CockpitTheme.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "✕",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = CockpitTheme.Red
                            )
                        }
                    }
                }
            }

            if (runningPackages.size >= 2) {
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onCloseAll),
                    shape = RoundedCornerShape(999.dp),
                    color = Color(0x33EF4444),
                    border = BorderStroke(1.dp, CockpitTheme.Red.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = stringResource(R.string.btn_close_all),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFFCA5A5)
                    )
                }
            }
        }
    }
}

@Composable
private fun AppPairsStrip(
    pairs: List<AppPairShortcut>,
    appMap: Map<String, CarAppShortcut>,
    onLaunchPair: (AppPairShortcut) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        pairs.forEach { pair ->
            val left = appMap[pair.leftPackage]
            val right = appMap[pair.rightPackage]
            val label = "${left?.label ?: pair.leftPackage} + ${right?.label ?: pair.rightPackage}"
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onLaunchPair(pair) },
                shape = RoundedCornerShape(16.dp),
                color = CockpitTheme.TileSelected,
                border = BorderStroke(1.dp, CockpitTheme.BorderActive.copy(alpha = 0.65f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (left?.icon != null) {
                        Image(
                            bitmap = left.icon,
                            contentDescription = left.label,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Text("+", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = CockpitTheme.Accent)
                    if (right?.icon != null) {
                        Image(
                            bitmap = right.icon,
                            contentDescription = right.label,
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CockpitTheme.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsCockpitStage(
    isWide: Boolean,
    state: ServerUiState,
    nowMs: Long,
    shortcuts: List<CarAppShortcut>,
    appPairs: List<AppPairShortcut>,
    portalUrl: String,
    updateInfo: ReleaseUpdateInfo?,
    upToDateNotice: Boolean,
    languageTag: String,
    quality: StreamQualityConfig,
    onQualityChange: (StreamQualityConfig) -> Unit,
    onUpdatePortalUrl: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenUpdateUrl: (String) -> Unit,
    onLanguageChange: (String) -> Unit,
    onAddAppPair: (AppPairShortcut) -> Unit,
    onRemoveAppPair: (AppPairShortcut) -> Unit,
    onToggleProjection: () -> Unit,
    onRequestPairingCode: () -> Unit,
    onRevokePaired: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onOpenOverlayPermission: () -> Unit
) {
    val pairRemainingSec = ((state.pairingExpiresAtMs - nowMs) / 1000L).coerceAtLeast(0L)
    val activePairCode = state.pairingCode?.takeIf { pairRemainingSec > 0L }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        LanguageSelectorCard(
            selectedTag = languageTag,
            onSelectLanguage = onLanguageChange
        )

        if (updateInfo != null) {
            UpdateAvailableBanner(
                info = updateInfo,
                onDownload = { onOpenUpdateUrl(updateInfo.downloadUrl) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            val active = state.isRunning || state.isStreaming
            CockpitControlTile(
                modifier = Modifier.weight(1f),
                title = stringResource(if (active) R.string.tile_projection_active else R.string.tile_projection),
                subtitle = when {
                    state.isPeerConnected -> state.connectedClientInfo
                        ?: stringResource(R.string.tile_projection_connected, state.streamWidth, state.streamHeight)
                    state.isStreaming -> stringResource(R.string.tile_projection_waiting)
                    else -> stringResource(R.string.tile_projection_tap_start)
                },
                accent = if (active) CockpitTheme.Green else CockpitTheme.Accent,
                surfaceColor = if (active) CockpitTheme.GreenSoft else CockpitTheme.Tile,
                onClick = onToggleProjection
            )
            CockpitControlTile(
                modifier = Modifier.weight(1f),
                title = stringResource(R.string.tile_pair_browser),
                subtitle = if (activePairCode != null) "$activePairCode · ${pairRemainingSec}s" else stringResource(R.string.tile_pair_generate),
                accent = if (activePairCode != null) CockpitTheme.Green else CockpitTheme.Accent,
                surfaceColor = if (activePairCode != null) CockpitTheme.GreenSoft else CockpitTheme.Tile,
                onClick = onRequestPairingCode
            )
            CockpitControlTile(
                modifier = Modifier.weight(1f),
                title = stringResource(R.string.tile_touch_control),
                subtitle = stringResource(if (state.isAccessibilityEnabled) R.string.tile_active else R.string.tile_enable),
                accent = if (state.isAccessibilityEnabled) CockpitTheme.Green else CockpitTheme.Amber,
                surfaceColor = if (state.isAccessibilityEnabled) CockpitTheme.GreenSoft else CockpitTheme.AmberSoft,
                onClick = onOpenAccessibility
            )
            if (!state.hasOverlayPermission) {
                CockpitControlTile(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.tile_landscape),
                    subtitle = stringResource(R.string.tile_allow),
                    accent = CockpitTheme.Amber,
                    surfaceColor = CockpitTheme.AmberSoft,
                    onClick = onOpenOverlayPermission
                )
            }
        }

        if (isWide) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                QualityAndOrientationCard(
                    modifier = Modifier.weight(1.25f),
                    quality = quality,
                    isRooted = state.isRooted,
                    onQualityChange = onQualityChange
                )
                PairingCard(
                    modifier = Modifier.weight(1f),
                    state = state,
                    portalUrl = portalUrl,
                    upToDateNotice = upToDateNotice,
                    activePairCode = activePairCode,
                    pairRemainingSec = pairRemainingSec,
                    onUpdatePortalUrl = onUpdatePortalUrl,
                    onCheckUpdates = onCheckUpdates,
                    onRequestPairingCode = onRequestPairingCode,
                    onRevokePaired = onRevokePaired
                )
            }
        } else {
            QualityAndOrientationCard(
                modifier = Modifier.fillMaxWidth(),
                quality = quality,
                isRooted = state.isRooted,
                onQualityChange = onQualityChange
            )
            PairingCard(
                modifier = Modifier.fillMaxWidth(),
                state = state,
                portalUrl = portalUrl,
                upToDateNotice = upToDateNotice,
                activePairCode = activePairCode,
                pairRemainingSec = pairRemainingSec,
                onUpdatePortalUrl = onUpdatePortalUrl,
                onCheckUpdates = onCheckUpdates,
                onRequestPairingCode = onRequestPairingCode,
                onRevokePaired = onRevokePaired
            )
        }

        AppPairsSettingsCard(
            isRooted = state.isRooted,
            shortcuts = shortcuts,
            appPairs = appPairs,
            onAddAppPair = onAddAppPair,
            onRemoveAppPair = onRemoveAppPair
        )
    }
}

@Composable
private fun UpdateAvailableBanner(
    info: ReleaseUpdateInfo,
    onDownload: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = CockpitTheme.GreenSoft,
        border = BorderStroke(1.dp, CockpitTheme.Green.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.update_available, info.latestVersion),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CockpitTheme.Green
                )
                Text(
                    text = stringResource(R.string.label_version, BuildConfig.VERSION_NAME),
                    fontSize = 12.sp,
                    color = CockpitTheme.TextSecondary
                )
            }
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onDownload),
                shape = RoundedCornerShape(10.dp),
                color = CockpitTheme.Green
            ) {
                Text(
                    text = "⬇ ${stringResource(R.string.btn_download)}",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF04130A)
                )
            }
        }
    }
}

@Composable
private fun LanguageSelectorCard(
    selectedTag: String,
    onSelectLanguage: (String) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = CockpitTheme.Tile,
        border = BorderStroke(1.dp, CockpitTheme.Border)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "🌐  ${stringResource(R.string.opt_language)}",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = CockpitTheme.TextPrimary
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                LanguagePrefs.OPTIONS.forEach { option ->
                    val isSelected = option.tag == selectedTag
                    val displayLabel = if (option.tag.isEmpty()) stringResource(R.string.opt_auto) else option.nativeLabel
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectLanguage(option.tag) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) CockpitTheme.Accent else CockpitTheme.Rail,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) CockpitTheme.Accent else CockpitTheme.Border
                        )
                    ) {
                        Text(
                            text = displayLabel,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) Color.White else CockpitTheme.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppPairsSettingsCard(
    isRooted: Boolean,
    shortcuts: List<CarAppShortcut>,
    appPairs: List<AppPairShortcut>,
    onAddAppPair: (AppPairShortcut) -> Unit,
    onRemoveAppPair: (AppPairShortcut) -> Unit
) {
    val appMap = remember(shortcuts.toList()) { shortcuts.associateBy { it.packageName } }
    var leftPkg by remember { mutableStateOf<String?>(null) }
    var rightPkg by remember { mutableStateOf<String?>(null) }
    var pickingSide by remember { mutableStateOf<String?>(null) } // "left" | "right"

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = CockpitTheme.Tile,
        border = BorderStroke(1.dp, CockpitTheme.Border)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.card_split_pairs_title),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CockpitTheme.TextPrimary
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isRooted) CockpitTheme.GreenSoft else CockpitTheme.AmberSoft)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = stringResource(if (isRooted) R.string.badge_root_active else R.string.badge_root_only),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isRooted) CockpitTheme.Green else CockpitTheme.Amber
                    )
                }
            }

            Text(
                text = stringResource(R.string.card_split_pairs_desc),
                fontSize = 12.sp,
                color = CockpitTheme.TextSecondary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = isRooted) { pickingSide = "left" },
                    shape = RoundedCornerShape(12.dp),
                    color = CockpitTheme.Rail,
                    border = BorderStroke(1.dp, CockpitTheme.Border)
                ) {
                    Text(
                        text = leftPkg?.let { appMap[it]?.label ?: it } ?: stringResource(R.string.pair_pick_left),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                        fontSize = 13.sp,
                        color = if (leftPkg != null) CockpitTheme.TextPrimary else CockpitTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = isRooted) { pickingSide = "right" },
                    shape = RoundedCornerShape(12.dp),
                    color = CockpitTheme.Rail,
                    border = BorderStroke(1.dp, CockpitTheme.Border)
                ) {
                    Text(
                        text = rightPkg?.let { appMap[it]?.label ?: it } ?: stringResource(R.string.pair_pick_right),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
                        fontSize = 13.sp,
                        color = if (rightPkg != null) CockpitTheme.TextPrimary else CockpitTheme.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                val canAdd = isRooted && leftPkg != null && rightPkg != null && leftPkg != rightPkg
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = canAdd) {
                            onAddAppPair(AppPairShortcut(leftPkg!!, rightPkg!!))
                            leftPkg = null
                            rightPkg = null
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = if (canAdd) CockpitTheme.Accent else CockpitTheme.Rail
                ) {
                    Text(
                        text = stringResource(R.string.btn_add),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canAdd) Color.White else CockpitTheme.TextSecondary.copy(alpha = 0.45f)
                    )
                }
            }

            if (appPairs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    appPairs.forEach { pair ->
                        val left = appMap[pair.leftPackage]
                        val right = appMap[pair.rightPackage]
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(CockpitTheme.Rail)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (left?.icon != null) {
                                Image(left.icon, left.label, Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)))
                            }
                            Text("+", color = CockpitTheme.Accent, fontWeight = FontWeight.Bold)
                            if (right?.icon != null) {
                                Image(right.icon, right.label, Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)))
                            }
                            Text(
                                text = "${left?.label ?: pair.leftPackage} + ${right?.label ?: pair.rightPackage}",
                                modifier = Modifier.weight(1f),
                                fontSize = 13.sp,
                                color = CockpitTheme.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "✕",
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onRemoveAppPair(pair) }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                fontSize = 14.sp,
                                color = CockpitTheme.Red
                            )
                        }
                    }
                }
            }
        }
    }

    if (pickingSide != null) {
        AlertDialog(
            onDismissRequest = { pickingSide = null },
            containerColor = CockpitTheme.Tile,
            title = {
                Text(
                    text = stringResource(if (pickingSide == "left") R.string.dialog_pick_left_title else R.string.dialog_pick_right_title),
                    color = CockpitTheme.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier.height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(shortcuts, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CockpitTheme.Rail)
                                .clickable {
                                    if (pickingSide == "left") leftPkg = app.packageName else rightPkg = app.packageName
                                    pickingSide = null
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (app.icon != null) {
                                Image(app.icon, app.label, Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)))
                            }
                            Text(app.label, color = CockpitTheme.TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickingSide = null }) {
                    Text(stringResource(R.string.btn_close), color = CockpitTheme.Accent)
                }
            }
        )
    }
}

@Composable
private fun QualityAndOrientationCard(
    modifier: Modifier,
    quality: StreamQualityConfig,
    isRooted: Boolean,
    onQualityChange: (StreamQualityConfig) -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = CockpitTheme.Tile,
        border = BorderStroke(1.dp, CockpitTheme.Border)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.card_quality_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = CockpitTheme.TextPrimary
            )
            SegmentedOption(
                label = stringResource(R.string.opt_orientation),
                options = listOf(
                    OrientationMode.AUTO to stringResource(R.string.opt_auto),
                    OrientationMode.LANDSCAPE to stringResource(R.string.opt_landscape),
                    OrientationMode.PORTRAIT to stringResource(R.string.opt_portrait)
                ),
                selected = quality.orientationMode,
                onSelect = { onQualityChange(quality.copy(orientationMode = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_resolution),
                options = listOf(960 to stringResource(R.string.opt_compact), 1280 to "720p", 1920 to "1080p"),
                selected = quality.maxLongEdge,
                onSelect = { onQualityChange(quality.copy(maxLongEdge = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_fps),
                options = listOf(20 to "20 FPS", 30 to "30 FPS", 60 to "60 FPS"),
                selected = quality.fps,
                onSelect = { onQualityChange(quality.copy(fps = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_bitrate),
                options = listOf(1.5f to "1.5 Mbps", 2.5f to "2.5 Mbps", 4.0f to "4 Mbps", 6.0f to "6 Mbps"),
                selected = quality.bitRateMbps,
                onSelect = { onQualityChange(quality.copy(bitRateMbps = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_video_latency),
                helper = stringResource(R.string.helper_video_latency),
                options = listOf(false to stringResource(R.string.opt_standard), true to stringResource(R.string.opt_ultra_low)),
                selected = quality.lowLatencyVideo,
                onSelect = { onQualityChange(quality.copy(lowLatencyVideo = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_touch_drag),
                helper = stringResource(R.string.helper_touch_drag),
                options = listOf(false to stringResource(R.string.opt_classic), true to stringResource(R.string.opt_realtime)),
                selected = quality.realtimeDrag,
                onSelect = { onQualityChange(quality.copy(realtimeDrag = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_audio_output),
                badge = stringResource(if (isRooted) R.string.badge_root_full_audio else R.string.badge_non_root_partial),
                badgeActive = isRooted,
                helper = stringResource(if (isRooted) R.string.helper_audio_root else R.string.helper_audio_non_root),
                options = listOf(false to stringResource(R.string.opt_phone), true to stringResource(R.string.opt_browser)),
                selected = quality.audioToBrowser,
                onSelect = { onQualityChange(quality.copy(audioToBrowser = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_audio_quality),
                options = listOf(
                    1 to stringResource(R.string.opt_audio_low),
                    2 to stringResource(R.string.opt_audio_medium),
                    3 to stringResource(R.string.opt_audio_max)
                ),
                selected = quality.audioQuality,
                onSelect = { onQualityChange(quality.copy(audioQuality = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_audio_buffer),
                helper = stringResource(R.string.helper_audio_buffer),
                options = listOf(false to stringResource(R.string.opt_audio_stable), true to stringResource(R.string.opt_audio_adaptive)),
                selected = quality.adaptiveAudioBuffer,
                onSelect = { onQualityChange(quality.copy(adaptiveAudioBuffer = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_screen),
                badge = stringResource(if (isRooted) R.string.badge_root_active else R.string.badge_root_only),
                badgeActive = isRooted,
                helper = if (!isRooted) stringResource(R.string.helper_screen_non_root) else null,
                options = listOf(false to stringResource(R.string.opt_native), true to stringResource(R.string.opt_fit_browser)),
                selected = if (isRooted) quality.matchBrowserScreen else false,
                disabledValues = if (isRooted) emptySet() else setOf(true),
                onSelect = { onQualityChange(quality.copy(matchBrowserScreen = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_dpi_scale),
                badge = stringResource(if (isRooted) R.string.badge_root_active else R.string.badge_root_only),
                badgeActive = isRooted,
                helper = stringResource(R.string.helper_dpi),
                options = listOf(
                    0 to stringResource(R.string.opt_normal),
                    280 to stringResource(R.string.opt_medium),
                    230 to stringResource(R.string.opt_compact)
                ),
                selected = if (isRooted) quality.displayDensityDpi else 0,
                disabledValues = if (isRooted) emptySet() else setOf(280, 230),
                onSelect = { onQualityChange(quality.copy(displayDensityDpi = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_dim_screen),
                badge = stringResource(if (isRooted) R.string.badge_root_cool else R.string.badge_root_only),
                badgeActive = isRooted,
                helper = stringResource(if (isRooted) R.string.helper_dim_root else R.string.helper_dim_non_root),
                options = listOf(false to stringResource(R.string.opt_normal), true to stringResource(R.string.opt_dim)),
                selected = if (isRooted) quality.dimPhoneScreen else false,
                disabledValues = if (isRooted) emptySet() else setOf(true),
                onSelect = { onQualityChange(quality.copy(dimPhoneScreen = it)) }
            )
            SegmentedOption(
                label = stringResource(R.string.opt_auto_start_charge),
                helper = stringResource(R.string.helper_auto_start_charge),
                options = listOf(false to stringResource(R.string.opt_off), true to stringResource(R.string.opt_on)),
                selected = quality.autoStartOnCharge,
                onSelect = { onQualityChange(quality.copy(autoStartOnCharge = it)) }
            )
        }
    }
}

@Composable
private fun PairingCard(
    modifier: Modifier,
    state: ServerUiState,
    portalUrl: String,
    upToDateNotice: Boolean,
    activePairCode: String?,
    pairRemainingSec: Long,
    onUpdatePortalUrl: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onRequestPairingCode: () -> Unit,
    onRevokePaired: () -> Unit
) {
    var editingUrl by remember { mutableStateOf(false) }
    var draftUrl by remember(portalUrl) { mutableStateOf(portalUrl) }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = CockpitTheme.Tile,
        border = BorderStroke(1.dp, CockpitTheme.Border)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.card_webrtc_title),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = CockpitTheme.TextPrimary
            )
            AddressPill(
                label = stringResource(R.string.label_portal_url),
                url = portalUrl,
                highlight = state.isPeerConnected,
                onClick = {
                    draftUrl = portalUrl
                    editingUrl = true
                }
            )

            if (activePairCode != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(CockpitTheme.GreenSoft)
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.label_temp_code_expires, pairRemainingSec),
                        fontSize = 11.sp,
                        color = CockpitTheme.Green
                    )
                    Text(
                        text = activePairCode.chunked(3).joinToString(" "),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                        color = CockpitTheme.TextPrimary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CockpitTheme.Accent)
                        .clickable(onClick = onRequestPairingCode)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.btn_new_code),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CockpitTheme.Rail)
                        .clickable(onClick = onRevokePaired)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.btn_unlink),
                        fontSize = 13.sp,
                        color = CockpitTheme.TextSecondary
                    )
                }
            }

            state.lastError?.let { err ->
                Text(
                    text = err,
                    fontSize = 12.sp,
                    color = CockpitTheme.Red
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (upToDateNotice) {
                        stringResource(R.string.status_up_to_date, BuildConfig.VERSION_NAME)
                    } else {
                        stringResource(R.string.label_version, BuildConfig.VERSION_NAME)
                    },
                    fontSize = 11.5.sp,
                    color = if (upToDateNotice) CockpitTheme.Green else CockpitTheme.TextSecondary
                )
                Text(
                    text = stringResource(R.string.btn_check_updates),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCheckUpdates)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CockpitTheme.Accent
                )
            }
        }
    }

    if (editingUrl) {
        AlertDialog(
            onDismissRequest = { editingUrl = false },
            containerColor = CockpitTheme.Tile,
            title = {
                Text(
                    text = stringResource(R.string.dialog_portal_url_title),
                    color = CockpitTheme.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.dialog_portal_url_desc),
                        fontSize = 12.sp,
                        color = CockpitTheme.TextSecondary
                    )
                    OutlinedTextField(
                        value = draftUrl,
                        onValueChange = { draftUrl = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdatePortalUrl(draftUrl)
                        editingUrl = false
                    }
                ) {
                    Text(stringResource(R.string.btn_save), color = CockpitTheme.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingUrl = false }) {
                    Text(stringResource(R.string.btn_cancel), color = CockpitTheme.TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun CockpitControlTile(
    modifier: Modifier,
    title: String,
    subtitle: String,
    accent: Color,
    surfaceColor: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = surfaceColor,
        border = BorderStroke(1.dp, CockpitTheme.Border)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CockpitTheme.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun <T> SegmentedOption(
    label: String,
    options: List<Pair<T, String>>,
    selected: T,
    badge: String? = null,
    badgeActive: Boolean = false,
    helper: String? = null,
    disabledValues: Set<T> = emptySet(),
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, fontSize = 12.sp, color = CockpitTheme.TextSecondary)
            if (badge != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (badgeActive) CockpitTheme.GreenSoft else CockpitTheme.AmberSoft)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = badge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (badgeActive) CockpitTheme.Green else CockpitTheme.Amber
                    )
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CockpitTheme.Rail)
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEach { (value, text) ->
                val isSelected = value == selected
                val isDisabled = value in disabledValues
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (isSelected) CockpitTheme.Accent else Color.Transparent)
                        .clickable(enabled = !isDisabled) { onSelect(value) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = text,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = when {
                            isSelected -> Color.White
                            isDisabled -> CockpitTheme.TextSecondary.copy(alpha = 0.35f)
                            else -> CockpitTheme.TextSecondary
                        }
                    )
                }
            }
        }
        if (helper != null) {
            Text(
                text = helper,
                fontSize = 11.sp,
                color = CockpitTheme.TextSecondary.copy(alpha = 0.8f)
            )
        }
    }
}

@Composable
private fun AddressPill(
    label: String,
    url: String,
    highlight: Boolean,
    onClick: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CockpitTheme.Rail)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, fontSize = 11.sp, color = CockpitTheme.TextSecondary)
            if (onClick != null) {
                Text(text = stringResource(R.string.btn_edit), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CockpitTheme.Accent)
            }
        }
        Text(
            text = url,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (highlight) CockpitTheme.Green else CockpitTheme.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
