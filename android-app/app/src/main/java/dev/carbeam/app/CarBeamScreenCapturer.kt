package dev.carbeam.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.ThreadUtils
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame

/**
 * Custom WebRTC VideoCapturer for Android 14+ MediaProjection that:
 * 1. Resizes the existing VirtualDisplay in place via [VirtualDisplay.resize] on orientation changes.
 * 2. Forces a periodic keepalive frame (every 250 ms when static) via [SurfaceTextureHelper.forceFrame]
 *    so WebRTC's congestion controller never decays and static screens stay razor-sharp.
 */
class CarBeamScreenCapturer(
    private val mediaProjectionData: Intent,
    private val mediaProjectionCallback: MediaProjection.Callback
) : VideoCapturer {

    private var appContext: Context? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var capturerObserver: CapturerObserver? = null
    private var mediaProjection: MediaProjection? = null
    val activeMediaProjection: MediaProjection?
        get() = mediaProjection
    private var virtualDisplay: VirtualDisplay? = null
    private var outputSurface: Surface? = null

    @Volatile
    private var width = 0

    @Volatile
    private var height = 0

    @Volatile
    private var isDisposed = false

    @Volatile
    private var isCapturing = false

    @Volatile
    private var lastFrameAtMs = 0L

    private val keepaliveRunnable = object : Runnable {
        override fun run() {
            if (!isCapturing || isDisposed) return
            val sth = surfaceTextureHelper ?: return
            val now = System.currentTimeMillis()
            if (now - lastFrameAtMs >= KEEPALIVE_INTERVAL_MS) {
                runCatching { sth.forceFrame() }
            }
            sth.handler.postDelayed(this, KEEPALIVE_INTERVAL_MS)
        }
    }

    override fun initialize(
        surfaceTextureHelper: SurfaceTextureHelper,
        applicationContext: Context,
        capturerObserver: CapturerObserver
    ) {
        this.surfaceTextureHelper = surfaceTextureHelper
        this.appContext = applicationContext
        this.capturerObserver = capturerObserver
    }

    override fun startCapture(width: Int, height: Int, framerate: Int) {
        checkNotDisposed()
        this.width = width
        this.height = height

        val ctx = appContext ?: return
        val sth = surfaceTextureHelper ?: return
        val mpm = ctx.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(Activity.RESULT_OK, mediaProjectionData) ?: return
        mediaProjection = projection
        projection.registerCallback(mediaProjectionCallback, Handler(Looper.getMainLooper()))

        sth.setTextureSize(width, height)
        val surface = Surface(sth.surfaceTexture)
        outputSurface = surface

        virtualDisplay = projection.createVirtualDisplay(
            "CarBeam_WebRTC",
            width,
            height,
            400,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            null
        )

        isCapturing = true
        lastFrameAtMs = System.currentTimeMillis()
        capturerObserver?.onCapturerStarted(true)
        sth.startListening { frame: VideoFrame ->
            lastFrameAtMs = System.currentTimeMillis()
            capturerObserver?.onFrameCaptured(frame)
        }
        sth.handler.postDelayed(keepaliveRunnable, KEEPALIVE_INTERVAL_MS)
    }

    override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) {
        checkNotDisposed()
        if (this.width == width && this.height == height) return
        this.width = width
        this.height = height

        val sth = surfaceTextureHelper ?: return
        val vd = virtualDisplay ?: return

        ThreadUtils.invokeAtFrontUninterruptibly(sth.handler) {
            sth.setTextureSize(width, height)
            vd.resize(width, height, 400)
        }
    }

    override fun stopCapture() {
        if (isDisposed) return
        isCapturing = false
        val sth = surfaceTextureHelper
        if (sth != null) {
            ThreadUtils.invokeAtFrontUninterruptibly(sth.handler) {
                sth.handler.removeCallbacks(keepaliveRunnable)
                sth.stopListening()
                capturerObserver?.onCapturerStopped()
                runCatching { virtualDisplay?.release() }
                virtualDisplay = null
                runCatching { outputSurface?.release() }
                outputSurface = null
                runCatching { mediaProjection?.unregisterCallback(mediaProjectionCallback) }
                runCatching { mediaProjection?.stop() }
                mediaProjection = null
            }
        }
    }

    override fun dispose() {
        isDisposed = true
    }

    override fun isScreencast(): Boolean = false

    private fun checkNotDisposed() {
        if (isDisposed) throw RuntimeException("CarBeamScreenCapturer is disposed.")
    }

    companion object {
        private const val KEEPALIVE_INTERVAL_MS = 250L
    }
}
