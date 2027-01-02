package dev.carbeam.app

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Local-only P2P WebRTC screen streamer.
 * Uses iceServers = emptyList() (strictly local LAN/Hotspot host candidates, zero STUN/TURN)
 * so video and touch DataChannel stay 100% local between phone and car browser.
 */
class WebRtcStreamer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onControlMessage: (String) -> Unit,
    private val onDimensionsChanged: (width: Int, height: Int) -> Unit,
    private val onPeerStateChanged: (connected: Boolean) -> Unit,
    private val onStopped: (reason: String?) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var screenCapturer: CarBeamScreenCapturer? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var peerConnection: PeerConnection? = null
    private var dataChannel: DataChannel? = null
    private var audioChannel: DataChannel? = null
    private var audioCapturer: CarBeamAudioCapturer? = null
    @Volatile
    private var audioToBrowserEnabled = false
    @Volatile
    private var audioQualityLevel = 3
    private var pollJob: Job? = null
    private var displayListener: DisplayManager.DisplayListener? = null

    private var maxLongEdge = 1280
    private var fps = 30
    private var bitRateBps = 3_500_000

    @Volatile
    var width: Int = 0
        private set

    @Volatile
    var height: Int = 0
        private set

    fun start(mediaProjectionData: Intent, quality: StreamQualityConfig) {
        if (!running.compareAndSet(false, true)) return
        maxLongEdge = quality.maxLongEdge
        fps = quality.fps
        bitRateBps = quality.bitRateBps
        audioToBrowserEnabled = quality.audioToBrowser
        audioQualityLevel = quality.audioQuality

        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context.applicationContext)
                .setEnableInternalTracer(false)
                .createInitializationOptions()
        )

        val egl = EglBase.create()
        eglBase = egl

        val encoderFactory = DefaultVideoEncoderFactory(egl.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(egl.eglBaseContext)
        val options = PeerConnectionFactory.Options().apply {
            // Disable AndroidNetworkMonitor so libwebrtc enumerates Hotspot interfaces (ap_br_wlan2 / ap0)
            disableNetworkMonitor = true
            networkIgnoreMask = 0
        }
        val pcf = PeerConnectionFactory.builder()
            .setOptions(options)
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
        factory = pcf

        val capturer = CarBeamScreenCapturer(
            mediaProjectionData,
            object : MediaProjection.Callback() {
                override fun onStop() {
                    stop("Proyección detenida por el sistema")
                }
            }
        )
        screenCapturer = capturer

        val sth = SurfaceTextureHelper.create("CarBeamWebRtcCapture", egl.eglBaseContext)
        surfaceTextureHelper = sth

        val source = pcf.createVideoSource(false)
        videoSource = source
        capturer.initialize(sth, context.applicationContext, source.capturerObserver)

        val (w, h) = computeDimensions(maxLongEdge)
        width = w
        height = h
        capturer.startCapture(w, h, fps)
        onDimensionsChanged(w, h)

        videoTrack = pcf.createVideoTrack("CARBEAM_VIDEO", source).apply {
            setEnabled(true)
        }

        registerOrientationWatcher()
        if (audioToBrowserEnabled) {
            startAudioCapturerIfPossible()
        }
        startSignalingPoller()
    }

    private fun registerOrientationWatcher() {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {}
            override fun onDisplayRemoved(displayId: Int) {}
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == Display.DEFAULT_DISPLAY && running.get()) {
                    val (newW, newH) = computeDimensions(maxLongEdge)
                    if (newW != width || newH != height) {
                        width = newW
                        height = newH
                        runCatching { screenCapturer?.changeCaptureFormat(newW, newH, fps) }
                        onDimensionsChanged(newW, newH)
                    }
                }
            }
        }
        displayListener = listener
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun startSignalingPoller() {
        pollJob = scope.launch(Dispatchers.IO) {
            while (isActive && running.get()) {
                runCatching {
                    val deviceId = PairingPrefs.getOrCreateDeviceSecret(context)
                    val resp = postSignal(
                        JSONObject().apply {
                            put("action", "poll_offer")
                            put("deviceId", deviceId)
                        }
                    )
                    if (resp?.optBoolean("hasOffer", false) == true) {
                        val sessionId = resp.optString("sessionId")
                        val offerSdp = resp.optString("sdp")
                        val lanOnly = resp.optBoolean("lanOnly", false)
                        if (sessionId.isNotBlank() && offerSdp.isNotBlank()) {
                            handleIncomingOffer(deviceId, sessionId, offerSdp, lanOnly)
                        }
                    }
                }.onFailure { err ->
                    Log.w("CarBeamWebRtc", "Poll error: ${err.message}")
                }
                delay(1500L)
            }
        }
    }

    private fun handleIncomingOffer(deviceId: String, sessionId: String, offerSdp: String, lanOnly: Boolean) {
        val pcf = factory ?: return
        val track = videoTrack ?: return

        closePeerOnly()
        // Re-ensure non-RFC1918 LAN aliases exist on Hotspot interface in case Hotspot restarted after projection began
        RootLanHelper.applyIfRooted()

        val iceGatheringDone = CountDownLatch(1)
        val iceServers = if (lanOnly) emptyList() else fetchIceServers(deviceId)

        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }

        var pcRef: PeerConnection? = null
        val pc = pcf.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                if (peerConnection !== pcRef) return
                val connected = state == PeerConnection.IceConnectionState.CONNECTED ||
                    state == PeerConnection.IceConnectionState.COMPLETED
                onPeerStateChanged(connected)
            }
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {
                if (state == PeerConnection.IceGatheringState.COMPLETE) {
                    iceGatheringDone.countDown()
                }
            }
            override fun onIceCandidate(candidate: IceCandidate?) {}
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dc: DataChannel?) {
                if (dc == null) return
                if (dc.label() == "audio") {
                    audioChannel = dc
                    if (audioToBrowserEnabled) {
                        startAudioCapturerIfPossible()
                    }
                    return
                }
                dataChannel = dc
                dc.registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previousAmount: Long) {}
                    override fun onStateChange() {
                        if (dataChannel !== dc) return
                        if (dc.state() == DataChannel.State.OPEN) {
                            sendControlJson(JSONObject().apply {
                                put("type", "audioState")
                                put("enabled", audioToBrowserEnabled)
                            })
                            sendLanguage(LanguagePrefs.toWebCode(LanguagePrefs.load(context)))
                            val perfCfg = QualityPrefs.load(context)
                            sendPerfConfig(perfCfg.lowLatencyVideo, perfCfg.adaptiveAudioBuffer)
                        } else if (dc.state() == DataChannel.State.CLOSED) {
                            onPeerStateChanged(false)
                        }
                    }
                    override fun onMessage(buffer: DataChannel.Buffer) {
                        val bytes = ByteArray(buffer.data.remaining())
                        buffer.data.get(bytes)
                        val text = String(bytes, StandardCharsets.UTF_8)
                        onControlMessage(text)
                    }
                })
            }
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
            override fun onTrack(transceiver: RtpTransceiver?) {}
        }) ?: return

        pcRef = pc
        peerConnection = pc

        // Unified Plan: setRemoteDescription FIRST so addTrack binds to the offer's recvonly video transceiver
        val setRemoteLatch = CountDownLatch(1)
        var remoteOk = false
        pc.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                remoteOk = true
                setRemoteLatch.countDown()
            }
            override fun onSetFailure(error: String?) {
                Log.w("CarBeamWebRtc", "setRemoteDescription failed: $error")
                setRemoteLatch.countDown()
            }
        }, SessionDescription(SessionDescription.Type.OFFER, offerSdp))

        setRemoteLatch.await(3, TimeUnit.SECONDS)
        if (!remoteOk) return

        val sender = pc.addTrack(track, listOf("carbeam-stream"))
        runCatching {
            val params = sender.parameters
            params.degradationPreference = if (!lanOnly && bitRateBps <= 1_500_000) {
                RtpParameters.DegradationPreference.BALANCED
            } else {
                RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            }
            params.encodings.forEach { enc ->
                enc.minBitrateBps = if (lanOnly) {
                    (bitRateBps * 0.80).toInt().coerceAtLeast(2_000_000)
                } else {
                    (bitRateBps * 0.20).toInt().coerceAtLeast(150_000)
                }
                enc.maxBitrateBps = bitRateBps.coerceAtLeast(500_000)
                enc.maxFramerate = fps
                enc.scaleResolutionDownBy = 1.0
            }
            sender.parameters = params
        }

        val answerLatch = CountDownLatch(1)
        var answerDesc: SessionDescription? = null
        pc.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription?) {
                answerDesc = sdp
                answerLatch.countDown()
            }
            override fun onCreateFailure(error: String?) {
                Log.w("CarBeamWebRtc", "createAnswer failed: $error")
                answerLatch.countDown()
            }
        }, MediaConstraints())

        answerLatch.await(3, TimeUnit.SECONDS)
        val createdAnswer = answerDesc ?: return
        val preferredAnswer = SessionDescription(
            createdAnswer.type,
            preferVideoCodecSdp(createdAnswer.description, "H264")
        )

        val setLocalLatch = CountDownLatch(1)
        pc.setLocalDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() { setLocalLatch.countDown() }
            override fun onSetFailure(error: String?) { setLocalLatch.countDown() }
        }, preferredAnswer)
        setLocalLatch.await(3, TimeUnit.SECONDS)

        // Wait for local (fast 800ms) or STUN/TURN (3000ms) ICE candidates
        iceGatheringDone.await(if (lanOnly) 800L else 3000L, TimeUnit.MILLISECONDS)
        val rawSdp = pc.localDescription?.description ?: preferredAnswer.description
        val maxKbps = (bitRateBps / 1000).coerceAtLeast(500)
        val minKbps = if (lanOnly) (maxKbps * 7 / 10).coerceAtLeast(1500) else (maxKbps / 5).coerceAtLeast(150)
        val finalSdp = injectVideoBitrateSdp(rawSdp, maxKbps, minKbps, if (lanOnly) maxKbps else (maxKbps * 3 / 4))

        val candidates = finalSdp.lines().filter { it.startsWith("a=candidate:") }
        Log.i("CarBeamWebRtc", "Sending answer (lanOnly=$lanOnly, ${candidates.size} ICE candidates, bitrate=${minKbps}-${maxKbps}kbps): $candidates")

        postSignal(
            JSONObject().apply {
                put("action", "answer")
                put("deviceId", deviceId)
                put("sessionId", sessionId)
                put("sdp", finalSdp)
            }
        )
    }

    private fun fetchIceServers(deviceId: String): List<PeerConnection.IceServer> {
        val fallback = listOf(
            PeerConnection.IceServer.builder(
                listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302")
            ).createIceServer()
        )
        return runCatching {
            val resp = postSignal(
                JSONObject().apply {
                    put("action", "ice_config")
                    put("deviceId", deviceId)
                }
            )
            val arr = resp?.optJSONArray("iceServers") ?: return fallback
            val servers = mutableListOf<PeerConnection.IceServer>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val urlsList = mutableListOf<String>()
                val urlsArr = obj.optJSONArray("urls")
                if (urlsArr != null) {
                    for (j in 0 until urlsArr.length()) {
                        val u = urlsArr.optString(j)
                        if (u.isNotBlank()) urlsList.add(u)
                    }
                } else {
                    val single = obj.optString("urls")
                    if (single.isNotBlank()) urlsList.add(single)
                }
                if (urlsList.isEmpty()) continue
                val builder = PeerConnection.IceServer.builder(urlsList)
                    .setTlsCertPolicy(PeerConnection.TlsCertPolicy.TLS_CERT_POLICY_INSECURE_NO_CHECK)
                val user = obj.optString("username")
                val cred = obj.optString("credential")
                if (user.isNotBlank()) builder.setUsername(user)
                if (cred.isNotBlank()) builder.setPassword(cred)
                servers.add(builder.createIceServer())
            }
            if (servers.isNotEmpty()) servers else fallback
        }.getOrElse { fallback }
    }

    fun sendControlJson(obj: JSONObject) {
        val ch = dataChannel ?: return
        if (ch.state() != DataChannel.State.OPEN) return
        runCatching {
            val bytes = obj.toString().toByteArray(StandardCharsets.UTF_8)
            ch.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(bytes), false))
        }
    }

    fun sendLanguage(webLangCode: String) {
        sendControlJson(JSONObject().apply {
            put("type", "lang")
            put("lang", webLangCode)
        })
    }

    fun sendPerfConfig(lowLatencyVideo: Boolean, adaptiveAudioBuffer: Boolean) {
        sendControlJson(JSONObject().apply {
            put("type", "perfConfig")
            put("lowLatencyVideo", lowLatencyVideo)
            put("adaptiveAudioBuffer", adaptiveAudioBuffer)
        })
    }

    fun setAudioToBrowser(enabled: Boolean) {
        audioToBrowserEnabled = enabled
        sendControlJson(JSONObject().apply {
            put("type", "audioState")
            put("enabled", enabled)
        })
        if (!running.get()) return
        if (enabled) {
            startAudioCapturerIfPossible()
        } else {
            runCatching { audioCapturer?.stop() }
            audioCapturer = null
        }
    }

    fun setAudioQuality(level: Int) {
        audioQualityLevel = level.coerceIn(1, 3)
        audioCapturer?.setQualityLevel(audioQualityLevel)
    }

    private fun startAudioCapturerIfPossible() {
        if (audioCapturer != null) return
        val proj = screenCapturer?.activeMediaProjection ?: return
        audioCapturer = CarBeamAudioCapturer(context, proj, audioQualityLevel) { packet ->
            val ch = audioChannel ?: return@CarBeamAudioCapturer
            if (ch.state() == DataChannel.State.OPEN && ch.bufferedAmount() < 262_144L) {
                runCatching {
                    ch.send(DataChannel.Buffer(java.nio.ByteBuffer.wrap(packet), true))
                }
            }
        }.also { it.start() }
    }

    private fun closePeerOnly() {
        runCatching { audioCapturer?.stop() }
        audioCapturer = null
        runCatching { audioChannel?.close() }
        audioChannel = null
        runCatching { dataChannel?.close() }
        dataChannel = null
        runCatching { peerConnection?.close() }
        peerConnection = null
        onPeerStateChanged(false)
    }

    fun stop(reason: String? = null) {
        if (!running.compareAndSet(true, false)) return

        runCatching { audioCapturer?.stop() }
        audioCapturer = null

        pollJob?.cancel()
        pollJob = null

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        displayListener?.let { runCatching { dm.unregisterDisplayListener(it) } }
        displayListener = null

        closePeerOnly()

        runCatching { screenCapturer?.stopCapture() }
        runCatching { screenCapturer?.dispose() }
        screenCapturer = null

        runCatching { videoTrack?.dispose() }
        videoTrack = null

        runCatching { videoSource?.dispose() }
        videoSource = null

        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null

        runCatching { factory?.dispose() }
        factory = null

        runCatching { eglBase?.release() }
        eglBase = null

        onStopped(reason)
    }

    private fun computeDimensions(maxEdge: Int): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        val rawW = bounds.width().coerceAtLeast(320)
        val rawH = bounds.height().coerceAtLeast(320)
        val longEdge = max(rawW, rawH)
        val scale = if (longEdge > maxEdge) maxEdge.toFloat() / longEdge.toFloat() else 1f
        val w = ((rawW * scale) / 16f).roundToInt().coerceAtLeast(16) * 16
        val h = ((rawH * scale) / 16f).roundToInt().coerceAtLeast(16) * 16
        return w to h
    }

    companion object {
        internal fun preferVideoCodecSdp(sdp: String, codecName: String): String {
            val lines = sdp.split("\r\n").toMutableList()
            val videoIdx = lines.indexOfFirst { it.startsWith("m=video ") }
            if (videoIdx == -1) return sdp

            val rtpmapRegex = Regex("^a=rtpmap:(\\d+)\\s+$codecName/\\d+", RegexOption.IGNORE_CASE)
            val preferredPts = mutableListOf<String>()
            for (i in (videoIdx + 1) until lines.size) {
                if (lines[i].startsWith("m=")) break
                rtpmapRegex.find(lines[i])?.groupValues?.getOrNull(1)?.let { preferredPts.add(it) }
            }
            if (preferredPts.isEmpty()) return sdp

            val rtxPts = mutableListOf<String>()
            val fmtpRegex = Regex("^a=fmtp:(\\d+)\\s+apt=(\\d+)")
            for (i in (videoIdx + 1) until lines.size) {
                if (lines[i].startsWith("m=")) break
                val m = fmtpRegex.find(lines[i])
                if (m != null && preferredPts.contains(m.groupValues[2])) {
                    rtxPts.add(m.groupValues[1])
                }
            }

            val parts = lines[videoIdx].split(" ")
            if (parts.size <= 3) return sdp
            val header = parts.take(3)
            val existingPts = parts.drop(3)
            val prioritized = (preferredPts + rtxPts).filter { existingPts.contains(it) }.distinct()
            val remaining = existingPts.filterNot { prioritized.contains(it) }
            lines[videoIdx] = (header + prioritized + remaining).joinToString(" ")
            return lines.joinToString("\r\n")
        }

        internal fun injectVideoBitrateSdp(sdp: String, maxKbps: Int, minKbps: Int, startKbps: Int): String {
            val lines = sdp.split("\r\n").toMutableList()
            val videoIdx = lines.indexOfFirst { it.startsWith("m=video ") }
            if (videoIdx == -1) return sdp
            var insertAt = videoIdx + 1
            while (insertAt < lines.size && lines[insertAt].startsWith("c=")) {
                insertAt++
            }
            lines.add(insertAt, "b=AS:$maxKbps")

            val fmtpExtra = "x-google-min-bitrate=$minKbps;x-google-start-bitrate=$startKbps;x-google-max-bitrate=$maxKbps"
            for (i in (insertAt + 1) until lines.size) {
                if (lines[i].startsWith("m=")) break
                if (lines[i].startsWith("a=fmtp:") && !lines[i].contains("apt=") && !lines[i].contains("x-google-min-bitrate")) {
                    lines[i] = "${lines[i]};$fmtpExtra"
                }
            }
            return lines.joinToString("\r\n")
        }

        fun postSignal(payload: JSONObject): JSONObject? {
            val conn = (URL(PairingPrefs.SIGNAL_ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4000
                readTimeout = 4000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "CarBeam-Android/0.2")
            }
            return try {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use {
                    it.write(payload.toString())
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (body.isNotBlank()) JSONObject(body) else null
            } finally {
                conn.disconnect()
            }
        }
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
