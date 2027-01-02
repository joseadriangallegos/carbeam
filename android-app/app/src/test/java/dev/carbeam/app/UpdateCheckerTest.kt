package dev.carbeam.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun detectsNewerPatchMinorAndMajorVersions() {
        assertTrue(UpdateChecker.isNewerVersion("0.3.1", "v0.4.0"))
        assertTrue(UpdateChecker.isNewerVersion("0.4.0", "v0.4.1"))
        assertTrue(UpdateChecker.isNewerVersion("0.4.0", "1.0.0"))
        assertTrue(UpdateChecker.isNewerVersion("0.9.0", "v0.10.0"))
    }

    @Test
    fun ignoresSameOrOlderVersions() {
        assertFalse(UpdateChecker.isNewerVersion("0.4.0", "v0.4.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.4.0", "0.4.0"))
        assertFalse(UpdateChecker.isNewerVersion("0.4.0", "v0.3.9"))
        assertFalse(UpdateChecker.isNewerVersion("1.0.0", "v0.9.9"))
    }
}
