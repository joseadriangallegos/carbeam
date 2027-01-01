package dev.carbeam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SdpMungerTest {

    private val sampleSdp = listOf(
        "v=0",
        "o=- 12345 2 IN IP4 127.0.0.1",
        "s=-",
        "m=video 9 UDP/TLS/RTP/SAVPF 96 97 98 99 102 103",
        "c=IN IP4 0.0.0.0",
        "a=rtpmap:96 VP8/90000",
        "a=rtpmap:97 rtx/90000",
        "a=fmtp:97 apt=96",
        "a=rtpmap:98 VP9/90000",
        "a=rtpmap:99 rtx/90000",
        "a=fmtp:99 apt=98",
        "a=rtpmap:102 H264/90000",
        "a=fmtp:102 level-asymmetry-allowed=1;packetization-mode=1",
        "a=rtpmap:103 rtx/90000",
        "a=fmtp:103 apt=102",
        "m=application 9 UDP/DTLS/SCTP webrtc-datachannel"
    ).joinToString("\r\n")

    @Test
    fun preferVideoCodecMovesH264AndMatchingRtxFirst() {
        val out = WebRtcStreamer.preferVideoCodecSdp(sampleSdp, "H264")
        val mVideo = out.split("\r\n").first { it.startsWith("m=video ") }
        assertEquals("m=video 9 UDP/TLS/RTP/SAVPF 102 103 96 97 98 99", mVideo)
    }

    @Test
    fun injectVideoBitrateAddsBandwidthAndGoogleFmtpParams() {
        val out = WebRtcStreamer.injectVideoBitrateSdp(
            sdp = sampleSdp,
            maxKbps = 3500,
            minKbps = 2450,
            startKbps = 3500
        )
        val lines = out.split("\r\n")
        assertTrue(lines.contains("b=AS:3500"))
        val h264Fmtp = lines.first { it.startsWith("a=fmtp:102 ") }
        assertTrue(h264Fmtp.contains("x-google-min-bitrate=2450"))
        assertTrue(h264Fmtp.contains("x-google-start-bitrate=3500"))
        assertTrue(h264Fmtp.contains("x-google-max-bitrate=3500"))
        // RTX apt= lines must NOT be mutated
        val rtxFmtp = lines.first { it.startsWith("a=fmtp:103 ") }
        assertEquals("a=fmtp:103 apt=102", rtxFmtp)
    }
}
