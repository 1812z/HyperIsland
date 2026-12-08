package io.github.hyperisland.xposed.hook.SystemUI.outline

import android.graphics.Color
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.utils.WeakMemberCache
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.Collections

internal class IslandGlowShader(
    private val reportDebug: (XposedModule, () -> String) -> Unit,
) {
    fun clearDefaults() {
        synchronized(defaultShaderColors) { defaultShaderColors.clear() }
    }

    private val defaultShaderColors = WeakHashMap<Class<*>, FloatArray>()

    private val defaultGlowRanges = WeakHashMap<Any, Float>()
    private val customizedGlowViews = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    )

    private val shaderMethods = WeakMemberCache<Method> { type, name ->
        (type.methods + type.declaredMethods).firstOrNull {
            it.name == name && it.parameterCount == 2 &&
                it.parameterTypes[0] == String::class.java && it.parameterTypes[1] == FloatArray::class.java
        }?.apply { isAccessible = true }
    }
    private val lightColorFields = WeakMemberCache<Field> { type, kind ->
        resolveLightColorField(type, preferStatic = kind == "static")
    }

    fun applyGlowPalette(
        lightBg: Any,
        color: Int?,
        singleColor: Boolean,
        baseColor: Int?,
        restoreFor: Any? = null,
    ): Boolean? {
        val shader = readLightBgShader(lightBg) ?: return null
        val runtimeShader = resolveRuntimeShader(shader) ?: return null
        val shaderClass = shader.javaClass
        val base = obtainDefaultLightColors(shaderClass) ?: readInstanceLightColors(shader) ?: return null
        cacheDefaultLightColors(shaderClass, base)
        if (restoreFor != null) {
            synchronized(customizedGlowViews) {
                if (customizedGlowViews.size >= MAX_RUNNING_GLOW_VIEWS && restoreFor !in customizedGlowViews) return null
                customizedGlowViews.add(restoreFor)
            }
        }
        val targetColors = when {
            color == null -> base
            singleColor -> rebuildSingleColorArray(base, color)
            else -> rebuildLightShaderArray(base, color)
        }
        val applied = setRuntimeShaderLightColors(runtimeShader, targetColors)
        val effectiveBase = color.takeIf { singleColor } ?: baseColor
        setRuntimeShaderColor(
            runtimeShader,
            "uBaseColor",
            effectiveBase ?: Color.rgb(0, 150, 255),
        )
        setRuntimeShaderFloat(runtimeShader, "uUseBaseColor", if (effectiveBase != null) 1f else 0f)
        return applied
    }

    fun restoreDefaultGlowColor(glowView: Any) {
        if (glowView !in customizedGlowViews) return
        val shader = resolveLightBgShader(glowView) ?: return
        val runtimeShader = resolveRuntimeShader(shader) ?: return
        val shaderClass = shader.javaClass
        val colors = obtainDefaultLightColors(shaderClass) ?: readInstanceLightColors(shader) ?: return
        cacheDefaultLightColors(shaderClass, colors)
        val colorsRestored = setRuntimeShaderLightColors(runtimeShader, colors)
        val baseRestored = setRuntimeShaderFloat(runtimeShader, "uUseBaseColor", 0f)
        if (colorsRestored && baseRestored) customizedGlowViews.remove(glowView)
    }

    fun applyGlowAppearance(glowView: Any, module: XposedModule) {
        val range = ConfigManager.getInt("pref_outer_glow_range", 0).coerceIn(0, 100)
        val container = invokeNoArg(glowView, "getMContainer")
        if (container == null) {
            reportDebug(module) { "glow range apply: range=$range container=null view=${glowView.javaClass.name}" }
            return
        }
        applyGlowRange(container, module, range)
    }

    fun applyGlowRange(
        container: Any,
        module: XposedModule,
        range: Int,
        stockRange: Float? = null,
    ): Float? {
        val defaultRange = stockRange ?: synchronized(defaultGlowRanges) {
            defaultGlowRanges.getOrPut(container) {
                (invokeNoArg(container, "getSizeOfGlowArea") as? Number)?.toFloat() ?: Float.NaN
            }
        }
        val appliedRange = if (range == 0 || defaultRange.isNaN()) {
            defaultRange
        } else {
            defaultRange * range / 100f
        }
        val rangeApplied = !appliedRange.isNaN() && invokeFloatSetter(
            container,
            "setSizeOfGlowArea",
            appliedRange,
        )
        reportDebug(module) { "glow range apply: range=$range area=$defaultRange->$appliedRange applied=$rangeApplied view=${container.javaClass.name}" }
        return (if (rangeApplied) appliedRange else defaultRange).takeIf { it.isFinite() }
    }

    fun resolveLightBgShader(glowView: Any): Any? {
        return invokeNoArg(glowView, "getMContainer")?.let(::readLightBgShader)
    }

    private fun readLightBgShader(container: Any): Any? {
        invokeNoArg(container, "getMShader\$hyper_widget_1_0_8_pluginRelease")?.let { return it }
        container.javaClass.declaredMethods.forEach { method ->
            if (method.parameterCount == 0 && method.name.contains("getMShader")) {
                runCatching {
                    method.isAccessible = true
                    method.invoke(container)
                }.getOrNull()?.let { return it }
            }
        }
        return null
    }

    fun resolveRuntimeShader(shader: Any): Any? {
        invokeNoArg(shader, "getMTextureShader")?.let { return it }
        shader.javaClass.declaredMethods.forEach { method ->
            if (method.parameterCount == 0 && method.name.contains("getMTextureShader")) {
                runCatching {
                    method.isAccessible = true
                    method.invoke(shader)
                }.getOrNull()?.let { return it }
            }
        }
        invokeNoArg(shader, "getRuntimeShader")?.let { return it }
        invokeNoArg(shader, "getMRuntimeShader")?.let { return it }
        return readFieldValue(shader, "mRuntimeShader")
    }

    private fun obtainDefaultLightColors(shaderClass: Class<*>): FloatArray? {
        synchronized(defaultShaderColors) {
            defaultShaderColors[shaderClass]?.let { return it.copyOf() }
        }
        return readStaticLightColors(findLightColorField(shaderClass, preferStatic = true))
            ?.also { cacheDefaultLightColors(shaderClass, it) }
    }

    private fun cacheDefaultLightColors(shaderClass: Class<*>, colors: FloatArray) {
        synchronized(defaultShaderColors) {
            if (!defaultShaderColors.containsKey(shaderClass)) {
                defaultShaderColors[shaderClass] = colors.copyOf()
            }
        }
    }

    private fun readStaticLightColors(field: Field?): FloatArray? {
        return runCatching { (field?.get(null) as? FloatArray)?.copyOf() }.getOrNull()
    }

    private fun readInstanceLightColors(shader: Any): FloatArray? {
        val field = findLightColorField(shader.javaClass, preferStatic = false) ?: return null
        return runCatching { (field.get(shader) as? FloatArray)?.copyOf() }.getOrNull()
    }

    private fun findLightColorField(clazz: Class<*>, preferStatic: Boolean): Field? =
        lightColorFields.get(clazz, if (preferStatic) "static" else "instance")

    private fun resolveLightColorField(clazz: Class<*>, preferStatic: Boolean): Field? {
        runCatching {
            val exact = clazz.getDeclaredField(LIGHT_BG_SHADER_FIELD)
            exact.isAccessible = true
            return exact
        }
        val fields = clazz.declaredFields.filter {
            it.type == FloatArray::class.java && it.name.contains("LIGHT", ignoreCase = true)
        }
        val preferred = fields.firstOrNull { Modifier.isStatic(it.modifiers) == preferStatic }
        return (preferred ?: fields.firstOrNull())?.apply { isAccessible = true }
    }

    private fun setRuntimeShaderLightColors(runtimeShader: Any, colors: FloatArray): Boolean {
        val method = shaderMethods.get(runtimeShader.javaClass, "setFloatUniform") ?: return false
        return runCatching {
            method.isAccessible = true
            method.invoke(runtimeShader, "uLightColors", colors)
            true
        }.getOrDefault(false)
    }

    private fun setRuntimeShaderColor(runtimeShader: Any, uniform: String, color: Int): Boolean {
        val method = shaderMethods.get(runtimeShader.javaClass, "setFloatUniform") ?: return false
        return runCatching {
            method.isAccessible = true
            method.invoke(
                runtimeShader,
                uniform,
                floatArrayOf(
                    Color.red(color) / 255f,
                    Color.green(color) / 255f,
                    Color.blue(color) / 255f,
                ),
            )
            true
        }.getOrDefault(false)
    }

    private fun setRuntimeShaderFloat(runtimeShader: Any, uniform: String, value: Float): Boolean {
        val method = shaderMethods.get(runtimeShader.javaClass, "setFloatUniform") ?: return false
        return runCatching {
            method.isAccessible = true
            method.invoke(runtimeShader, uniform, floatArrayOf(value))
            true
        }.getOrDefault(false)
    }

    private fun rebuildLightShaderArray(base: FloatArray, argb: Int): FloatArray {
        val template = normalizeTemplatePalette(base)
        val output = FloatArray(template.size)
        val seedHsv = FloatArray(3)
        Color.colorToHSV(argb, seedHsv)
        val anchorHsv = extractStopHsv(template, 2)
        val ranges = calcTemplateSvMinMax(template)
        val stopCount = template.size / 3
        for (i in 0 until stopCount) {
            val tplHsv = extractStopHsv(template, i)
            val hue = wrapHue(seedHsv[0] + shortestHueDelta(anchorHsv[0], tplHsv[0]) * 0.45f)
            val sat = clamp01(
                seedHsv[1] *
                        (0.72f + 0.38f * normalize01(tplHsv[1], ranges[0], ranges[1])) *
                        (tplHsv[1] / maxOf(anchorHsv[1], 0.01f)),
            )
            val value = clamp01(
                seedHsv[2] *
                        (0.62f + 0.48f * normalize01(tplHsv[2], ranges[2], ranges[3])) *
                        (tplHsv[2] / maxOf(anchorHsv[2], 0.01f)),
            )
            val color = Color.HSVToColor(Color.alpha(argb), floatArrayOf(hue, sat, value))
            val baseIndex = i * 3
            output[baseIndex] = Color.red(color) / 255f
            output[baseIndex + 1] = Color.green(color) / 255f
            output[baseIndex + 2] = Color.blue(color) / 255f
        }
        return output
    }

    private fun rebuildSingleColorArray(base: FloatArray, argb: Int): FloatArray {
        val template = normalizeTemplatePalette(base)
        val output = FloatArray(template.size)
        val r = Color.red(argb) / 255f
        val g = Color.green(argb) / 255f
        val b = Color.blue(argb) / 255f
        val stopCount = template.size / 3
        for (i in 0 until stopCount) {
            val idx = i * 3
            output[idx] = r
            output[idx + 1] = g
            output[idx + 2] = b
        }
        return output
    }

    private fun normalizeTemplatePalette(base: FloatArray): FloatArray {
        if (base.size >= LIGHT_COLOR_ARRAY_SIZE) return base.copyOf(LIGHT_COLOR_ARRAY_SIZE)
        return floatArrayOf(
            0.502f, 0.525f, 1.0f,
            1.0f, 0.827f, 0.702f,
            1.0f, 0.525f, 0.208f,
            0.518f, 0.494f, 1.0f,
            0.071f, 0.412f, 0.949f,
            0.502f, 0.525f, 1.0f,
            1.0f, 0.827f, 0.702f,
            1.0f, 0.525f, 0.208f,
            0.518f, 0.494f, 1.0f,
            0.071f, 0.412f, 0.949f,
            1.0f, 0.525f, 0.208f,
        )
    }

    private fun extractStopHsv(rgb33: FloatArray, stopIndex: Int): FloatArray {
        val idx = stopIndex * 3
        val hsv = FloatArray(3)
        Color.RGBToHSV(
            (clamp01(rgb33[idx]) * 255f).toInt(),
            (clamp01(rgb33[idx + 1]) * 255f).toInt(),
            (clamp01(rgb33[idx + 2]) * 255f).toInt(),
            hsv,
        )
        return hsv
    }

    private fun calcTemplateSvMinMax(rgb33: FloatArray): FloatArray {
        var minS = 1f
        var maxS = 0f
        var minV = 1f
        var maxV = 0f
        val stopCount = rgb33.size / 3
        for (i in 0 until stopCount) {
            val hsv = extractStopHsv(rgb33, i)
            minS = minOf(minS, hsv[1])
            maxS = maxOf(maxS, hsv[1])
            minV = minOf(minV, hsv[2])
            maxV = maxOf(maxV, hsv[2])
        }
        return floatArrayOf(minS, maxS, minV, maxV)
    }

    private fun normalize01(x: Float, min: Float, max: Float): Float {
        val diff = max - min
        if (diff <= 1e-6f) return 0.5f
        return clamp01((x - min) / diff)
    }

    private fun shortestHueDelta(from: Float, to: Float): Float {
        var delta = (to - from) % 360f
        if (delta > 180f) delta -= 360f
        if (delta < -180f) delta += 360f
        return delta
    }

    private fun wrapHue(value: Float): Float {
        var hue = value % 360f
        if (hue < 0f) hue += 360f
        return hue
    }

    private fun clamp01(value: Float): Float = value.coerceIn(0f, 1f)

    private fun invokeFloatSetter(target: Any, methodName: String, value: Float): Boolean {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            val method = current.declaredMethods.firstOrNull {
                it.name == methodName &&
                        it.parameterCount == 1 &&
                        it.parameterTypes[0] == Float::class.javaPrimitiveType
            }
            if (method != null) {
                return runCatching {
                    method.isAccessible = true
                    method.invoke(target, value)
                    true
                }.getOrDefault(false)
            }
            current = current.superclass
        }
        return false
    }

    private companion object {
        private const val LIGHT_BG_SHADER_FIELD = "U_LIGHT_COLORS"
        private const val LIGHT_COLOR_ARRAY_SIZE = 33
        private const val MAX_RUNNING_GLOW_VIEWS = 128
    }
}
