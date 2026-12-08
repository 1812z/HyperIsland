package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import io.github.hyperisland.xposed.diagnostics.profiledHook
import android.os.Handler
import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findField
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.lifecycle.IslandStateResolver
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal class IslandNoContentCleanup(
    private val mainHandler: Handler,
    private val onCleanup: (Any, View, java.lang.reflect.Field, String) -> Unit,
) {
    fun hasPending(): Boolean = pendingNoContentCleanups.isNotEmpty()

    fun contains(content: Any?): Boolean = pendingNoContentCleanups.containsKey(content)

    private val pendingNoContentCleanups = Collections.synchronizedMap(
        WeakHashMap<Any, PendingNoContentCleanup>()
    )

    fun scheduleNoContentCleanup(
        contentView: Any,
        stateField: java.lang.reflect.Field,
        backgroundViewField: java.lang.reflect.Field,
        outerDrawableField: java.lang.reflect.Field,
    ) {
        cancelNoContentCleanup(contentView)
        val contentRef = WeakReference(contentView)
        val cleanup = Runnable {
            val contentView = contentRef.get() ?: return@Runnable
            val currentState = runCatching { stateField.get(contentView) }.getOrNull()
            if (!IslandStateResolver.isNoContent(currentState)) {
                pendingNoContentCleanups.remove(contentView)
                return@Runnable
            }
            finishNoContentCleanup(contentView, "no-content-timeout")
        }
        pendingNoContentCleanups[contentView] = PendingNoContentCleanup(
            cleanup,
            stateField,
            backgroundViewField,
            outerDrawableField,
        )
        mainHandler.postDelayed(cleanup, NO_CONTENT_CLEANUP_TIMEOUT_MS)
    }

    fun cancelNoContentCleanup(contentView: Any?) {
        if (contentView == null) return
        pendingNoContentCleanups.remove(contentView)?.let { pending ->
            mainHandler.removeCallbacks(pending.timeout)
        }
    }

    fun finishNoContentCleanup(contentView: Any?, reason: String) {
        contentView ?: return
        val pending = pendingNoContentCleanups.remove(contentView) ?: return
        mainHandler.removeCallbacks(pending.timeout)
        val currentState = runCatching { pending.stateField.get(contentView) }.getOrNull()
        if (!IslandStateResolver.isNoContent(currentState)) return
        val backgroundView = runCatching {
            pending.backgroundViewField.get(contentView) as? View
        }.getOrNull() ?: return
        onCleanup(contentView, backgroundView, pending.outerDrawableField, reason)
    }

    /** SystemUI toggles this flag from both Folme completion and cancellation callbacks. */
    fun hookAnimationCompletion(module: XposedModule, classLoader: ClassLoader) {
        val delegateClass = runCatching {
            Class.forName(ANIMATION_DELEGATE_CLASS, false, classLoader)
        }.getOrNull() ?: return
        val contentViewField = findField(delegateClass, "view") ?: return
        delegateClass.declaredMethods
            .filter { method ->
                method.name == "setAnimating" &&
                    method.parameterCount == 1 &&
                    method.parameterTypes[0] == Boolean::class.javaPrimitiveType
            }
            .forEach { method ->
                module.profiledHook("IslandBlurHook", method).intercept { chain ->
                    val result = chain.proceed()
                    if (chain.args.getOrNull(0) == false) {
                        val contentView = runCatching {
                            contentViewField.get(chain.thisObject)
                        }.getOrNull()
                        finishNoContentCleanup(contentView, "no-content-animation-finished")
                    }
                    result
                }
            }
    }

    private data class PendingNoContentCleanup(
        val timeout: Runnable,
        val stateField: java.lang.reflect.Field,
        val backgroundViewField: java.lang.reflect.Field,
        val outerDrawableField: java.lang.reflect.Field,
    )

    private companion object {
        private const val ANIMATION_DELEGATE_CLASS =
            "miui.systemui.dynamicisland.anim.DynamicIslandAnimationDelegate"
        private const val NO_CONTENT_CLEANUP_TIMEOUT_MS = 700L
    }
}
