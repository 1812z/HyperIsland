package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.IslandBlurRuntime
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.lifecycle.IslandStateResolver
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialType
import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassController
import java.lang.reflect.Method

/**
 * SystemUI does not always call updateBackgroundBg for small/big views.
 * Refresh the concrete views the same way the peer module does.
 */
internal fun refreshConcreteIslandViews(
    contentView: Any,
    updateMethod: Method,
    type: IslandType,
) {
    val getterName = when (type) {
        IslandType.SMALL -> "getSmallIslandView"
        IslandType.BIG -> "getBigIslandView"
        IslandType.EXPAND -> "getExpandedView"
    }
    // SOFT intentionally has no BlurDrawable config, so toBlurConfig().isActive is false.
    // Gating this refresh on BlurConfig silently skipped the real SMALL/BIG views while
    // the fake animation FrameLayouts still received Bionics, producing a transparent
    // settled island after an apparently-correct transition.
    val configStore = IslandBlurRuntime.configStore
    val material = configStore.materialFor(type)
    if (material.type != MaterialType.SOFT && !configStore.blurFor(type).isActive) return
    val getter = findMethod(contentView.javaClass, getterName)
    val view = runCatching { getter?.invoke(contentView) as? View }.getOrNull()
    if (view == null) return
    if (material.type == MaterialType.SOFT && SoftGlassController.isActive(view)) {
        SoftGlassController.cancelRetirement(view)
        return
    }
    runCatching { updateMethod.invoke(contentView, view, false) }
}

internal fun releaseInactiveConcreteSoftGlass(contentView: Any?, activeType: IslandType) {
    contentView ?: return
    IslandType.entries.asSequence()
        .filter { it != activeType }
        .mapNotNull { IslandStateResolver.concreteView(contentView, it) }
        .filter(SoftGlassController::isManaged)
        .forEach { SoftGlassController.retireAfterDraw(it) }
}

internal fun releaseAllConcreteSoftGlass(
    contentView: Any?,
    preserveSystemSampling: Boolean = false,
) {
    contentView ?: return
    IslandType.entries.asSequence()
        .mapNotNull { IslandStateResolver.concreteView(contentView, it) }
        .filter(SoftGlassController::isManaged)
        .forEach { view ->
            SoftGlassController.retireAfterDraw(view, preserveSystemSampling)
        }
}
