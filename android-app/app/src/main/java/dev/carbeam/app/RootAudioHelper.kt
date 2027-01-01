package dev.carbeam.app

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Looper
import android.os.Process
import java.io.FileDescriptor
import java.io.FileOutputStream

/**
 * Standalone helper launched via `su -c "su 2000 -c 'CLASSPATH=<apk> app_process / dev.carbeam.app.RootAudioHelper'"`.
 *
 * Opens [MediaRecorder.AudioSource.REMOTE_SUBMIX] natively at 48 kHz stereo PCM16LE
 * (matching Android's r_submix HAL with zero resampling), captures 100% of system audio,
 * automatically mutes the phone's physical speaker, and streams raw 20 ms chunks (3840 bytes)
 * to stdout after the 4-byte magic header "CAP2".
 */
object RootAudioHelper {
    private const val SAMPLE_RATE = 48_000
    private const val CHUNK_BYTES = 960 * 2 * 2 // 20 ms at 48 kHz stereo PCM16LE (3840 bytes)

    private class FakeShellContext : ContextWrapper(null) {
        override fun getPackageName(): String = "com.android.shell"
        override fun getOpPackageName(): String = "com.android.shell"
        override fun getAttributionTag(): String? = null
        override fun getApplicationContext(): Context = this
        override fun getDeviceId(): Int = 0

        override fun getAttributionSource(): AttributionSource {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                AttributionSource.Builder(Process.myUid())
                    .setPackageName("com.android.shell")
                    .build()
            } else {
                super.getAttributionSource()
            }
        }
    }

    @SuppressLint("MissingPermission")
    @JvmStatic
    fun main(args: Array<String>) {
        val rawOut = FileOutputStream(FileDescriptor.out)
        System.setOut(System.err)

        try {
            Looper.prepareMainLooper()
        } catch (_: Throwable) {
        }

        val fakeContext = FakeShellContext()
        val recorder = createRecorder(fakeContext, SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO)
        if (recorder == null) {
            System.err.println("RootAudioHelper: failed to initialize 48kHz stereo REMOTE_SUBMIX")
            System.exit(2)
            return
        }

        Runtime.getRuntime().addShutdownHook(Thread {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        })

        try {
            recorder.startRecording()
            if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                System.err.println("RootAudioHelper: startRecording() did not enter RECORDSTATE_RECORDING")
                recorder.release()
                System.exit(3)
                return
            }

            rawOut.write(byteArrayOf('C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte(), '2'.code.toByte()))
            rawOut.flush()
            System.err.println("RootAudioHelper: REMOTE_SUBMIX active (48kHz stereo native)")

            val buf = ByteArray(CHUNK_BYTES)
            while (true) {
                val read = recorder.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) break
                rawOut.write(buf, 0, read)
            }
        } catch (t: Throwable) {
            System.err.println("RootAudioHelper: stream ended (${t.javaClass.simpleName}: ${t.message})")
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(context: Context, sampleRate: Int, channelMask: Int): AudioRecord? {
        return runCatching {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(channelMask)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                channelMask,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(CHUNK_BYTES * 4)

            val builder = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.REMOTE_SUBMIX)
                .setAudioFormat(format)
                .setBufferSizeInBytes(minBuf * 3)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setContext(context)
            }

            val rec = builder.build()
            if (rec.state == AudioRecord.STATE_INITIALIZED) {
                rec
            } else {
                rec.release()
                null
            }
        }.onFailure { err ->
            System.err.println("RootAudioHelper: createRecorder($sampleRate) error: ${err.message}")
        }.getOrNull()
    }
}
