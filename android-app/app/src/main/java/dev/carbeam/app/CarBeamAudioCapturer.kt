package dev.carbeam.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import java.io.DataInputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Captures internal Android playback audio natively at 48 kHz stereo and streams 20 ms packets
 * over WebRTC DataChannel("audio") -> Web Audio API in 3 live-switchable quality levels:
 *
 * - Level 1 (Baja / Ahorro):   24 kHz mono IMA-ADPCM (~96 kbps)
 * - Level 2 (Media):           48 kHz mono IMA-ADPCM (~192 kbps)
 * - Level 3 (Máxima / Hi-Fi):  48 kHz stereo PCM 16-bit lossless (~1.5 Mbps)
 *
 * Packet header (4 bytes):
 *   byte 0: codec (0 = PCM16LE, 1 = IMA-ADPCM)
 *   byte 1: channels (1 or 2)
 *   byte 2: sampleRateKHz (24 or 48)
 *   byte 3: reserved (0)
 */
class CarBeamAudioCapturer(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    initialQualityLevel: Int = 3,
    private val onEncodedPacket: (ByteArray) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var rootProcess: Process? = null
    @Volatile
    private var qualityLevel: Int = initialQualityLevel.coerceIn(1, 3)
    private var thread: Thread? = null
    private var savedMusicVolume: Int? = null

    // Continuous IMA-ADPCM state (no boundary clicks between 20 ms packets)
    private var adpcmPredictor = 0
    private var adpcmIndex = 0
    private var silentFramesTail = 0

    fun setQualityLevel(level: Int) {
        qualityLevel = level.coerceIn(1, 3)
        adpcmPredictor = 0
        adpcmIndex = 0
        Log.i(TAG, "Audio quality level set to $qualityLevel")
    }

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (!running.compareAndSet(false, true)) return

        thread = Thread({
            val apkPath = context.applicationInfo.sourceDir
            if (apkPath.isNotBlank() && tryRunRootRemoteSubmix(apkPath)) {
                return@Thread
            }
            if (running.get()) {
                runPlaybackCaptureFallback()
            }
        }, "CarBeamAudioCapture").apply {
            priority = Thread.MAX_PRIORITY
            isDaemon = true
            start()
        }
    }

    private fun ensureSubmixVolumeMax() {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            val curVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (savedMusicVolume == null) {
                savedMusicVolume = curVol
            }
            if (curVol != maxVol) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
                Log.i(TAG, "Set REMOTE_SUBMIX STREAM_MUSIC volume $curVol -> $maxVol/$maxVol (100% headroom, speaker muted)")
            }
        }
    }

    private fun restoreMusicVolumeIfSaved() {
        val prev = savedMusicVolume ?: return
        savedMusicVolume = null
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.setStreamVolume(AudioManager.STREAM_MUSIC, prev, 0)
            Log.i(TAG, "Restored STREAM_MUSIC volume to $prev")
        }
    }

    private fun killOrphanRootHelper() {
        runCatching {
            Runtime.getRuntime().exec(arrayOf("su", "-c", "pkill -f '[d]ev.carbeam.app.RootAudioHelper'")).waitFor()
        }
    }

    private fun tryRunRootRemoteSubmix(apkPath: String): Boolean {
        killOrphanRootHelper()

        val cmd = "su 2000 -c 'CLASSPATH=$apkPath app_process / dev.carbeam.app.RootAudioHelper'"
        val proc = try {
            Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
        } catch (t: Throwable) {
            Log.i(TAG, "Root REMOTE_SUBMIX unavailable (${t.message}), falling back to AudioPlaybackCapture")
            return false
        }
        rootProcess = proc

        Thread({
            runCatching {
                proc.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> Log.i(TAG, "[RootAudio] $line") }
                }
            }
        }, "CarBeamRootAudioErr").apply {
            isDaemon = true
            start()
        }

        return try {
            val dis = DataInputStream(proc.inputStream)
            val magic = ByteArray(4)
            dis.readFully(magic)
            if (magic[0] != 'C'.code.toByte() || magic[1] != 'A'.code.toByte() ||
                magic[2] != 'P'.code.toByte() || magic[3] != '2'.code.toByte()
            ) {
                Log.w(TAG, "RootAudioHelper invalid magic header, falling back")
                destroyRootProcess()
                return false
            }

            ensureSubmixVolumeMax()
            Thread({
                runCatching {
                    Thread.sleep(300)
                    if (running.get() && rootProcess != null) {
                        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != maxVol) {
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0)
                        }
                    }
                }
            }, "CarBeamSubmixVol").apply {
                isDaemon = true
                start()
            }
            Log.i(TAG, "Root REMOTE_SUBMIX active (48kHz stereo source, qualityLevel=$qualityLevel)")

            val raw = ByteArray(CHUNK_BYTES_48K_STEREO)
            while (running.get()) {
                dis.readFully(raw)
                process48kStereoBytes(raw)
            }
            true
        } catch (t: Throwable) {
            if (running.get()) {
                Log.w(TAG, "RootAudioHelper ended (${t.message}), falling back to AudioPlaybackCapture")
                destroyRootProcess()
                false
            } else {
                true
            }
        } finally {
            restoreMusicVolumeIfSaved()
            runCatching { Thread.sleep(40) }
            destroyRootProcess()
        }
    }

    @SuppressLint("MissingPermission")
    private fun runPlaybackCaptureFallback() {
        runCatching {
            val config = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .build()

            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(48_000)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()

            val minBuf = AudioRecord.getMinBufferSize(
                48_000,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(CHUNK_BYTES_48K_STEREO * 4)

            val recorder = AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 3)
                .setAudioPlaybackCaptureConfig(config)
                .build()

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                Log.w(TAG, "AudioPlaybackCapture failed to initialize")
                return
            }

            audioRecord = recorder
            recorder.startRecording()
            Log.i(TAG, "AudioPlaybackCapture fallback active (48kHz stereo, qualityLevel=$qualityLevel)")

            val raw = ByteArray(CHUNK_BYTES_48K_STEREO)
            while (running.get()) {
                val read = recorder.read(raw, 0, raw.size, AudioRecord.READ_BLOCKING)
                if (read == CHUNK_BYTES_48K_STEREO) {
                    process48kStereoBytes(raw)
                } else if (read < 0) {
                    break
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to start AudioPlaybackCapture: ${err.message}")
        }
    }

    private fun process48kStereoBytes(raw: ByteArray) {
        // Quick peak check with 400 ms holdover tail (20 frames) so pauses between words never chop
        var peak = 0
        var i = 0
        while (i < raw.size) {
            val lo = raw[i].toInt() and 0xFF
            val hi = raw[i + 1].toInt()
            val v = abs((hi shl 8) or lo)
            if (v > peak) peak = v
            i += 8
        }
        if (peak >= 4) {
            silentFramesTail = 20
        } else if (silentFramesTail > 0) {
            silentFramesTail--
        } else {
            return
        }

        when (qualityLevel) {
            3 -> {
                // Level 3: 48 kHz stereo PCM16LE lossless (3844 bytes/20ms)
                val out = ByteArray(4 + raw.size)
                out[0] = CODEC_PCM16
                out[1] = 2
                out[2] = 48
                out[3] = 0
                System.arraycopy(raw, 0, out, 4, raw.size)
                onEncodedPacket(out)
            }
            2 -> {
                // Level 2: 48 kHz mono continuous IMA-ADPCM
                val mono48 = ShortArray(960)
                var b = 0
                for (s in 0 until 960) {
                    val l = ((raw[b + 1].toInt() shl 8) or (raw[b].toInt() and 0xFF))
                    val r = ((raw[b + 3].toInt() shl 8) or (raw[b + 2].toInt() and 0xFF))
                    mono48[s] = ((l + r) shr 1).toShort()
                    b += 4
                }
                onEncodedPacket(encodeImaAdpcmPacket(mono48, 48))
            }
            else -> {
                // Level 1: 24 kHz mono continuous IMA-ADPCM
                val mono24 = ShortArray(480)
                var b = 0
                for (s in 0 until 480) {
                    val l0 = ((raw[b + 1].toInt() shl 8) or (raw[b].toInt() and 0xFF))
                    val r0 = ((raw[b + 3].toInt() shl 8) or (raw[b + 2].toInt() and 0xFF))
                    val l1 = ((raw[b + 5].toInt() shl 8) or (raw[b + 4].toInt() and 0xFF))
                    val r1 = ((raw[b + 7].toInt() shl 8) or (raw[b + 6].toInt() and 0xFF))
                    mono24[s] = ((l0 + r0 + l1 + r1) shr 2).toShort()
                    b += 8
                }
                onEncodedPacket(encodeImaAdpcmPacket(mono24, 24))
            }
        }
    }

    private fun destroyRootProcess() {
        val p = rootProcess
        rootProcess = null
        if (p != null) {
            runCatching { p.inputStream.close() }
            runCatching { p.outputStream.close() }
            runCatching { p.destroy() }
            runCatching { p.destroyForcibly() }
            killOrphanRootHelper()
        }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        restoreMusicVolumeIfSaved()
        runCatching { Thread.sleep(40) }
        destroyRootProcess()
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        thread = null
        Log.i(TAG, "Audio capture stopped")
    }

    private fun encodeImaAdpcmPacket(pcm: ShortArray, sampleRateKHz: Int): ByteArray {
        val (packet, nextIndex) = encodeImaAdpcm(pcm, sampleRateKHz, adpcmIndex)
        adpcmIndex = nextIndex
        return packet
    }

    companion object {
        private const val TAG = "CarBeamAudio"
        private const val CHUNK_BYTES_48K_STEREO = 960 * 2 * 2 // 20 ms at 48 kHz stereo PCM16LE
        internal const val CODEC_PCM16: Byte = 0
        internal const val CODEC_IMA_ADPCM: Byte = 1

        /**
         * Encodes mono PCM16 samples into a CarBeam IMA-ADPCM packet:
         * Bytes 0..3: [CODEC_IMA_ADPCM, 1, sampleRateKHz, 0]
         * Bytes 4..5: starting predictor (int16 LE)
         * Byte 6: starting step index (0..88)
         * Byte 7: reserved (0)
         * Bytes 8..N: 2 nibbles per byte for pcm[1..count-1]
         *
         * Returns the encoded packet and the ending step index for continuity across chunks.
         */
        internal fun encodeImaAdpcm(pcm: ShortArray, sampleRateKHz: Int, startIndex: Int = 0): Pair<ByteArray, Int> {
            val count = pcm.size
            val out = ByteArray(8 + (count / 2))
            out[0] = CODEC_IMA_ADPCM
            out[1] = 1
            out[2] = sampleRateKHz.toByte()
            out[3] = 0

            var predictor = pcm[0].toInt()
            var index = startIndex.coerceIn(0, 88)
            out[4] = (predictor and 0xFF).toByte()
            out[5] = ((predictor shr 8) and 0xFF).toByte()
            out[6] = index.toByte()
            out[7] = 0

            var outIdx = 8
            var highNibble = false
            var currentByte = 0

            for (i in 1 until count) {
                var diff = pcm[i].toInt() - predictor
                var sign = 0
                if (diff < 0) {
                    sign = 8
                    diff = -diff
                }
                var step = STEP_TABLE[index]
                var delta = 0
                var vpdiff = step shr 3

                if (diff >= step) {
                    delta = delta or 4
                    diff -= step
                    vpdiff += step
                }
                step = step shr 1
                if (diff >= step) {
                    delta = delta or 2
                    diff -= step
                    vpdiff += step
                }
                step = step shr 1
                if (diff >= step) {
                    delta = delta or 1
                    vpdiff += step
                }

                if (sign != 0) predictor -= vpdiff else predictor += vpdiff
                if (predictor > 32767) predictor = 32767 else if (predictor < -32768) predictor = -32768

                val code = delta or sign
                index += INDEX_TABLE[code]
                if (index < 0) index = 0 else if (index > 88) index = 88

                if (!highNibble) {
                    currentByte = code and 0x0F
                    highNibble = true
                } else {
                    out[outIdx++] = (currentByte or ((code and 0x0F) shl 4)).toByte()
                    highNibble = false
                }
            }
            if (highNibble && outIdx < out.size) {
                out[outIdx] = currentByte.toByte()
            }
            return out to index
        }

        internal fun decodeImaAdpcm(packet: ByteArray): ShortArray {
            require(packet.size >= 9 && packet[0] == CODEC_IMA_ADPCM) { "Invalid IMA-ADPCM packet" }
            var predictor = (packet[4].toInt() and 0xFF) or (packet[5].toInt() shl 8)
            var index = (packet[6].toInt() and 0xFF).coerceIn(0, 88)
            val totalSamples = 1 + (packet.size - 8) * 2
            val out = ShortArray(totalSamples)
            out[0] = predictor.toShort()
            var sIdx = 1
            for (i in 8 until packet.size) {
                val b = packet[i].toInt() and 0xFF
                for (n in 0 until 2) {
                    val code = if (n == 0) (b and 0x0F) else ((b shr 4) and 0x0F)
                    val step = STEP_TABLE[index]
                    var vpdiff = step shr 3
                    if ((code and 4) != 0) vpdiff += step
                    if ((code and 2) != 0) vpdiff += step shr 1
                    if ((code and 1) != 0) vpdiff += step shr 2
                    predictor = if ((code and 8) != 0) predictor - vpdiff else predictor + vpdiff
                    if (predictor > 32767) predictor = 32767 else if (predictor < -32768) predictor = -32768
                    index = (index + INDEX_TABLE[code]).coerceIn(0, 88)
                    if (sIdx < out.size) out[sIdx++] = predictor.toShort()
                }
            }
            return out
        }

        private val INDEX_TABLE = intArrayOf(
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8
        )
        private val STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31,
            34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143,
            157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658,
            724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
            3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
        )
    }
}
