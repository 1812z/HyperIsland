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
        smallIslandSpace: Int,
        rtl: Boolean,
        native: IslandHorizontalLayout,
    ): IslandHorizontalLayout {
        if (native.width <= 0 || cutoutWidth !in 0..screenWidth) return native

        // Align to the same camera edge as the phone helper, including odd pixel widths.
        val halfScreen = screenWidth / 2
        val halfCutout = cutoutWidth / 2
        val cutoutStart = if (rtl) halfScreen + halfCutout - cutoutWidth else halfScreen - halfCutout
        val cutoutEnd = cutoutStart + cutoutWidth
        val leadingLimit = if (rtl) screenWidth - cutoutEnd else cutoutStart
        val trailingSpace = if (rtl) cutoutStart else screenWidth - cutoutEnd
        val trailingLimit = trailingSpace - smallIslandSpace.coerceAtLeast(0)
        if (leadingLimit < 0 || trailingLimit < 0) return native

        val width = requested.coerceIn(cutoutWidth, cutoutWidth + leadingLimit + trailingLimit)
        val available = width - cutoutWidth
        // Preserve the native left/right bias where space permits, distributing the resize to both sides.
        val leading = ((available + native.leading - native.trailing) / 2).coerceIn(
            (available - trailingLimit).coerceAtLeast(0),
            minOf(available, leadingLimit),
        )
        val trailing = available - leading
        val x = cutoutStart - if (rtl) trailing else leading
        return IslandHorizontalLayout(width, leading, trailing, x)
    }
}
