package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.IslandBlurRuntime
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.IslandBlurHook
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog

/** Synchronizes material with the real and fake views the native scheduler actually publishes. */
internal class ThreeIslandMaterialBinder(private val context: IslandHookContext) {
    fun refresh(owner: Any) {
        val runtime = context.runtime
        if (!IslandBlurRuntime.configStore.anySoftGlass || !runtime.isMainThread()) return
        val view = owner as? View ?: return
        val session = runtime.sessionForView(view) ?: return
        if (session.scene.layout?.full != false && view !in session.interaction.departingPositions) return
        runCatching {
            IslandBlurHook.refreshThreeIslandMaterial(view, context.host.fakeView(view) as? View)
        }.onFailure { DebugLog.w("ThreeIslands", "refresh material after native publication", it) }
    }
}
