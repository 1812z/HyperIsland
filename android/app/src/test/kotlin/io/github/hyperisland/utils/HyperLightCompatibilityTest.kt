package io.github.hyperisland.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperLightCompatibilityTest {
    @Test
    fun comparesVersionComponentsAndAcceptsHyperLightBuildSuffixes() {
        assertFalse(HyperLightCompatibility.isSupportedVersion("1.2.4(API-102)-LiquidGlass"))
        assertFalse(HyperLightCompatibility.isSupportedVersion("1.1.99"))
        assertFalse(HyperLightCompatibility.isSupportedVersion(null))
        assertTrue(HyperLightCompatibility.isSupportedVersion("1.2.5(API-102)-LiquidGlass"))
        assertTrue(HyperLightCompatibility.isSupportedVersion("1.2.10"))
        assertTrue(HyperLightCompatibility.isSupportedVersion("2.0.0"))
    }
}
