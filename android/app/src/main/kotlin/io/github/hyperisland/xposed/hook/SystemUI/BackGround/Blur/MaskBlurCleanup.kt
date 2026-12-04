package io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur

import android.view.View
import java.lang.reflect.Method

/** Resolve through the owning plugin, never through a framework FrameLayout's loader. */
internal class MaskBlurCleanup private constructor(
    private val setViewMode: Method?,
    private val clearBlend: Method?,
    private val setBackgroundMode: Method?,
    private val clearMaterial: Method?,
    private val clearCommon: Method?,
    private val commonInstance: Any?,
    private val frameworkState: FrameworkState?,
) {
    fun clear(view: View, checkFrameworkState: Boolean = false) {
        val pending = if (checkFrameworkState) frameworkState?.pending(view) ?: ALL else ALL
        if (pending == 0) return
        if (pending and MATERIAL != 0) runCatching { clearMaterial?.invoke(null, view) }
        if (pending and BACKGROUND_MODE != 0) runCatching { setBackgroundMode?.invoke(null, view, 0) }
        val viewModeCleared = pending and VIEW_MODE == 0 || setViewMode?.let { method ->
            runCatching { method.invoke(null, view, 0) != false }.getOrDefault(false)
        } == true
        val blendCleared = pending and BLEND == 0 || clearBlend?.let { method ->
            runCatching { method.invoke(null, view) != false }.getOrDefault(false)
        } == true
        // CommonUtils resets the same view blur mode and background blend via the combined API.
        if (!viewModeCleared || !blendCleared) {
            runCatching { clearCommon?.invoke(commonInstance, view) }
        }
    }

    private class FrameworkState {
        private val material = field("mMaterialType", Int::class.javaPrimitiveType!!)
        private val backgroundMode = field("mBackgroundBlurMode", Int::class.javaPrimitiveType!!)
        private val viewMode = field("mViewBlurMode", Int::class.javaPrimitiveType!!)
        private val colors = field("mColorModes", ArrayList::class.java)

        fun pending(view: View): Int = runCatching {
            // Each OS4 View blur setter tracks its state independently of the Drawable.
            var result = 0
            if (material.getInt(view) != 0) result = result or MATERIAL
            if (backgroundMode.getInt(view) != 0) result = result or BACKGROUND_MODE
            if (viewMode.getInt(view) != 0) result = result or VIEW_MODE
            if ((colors.get(view) as? List<*>)?.isEmpty() != true) result = result or BLEND
            result
        }.getOrDefault(ALL)

        private fun field(name: String, type: Class<*>) = requireNotNull(
            SystemUiReflection.findField(View::class.java, name)?.takeIf { it.type == type },
        )
    }

    companion object {
        private const val MATERIAL = 1
        private const val BACKGROUND_MODE = 2
        private const val VIEW_MODE = 4
        private const val BLEND = 8
        private const val ALL = MATERIAL or BACKGROUND_MODE or VIEW_MODE or BLEND

        fun resolve(owner: Class<*>): MaskBlurCleanup {
            val loader = owner.classLoader
            fun load(name: String) = runCatching { Class.forName(name, false, loader) }.getOrNull()
            fun method(clazz: Class<*>?, name: String, vararg types: Class<*>): Method? =
                clazz?.let { SystemUiReflection.findMethod(it, name, *types) }
            val compat = load("miui.systemui.util.MiBlurCompat") ?: load("miui.util.MiBlurCompat")
            val style = load("miui.systemui.util.MiBackgroundStyle")
            val common = load("miui.systemui.util.CommonUtils")
            val instance = common?.let { runCatching { it.getField("INSTANCE").get(null) }.getOrNull() }
            return MaskBlurCleanup(
                method(compat, "setMiViewBlurModeCompat", View::class.java, Int::class.javaPrimitiveType!!),
                method(compat, "clearMiBackgroundBlendColorCompat", View::class.java),
                method(compat, "setMiBackgroundBlurModeCompat", View::class.java, Int::class.javaPrimitiveType!!),
                method(style, "clearBionicsMaterial", View::class.java),
                method(common, "clearMiBlurBlendEffect", View::class.java),
                instance,
                runCatching { FrameworkState() }.getOrNull(),
            )
        }
    }
}
