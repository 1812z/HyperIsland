package io.github.hyperisland.xposed.hook.SystemUI.data

import android.os.Build
import java.util.Locale

internal data class DeviceInfoSnapshot(
    val manufacturer: String,
    val model: String,
    val chipset: String,
) {
    val displayName: String
        get() = listOf(manufacturer, model)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.getDefault()) }
            .joinToString(" ")
}

internal fun resolveDeviceInfo(): DeviceInfoSnapshot {
    val manufacturer = Build.MANUFACTURER
        .trim()
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
        .ifBlank { "Android" }
    val marketName = readSystemProperty(
        "ro.product.marketname",
        "ro.product.vendor.marketname",
        "ro.product.odm.marketname",
    )
    val rawModel = marketName.ifBlank { Build.MODEL.orEmpty().trim() }
    val model = rawModel
        .removePrefix(manufacturer)
        .trim()
        .ifBlank { rawModel.ifBlank { Build.DEVICE.orEmpty() } }
    val chipset = readSystemProperty(
        "ro.soc.model",
        "ro.board.platform",
        "ro.hardware",
    ).ifBlank { Build.HARDWARE.orEmpty() }.ifBlank { "Unknown" }
    return DeviceInfoSnapshot(manufacturer, model, chipset)
}

private fun readSystemProperty(vararg keys: String): String {
    val systemProperties = runCatching { Class.forName("android.os.SystemProperties") }.getOrNull()
        ?: return ""
    val get = runCatching { systemProperties.getMethod("get", String::class.java, String::class.java) }
        .getOrNull() ?: return ""
    keys.forEach { key ->
        val value = runCatching { get.invoke(null, key, "") as? String }
            .getOrNull()
            .orEmpty()
            .trim()
        if (value.isNotBlank()) return value
    }
    return ""
}

internal fun formatUptime(elapsedMillis: Long): String {
    val totalMinutes = elapsedMillis.coerceAtLeast(0L) / 60000L
    val days = totalMinutes / (24L * 60L)
    val hours = totalMinutes / 60L % 24L
    val minutes = totalMinutes % 60L
    return when {
        days > 0L -> "${days}d ${hours}h ${minutes}m"
        hours > 0L -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}
