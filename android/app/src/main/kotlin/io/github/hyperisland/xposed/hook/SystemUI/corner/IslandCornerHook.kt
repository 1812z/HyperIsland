package io.github.hyperisland.xposed.hook.SystemUI.corner

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewOutlineProvider
import io.github.hyperisland.data.IslandCornerPreferences
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam

/** Preserves the system provider's geometry and side effects; changes only round-rect radius. */
object IslandCornerHook : BaseHook() {
    private data class Radii(val island: Int, val expanded: Int) {
        val anyConfigured: Boolean get() = island >= 0 || expanded >= 0
    }

    @Volatile private var radii: Radii? = null
    private val main = Handler(Looper.getMainLooper())
    private val reconcile = Runnable { reconcileHook() }
    private var module: XposedModule? = null
    private var binding: Binding? = null

    private class Binding(val handle: HookHandle, val outlines: CornerOutlineOverrides)

    override fun getTag() = "HyperIsland[IslandCorner]"

    override fun onConfigChanged() {
        val next = readRadii()
        if (radii == next) return
        radii = next
        scheduleReconcile()
    }

    private fun readRadii() = Radii(
        ConfigManager.getInt(IslandCornerPreferences.ISLAND, -1),
        ConfigManager.getInt(IslandCornerPreferences.EXPAND, -1),
    )

    internal fun hasConfiguredRadius(): Boolean = (radii ?: readRadii()).anyConfigured
    internal fun hasConfiguredIslandRadius(): Boolean = (radii ?: readRadii()).island >= 0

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
        this.module = module
        radii = readRadii()
        if (hasConfiguredRadius()) scheduleReconcile()
    }

    private fun scheduleReconcile() {
        main.removeCallbacks(reconcile)
        main.post(reconcile)
    }

    private fun reconcileHook() {
        val module = module ?: return
        val previous = binding
        if (!hasConfiguredRadius()) {
            if (previous == null) return
            binding = null
            runCatching { previous.handle.unhook() }
                .onFailure { logWarn(module, "outline hook unload failed: ${it.message}") }
            previous.outlines.close()
            return
        }
        if (previous != null) {
            previous.outlines.refresh()
            return
        }
        val outlines = CornerOutlineOverrides(::radius)
        val handle = runCatching { install(module, outlines) }.getOrElse {
            outlines.close()
            logWarn(module, "outline hook install failed: ${it.message}")
            return
        }
        binding = Binding(handle, outlines)
        CornerOutlineOverrides.islandViews().filter(::isIsland).forEach(outlines::apply)
    }

    private fun install(module: XposedModule, outlines: CornerOutlineOverrides): HookHandle {
        val setter = View::class.java.getDeclaredMethod("setOutlineProvider", ViewOutlineProvider::class.java)
        return module.profiledHook("IslandCornerHook", setter).intercept { chain ->
            val view = chain.thisObject as? View ?: return@intercept chain.proceed()
            val provider = chain.args.firstOrNull() as? ViewOutlineProvider
                ?: return@intercept chain.proceed()
            if (!isIsland(view)) return@intercept chain.proceed()
            val wrapped = outlines.wrap(view, provider)
            if (wrapped === provider) chain.proceed() else chain.proceed(arrayOf(wrapped))
        }
    }

    private fun isIsland(view: View): Boolean = runCatching {
        view.javaClass.name.startsWith("miui.systemui.dynamicisland.") ||
            view.id != View.NO_ID && when (view.resources.getResourceEntryName(view.id)) {
                "fake_small_island_view", "fake_big_island_view", "fake_expanded_view" -> true
                else -> false
            }
    }.getOrDefault(false)

    private fun radius(view: View): Float? {
        val id = runCatching { view.resources.getResourceEntryName(view.id) }.getOrDefault("")
        val expanded = id == "fake_expanded_view" || id == "expanded_view" ||
            findMethod(view.javaClass, "getState")?.invoke(view)?.javaClass?.simpleName?.contains("Expanded") == true
        return configuredPx(view, expanded)
    }
}
