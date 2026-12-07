package io.github.hyperisland.xposed.hook.SystemUI.geometry

internal data class IslandHorizontalLayout(val width: Int, val leading: Int, val trailing: Int, val x: Int)

internal object FixedIslandWidthGeometry {
    fun single(
        requested: Int,
        screenWidth: Int,
        centerWidth: Int,
        native: IslandHorizontalLayout,
    ): IslandHorizontalLayout {
        if (centerWidth !in 0..screenWidth || native.width <= 0) return native
        val width = requested.coerceIn(centerWidth, screenWidth)
        val available = width - centerWidth
        val leading = ((available + native.leading - native.trailing) / 2).coerceIn(0, available)
        return IslandHorizontalLayout(width, leading, available - leading, (screenWidth - width) / 2)
    }

    fun besideSmallIsland(
        requested: Int,
        screenWidth: Int,
        cutoutWidth: Int,
        rtl: Boolean,
        native: IslandHorizontalLayout,
    ): IslandHorizontalLayout {
        if (native.width <= 0 || cutoutWidth < 0 || native.trailing < 0) return native

        // SystemUI places the small island at the trailing edge of the big island.
        // Keep that edge and its distance from the camera fixed while resizing the leading side.
        val edge = if (rtl) native.x else native.x + native.width
        val maximum = if (rtl) screenWidth - edge else edge
        val minimum = cutoutWidth + native.trailing
        if (edge !in 0..screenWidth || maximum < minimum) return native
        val width = requested.coerceIn(minimum, maximum)
        val x = if (rtl) edge else edge - width
        return IslandHorizontalLayout(width, width - minimum, native.trailing, x)
    }
}
