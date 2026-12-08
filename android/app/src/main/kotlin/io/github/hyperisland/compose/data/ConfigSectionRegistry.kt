package io.github.hyperisland.compose.data

import io.github.hyperisland.data.ConfigStorageSchema
import androidx.annotation.StringRes
import io.github.hyperisland.R
import io.github.hyperisland.data.SystemUiEffectLevel
import io.github.hyperisland.pet.CatDenSettings
import io.github.hyperisland.utils.PrivacyIslandOptions
import io.github.hyperisland.xposed.hook.SystemUI.extensions.StatusBarScrollToTopHook.StatusBarScrollToTopMode
import io.github.hyperisland.compose.theme.PREF_CARD_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_GLASS_EFFECTS_ENABLED
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.PREF_CARD_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_CARD_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.PREF_FLOATING_NAVIGATION_BAR
import io.github.hyperisland.compose.theme.PREF_LIQUID_GLASS_NAVIGATION_BAR
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_STYLE
import io.github.hyperisland.compose.theme.PREF_TOP_BAR_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_UI_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_UI_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_UI_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.PREF_WALLPAPER_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_WALLPAPER_BRIGHTNESS
import io.github.hyperisland.compose.theme.PREF_WALLPAPER_DARK_BRIGHTNESS

/**
 * 配置预设的「配置管理映射表」。
 *
 * 这是配置分类的唯一权威来源：每个 [ConfigSection] 声明它负责的配置键
 * （精确键 [exactKeys] 或前缀家族 [keyPrefixes]），供新建 / 应用预设时快照与还原。
 *
 * 硬性规则：
 * - 新增配置页面或字段时，必须在此把键登记到对应分类，避免分类错误。
 * - 可展开分类只作为分组，本身不参与选择；选择单元是叶子节点 [leafIds]。
 * - 前缀家族必须足够精确，不要用 `pref_` 这种会吞并全部键的前缀。
 */
internal data class ConfigSection(
    val id: String,
    @StringRes val titleRes: Int,
    val exactKeys: List<String> = emptyList(),
    val keyPrefixes: List<String> = emptyList(),
    val children: List<ConfigSection> = emptyList(),
    /** 动态标题（如应用名）；非空时优先于 [titleRes]。 */
    val title: String? = null,
    val excludedKeys: Set<String> = emptySet(),
) {
    val expandable: Boolean get() = children.isNotEmpty()

    /** 本节点及其后代覆盖的全部精确键。 */
    val allExactKeys: List<String>
        get() = exactKeys + children.flatMap { it.allExactKeys }

    /** 本节点可被选择的叶子 id：无子节点时为自身，否则为所有后代叶子。 */
    val leafIds: List<String>
        get() = if (children.isEmpty()) listOf(id) else children.flatMap { it.leafIds }

    /** 判断某个配置键是否属于本节点（含子节点）。 */
    fun matches(key: String): Boolean =
        key !in ConfigStorageSchema.privateKeys &&
            ((key !in excludedKeys && (key in exactKeys || keyPrefixes.any(key::startsWith))) ||
                children.any { it.matches(key) })

    fun find(id: String): ConfigSection? {
        if (this.id == id) return this
        children.forEach { child -> child.find(id)?.let { return it } }
        return null
    }
}

/** 应用级配置前缀：`pref_app_config_<包名>`。 */
internal const val APP_CONFIG_PREFIX = "pref_app_config_"

/**
 * 应用级配置按 `pref_app_config_<包名>` 内部子对象拆分，实现通知与 Toast 的区分：
 * - [Notification] 对应 `notification` / `channels` 子对象（含媒体通知 `show_island`）；
 * - [Toast] 对应 `toast` 子对象。
 */
internal enum class AppConfigKind(
    val id: String,
    @StringRes val titleRes: Int,
    val subKeys: List<String>,
) {
    Notification("notification", R.string.preset_section_notification, listOf("notification", "channels")),
    Toast("toast", R.string.preset_section_toast, listOf("toast")),
}

private const val APP_LEAF_PREFIX = "appconfig:"

/** 应用级叶子 id，形如 `appconfig:toast:com.example.app`。 */
internal fun appConfigLeafId(kind: AppConfigKind, packageName: String): String =
    "$APP_LEAF_PREFIX${kind.id}:$packageName"

/** 解析应用级叶子 id；非应用级 id 返回 null。 */
internal fun parseAppConfigLeafId(id: String): Pair<AppConfigKind, String>? {
    if (!id.startsWith(APP_LEAF_PREFIX)) return null
    val rest = id.removePrefix(APP_LEAF_PREFIX)
    val separator = rest.indexOf(':')
    if (separator <= 0 || separator == rest.lastIndex) return null
    val kind = AppConfigKind.entries.firstOrNull { it.id == rest.substring(0, separator) } ?: return null
    return kind to rest.substring(separator + 1)
}

/** 顶层分组，界面上用 SmallTitle（“配置”）统一分割。 */
internal val ConfigSectionGroups: List<ConfigSection> = listOf(
    // 通知 / Toast 为可展开分组：子节点是按应用生成的应用级叶子（见 appConfigSectionTree）。
    ConfigSection(
        id = "notification",
        titleRes = R.string.preset_section_notification,
    ),
    ConfigSection(
        id = "toast",
        titleRes = R.string.preset_section_toast,
    ),
    ConfigSection(
        id = "appearance",
        titleRes = R.string.appearance,
        children = listOf(
            ConfigSection(
                id = "appearance_size",
                titleRes = R.string.appearance_size,
                exactKeys = listOf(
                    "pref_island_height",
                    "pref_island_top_offset",
                    "pref_big_island_max_width",
                    "pref_big_island_min_width",
                    "pref_small_island_width",
                    "pref_small_island_horizontal_offset",
                    "pref_expand_top_gap",
                    "pref_expand_content_top_gap",
                    "pref_island_corner_radius",
                    "pref_expand_corner_radius",
                ),
            ),
            ConfigSection(
                id = "appearance_background",
                titleRes = R.string.appearance_background,
                keyPrefixes = listOf(
                    "pref_island_bg_",
                    "pref_island_material_",
                    "pref_soft_glass_scene_",
                    "pref_island_blur_",
                    "pref_island_glass_",
                    "pref_island_refraction_",
                ),
            ),
            ConfigSection(
                id = "appearance_text",
                titleRes = R.string.appearance_text,
                exactKeys = listOf(
                    "pref_island_text_scale",
                    "pref_island_text_area_height",
                    "pref_island_text_color_mode",
                    "pref_focus_notification_text_color_mode",
                    "pref_media_notification_text_color_mode",
                    "pref_island_text_weight_percent",
                    "pref_island_text_width_percent",
                    "pref_island_time_width_percent",
                    "pref_island_left_text_gravity",
                    "pref_island_right_text_gravity",
                ),
            ),
            ConfigSection(
                id = "appearance_icon",
                titleRes = R.string.appearance_icon,
                exactKeys = listOf(
                    "pref_island_icon_size",
                    "pref_round_icon_radius",
                    "pref_round_icon",
                    "pref_island_icon_padding",
                    "pref_island_icon_color_mode",
                ),
            ),
            ConfigSection(
                id = "appearance_outline",
                titleRes = R.string.appearance_outline,
                exactKeys = listOf(
                    "pref_island_outline_mode",
                    "pref_focus_outline_mode",
                    "pref_small_island_glow",
                    "pref_outer_glow_range",
                    "pref_outer_glow_single_color",
                    "pref_outer_glow_base_color",
                ),
            ),
            ConfigSection(
                id = "appearance_animation",
                titleRes = R.string.appearance_animation,
                keyPrefixes = listOf(
                    "pref_expand_animation_",
                    "pref_expand_collapse_",
                ),
            ),
            ConfigSection(
                id = "appearance_more_ui",
                titleRes = R.string.appearance_more_ui,
                exactKeys = listOf(
                    "pref_island_mini_bar_behavior",
                    "pref_notification_mini_bar_behavior",
                    "pref_island_behavior_style",
                    "pref_island_indicator_color",
                    "pref_island_indicator_gap",
                    "pref_island_indicator_angle",
                    "pref_island_indicator_width",
                ),
            ),
        ),
    ),
    ConfigSection(
        id = "theme",
        titleRes = R.string.theme,
        exactKeys = listOf(
            PREF_GLASS_EFFECTS_ENABLED,
            PREF_UI_GLASS_ENABLED,
            PREF_UI_GLASS_TRANSPARENCY,
            PREF_UI_GLASS_BLUR_RADIUS,
            PREF_CARD_GLASS_ENABLED,
            PREF_CARD_GLASS_TRANSPARENCY,
            PREF_CARD_GLASS_BLUR_RADIUS,
            PREF_NAVIGATION_BAR_GLASS_ENABLED,
            PREF_NAVIGATION_BAR_GLASS_TRANSPARENCY,
            PREF_NAVIGATION_BAR_GLASS_BLUR_RADIUS,
            PREF_TOP_BAR_GLASS_ENABLED,
            PREF_WALLPAPER_BLUR_RADIUS,
            PREF_WALLPAPER_BRIGHTNESS,
            PREF_WALLPAPER_DARK_BRIGHTNESS,
            PREF_NAVIGATION_BAR_STYLE,
            PREF_FLOATING_NAVIGATION_BAR,
            PREF_LIQUID_GLASS_NAVIGATION_BAR,
        ),
    ),
    ConfigSection(
        id = "ai",
        titleRes = R.string.ai_summary,
        // AI 通知：显式排除 pref_ai_api_key，避免泄露密钥。
        exactKeys = listOf(
            "pref_ai_enabled",
            "pref_ai_prompt",
            "pref_ai_prompt_in_user",
            "pref_ai_custom_fields",
            "pref_ai_timeout",
            "pref_ai_temperature",
            "pref_ai_max_tokens",
            "pref_ai_trigger_char_count",
            "pref_ai_url",
            "pref_ai_model",
        ),
    ),
    ConfigSection(
        id = "filter_rules",
        titleRes = R.string.filter_rules,
        exactKeys = listOf(
            "pref_app_blacklist",
            "pref_scene_foreground_packages",
            "pref_scene_excluded_foreground_packages",
        ),
        keyPrefixes = listOf("pref_scene_foreground_"),
    ),
    ConfigSection(
        id = "default_config",
        titleRes = R.string.default_config,
        keyPrefixes = listOf("pref_default_"),
    ),
    ConfigSection(
        id = "hide_behavior",
        titleRes = R.string.hide_behavior,
        keyPrefixes = listOf("pref_temp_hide_"),
    ),
    ConfigSection(
        id = "keep_island",
        titleRes = R.string.always_on_island,
        keyPrefixes = listOf("pref_keep_island_"),
        excludedKeys = setOf(PrivacyIslandOptions.ENABLED_KEY, PrivacyIslandOptions.KEY),
    ),
    ConfigSection(
        id = "cat_den",
        titleRes = R.string.cat_den_title,
        exactKeys = listOf(
            CatDenSettings.SHOW_ON_ISLAND,
            CatDenSettings.QUIET,
            CatDenSettings.DISPLAY_MODE,
            CatDenSettings.EXPANDABLE,
            CatDenSettings.FIXED_WIDTH_ENABLED,
            CatDenSettings.FIXED_WIDTH,
            CatDenSettings.SHOW_IN_BOTTOM_BAR,
        ),
    ),
    ConfigSection(
        id = "other",
        titleRes = R.string.other,
        exactKeys = listOf(
            "pref_scene_dnd",
            "pref_fullscreen_behavior",
            "pref_landscape_behavior",
            "pref_expanded_collapse_action",
            "pref_big_island_collapse_action",
            "pref_island_swipe_ignore_ongoing",
            "pref_marquee_feature",
            "pref_marquee_speed",
        ),
    ),
    ConfigSection(
        id = "extensions",
        titleRes = R.string.settings_extensions,
        children = listOf(
            ConfigSection(
                id = "ext_more_islands",
                titleRes = R.string.more_islands,
                children = listOf(
                    ConfigSection(
                        id = "ext_bluetooth_island",
                        titleRes = R.string.bluetooth_island,
                        keyPrefixes = listOf("pref_bluetooth_island"),
                    ),
                    ConfigSection(
                        id = "ext_heart_rate_island",
                        titleRes = R.string.heart_rate_island,
                        keyPrefixes = listOf("pref_heart_rate_island"),
                    ),
                    ConfigSection(
                        id = "ext_charge_island",
                        titleRes = R.string.charge_island,
                        keyPrefixes = listOf("pref_charge_island"),
                    ),
                    ConfigSection(
                        id = "ext_face_unlock_island",
                        titleRes = R.string.face_unlock_island,
                        keyPrefixes = listOf("pref_face_unlock_island"),
                    ),
                    ConfigSection(
                        id = "ext_music_island_spectrum",
                        titleRes = R.string.music_island,
                        keyPrefixes = listOf("pref_music_island_spectrum"),
                    ),
                    ConfigSection(
                        id = "ext_privacy_island",
                        titleRes = R.string.keep_island_privacy_hint,
                        exactKeys = listOf(PrivacyIslandOptions.ENABLED_KEY, PrivacyIslandOptions.KEY),
                    ),
                ),
            ),
            ConfigSection(
                id = "ext_system_ui",
                titleRes = R.string.system_ui,
                // 这里按功能拆成独立叶子，应用某个功能预设时不再重置其他扩展功能。
                children = listOf(
                    ConfigSection(
                        id = "ext_system_ui_effect_level",
                        titleRes = R.string.ext_system_ui_effect_level,
                        exactKeys = listOf(SystemUiEffectLevel.KEY),
                    ),
                    ConfigSection(
                        id = "ext_smooth_island",
                        titleRes = R.string.smooth_island,
                        exactKeys = listOf(
                            "pref_smooth_island",
                            "pref_smooth_island_smoothing",
                        ),
                    ),
                    ConfigSection(
                        id = "ext_focus_unlock",
                        titleRes = R.string.ext_unlock_all_focus,
                        exactKeys = listOf("pref_unlock_all_focus"),
                    ),
                    ConfigSection(
                        id = "ext_status_bar_scroll_to_top",
                        titleRes = R.string.ext_status_bar_scroll_to_top,
                        exactKeys = listOf(StatusBarScrollToTopMode.KEY),
                    ),
                    ConfigSection(
                        id = "ext_disable_status_bar_privacy_dot",
                        titleRes = R.string.ext_disable_status_bar_privacy_dot,
                        exactKeys = listOf("pref_disable_status_bar_privacy_dot"),
                    ),
                    ConfigSection(
                        id = "ext_face_unlock_icon",
                        titleRes = R.string.ext_hide_face_icon,
                        exactKeys = listOf("pref_hide_lockscreen_face_unlock_icon"),
                    ),
                    ConfigSection(
                        id = "ext_small_icon",
                        titleRes = R.string.ext_small_icon,
                        exactKeys = listOf(
                            "pref_small_island_icon_adjustment",
                            "pref_small_island_icon_opacity",
                        ),
                    ),
                    ConfigSection(
                        id = "ext_wifi_tile",
                        titleRes = R.string.ext_wifi_tile_disconnect,
                        exactKeys = listOf("pref_wifi_tile_disconnect_only"),
                    ),
                    ConfigSection(
                        id = "ext_ble_unlock_toast",
                        titleRes = R.string.ext_disable_ble_unlock_toast,
                        exactKeys = listOf("pref_disable_bluetooth_unlock_toast"),
                    ),
                    ConfigSection(
                        id = "ext_lockscreen_negative_page",
                        titleRes = R.string.ext_lockscreen_negative_page,
                        keyPrefixes = listOf("pref_lockscreen_negative_page_"),
                        exactKeys = listOf("pref_lockscreen_device_center"),
                    ),
                ),
            ),
            ConfigSection(
                id = "ext_settings",
                titleRes = R.string.system_settings,
                keyPrefixes = listOf("pref_settings_home_entry"),
            ),
            ConfigSection(
                id = "ext_security_center",
                titleRes = R.string.security_center,
                exactKeys = listOf(
                    "pref_clipboard_toast_conversion",
                    "pref_clipboard_optimize_island_style",
                ),
            ),
            ConfigSection(
                id = "ext_xmsf",
                titleRes = R.string.xmsf,
                exactKeys = listOf("pref_unlock_focus_auth"),
            ),
            ConfigSection(
                id = "ext_screen_recorder",
                titleRes = R.string.screen_recorder,
                keyPrefixes = listOf("pref_screen_recorder_"),
            ),
            ConfigSection(
                id = "ext_screenshot",
                titleRes = R.string.ext_screenshot,
                exactKeys = listOf(
                    "pref_screenshot_temp_hide",
                    "pref_screenshot_lead_ms",
                ),
            ),
            ConfigSection(
                id = "ext_download_manager",
                titleRes = R.string.download_manager,
                exactKeys = listOf(
                    "pref_resume_notification",
                    "pref_download_show_task_icon",
                ),
            ),
            ConfigSection(
                id = "ext_home_assistant",
                titleRes = R.string.ext_home_assistant,
                // 不含 pref_home_assistant_token：访问令牌与 AI 密钥同级，绝不进预设导出。
                exactKeys = listOf(
                    "pref_home_assistant",
                    "pref_home_assistant_url",
                    "pref_home_assistant_subscriptions",
                    "pref_home_assistant_screen_off_power_save",
                    "pref_home_assistant_display_seconds",
                ),
            ),
        ),
    ),
)

/** 在整棵注册树中按 id 查找节点（含嵌套）。 */
internal fun findConfigSection(id: String): ConfigSection? =
    ConfigSectionGroups.firstNotNullOfOrNull { it.find(id) }
