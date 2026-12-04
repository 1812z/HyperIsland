package io.github.hyperisland.xposed.hook.SystemUI.corner

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.graphics.Outline
import android.graphics.Rect
import android.view.View
import android.view.ViewOutlineProvider
import io.github.hyperisland.data.IslandCornerPreferences
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam

/** Preserves the system provider's geometry and side effects; changes only round-rect radius. */
object IslandCornerHook : BaseHook() {
    private data class Radii(val island: Int, val expanded: Int) {
        val anyConfigured: Boolean get() = island >= 0 || expanded >= 0
    }

    @Volatile private var radii: Radii? = null

    override fun getTag() = "HyperIsland[IslandCorner]"

    override fun onConfigChanged() {
        radii = readRadii()
    }

    private fun readRadii() = Radii(
        ConfigManager.getInt(IslandCornerPreferences.ISLAND, -1),
        ConfigManager.getInt(IslandCornerPreferences.EXPAND, -1),
    )

    internal fun hasConfiguredRadius(): Boolean = (radii ?: readRadii()).anyConfigured

    fun configuredPx(view: View, expanded: Boolean): Float? {
        val current = radii
        val dp = if (current != null) {
            if (expanded) current.expanded else current.island
        } else {
            val key = if (expanded) IslandCornerPreferences.EXPAND else IslandCornerPreferences.ISLAND
            ConfigManager.getInt(key, -1)
        }
        return if (dp < 0) null else dp.coerceIn(0, 50) * view.resources.displayMetrics.density
    }

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return
        onConfigChanged()
        val setter = View::class.java.getDeclaredMethod("setOutlineProvider", ViewOutlineProvider::class.java)
        module.profiledHook("IslandCornerHook", setter).intercept { chain ->
            val view = chain.thisObject as? View ?: return@intercept chain.proceed()
            val provider = chain.args.firstOrNull() as? ViewOutlineProvider
                ?: return@intercept chain.proceed()
            if (provider is CornerProvider) return@intercept chain.proceed()
            val island = runCatching {
                view.javaClass.name.startsWith("miui.systemui.dynamicisland.") ||
                    (view.id != View.NO_ID && when (view.resources.getResourceEntryName(view.id)) {
                        "fake_small_island_view", "fake_big_island_view", "fake_expanded_view" -> true
                        else -> false
                    })
            }.getOrDefault(false)
            if (!island) return@intercept chain.proceed()
            chain.proceed(arrayOf(CornerProvider(provider)))
        }
    }

    private class CornerProvider(private val original: ViewOutlineProvider) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            original.getOutline(view, outline)
            if (!hasConfiguredRadius()) return
            runCatching {
                val rect = Rect()
                // Do not replace smooth/custom Path outlines or change alpha/geometry.
                if (!outline.getRect(rect)) return@runCatching
                val id = runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("")
                val expanded = if (id == "fake_expanded_view" || id == "expanded_view") true
                    else findMethod(view.javaClass, "getState")?.invoke(view)?.javaClass?.simpleName
                        ?.let { it.contains("Expanded") || it == "Expanded" } == true
                val radius = configuredPx(view, expanded) ?: return@runCatching
                outline.setRoundRect(rect, radius.coerceAtMost(minOf(rect.width(), rect.height()) / 2f))
            }
        }
    }
}
