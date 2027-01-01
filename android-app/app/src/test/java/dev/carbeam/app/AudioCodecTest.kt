package dev.carbeam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AudioCodecTest {

    @Test
    fun imaAdpcmRoundTripPreservesSineWaveAndHeaderAt24kHz() {
        val pcm = ShortArray(480) { i ->
            (sin(2.0 * PI * 440.0 * i / 24_000.0) * 18_000.0).toInt().toShort()
        }

        val (packet, nextIndex) = CarBeamAudioCapturer.encodeImaAdpcm(pcm, sampleRateKHz = 24, startIndex = 0)
        assertEquals(CarBeamAudioCapturer.CODEC_IMA_ADPCM, packet[0])
        assertEquals(1.toByte(), packet[1])
        assertEquals(24.toByte(), packet[2])
        assertEquals(0.toByte(), packet[3])
        assertTrue("Ending step index must stay in 0..88", nextIndex in 0..88)

        val decoded = CarBeamAudioCapturer.decodeImaAdpcm(packet)
        assertTrue(decoded.size >= pcm.size)

        var maxErr = 0
        var sumAbsErr = 0L
        for (i in pcm.indices) {
            val err = abs(pcm[i].toInt() - decoded[i].toInt())
            if (err > maxErr) maxErr = err
            sumAbsErr += err
        }
        val meanErr = sumAbsErr.toDouble() / pcm.size
        assertTrue("Mean IMA-ADPCM error should be low (< 1200), was $meanErr", meanErr < 1200.0)
    }

    @Test
    fun imaAdpcmContinuityPreservesStepIndexAcrossChunksAt48kHz() {
        val chunk1 = ShortArray(960) { i ->
            (sin(2.0 * PI * 1000.0 * i / 48_000.0) * 20_000.0).toInt().toShort()
        }
        val chunk2 = ShortArray(960) { i ->
            (sin(2.0 * PI * 1000.0 * (i + 960) / 48_000.0) * 20_000.0).toInt().toShort()
        }

        val (pkt1, idx1) = CarBeamAudioCapturer.encodeImaAdpcm(chunk1, sampleRateKHz = 48, startIndex = 0)
        val (pkt2, idx2) = CarBeamAudioCapturer.encodeImaAdpcm(chunk2, sampleRateKHz = 48, startIndex = idx1)

        assertEquals(48.toByte(), pkt1[2])
        assertEquals(48.toByte(), pkt2[2])
        assertEquals(idx1.toByte(), pkt2[6])
        assertTrue("Step index should adapt above 0 for loud signal", idx1 > 10 && idx2 > 10)
    }
}
