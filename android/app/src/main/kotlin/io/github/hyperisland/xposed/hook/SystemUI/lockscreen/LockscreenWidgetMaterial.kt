package io.github.hyperisland.xposed.hook.SystemUI.lockscreen

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import java.lang.reflect.Method

/** Best-effort bridge to HyperOS' widget blur and bloom APIs. */
internal object WidgetMaterialEffect {
    private const val BLUR_RADIUS = 110
    private const val BLUR_MODE = 1
    private const val VIEW_BLUR_MODE = 1

    // Same 12-value GlassBloom profile used by Personal Assistant for its widget scene.
    private val bloomProfile = floatArrayOf(
        36f, 2.2f, -0.4f, 0.6f, -0.8f, 1.6f, 0.8f, 1.4f,
        0f, 1f, 0f, 0f,
    )

    private var methodsResolved = false
    private var setPassWindowBlurEnabled: Method? = null
    private var setMiBackgroundBlurMode: Method? = null
    private var setMiBackgroundBlurRadius: Method? = null
    private var setMiViewBlurMode: Method? = null
    private var setGlassBloom: Method? = null
    private var setMiViewMaterialType: Method? = null

    @Synchronized
    private fun resolveMethods() {
        if (methodsResolved) return
        methodsResolved = true
        val viewClass = View::class.java
        setPassWindowBlurEnabled = find(viewClass, "setPassWindowBlurEnabled", Boolean::class.javaPrimitiveType!!)
        setMiBackgroundBlurMode = find(viewClass, "setMiBackgroundBlurMode", Int::class.javaPrimitiveType!!)
        setMiBackgroundBlurRadius = find(viewClass, "setMiBackgroundBlurRadius", Int::class.javaPrimitiveType!!)
        setMiViewBlurMode = find(viewClass, "setMiViewBlurMode", Int::class.javaPrimitiveType!!)
        setGlassBloom = find(viewClass, "setGlassBloom", FloatArray::class.java)
        setMiViewMaterialType = find(viewClass, "setMiViewMaterialType", Int::class.javaPrimitiveType!!)
    }

    fun apply(view: View?) {
        if (view == null) return
        resolveMethods()
        invoke(setPassWindowBlurEnabled, view, true)
        invoke(setMiBackgroundBlurMode, view, BLUR_MODE)
        invoke(setMiBackgroundBlurRadius, view, BLUR_RADIUS)
        invoke(setMiViewBlurMode, view, VIEW_BLUR_MODE)
        invoke(setGlassBloom, view, bloomProfile)
    }

    fun clear(view: View?) {
        if (view == null) return
        resolveMethods()
        invoke(setGlassBloom, view, FloatArray(12))
        invoke(setMiViewBlurMode, view, 0)
        invoke(setMiBackgroundBlurMode, view, 0)
        invoke(setPassWindowBlurEnabled, view, false)
    }

    private fun find(clazz: Class<*>, name: String, vararg parameters: Class<*>): Method? =
        runCatching {
            clazz.getDeclaredMethod(name, *parameters).apply { isAccessible = true }
        }.getOrNull()

    private fun invoke(method: Method?, receiver: View, vararg args: Any?) {
        if (method == null) return
        runCatching { method.invoke(receiver, *args) }
            .onFailure { /* Unsupported vendor API: leave the other material layers active. */ }
    }
}

/** Opaque-enough fallback surface for providers that do not render HyperOS glass. */
internal class WidgetMaterialBackground(
    private val darkMode: () -> Boolean,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        val radius = (bounds.height() * 0.12f).coerceAtLeast(18f)

        paint.shader = null
        paint.color = if (darkMode()) Color.rgb(26, 26, 26) else Color.rgb(245, 245, 245)
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(rect, radius, radius, paint)

        if (darkMode()) {
            paint.shader = LinearGradient(
                0f,
                bounds.top.toFloat(),
                0f,
                bounds.top + bounds.height() * 0.45f,
                Color.argb(26, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRoundRect(rect, radius, radius, paint)
            paint.shader = null
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
