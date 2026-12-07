package io.github.hyperisland.xposed

import android.content.SharedPreferences
import io.github.hyperisland.pet.CatDenSettings
import io.github.hyperisland.utils.IslandWidthPreferences
import io.github.libxposed.api.XposedModule
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 基于 RemotePreferences 的配置管理器。RemotePreferences 打开时会初始化整组数据，
 * 所以配置被拆为一个小 core 组和多个 shard，避免单次 Binder 事务超过缓冲区。
 */
object ConfigManager {

    private const val TAG = "HyperIsland[ConfigManager]"
    private const val FLUTTER_KEY_PREFIX = "flutter."
    private const val PREFS_CORE = "HyperIslandXposedCore"
    private const val PREFS_SHARD_PREFIX = "HyperIslandXposedShard"
    private const val SHARD_COUNT = 32
    /** Flutter shared_preferences 存储 double 时使用的 Base64 前缀（不需要解码，直接截取）。 */
    private const val DOUBLE_PREFIX_ENCODED = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu"

    @Volatile private var corePrefs: SharedPreferences? = null
    @Volatile private var initialized = false
    @Volatile private var module: XposedModule? = null

    private val shardPrefs = arrayOfNulls<SharedPreferences>(SHARD_COUNT)
    private val appConfigCache = ConcurrentHashMap<String, CachedAppConfig>()

    @Volatile private var appPackagesCache = AppPackagesCache("", emptyList())

    private val changeListeners = mutableListOf<() -> Unit>()
    private val keyedChangeListeners = mutableMapOf<String, MutableList<() -> Unit>>()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        module?.log { "$TAG: prefs changed: key=$key" }
        invalidateCaches(key)
        notifyListeners(key)
    }

    /**
     * 初始化：直接通过 [XposedModule.getRemotePreferences] 同步获取远程 SharedPreferences。
     * 幂等，多次调用只执行一次。
     */
    @Synchronized
    fun init(module: XposedModule) {
        if (initialized) return
        try {
            val p = module.getRemotePreferences(PREFS_CORE)
            p.registerOnSharedPreferenceChangeListener(prefsListener)
            corePrefs = p
            this.module = module
            initialized = true
            module.log { "$TAG: remote prefs '$PREFS_CORE' loaded" }
            notifyListeners()
        } catch (e: UnsupportedOperationException) {
            module.logWarn("$TAG: init failed: embedded framework, remote prefs unavailable")
            initialized = true
        } catch (e: Throwable) {
            module.logError("$TAG: init failed: ${e.message}")
            initialized = true
        }
    }

    /** 注册配置变化回调，Prefs 每次变更后触发（调用方负责只注册一次）。 */
    @Synchronized
    fun addChangeListener(listener: () -> Unit) {
        changeListeners += listener
    }

    @Synchronized
    fun addChangeListener(key: String, listener: () -> Unit) {
        keyedChangeListeners.getOrPut(fk(key), ::mutableListOf).add(listener)
    }

    // ── 类型化读取 ──────────────────────────────────────────────────────────────

    fun getBoolean(key: String, default: Boolean): Boolean =
        try {
            when (val value = appConfigValue(key)) {
                AppConfigMissing -> default
                null -> prefsForKey(key)?.getBoolean(fk(key), default) ?: default
                is Boolean -> value
                is String -> value.equals("true", ignoreCase = true)
                else -> default
            }
        }
        catch (_: ClassCastException) { default }

    fun getString(key: String, default: String = ""): String =
        try {
            when (val value = appConfigValue(key)) {
                AppConfigMissing -> default
                null -> prefsForKey(key)?.getString(fk(key), default) ?: default
                else -> value.toString()
            }
        }
        catch (_: ClassCastException) { default }

    /**
     * Flutter 的 int 在 Android SharedPreferences 中以 Long 存储，
     * 优先用 getLong 读取再转换，若类型不符再尝试 getInt。
     */
    fun getInt(key: String, default: Int): Int =
        try {
            when (val value = appConfigValue(key)) {
                AppConfigMissing -> default
                null -> prefsForKey(key)?.getLong(fk(key), default.toLong())?.toInt() ?: default
                is Number -> value.toInt()
                is String -> value.toIntOrNull() ?: default
                else -> default
            }
        }
        catch (_: ClassCastException) {
            try { prefsForKey(key)?.getInt(fk(key), default) ?: default }
            catch (_: ClassCastException) { default }
        }

    /**
     * Flutter 的 double 在 Android SharedPreferences 中以特定前缀 + 明文值存储，
     * 格式为 "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu" + value。
     * 直接截取前缀后的字符串即可获取实际 double 值。
     */
    fun getDouble(key: String, default: Double): Double {
        val raw = try { prefsForKey(key)?.getString(fk(key), null) } catch (_: Throwable) { null }
            ?: return default
        return try {
            if (raw.startsWith(DOUBLE_PREFIX_ENCODED)) {
                raw.substring(DOUBLE_PREFIX_ENCODED.length).trim().toDoubleOrNull() ?: default
            } else {
                raw.toDoubleOrNull() ?: default
            }
        } catch (_: Throwable) { default }
    }

    /**
     * Flutter 的 double 在 Android SharedPreferences 中以 String 存储，
     * 优先用 getString 读取再转换，若失败再尝试 getFloat。
     */
    fun getFloat(key: String, default: Float): Float =
        try {
            val prefs = prefsForKey(key)
            val raw = prefs?.getString(fk(key), null)
            if (raw != null && raw.startsWith(DOUBLE_PREFIX_ENCODED)) {
                raw.substring(DOUBLE_PREFIX_ENCODED.length).trim().toFloatOrNull() ?: default
            } else {
                raw?.toFloatOrNull() ?: prefs?.getFloat(fk(key), default) ?: default
            }
        }
        catch (_: ClassCastException) { default }

    fun contains(key: String): Boolean =
        prefsForKey(key)?.contains(fk(key)) ?: false

    fun isDebugLogEnabled(): Boolean = getBoolean("pref_debug_log", false)

    /** 调试模式总开关：关闭时调试类 Hook 一个都不注册。 */
    fun isDebugModeEnabled(): Boolean = getBoolean("pref_debug_mode", false)

    /**
     * 「Hook 管理」里被强制停用的 Hook 简单类名集合（逗号分隔的单个字符串）。
     * 总开关关闭时由调用方忽略本集合，这里不重复判断。
     */
    fun disabledDebugHooks(): Set<String> =
        getString("pref_debug_disabled_hooks", "")
            .split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    fun isDebugHookDisabled(name: String): Boolean =
        name.isNotEmpty() && name in disabledDebugHooks()

    /** 供同进程内其他组件（如 template）获取 module 引用以写日志。 */
    fun module(): XposedModule? = module

    // ── 内部实现 ────────────────────────────────────────────────────────────────

    private fun fk(key: String) = "$FLUTTER_KEY_PREFIX$key"

    private fun appConfigValue(key: String): Any? {
        parseAppField(key, TOAST_FIELDS)?.let { field ->
            val config = appConfigJson(field.pkg) ?: return null
            return config.optJSONObject("toast")?.opt(field.name)?.takeUnless { it == JSONObject.NULL }
                ?: AppConfigMissing
        }
        parseAppField(key, NOTIFICATION_FIELDS)?.let { field ->
            val config = appConfigJson(field.pkg) ?: return null
            return config.optJSONObject("notification")?.opt(field.name)?.takeUnless { it == JSONObject.NULL }
                ?: AppConfigMissing
        }
        if (key.startsWith("pref_channels_")) {
            val pkg = key.removePrefix("pref_channels_")
            val config = appConfigJson(pkg) ?: return null
            val enabled = config.optJSONObject("channels")?.optJSONArray("enabled")
                ?: return AppConfigMissing
            return (0 until enabled.length()).joinToString(",") { enabled.optString(it) }
        }
        parseChannelField(key)?.let { field ->
            val config = appConfigJson(field.pkg) ?: return null
            val settings = config.optJSONObject("channels")
                ?.optJSONObject("settings")
                ?.optJSONObject(field.channelId)
                ?: return AppConfigMissing
            return settings.opt(field.name)?.takeUnless { it == JSONObject.NULL } ?: AppConfigMissing
        }
        return null
    }

    private fun appConfigJson(pkg: String): JSONObject? {
        val prefKey = "pref_app_config_$pkg"
        val raw = try {
            prefsForKey(prefKey)?.getString(fk(prefKey), null)
        } catch (_: Throwable) {
            null
        } ?: run {
            appConfigCache.remove(pkg)
            return null
        }
        appConfigCache[pkg]?.takeIf { it.raw == raw }?.let { return it.json }
        return try {
            JSONObject(raw).also { appConfigCache[pkg] = CachedAppConfig(raw, it) }
        } catch (_: Throwable) {
            appConfigCache.remove(pkg)
            null
        }
    }

    private fun parseAppField(key: String, fields: Map<String, String>): AppField? {
        for ((prefix, name) in fields.entries.sortedByDescending { it.key.length }) {
            if (key.startsWith(prefix)) return AppField(key.removePrefix(prefix), name)
        }
        return null
    }

    private fun parseChannelField(key: String): ChannelField? {
        for ((prefix, name) in CHANNEL_FIELDS.entries.sortedByDescending { it.key.length }) {
            if (!key.startsWith(prefix)) continue
            val rest = key.removePrefix(prefix)
            val pkg = appPackages().firstOrNull { rest == it || rest.startsWith("${it}_") }
                ?: continue
            if (rest.length <= pkg.length + 1) continue
            return ChannelField(pkg, rest.substring(pkg.length + 1), name)
        }
        return null
    }

    private fun appPackages(): List<String> {
        val csv = try { prefsForKey("pref_generic_whitelist")?.getString(fk("pref_generic_whitelist"), "") }
        catch (_: Throwable) { "" }
        val normalized = csv.orEmpty()
        appPackagesCache.takeIf { it.raw == normalized }?.let { return it.packages }
        return normalized.split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
            .toList()
            .also { appPackagesCache = AppPackagesCache(normalized, it) }
    }

    private fun invalidateCaches(key: String?) {
        if (key == null) {
            appConfigCache.clear()
            appPackagesCache = AppPackagesCache("", emptyList())
            return
        }
        val rawKey = key.removePrefix(FLUTTER_KEY_PREFIX)
        if (rawKey.startsWith("pref_app_config_")) {
            appConfigCache.remove(rawKey.removePrefix("pref_app_config_"))
        }
        if (rawKey == "pref_generic_whitelist") {
            appPackagesCache = AppPackagesCache("", emptyList())
        }
    }

    private fun prefsForKey(key: String): SharedPreferences? {
        if (isCoreKey(key)) return corePrefs
        val index = shardForKey(fk(key))
        shardPrefs[index]?.let { return it }
        val m = module ?: return null
        return synchronized(this) {
            shardPrefs[index] ?: try {
                m.getRemotePreferences("$PREFS_SHARD_PREFIX$index").also { prefs ->
                    prefs.registerOnSharedPreferenceChangeListener(prefsListener)
                    shardPrefs[index] = prefs
                    m.log { "$TAG: remote prefs '$PREFS_SHARD_PREFIX$index' loaded" }
                }
            } catch (e: Throwable) {
                m.logError("$TAG: shard $index load failed: ${e.message}")
                null
            }
        }
    }

    private fun isCoreKey(key: String): Boolean {
        return key in CORE_PREF_KEYS || key.startsWith("pref_scene_surface_") ||
            key.startsWith("pref_expand_animation_") || key.startsWith("pref_expand_collapse_") ||
            key == "pref_expand_top_gap" || key == "pref_expand_content_top_gap"
    }

    private fun shardForKey(key: String): Int {
        return (key.hashCode() and Int.MAX_VALUE) % SHARD_COUNT
    }

    private fun notifyListeners(key: String? = null) {
        val listeners = synchronized(this) {
            changeListeners + if (key == null) keyedChangeListeners.values.flatten()
            else keyedChangeListeners[key].orEmpty()
        }
        listeners.forEach { runCatching { it() } }
    }

    private data class AppField(val pkg: String, val name: String)
    private data class ChannelField(val pkg: String, val channelId: String, val name: String)
    private data class CachedAppConfig(val raw: String, val json: JSONObject)
    private data class AppPackagesCache(val raw: String, val packages: List<String>)
    private object AppConfigMissing

    private val TOAST_FIELDS = linkedMapOf(
        "pref_toast_forward_" to "forward",
        "pref_toast_block_" to "block",
        "pref_toast_show_notification_" to "show_notification",
        "pref_toast_show_island_icon_" to "show_island_icon",
        "pref_toast_first_float_" to "first_float",
        "pref_toast_enable_float_" to "enable_float",
        "pref_toast_preserve_small_icon_" to "preserve_small_icon",
        "pref_toast_marquee_" to "marquee",
        "pref_toast_marquee_auto_hide_" to "marquee_auto_hide",
        "pref_toast_timeout_" to "timeout",
        "pref_toast_highlight_color_" to "highlight_color",
        "pref_toast_dynamic_highlight_color_" to "dynamic_highlight_color",
        "pref_toast_show_left_highlight_" to "show_left_highlight",
        "pref_toast_show_right_highlight_" to "show_right_highlight",
        "pref_toast_outer_glow_" to "outer_glow",
        "pref_toast_out_effect_color_" to "out_effect_color",
        "pref_toast_island_outer_glow_" to "island_outer_glow",
        "pref_toast_island_outer_glow_color_" to "island_outer_glow_color",
        "pref_toast_filter_mode_" to "filter_mode",
        "pref_toast_filter_whitelist_keywords_" to "whitelist_keywords",
        "pref_toast_filter_blacklist_keywords_" to "blacklist_keywords"
    )

    private val NOTIFICATION_FIELDS = linkedMapOf(
        "pref_media_island_enabled_" to "enabled",
        "pref_media_island_normal_notification_" to "normal_notification",
        "pref_media_island_show_island_" to "show_island",
        "pref_media_outer_glow_" to "outer_glow",
        "pref_media_out_effect_color_" to "out_effect_color",
        "pref_media_island_outer_glow_" to "island_outer_glow",
        "pref_media_island_outer_glow_color_" to "island_outer_glow_color"
    )

    private val CHANNEL_FIELDS = linkedMapOf(
        "pref_channel_template_" to "template",
        "pref_channel_renderer_" to "renderer",
        "pref_channel_icon_" to "icon",
        "pref_channel_focus_" to "focus",
        "pref_channel_show_notification_" to "show_notification",
        "pref_channel_status_bar_icon_" to "status_bar_icon",
        "pref_channel_show_island_icon_" to "show_island_icon",
        "pref_channel_first_float_" to "first_float",
        "pref_channel_enable_float_" to "enable_float",
        "pref_channel_timeout_" to "timeout",
        "pref_channel_marquee_" to "marquee",
        "pref_channel_marquee_auto_hide_" to "marquee_auto_hide",
        "pref_channel_restore_lockscreen_" to "restore_lockscreen",
        "pref_channel_highlight_color_" to "highlight_color",
        "pref_channel_dynamic_highlight_color_" to "dynamic_highlight_color",
        "pref_channel_show_left_highlight_" to "show_left_highlight",
        "pref_channel_show_right_highlight_" to "show_right_highlight",
        "pref_channel_show_left_narrow_font_" to "show_left_narrow_font",
        "pref_channel_show_right_narrow_font_" to "show_right_narrow_font",
        "pref_channel_outer_glow_" to "outer_glow",
        "pref_channel_island_outer_glow_" to "island_outer_glow",
        "pref_channel_island_outer_glow_color_" to "island_outer_glow_color",
        "pref_channel_out_effect_color_" to "out_effect_color",
        "pref_channel_focus_custom_" to "focus_custom",
        "pref_channel_island_custom_" to "island_custom",
        "pref_channel_aod_text_" to "aod_text",
        "pref_channel_aod_custom_" to "aod_custom",
        "pref_channel_filter_mode_" to "filter_mode",
        "pref_channel_filter_whitelist_keywords_" to "whitelist_keywords",
        "pref_channel_filter_blacklist_keywords_" to "blacklist_keywords",
        "pref_channel_island_enabled_" to "island_enabled"
    )

    private val CORE_PREF_KEYS = setOf(
        "pref_show_welcome",
        "pref_resume_notification",
        "pref_download_show_task_icon",
        "pref_screen_recorder_island",
        "pref_screen_recorder_immediate_start",
        "pref_screen_recorder_icon_style",
        "pref_settings_home_entry",
        "pref_settings_home_entry_position",
        "pref_settings_home_entry_same_group",
        "pref_settings_home_entry_icon_style",
        "pref_bluetooth_island",
        "pref_bluetooth_island_show_device_name",
        "pref_bluetooth_island_display_duration_seconds",
        "pref_bluetooth_island_outer_glow",
        "pref_bluetooth_island_outer_glow_color",
        "pref_bluetooth_island_whitelist_enabled",
        "pref_bluetooth_island_whitelist_addresses",
        "pref_wifi_tile_disconnect_only",
        "pref_heart_rate_island",
        "pref_heart_rate_island_read_mode",
        "pref_heart_rate_island_device_address",
        "pref_heart_rate_island_device_name",
        "pref_heart_rate_island_show_unit",
        "pref_round_icon",
        "pref_round_icon_radius",
        "pref_island_icon_size",
        "pref_island_icon_padding",
        "pref_marquee_feature",
        "pref_marquee_speed",
        "pref_big_island_max_width",
        "pref_big_island_min_width",
        "pref_smooth_island",
        "pref_smooth_island_smoothing",
        "pref_island_outline_mode",
        "pref_focus_outline_mode",
        "pref_small_island_glow",
        "pref_outer_glow_range",
        "pref_outer_glow_single_color",
        "pref_outer_glow_base_color",
        "pref_unlock_all_focus",
        "pref_unlock_focus_auth",
        "pref_charge_island",
        "pref_charge_island_blocked",
        "pref_charge_island_left_mode",
        "pref_charge_island_right_mode",
        "pref_charge_island_duration_mode",
        "pref_charge_island_duration_seconds",
        "pref_charge_island_outer_glow",
        "pref_face_unlock_island",
        "pref_face_unlock_island_first_float",
        "pref_face_unlock_island_animation_style",
        "pref_face_unlock_island_keep_until_keyguard_hidden",
        "pref_music_island_spectrum",
        "pref_music_island_spectrum_color_mode",
        "pref_music_island_spectrum_gradient_start",
        "pref_music_island_spectrum_gradient_end",
        "pref_music_island_spectrum_bar_count",
        "pref_home_assistant",
        "pref_home_assistant_url",
        "pref_home_assistant_token",
        "pref_home_assistant_subscriptions",
        "pref_home_assistant_screen_off_power_save",
        "pref_home_assistant_display_seconds",
        "pref_hide_lockscreen_face_unlock_icon",
        "pref_lockscreen_negative_page_mode",
        "pref_lockscreen_negative_page_enabled",
        "pref_lockscreen_negative_page_dim_enabled",
        "pref_lockscreen_negative_page_dim_amount",
        "pref_lockscreen_negative_page_title",
        "pref_default_first_float",
        "pref_default_enable_float",
        "pref_default_show_island_icon",
        "pref_default_marquee",
        "pref_default_marquee_auto_hide",
        "pref_default_focus_notif",
        "pref_default_suppress_heads_up",
        "pref_default_aod_text",
        "pref_default_dynamic_highlight_color",
        "pref_default_outer_glow",
        "pref_default_island_outer_glow",
        "pref_default_force_outer_glow",
        "pref_default_force_island_outer_glow",
        "pref_default_out_effect_color",
        "pref_default_island_outer_glow_color",
        "pref_default_restore_lockscreen",
        "pref_default_status_bar_icon",
        "pref_default_timeout",
        "pref_fullscreen_behavior",
        "pref_landscape_behavior",
        "pref_scene_dnd",
        "pref_scene_fullscreen",
        "pref_scene_landscape",
        "pref_expanded_collapse_action",
        "pref_big_island_collapse_action",
        "pref_island_swipe_ignore_ongoing",
        "pref_ai_enabled",
        "pref_ai_prompt_in_user",
        "pref_ai_custom_fields",
        "pref_ai_timeout",
        "pref_ai_temperature",
        "pref_ai_max_tokens",
        "pref_ai_trigger_char_count",
        "pref_island_height",
        "pref_island_text_area_height",
        "pref_island_top_offset",
        "pref_island_text_color_mode",
        "pref_focus_notification_text_color_mode",
        "pref_media_notification_text_color_mode",
        "pref_island_blur_small_enabled",
        "pref_island_blur_small_radius",
        "pref_island_blur_small_color",
        "pref_island_blur_big_enabled",
        "pref_island_blur_big_radius",
        "pref_island_blur_big_color",
        "pref_island_blur_expand_enabled",
        "pref_island_blur_expand_radius",
        "pref_island_blur_expand_color",
        "pref_island_glass_enabled",
        "pref_island_glass_small_enabled",
        "pref_island_glass_big_enabled",
        "pref_island_glass_expand_enabled",
        "pref_island_glass_edge_width",
        "pref_island_glass_refraction",
        "pref_island_glass_highlight",
        "pref_island_glass_shadow",
        "pref_island_glass_light_direction",
        "pref_island_glass_dispersion",
        "pref_island_glass_gyroscope",
        "pref_island_glass_hdr_highlight",
        "pref_island_glass_true_refraction",
        "pref_island_refraction_small_enabled",
        "pref_island_refraction_big_enabled",
        "pref_island_refraction_expand_enabled",
        "pref_island_glass_capture_fps",
        "pref_island_glass_capture_quality",
        "pref_keep_island",
        "pref_keep_island_show_notification",
        "pref_keep_island_auto_hide",
        "pref_keep_island_hide_landscape",
        IslandWidthPreferences.KEEP_ENABLED_KEY,
        IslandWidthPreferences.KEEP_WIDTH_KEY,
        CatDenSettings.FIXED_WIDTH_ENABLED,
        CatDenSettings.FIXED_WIDTH,
        "pref_keep_island_highlight_color",
        "pref_keep_island_left_highlight",
        "pref_keep_island_right_highlight",
        "pref_keep_island_left_content",
        "pref_keep_island_right_content",
        "pref_keep_island_carousel_interval_seconds",
        "pref_keep_island_focus_notification",
        "pref_keep_island_focus_content_type",
        "pref_keep_island_expand_text_color_mode",
        "pref_keep_island_notification_title",
        "pref_keep_island_notification_content",
        "pref_keep_island_show_island_icon",
        "pref_keep_island_custom_icon_path",
        "pref_temp_hide_screen_pinning",
        "pref_temp_hide_bouncer_showing",
        "pref_temp_hide_fullscreen",
        "pref_temp_hide_fullscreen_landscape_disable",
        "pref_temp_hide_screen_locked",
        "pref_temp_hide_allow_lockscreen_auto_expand",
        "pref_temp_hide_notification_center",
        "pref_temp_hide_foreground_app",
        "pref_screenshot_temp_hide",
        "pref_screenshot_lead_ms",
        "pref_ui_glass_enabled",
        "pref_ui_glass_transparency",
        "pref_ui_glass_blur_radius",
        "pref_debug_log",
        "pref_debug_mode",
        "pref_debug_disabled_hooks"
    )
}
