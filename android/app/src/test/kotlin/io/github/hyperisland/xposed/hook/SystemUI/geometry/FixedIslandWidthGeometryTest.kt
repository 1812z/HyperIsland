package io.github.hyperisland.xposed.hook.SystemUI.geometry

import org.junit.Assert.assertEquals
import org.junit.Test

class FixedIslandWidthGeometryTest {
    @Test
    fun singleIslandResizesAroundTheScreenCenterWithExactWidth() {
        val native = IslandHorizontalLayout(180, 60, 60, 110)

        assertEquals(
            IslandHorizontalLayout(221, 80, 81, 89),
            FixedIslandWidthGeometry.single(221, 400, 60, native),
        )
        assertEquals(
            IslandHorizontalLayout(60, 0, 0, 170),
            FixedIslandWidthGeometry.single(50, 400, 60, native),
        )
    }

    @Test
    fun dualIslandKeepsTheSmallIslandAnchorInBothLayoutDirections() {
        val ltr = IslandHorizontalLayout(180, 75, 45, 95)
        val rtl = ltr.copy(x = 125)

        assertEquals(
            IslandHorizontalLayout(220, 115, 45, 55),
            FixedIslandWidthGeometry.besideSmallIsland(220, 400, 60, false, ltr),
        )
        assertEquals(
            IslandHorizontalLayout(220, 115, 45, 125),
            FixedIslandWidthGeometry.besideSmallIsland(220, 400, 60, true, rtl),
        )
        assertEquals(
            IslandHorizontalLayout(105, 0, 45, 170),
            FixedIslandWidthGeometry.besideSmallIsland(80, 400, 60, false, ltr),
        )
        assertEquals(
            IslandHorizontalLayout(275, 170, 45, 125),
            FixedIslandWidthGeometry.besideSmallIsland(300, 400, 60, true, rtl),
        )
    }

    @Test
    fun missingDualLayoutStaysAbsent() {
        val absent = IslandHorizontalLayout(0, 0, 0, 0)
        assertEquals(absent, FixedIslandWidthGeometry.besideSmallIsland(220, 400, 60, false, absent))
    }
}
