package io.github.hyperisland.pet

internal object CatDenSettings {
    const val ADOPTED = "pref_cat_den_adopted"
    // Selection points to installation-local files; only the display options are portable.
    const val MODEL_ID = "pref_cat_den_model_id"
    const val SHOW_IN_BOTTOM_BAR = "pref_cat_den_show_in_bottom_bar"
    const val SHOW_ON_ISLAND = "pref_cat_den_show_on_island"
    const val QUIET = "pref_cat_den_quiet"
    const val DISPLAY_MODE = "pref_cat_den_display_mode"
    const val EXPANDABLE = "pref_cat_den_expandable"
    const val FIXED_WIDTH_ENABLED = "pref_cat_den_fixed_width_enabled"
    const val FIXED_WIDTH = "pref_cat_den_fixed_width"
    const val KEEP = "keep"
    const val SEPARATE = "separate"
    const val SHOW_ON_ISLAND_DEFAULT = true
    const val SHOW_IN_BOTTOM_BAR_DEFAULT = false
    const val QUIET_DEFAULT = false
    const val EXPANDABLE_DEFAULT = true

    fun displayMode(value: String): String = if (value == SEPARATE) SEPARATE else KEEP
}
