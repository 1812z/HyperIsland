package io.github.hyperisland.xposed.hook.SystemUI.SoftGlass

import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.diagnostics.IslandPerformanceMonitor
import io.github.hyperisland.xposed.utils.WeakMemberCache
import android.graphics.Rect
import android.view.View
import java.lang.reflect.Field

private val samplingFields = WeakMemberCache<Field>(maxClasses = 32, maxMembers = 8) { type, name ->
    runCatching { type.getDeclaredField(name).apply { isAccessible = true } }.getOrNull()
}

private fun samplingValue(root: View, name: String): Any? = runCatching {
    findMethod(root.javaClass, name)?.invoke(root)
}.getOrNull()

private fun nativeSamplingState(root: View): Map<String, Any?> {
    val owner = samplingValue(root, "getViewRootImpl") ?: return emptyMap()
    fun read(name: String): Any? = runCatching { samplingFields.get(owner.javaClass, name)?.get(owner) }.getOrNull()
    val rect = read("mDispRect") as? Rect
    val texturePresent = samplingFields.get(owner.javaClass, "mSurTex")?.let { field ->
        runCatching { field.get(owner) != null }.getOrNull()
    }
    return mapOf(
        "requestedTextureWidth" to rect?.width(), "requestedTextureHeight" to rect?.height(),
        "renderBlurUsed" to read("mMiBlurUsed"), "textureVisible" to read("mTextureVis"),
        "sfState" to read("mLastSfState"), "texturePresent" to texturePresent,
    )
}

/** Called on lifecycle edges and external blur activation, only while a report is recording. */
internal fun recordSoftGlassSamplingState(reason: String, roots: () -> List<View>) {
    if (IslandPerformanceMonitor.currentSession == null) return
    roots().forEach { target ->
        IslandPerformanceMonitor.samplingEvent(
            reason, target,
            samplingValue(target, "getMiBackgroundBlurMode") as? Int,
            samplingValue(target, "getMiBackgroundBlurRadius") as? Int,
            samplingValue(target, "getPassWindowBlurEnabled") as? Boolean,
            nativeSamplingState(target),
        )
    }
}
