package io.github.hyperisland.xposed.hook.SystemUI.SoftGlass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class HyperLightSoftGlassSnapshotTest {
    @Test
    fun innerBottomAndBackgroundSaturationUseHyperLightScale() {
        val offsets = FloatArray(42).apply {
            this[10] = 10f
            this[15] = 5f
            this[16] = 5f
            this[33] = 10f
        }
        val tuned = snapshot(offsets).tune()

        assertEquals(0.06f, tuned[10], TOLERANCE)
        for (index in 11..13) assertEquals(1f, tuned[index], TOLERANCE)
        assertEquals(0.30f, tuned[15], TOLERANCE)
        assertEquals(0.45f, tuned[16], TOLERANCE)
        assertEquals(4f, tuned[33], TOLERANCE)
    }

    @Test
    fun appliesEveryExposedSlotAndPreservesReservedChannels() {
        val base = v1Base()
        val tuned = snapshot(FloatArray(42) { 5f }, base).tune()

        for (index in base.indices) {
            val expected = when {
                SLOT_MASK and (1L shl index) == 0L -> base[index]
                base[index] == 0f -> 5f
                else -> base[index] * 1.5f
            }
            assertEquals("slot $index", expected, tuned[index], TOLERANCE)
        }
    }

    @Test
    fun sceneReflectionOverrideReadsTheSameBaseAndLeavesTheSnapshotIntact() {
        val snapshot = snapshot(FloatArray(42).apply { this[23] = 5f })

        assertEquals(0.6f, snapshot.tune(reflectionLightenOverride = -5f)[23], TOLERANCE)
        assertEquals(1.8f, snapshot.tune()[23], TOLERANCE)
    }

    @Test
    fun aNewBaseRefreshesTheSnapshotEvenWithUnchangedSliderValues() {
        val changed = v1Base().apply { this[33] = 2.5f }
        assertFalse(snapshot().matches(snapshot(base = changed)))
    }

    private fun snapshot(
        offsets: FloatArray = FloatArray(42),
        base: FloatArray = v1Base(),
    ) = HyperLightSoftGlassSource.Snapshot(
        mask = SLOT_MASK,
        offsets = offsets,
        base = base,
        blurPercent = 100,
        revision = 0L,
        versionCode = 124,
    )

    private fun v1Base() = floatArrayOf(
        0.67f, 0.16f, 0.09f, 0f, 0.24f, 1.4f, -0.02f, 0.3f, 0.6f, 1f,
        0.03f, 1f, 1f, 1f, 0.1f, 0.2f, 0.3f, 1f, 1f, 72f,
        3.8f, 80f, 800f, 1.2f, 1f, -0.4f, 0.6f, -0.8f, 1.4f, 0.7f,
        0.8f, 1.15f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f,
    )

    private companion object {
        const val SLOT_MASK = 0x0000001FFFFFC4FFL
        const val TOLERANCE = 0.00001f
    }
}
