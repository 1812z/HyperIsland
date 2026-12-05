package io.github.hyperisland.xposed.hook.SystemUI.corner

import android.graphics.Outline
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import io.github.hyperisland.xposed.hook.SystemUI.behavior.IslandStyleHooks
import java.util.WeakHashMap

internal class CornerOutlineOverrides(private val radiusFor: (View) -> Float?) {
    private val views = WeakHashMap<View, Unit>()
    @Volatile private var active = true

    fun wrap(view: View, supplied: ViewOutlineProvider): ViewOutlineProvider = synchronized(views) {
        val provider = unwrapRetired(supplied) ?: supplied
        if (!active || wraps(provider) || views.size >= MAX_VIEWS && !views.containsKey(view)) {
            return@synchronized provider
        }
        views[view] = Unit
        Provider(this, provider)
    }

    private fun wraps(provider: ViewOutlineProvider): Boolean {
        var current = provider
        while (current is Provider) {
            if (current.owner === this) return true
            current = current.original
        }
        return false
    }

    fun apply(view: View) {
        val current = view.outlineProvider ?: return
        val provider = wrap(view, current)
        if (provider !== current) view.outlineProvider = provider
    }

    fun refresh() {
        synchronized(views) { views.keys.toList() }.forEach(View::invalidateOutline)
    }

    fun close() {
        val tracked = synchronized(views) {
            active = false
            views.keys.toList().also { views.clear() }
        }
        tracked.forEach { view ->
            val current = view.outlineProvider as? Provider ?: return@forEach
            if (current.owner === this) view.outlineProvider = unwrapRetired(current)
        }
    }

    private class Provider(val owner: CornerOutlineOverrides, val original: ViewOutlineProvider) :
        ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            original.getOutline(view, outline)
            if (!owner.active) return
            runCatching {
                val rect = Rect()
                if (!outline.getRect(rect)) return@runCatching
                val radius = owner.radiusFor(view) ?: return@runCatching
                outline.setRoundRect(rect, radius.coerceAtMost(minOf(rect.width(), rect.height()) / 2f))
            }
        }
    }

    companion object {
        private const val MAX_VIEWS = 128

        fun unwrapAll(provider: ViewOutlineProvider): ViewOutlineProvider {
            var current = provider
            while (current is Provider) current = current.original
            return current
        }

        // Other renderers can save a provider before replacing it. Strip retired wrappers when
        // those snapshots are restored, even if the provider was not attached at shutdown.
        fun unwrapRetired(provider: ViewOutlineProvider?): ViewOutlineProvider? {
            var current = provider
            while (current is Provider && !current.owner.active) current = current.original
            return current
        }

        fun islandViews(): Sequence<View> = IslandStyleHooks.windows().asSequence().flatMap(::descendants)

        private fun descendants(view: View): Sequence<View> = sequence {
            yield(view)
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    val child = view.getChildAt(index) ?: continue
                    yieldAll(descendants(child))
                }
            }
        }
    }
}
