package io.github.hyperisland.data

/** Field names shared by the legacy backup migration and the runtime config reader. */
internal object ConfigStorageSchema {
    const val CHANNEL_TEMPLATE_DEFAULT = "notification_island"
    const val CHANNEL_TEMPLATE_PROGRESS = "generic_progress"
    const val CHANNEL_STATUS_BAR_ICON_DEFAULT = 0
    const val CHANNEL_TIMEOUT_DEFAULT = "default"
    const val DOUBLE_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu"

    const val CHANNEL_TEMPLATE_PREFIX = "pref_channel_template_"
    val privateKeys = setOf("pref_ai_api_key", "pref_home_assistant_token")

    private val doubleKeys = setOf(
        "pref_ai_temperature",
        "pref_island_height",
        "pref_island_icon_padding",
        "pref_island_top_offset",
        "pref_small_island_icon_opacity",
        "pref_smooth_island_smoothing",
    )

    fun channelTemplate(value: String): String =
        if (value == "download_lite") CHANNEL_TEMPLATE_PROGRESS else value

    fun isDouble(key: String, value: Number): Boolean =
        key in doubleKeys || value is Double || value is Float

    fun decodeDouble(value: String): Double? =
        value.removePrefix(DOUBLE_PREFIX).trim().toDoubleOrNull()

    fun encodeDouble(value: Number): String = DOUBLE_PREFIX + value.toDouble()

    data class LegacyField(val prefix: String, val defaultValue: Any)

    val toastFields = mapOf(
        "forward" to LegacyField("pref_toast_forward_", false),
        "block" to LegacyField("pref_toast_block_", false),
        "show_notification" to LegacyField("pref_toast_show_notification_", false),
        "show_island_icon" to LegacyField("pref_toast_show_island_icon_", true),
        "first_float" to LegacyField("pref_toast_first_float_", "default"),
        "enable_float" to LegacyField("pref_toast_enable_float_", "default"),
        "preserve_small_icon" to LegacyField("pref_toast_preserve_small_icon_", "default"),
        "marquee" to LegacyField("pref_toast_marquee_", "default"),
        "marquee_auto_hide" to LegacyField("pref_toast_marquee_auto_hide_", "default"),
        "timeout" to LegacyField("pref_toast_timeout_", "5"),
        "highlight_color" to LegacyField("pref_toast_highlight_color_", ""),
        "dynamic_highlight_color" to LegacyField("pref_toast_dynamic_highlight_color_", "default"),
        "show_left_highlight" to LegacyField("pref_toast_show_left_highlight_", "off"),
        "show_right_highlight" to LegacyField("pref_toast_show_right_highlight_", "off"),
        "outer_glow" to LegacyField("pref_toast_outer_glow_", "default"),
        "out_effect_color" to LegacyField("pref_toast_out_effect_color_", ""),
        "island_outer_glow" to LegacyField("pref_toast_island_outer_glow_", "default"),
        "island_outer_glow_color" to LegacyField("pref_toast_island_outer_glow_color_", ""),
        "filter_mode" to LegacyField("pref_toast_filter_mode_", "blacklist"),
        "whitelist_keywords" to LegacyField("pref_toast_filter_whitelist_keywords_", ""),
        "blacklist_keywords" to LegacyField("pref_toast_filter_blacklist_keywords_", ""),
    )

    val notificationFields = mapOf(
        "enabled" to LegacyField("pref_media_island_enabled_", true),
        "normal_notification" to LegacyField("pref_media_island_normal_notification_", false),
        "show_island" to LegacyField("pref_media_island_show_island_", true),
        "outer_glow" to LegacyField("pref_media_outer_glow_", "default"),
        "out_effect_color" to LegacyField("pref_media_out_effect_color_", ""),
        "island_outer_glow" to LegacyField("pref_media_island_outer_glow_", "default"),
        "island_outer_glow_color" to LegacyField("pref_media_island_outer_glow_color_", ""),
    )

    val channelFields = mapOf(
        "template" to LegacyField(CHANNEL_TEMPLATE_PREFIX, CHANNEL_TEMPLATE_DEFAULT),
        "renderer" to LegacyField("pref_channel_renderer_", "image_text_with_buttons_4"),
        "icon" to LegacyField("pref_channel_icon_", "auto"),
        "focus" to LegacyField("pref_channel_focus_", "default"),
        "show_notification" to LegacyField("pref_channel_show_notification_", "on"),
        "status_bar_icon" to LegacyField("pref_channel_status_bar_icon_", CHANNEL_STATUS_BAR_ICON_DEFAULT.toLong()),
        "show_island_icon" to LegacyField("pref_channel_show_island_icon_", "default"),
        "first_float" to LegacyField("pref_channel_first_float_", "default"),
        "enable_float" to LegacyField("pref_channel_enable_float_", "default"),
        "timeout" to LegacyField("pref_channel_timeout_", CHANNEL_TIMEOUT_DEFAULT),
        "marquee" to LegacyField("pref_channel_marquee_", "default"),
        "marquee_auto_hide" to LegacyField("pref_channel_marquee_auto_hide_", "default"),
        "restore_lockscreen" to LegacyField("pref_channel_restore_lockscreen_", "default"),
        "highlight_color" to LegacyField("pref_channel_highlight_color_", ""),
        "dynamic_highlight_color" to LegacyField("pref_channel_dynamic_highlight_color_", "default"),
        "show_left_highlight" to LegacyField("pref_channel_show_left_highlight_", "off"),
        "show_right_highlight" to LegacyField("pref_channel_show_right_highlight_", "off"),
        "show_left_narrow_font" to LegacyField("pref_channel_show_left_narrow_font_", "off"),
        "show_right_narrow_font" to LegacyField("pref_channel_show_right_narrow_font_", "off"),
        "outer_glow" to LegacyField("pref_channel_outer_glow_", "default"),
        "island_outer_glow" to LegacyField("pref_channel_island_outer_glow_", "default"),
        "island_outer_glow_color" to LegacyField("pref_channel_island_outer_glow_color_", ""),
        "out_effect_color" to LegacyField("pref_channel_out_effect_color_", ""),
        "focus_custom" to LegacyField("pref_channel_focus_custom_", ""),
        "island_custom" to LegacyField("pref_channel_island_custom_", ""),
        "aod_text" to LegacyField("pref_channel_aod_text_", "default"),
        "aod_custom" to LegacyField("pref_channel_aod_custom_", ""),
        "filter_mode" to LegacyField("pref_channel_filter_mode_", "blacklist"),
        "whitelist_keywords" to LegacyField("pref_channel_filter_whitelist_keywords_", ""),
        "blacklist_keywords" to LegacyField("pref_channel_filter_blacklist_keywords_", ""),
        "island_enabled" to LegacyField("pref_channel_island_enabled_", "true"),
    )
}
