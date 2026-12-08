package io.github.hyperisland.xposed

import android.content.SharedPreferences
import io.github.hyperisland.data.RemotePrefsRouting
import io.github.libxposed.api.XposedModule
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * 基于 RemotePreferences 的配置管理器。RemotePreferences 打开时会初始化整组数据，
 * 所以配置被拆为一个小 core 组和多个 shard，避免单次 Binder 事务超过缓冲区。
 */
object ConfigManager {

    private const val TAG = "HyperIsland[ConfigManager]"
    /** Flutter shared_preferences 存储 double 时使用的 Base64 前缀（不需要解码，直接截取）。 */
    private const val DOUBLE_PREFIX_ENCODED = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu"

    @Volatile private var corePrefs: SharedPreferences? = null
    @Volatile private var initialized = false
    @Volatile private var module: XposedModule? = null

    private val shardPrefs = AtomicReferenceArray<SharedPreferences>(RemotePrefsRouting.SHARD_COUNT)
    private val appConfigCache = ConcurrentHashMap<String, CachedAppConfig>()

    @Volatile private var appPackagesCache = AppPackagesCache("", emptyList())

    private val changeListeners = mutableListOf<() -> Unit>()
    private val matchingChangeListeners = mutableListOf<Pair<(String) -> Boolean, () -> Unit>>()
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
            val p = module.getRemotePreferences(RemotePrefsRouting.CORE_NAME)
            p.registerOnSharedPreferenceChangeListener(prefsListener)
            corePrefs = p
            this.module = module
            initialized = true
            keyedChangeListeners.keys.forEach { prefsForKey(it.removePrefix(RemotePrefsRouting.KEY_PREFIX)) }
            module.log { "$TAG: remote prefs '${RemotePrefsRouting.CORE_NAME}' loaded" }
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
        prefsForKey(key)
    }

    /** Observe matching keys in groups already used by the feature. */
    @Synchronized
    fun addChangeListenerMatching(matches: (String) -> Boolean, listener: () -> Unit) {
        matchingChangeListeners += matches to listener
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
    fun getDouble(key: String, default: Double): Double =
        numericValue(key)?.toDouble() ?: default

    fun getFloat(key: String, default: Float): Float =
        numericValue(key)?.toFloat() ?: default

    private fun numericValue(key: String): Number? {
        val value = appConfigValue(key) ?: try {
            val prefs = prefsForKey(key)
            try {
                prefs?.getString(fk(key), null)
            } catch (_: ClassCastException) {
                prefs?.getFloat(fk(key), Float.NaN)
            }
        } catch (_: ClassCastException) {
            null
        }
        return when (value) {
            is Number -> value
            is String -> value.removePrefix(DOUBLE_PREFIX_ENCODED).trim().toDoubleOrNull()
            else -> null
        }
    }

    fun contains(key: String): Boolean = when (appConfigValue(key)) {
        AppConfigMissing -> false
        null -> prefsForKey(key)?.contains(fk(key)) ?: false
        else -> true
    }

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

    private fun fk(key: String) = "${RemotePrefsRouting.KEY_PREFIX}$key"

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
        val rawKey = key.removePrefix(RemotePrefsRouting.KEY_PREFIX)
        if (rawKey.startsWith("pref_app_config_")) {
            appConfigCache.remove(rawKey.removePrefix("pref_app_config_"))
        }
        if (rawKey == "pref_generic_whitelist") {
            appPackagesCache = AppPackagesCache("", emptyList())
        }
    }

    private fun prefsForKey(key: String): SharedPreferences? {
        val index = RemotePrefsRouting.shardIndexForKey(key) ?: return corePrefs
        shardPrefs.get(index)?.let { return it }
        val m = module ?: return null
        return synchronized(this) {
            shardPrefs.get(index) ?: try {
                val name = RemotePrefsRouting.shardName(index)
                m.getRemotePreferences(name).also { prefs ->
                    prefs.registerOnSharedPreferenceChangeListener(prefsListener)
                    shardPrefs.set(index, prefs)
                    m.log { "$TAG: remote prefs '$name' loaded" }
                }
            } catch (e: Throwable) {
                m.logError("$TAG: shard $index load failed: ${e.message}")
                null
            }
        }
    }

    private fun notifyListeners(key: String? = null) {
        val listeners = synchronized(this) {
            val rawKey = key?.removePrefix(RemotePrefsRouting.KEY_PREFIX)
            val matching = matchingChangeListeners.mapNotNull { (matches, listener) ->
                listener.takeIf { rawKey == null || matches(rawKey) }
            }
            changeListeners + matching + if (key == null) keyedChangeListeners.values.flatten()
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
}
