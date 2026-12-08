package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findField
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal class IslandStockDrawables {
    fun forget(view: View) {
        suppressedSystemDrawables.remove(view)
        replacedSystemDrawables.remove(view)
    }

    private val suppressedSystemDrawables = Collections.synchronizedMap(
        WeakHashMap<View, Drawable>()
    )
    private val replacedSystemDrawables = Collections.synchronizedMap(
        WeakHashMap<View, ReplacedDrawable>()
    )

    private data class ReplacedDrawable(val stock: Drawable?, val custom: WeakReference<Drawable>)

    fun rememberSuppressedSystemDrawable(backgroundView: View, drawable: Drawable) {
        suppressedSystemDrawables[backgroundView] = drawable
    }

    fun rememberReplacedDrawable(backgroundView: View, stock: Drawable?, custom: Drawable) {
        val previous = replacedSystemDrawables[backgroundView]
        val original = if (previous != null && previous.custom.get() === stock) previous.stock else stock
        replacedSystemDrawables[backgroundView] = ReplacedDrawable(original, WeakReference(custom))
    }

    fun restoreMediaOuterDrawable(backgroundView: View) {
        restoreSuppressedSystemDrawable(backgroundView)
        restoreReplacedDrawable(backgroundView)
    }

    fun restoreReplacedDrawable(backgroundView: View) {
        val replacement = replacedSystemDrawables.remove(backgroundView) ?: return
        val field = findField(backgroundView.javaClass, "drawable") ?: return
        val custom = replacement.custom.get() ?: return
        runCatching {
            if (field.get(backgroundView) === custom) {
                field.set(backgroundView, replacement.stock)
                backgroundView.invalidate()
            }
        }
    }

    /** Restores the exact stock drawable rejected while this shared instance belonged to SOFT. */
    fun restoreSuppressedSystemDrawable(backgroundView: View) {
        val drawable = suppressedSystemDrawables.remove(backgroundView) ?: return
        val field = findField(backgroundView.javaClass, "drawable") ?: return
        runCatching { field.set(backgroundView, drawable) }
        runCatching {
            findMethod(backgroundView.javaClass, "scheduleUpdate")?.invoke(backgroundView)
        }
        backgroundView.invalidate()
    }

    fun setWeakCallback(drawable: Drawable, view: View) {
        drawable.callback = WeakDrawableCallback(view)
    }

    private class WeakDrawableCallback(view: View) : Drawable.Callback {
        private val view = WeakReference(view)

        override fun invalidateDrawable(who: Drawable) {
            view.get()?.invalidateDrawable(who)
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            view.get()?.scheduleDrawable(who, what, `when`)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            view.get()?.unscheduleDrawable(who, what)
        }
    }
}
