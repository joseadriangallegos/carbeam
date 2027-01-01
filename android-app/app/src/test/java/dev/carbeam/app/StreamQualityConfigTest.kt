package dev.carbeam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamQualityConfigTest {

    @Test
    fun orientationModeParsesKnownAndFallbackValues() {
        assertEquals(OrientationMode.AUTO, OrientationMode.fromPref("auto"))
        assertEquals(OrientationMode.LANDSCAPE, OrientationMode.fromPref("landscape"))
        assertEquals(OrientationMode.PORTRAIT, OrientationMode.fromPref("portrait"))
        assertEquals(OrientationMode.AUTO, OrientationMode.fromPref(null))
        assertEquals(OrientationMode.AUTO, OrientationMode.fromPref("invalid_mode"))
    }

    @Test
    fun defaultConfigHasExpectedSafeValues() {
        val cfg = StreamQualityConfig()
        assertEquals(1280, cfg.maxLongEdge)
        assertEquals(30, cfg.fps)
        assertEquals(3_500_000, cfg.bitRateBps)
        assertEquals(OrientationMode.AUTO, cfg.orientationMode)
        assertEquals(false, cfg.audioToBrowser)
        assertEquals(3, cfg.audioQuality)
        assertTrue(cfg.matchBrowserScreen)
    }

    @Test
    fun bitRateBpsConversionMatchesMbps() {
        assertEquals(1_000_000, StreamQualityConfig(bitRateMbps = 1.0f).bitRateBps)
        assertEquals(1_500_000, StreamQualityConfig(bitRateMbps = 1.5f).bitRateBps)
        assertEquals(2_500_000, StreamQualityConfig(bitRateMbps = 2.5f).bitRateBps)
        assertEquals(4_000_000, StreamQualityConfig(bitRateMbps = 4.0f).bitRateBps)
    }

    @Test
    fun parseAppPairsDeduplicatesAndRejectsInvalidPairs() {
        val parsed = AppOrderPrefs.parseAppPairs(
            "com.waze|com.spotify.music,com.waze|com.waze,broken,com.waze|com.spotify.music,com.google.android.apps.maps|com.google.android.youtube"
        )
        assertEquals(2, parsed.size)
        assertEquals("com.waze", parsed[0].leftPackage)
        assertEquals("com.spotify.music", parsed[0].rightPackage)
        assertEquals("com.google.android.apps.maps", parsed[1].leftPackage)
        assertEquals("com.google.android.youtube", parsed[1].rightPackage)
    }

    @Test
    fun normalizePortalUrlAddsHttpsAndStripsTrailingSlash() {
        assertEquals("https://my-carbeam.pages.dev", PairingPrefs.normalizePortalUrl("my-carbeam.pages.dev/"))
        assertEquals("https://my-carbeam.pages.dev", PairingPrefs.normalizePortalUrl("http://my-carbeam.pages.dev///"))
        assertEquals("https://carbeam.example.com", PairingPrefs.normalizePortalUrl("  https://carbeam.example.com/ "))
        assertEquals(null, PairingPrefs.normalizePortalUrl("   "))
    }
}
