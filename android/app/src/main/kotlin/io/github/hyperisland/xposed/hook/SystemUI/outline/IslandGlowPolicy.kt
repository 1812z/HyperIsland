package io.github.hyperisland.xposed.hook.SystemUI.outline

import android.app.Notification
import android.graphics.Color
import android.os.Bundle
import android.service.notification.StatusBarNotification
import io.github.hyperisland.utils.getAppIcon
import io.github.hyperisland.utils.resolveDynamicHighlightColor
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.utils.HookUtils
import java.util.concurrent.ConcurrentHashMap

internal const val OWNER_KEY = "hyperisland.owner"
internal const val OWNER_VALUE = "io.github.hyperisland"
internal const val BIG_EFFECT_KEY = "miui.bigIsland.effect.src"
internal const val EFFECT_KEY = "miui.effect.src"
internal const val EFFECT_VALUE = "outer_glow"

internal const val GLOW_MODE_AUTO = 0
internal const val GLOW_MODE_STATUS = 1
internal const val GLOW_MODE_EXPAND = 2

internal data class GlowConfig(
    val effectEnabled: Boolean,
    val colorArgb: Int?,
)

internal data class OwnedGlowTarget(
    val pkg: String,
    val channelId: String,
    val mode: Int,
    val focusGlowEnabled: Boolean,
    val islandGlowEnabled: Boolean,
    val focusOutEffectColor: String?,
    val islandOuterGlowColor: String?,
    val forcedGlobal: Boolean = false,
    val createdAt: Long,
)

internal data class MediaGlowRequest(
    val pkg: String,
    val notificationKey: String?,
    val islandEnabled: Boolean,
    val focusEnabled: Boolean,
    val islandColor: String?,
    val focusColor: String?,
    val updatedAt: Long,
)

private val mediaGlowRequests = ConcurrentHashMap<String, MediaGlowRequest>()

internal fun rememberMediaGlowRequest(
    pkg: String,
    notificationKey: String?,
    islandEnabled: Boolean,
    focusEnabled: Boolean,
    islandColor: String?,
    focusColor: String?,
) {
    val request = MediaGlowRequest(
        pkg = pkg,
        notificationKey = notificationKey,
        islandEnabled = islandEnabled,
        focusEnabled = focusEnabled,
        islandColor = islandColor,
        focusColor = focusColor,
        updatedAt = System.currentTimeMillis(),
    )
    if (islandEnabled || focusEnabled) {
        mediaGlowRequests[pkg] = request
    } else {
        mediaGlowRequests.remove(pkg)
    }
    //log(module, "media glow recorded: pkg=$pkg island=$islandEnabled focus=$focusEnabled")
}

internal fun forgetMediaGlowRequest(pkg: String, notificationKey: String?) {
    mediaGlowRequests.computeIfPresent(pkg) { _, request ->
        request.takeUnless { notificationKey == null || request.notificationKey == notificationKey }
    }
}

internal fun bridgeEffectExtras(source: Bundle, target: Bundle) {
    for (key in arrayOf(
        BIG_EFFECT_KEY,
        EFFECT_KEY,
        OWNER_KEY,
        "hyperisland_source_pkg",
        "hyperisland_channel_id",
        "hyperisland_source_channel",
        "hyperisland_focus_out_effect_color",
        "hyperisland_island_outer_glow_color",
        "hyperisland_dynamic_glow_color",
    )) {
        source.getString(key)?.let { target.putString(key, it) }
    }
}

internal fun hasOwnedGlowRequest(extras: Bundle?, mode: Int): Boolean {
    if (extras == null) return false
    val channelId = extras.getString("hyperisland_channel_id")
        ?: extras.getString("hyperisland_source_channel")
    if (extras.getString(OWNER_KEY) != OWNER_VALUE && channelId != "media") return false
    return when (mode) {
        GLOW_MODE_STATUS ->
            extras.getString(BIG_EFFECT_KEY) == EFFECT_VALUE
        GLOW_MODE_EXPAND ->
            extras.getString(EFFECT_KEY) == EFFECT_VALUE
        else -> false
    }
}

internal fun resolveGlowColorConfig(mode: Int, target: OwnedGlowTarget): GlowConfig {
    val pkg = target.pkg
    val channelId = target.channelId
    return when (mode) {
        GLOW_MODE_STATUS -> GlowConfig(
            effectEnabled = if (target.forcedGlobal) {
                target.islandGlowEnabled
            } else when (channelId) {
                "toast", "media" -> target.islandGlowEnabled
                else -> resolveGlowEnabled(
                    ConfigManager.getString("pref_channel_island_outer_glow_${pkg}_$channelId", "default"),
                    ConfigManager.getString("pref_default_island_outer_glow", "off"),
                )
            },
            colorArgb = parseArgbColor(
                target.islandOuterGlowColor ?: when (channelId) {
                    "media" -> ConfigManager.getString(
                        "pref_media_island_outer_glow_color_$pkg",
                        ConfigManager.getString("pref_default_island_outer_glow_color", ""),
                    )
                    else -> resolveGlowColorValue(
                        mode = ConfigManager.getString("pref_channel_island_outer_glow_${pkg}_$channelId", "default"),
                        fallbackMode = ConfigManager.getString("pref_default_island_outer_glow", "off"),
                        manualColor = ConfigManager.getString(
                            "pref_channel_island_outer_glow_color_${pkg}_$channelId",
                            ConfigManager.getString("pref_default_island_outer_glow_color", ""),
                        ),
                        dynamicColor = ConfigManager.getString(
                            "pref_channel_highlight_color_${pkg}_$channelId",
                            "",
                        ),
                    )
                },
            ),
        )
        GLOW_MODE_EXPAND -> GlowConfig(
            effectEnabled = if (target.forcedGlobal) {
                target.focusGlowEnabled
            } else if (channelId == "toast" || channelId == "media") {
                target.focusGlowEnabled
            } else {
                resolveGlowEnabled(
                    ConfigManager.getString("pref_channel_outer_glow_${pkg}_$channelId", "default"),
                    ConfigManager.getString("pref_default_outer_glow", "off"),
                )
            },
            colorArgb = parseArgbColor(
                target.focusOutEffectColor ?: if (channelId == "media") {
                    ConfigManager.getString(
                        "pref_media_out_effect_color_$pkg",
                        ConfigManager.getString("pref_default_out_effect_color", ""),
                    )
                } else resolveGlowColorValue(
                    mode = ConfigManager.getString("pref_channel_outer_glow_${pkg}_$channelId", "default"),
                    fallbackMode = ConfigManager.getString("pref_default_outer_glow", "off"),
                    manualColor = ConfigManager.getString(
                        "pref_channel_out_effect_color_${pkg}_$channelId",
                        ConfigManager.getString("pref_default_out_effect_color", ""),
                    ),
                    dynamicColor = ConfigManager.getString(
                        "pref_channel_highlight_color_${pkg}_$channelId",
                        "",
                    ),
                ),
            ),
        )
        else -> GlowConfig(false, null)
    }
}

internal fun resolveForcedGlobalGlowTarget(extras: Bundle?, mode: Int): OwnedGlowTarget? {
    val pkg = resolveSourcePkg(extras) ?: ""
    val channelId = resolveSourceChannelId(extras) ?: ""
    val enabled = when (mode) {
        GLOW_MODE_STATUS -> resolveForcedGlowEnabled(
            channelMode = channelSettingOrDefault(
                pkg,
                channelId,
                "pref_channel_island_outer_glow",
            ),
            defaultMode = ConfigManager.getString("pref_default_island_outer_glow", "off"),
            globalKey = "pref_default_force_island_outer_glow",
        )
        GLOW_MODE_EXPAND -> resolveForcedGlowEnabled(
            channelMode = channelSettingOrDefault(
                pkg,
                channelId,
                "pref_channel_outer_glow",
            ),
            defaultMode = ConfigManager.getString("pref_default_outer_glow", "off"),
            globalKey = "pref_default_force_outer_glow",
        )
        else -> false
    }
    if (!enabled) return null
    val effectiveMode = when (mode) {
        GLOW_MODE_STATUS -> resolveConfiguredGlowMode(
            channelSettingOrDefault(pkg, channelId, "pref_channel_island_outer_glow"),
            ConfigManager.getString("pref_default_island_outer_glow", "off"),
        )
        GLOW_MODE_EXPAND -> resolveConfiguredGlowMode(
            channelSettingOrDefault(pkg, channelId, "pref_channel_outer_glow"),
            ConfigManager.getString("pref_default_outer_glow", "off"),
        )
        else -> "off"
    }
    val dynamicColor = extras?.getString("hyperisland_dynamic_glow_color")
    return OwnedGlowTarget(
        pkg = pkg,
        channelId = channelId,
        mode = mode,
        focusGlowEnabled = mode == GLOW_MODE_EXPAND,
        islandGlowEnabled = mode == GLOW_MODE_STATUS,
        focusOutEffectColor = dynamicColor.takeIf {
            mode == GLOW_MODE_EXPAND && effectiveMode == "follow_dynamic"
        },
        islandOuterGlowColor = dynamicColor.takeIf {
            mode == GLOW_MODE_STATUS && effectiveMode == "follow_dynamic"
        },
        forcedGlobal = true,
        createdAt = System.currentTimeMillis(),
    )
}

private fun resolveForcedGlowEnabled(
    channelMode: String,
    defaultMode: String,
    globalKey: String,
): Boolean {
    return when (channelMode.trim().lowercase()) {
        "on", "follow_dynamic" -> true
        "off" -> false
        else -> defaultMode.trim().lowercase() != "off" &&
                ConfigManager.getBoolean(globalKey, false)
    }
}

private fun channelSettingOrDefault(pkg: String, channelId: String, keyPrefix: String): String {
    if (pkg.isBlank() || channelId.isBlank()) return "default"
    return ConfigManager.getString("${keyPrefix}_${pkg}_$channelId", "default")
}

private fun resolveConfiguredGlowMode(channelMode: String, defaultMode: String): String {
    return when (channelMode.trim().lowercase()) {
        "on", "off", "follow_dynamic" -> channelMode.trim().lowercase()
        else -> defaultMode.trim().lowercase()
    }
}

internal fun resolveMediaGlowRequest(extras: Bundle?): MediaGlowRequest? {
    val isMediaState = isMediaAnimationState(extras)
    if (!isMediaState) return null
    val pkg = resolveSourcePkg(extras)
    if (pkg.isNullOrBlank()) return null
    return mediaGlowRequests[pkg]?.takeIf { it.islandEnabled }
}

internal fun resolveMediaFocusGlowTarget(
    extras: Bundle?,
    classLoader: ClassLoader,
): OwnedGlowTarget? {
    val pkg = resolveSourcePkg(extras) ?: return null
    val sbn = resolveStatusBarNotification(extras)
    val request = mediaGlowRequests[pkg]?.takeIf {
        it.focusEnabled
    }
    val isMedia = request != null || extras?.containsKey("miui.focus.param.media") == true ||
            sbn?.notification?.let {
                it.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                        it.extras.getString(Notification.EXTRA_TEMPLATE)
                            ?.contains("MediaStyle", ignoreCase = true) == true
            } == true
    if (!isMedia) return null
    val focusMode = resolveConfiguredGlowMode(
        ConfigManager.getString("pref_media_outer_glow_$pkg", "default"),
        ConfigManager.getString("pref_default_outer_glow", "off"),
    )
    val focusEnabled = request?.focusEnabled ?: (focusMode != "off")
    if (!focusEnabled) return null
    val focusColor = request?.focusColor ?: when (focusMode) {
        "follow_dynamic" -> resolveDynamicGlowColorFromSbn(extras, classLoader, pkg)
        else -> ConfigManager.getString(
            "pref_media_out_effect_color_$pkg",
            ConfigManager.getString("pref_default_out_effect_color", ""),
        ).takeIf { it.isNotBlank() }
    }
    return OwnedGlowTarget(
        pkg = pkg,
        channelId = "media",
        mode = GLOW_MODE_EXPAND,
        focusGlowEnabled = true,
        islandGlowEnabled = request?.islandEnabled == true,
        focusOutEffectColor = focusColor,
        islandOuterGlowColor = request?.islandColor,
        createdAt = System.currentTimeMillis(),
    )
}

private fun resolveDynamicGlowColorFromSbn(
    extras: Bundle?,
    classLoader: ClassLoader,
    pkg: String,
): String? {
    val context = HookUtils.getContext(classLoader) ?: return null
    val notification = resolveStatusBarNotification(extras)?.notification
    val icon = notification?.getLargeIcon()
        ?: notification?.smallIcon
        ?: context.packageManager.getAppIcon(pkg)
        ?: return null
    return icon.resolveDynamicHighlightColor(context, "on")
}

@Suppress("DEPRECATION")
internal fun resolveStatusBarNotification(extras: Bundle?): StatusBarNotification? {
    if (extras == null) return null
    return runCatching {
        extras.getParcelable("miui.sbn") as? StatusBarNotification
    }.getOrNull()
}

private fun isMediaAnimationState(extras: Bundle?): Boolean {
    if (extras != null) {
        val channelId = extras.getString("hyperisland_channel_id")
            ?: extras.getString("hyperisland_source_channel")
        if (channelId == "media" || extras.containsKey("miui.focus.param.media")) return true
        resolveSourcePkg(extras)?.let { pkg ->
            val request = mediaGlowRequests[pkg]
            if (request?.islandEnabled == true || request?.focusEnabled == true) return true
        }
    }
    return false
}

internal fun resolveSourcePkg(extras: Bundle?): String? {
    if (extras == null) return null
    return extras.getString("hyperisland_source_pkg")
        ?: extras.getString("miui.pkg.name")
}

internal fun resolveSourceChannelId(extras: Bundle?): String? {
    if (extras == null) return null
    return extras.getString("hyperisland_channel_id")
        ?: extras.getString("hyperisland_source_channel")
        ?: extras.getString("miui.channel.id")
        ?: extras.getString("android.channelId")
}

private fun resolveGlowEnabled(value: String?, defaultValue: String): Boolean {
    return when (value?.trim()?.lowercase()) {
        "on", "follow_dynamic" -> true
        "off" -> false
        else -> when (defaultValue.trim().lowercase()) {
            "on", "follow_dynamic" -> true
            else -> false
        }
    }
}

private fun resolveGlowColorValue(
    mode: String?,
    fallbackMode: String,
    manualColor: String?,
    dynamicColor: String?,
): String? {
    val resolvedMode = when (mode?.trim()?.lowercase()) {
        "on", "off", "follow_dynamic" -> mode.trim().lowercase()
        else -> fallbackMode.trim().lowercase()
    }
    return if (resolvedMode == "follow_dynamic") dynamicColor else manualColor
}

internal fun parseArgbColor(raw: String?): Int? {
    val normalized = normalizeColorString(raw) ?: return null
    return runCatching { Color.parseColor(normalized) }.getOrNull()
}

private fun normalizeColorString(raw: String?): String? {
    val cleaned = raw?.trim()?.removePrefix("#") ?: return null
    if (cleaned.isBlank()) return null
    return when (cleaned.length) {
        6 -> "#FF${cleaned.uppercase()}"
        8 -> "#${cleaned.uppercase()}"
        else -> null
    }
}

internal fun bridgeDynamicGlowColor(
    sbn: StatusBarNotification,
    target: Bundle,
    classLoader: ClassLoader,
) {
    if (!target.getString("hyperisland_dynamic_glow_color").isNullOrBlank()) return
    val context = HookUtils.getContext(classLoader) ?: return
    val notification = sbn.notification ?: return
    val sourcePkg = target.getString("hyperisland_source_pkg")
        ?: target.getString("miui.pkg.name")
        ?: sbn.packageName
    val channelId = target.getString("hyperisland_channel_id")
        ?: target.getString("hyperisland_source_channel").orEmpty()
    val focusMode = if (channelId == "media") {
        resolveConfiguredGlowMode(
            ConfigManager.getString("pref_media_outer_glow_$sourcePkg", "default"),
            ConfigManager.getString("pref_default_outer_glow", "off"),
        )
    } else {
        resolveConfiguredGlowMode(
            channelSettingOrDefault(sourcePkg, channelId, "pref_channel_outer_glow"),
            ConfigManager.getString("pref_default_outer_glow", "off"),
        )
    }
    if (focusMode != "follow_dynamic") return
    val icon = notification.getLargeIcon()
        ?: notification.smallIcon
        ?: context.packageManager.getAppIcon(sourcePkg)
        ?: return
    icon.resolveDynamicHighlightColor(context, "on")?.let { color ->
        target.putString("hyperisland_dynamic_glow_color", color)
    }
}

internal fun mediaGlowRequest(pkg: String): MediaGlowRequest? = mediaGlowRequests[pkg]
