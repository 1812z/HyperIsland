package io.github.hyperisland.utils

internal object IslandWidthPreferences {
    const val KEEP_ENABLED_KEY = "pref_keep_island_fixed_width_enabled"
    const val KEEP_WIDTH_KEY = "pref_keep_island_fixed_width"
    const val MIN_DP = 60
    const val MAX_DP = 300
    const val DEFAULT_DP = 120

    fun clamp(widthDp: Long): Int = widthDp.coerceIn(MIN_DP.toLong(), MAX_DP.toLong()).toInt()
}
