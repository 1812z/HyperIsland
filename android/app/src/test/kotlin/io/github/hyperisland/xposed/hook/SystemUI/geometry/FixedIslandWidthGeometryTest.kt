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
    fun dualIslandDistributesExtraWidthInBothLayoutDirections() {
        val ltr = IslandHorizontalLayout(180, 75, 45, 95)
        val rtl = ltr.copy(x = 125)

        assertEquals(
            IslandHorizontalLayout(300, 135, 105, 35),
            FixedIslandWidthGeometry.besideSmallIsland(300, 400, 60, 48, false, ltr),
        )
        assertEquals(
            IslandHorizontalLayout(300, 135, 105, 65),
            FixedIslandWidthGeometry.besideSmallIsland(300, 400, 60, 48, true, rtl),
        )
        assertEquals(
            IslandHorizontalLayout(120, 45, 15, 125),
            FixedIslandWidthGeometry.besideSmallIsland(120, 400, 60, 48, false, ltr),
        )
    }

    @Test
    fun oversizedDualIslandLeavesRoomForTheSmallIslandAndGap() {
        val ltr = IslandHorizontalLayout(180, 75, 45, 95)
        val rtl = ltr.copy(x = 125)

        assertEquals(
            IslandHorizontalLayout(352, 170, 122, 0),
            FixedIslandWidthGeometry.besideSmallIsland(400, 400, 60, 48, false, ltr),
        )
        assertEquals(
            IslandHorizontalLayout(352, 170, 122, 48),
            FixedIslandWidthGeometry.besideSmallIsland(400, 400, 60, 48, true, rtl),
        )
    }

    @Test
    fun missingDualLayoutStaysAbsent() {
        val absent = IslandHorizontalLayout(0, 0, 0, 0)
        assertEquals(absent, FixedIslandWidthGeometry.besideSmallIsland(220, 400, 60, 48, false, absent))
    }
}
