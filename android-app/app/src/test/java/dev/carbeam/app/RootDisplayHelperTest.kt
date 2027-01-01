package dev.carbeam.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootDisplayHelperTest {

    @Test
    fun rejectsInvalidSmallViewportsOrPhysicalSizes() {
        assertNull(RootDisplayHelper.computeTargetDisplaySize(1008, 100, 800))
        assertNull(RootDisplayHelper.computeTargetDisplaySize(1008, 800, 150))
        assertNull(RootDisplayHelper.computeTargetDisplaySize(200, 1200, 800))
    }

    @Test
    fun alignsBothDimensionsToMultiplesOf16ForH264() {
        val cases = listOf(
            Triple(1008, 1180, 760),   // iPad landscape
            Triple(1008, 760, 1180),   // iPad portrait
            Triple(1008, 1400, 850),   // Tesla browser
            Triple(1080, 1920, 1080),  // 16:9 desktop
            Triple(1080, 1000, 1000)   // Square viewport (clamped to 1.05)
        )
        for ((shortSide, vpW, vpH) in cases) {
            val result = RootDisplayHelper.computeTargetDisplaySize(shortSide, vpW, vpH)
            assertNotNull("Expected non-null for $shortSide, ${vpW}x${vpH}", result)
            val (w, h) = result!!.split("x").map { it.toInt() }
            assertEquals("Width must be multiple of 16: $result", 0, w % 16)
            assertEquals("Height must be multiple of 16: $result", 0, h % 16)
            assertTrue("Long side ($h) >= short side ($w)", h >= w)
            val ratio = h.toFloat() / w.toFloat()
            assertTrue("Ratio $ratio within safe bounds", ratio in 1.0f..2.3f)
        }
    }

    @Test
    fun clampsExtremeUltraWideAspects() {
        val result = RootDisplayHelper.computeTargetDisplaySize(1008, 4000, 500)!!
        val (w, h) = result.split("x").map { it.toInt() }
        assertEquals(1008, w)
        assertEquals(2272, h) // round(1008 * 2.25 / 16) * 16 = 2272
    }
}
