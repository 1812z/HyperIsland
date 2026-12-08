package io.github.hyperisland.xposed.hook.SystemUI.SoftGlass

import android.graphics.Color

internal fun customizeParams(source: FloatArray, config: SoftGlassConfig, sceneReflectionLighten: Double?): FloatArray {
    val params = source.clone()
    fun scale(index: Int, configured: Double, divisor: Float = 100f) {
        params[index] = scaleParam(params[index], configured, divisor)
    }
    // Match HyperLight's native light adjustment: original * (1 + value / 10).
    scale(4, config.softLight, divisor = 10f)
    params[5] = (1f + config.saturation.toFloat() / 100f).coerceIn(.5f, 1.5f)
    scale(6, config.brightness)
    scale(7, config.darker)
    // BionicsToken.toBionicsParams: shapeEdgePx, shapeEdgePow, reflectionLighten.
    scale(19, config.shapeEdgeWidth)
    scale(20, config.shapeEdgePower)
    scale(21, config.edgeThickness)
    // Keep the signed result: -10 disables the edge's added light, below it subtracts
    // light in the native shader without changing the flat interior's color processing.
    scale(23, sceneReflectionLighten ?: config.reflectionLighten, divisor = 10f)
    scale(24, config.reflection)
    scale(28, config.directionalLightIntensity)
    scale(32, config.refraction)
    scale(33, config.backgroundSaturation)
    scale(34, config.backgroundBrightness)
    scale(35, config.burn)
    applyHighlightSetting(params, config)
    // Xiaomi's expanded token also mixes a fixed white inner layer through channels 15/16.
    // Keeping it after clearing the RGB tint is what makes the island look opaque gray.
    params[15] = 0f
    params[16] = 0f
    val tintAlpha = Color.alpha(config.tintColor) / 255f
    if (tintAlpha > 0f) {
        params[11] = Color.red(config.tintColor) / 255f
        params[12] = Color.green(config.tintColor) / 255f
        params[13] = Color.blue(config.tintColor) / 255f
        params[14] = (tintAlpha * (1f + config.transparency.toFloat() / 100f))
            .coerceIn(0f, 1f)
    } else {
        params[11] = 0f
        params[12] = 0f
        params[13] = 0f
        params[14] = 0f
    }
    return params
}

private fun scaleParam(original: Float, configured: Double, divisor: Float): Float =
    if (original == 0f) configured.toFloat() else original * (1f + configured.toFloat() / divisor)

internal fun applyHighlightSetting(params: FloatArray, config: SoftGlassConfig) {
    if (!config.highlight) {
        params[24] = 0f
        params[28] = 0f
    }
}
