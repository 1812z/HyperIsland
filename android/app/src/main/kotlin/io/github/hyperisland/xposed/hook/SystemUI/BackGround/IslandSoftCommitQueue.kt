package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import android.view.View
import android.view.ViewTreeObserver
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findField
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.lifecycle.IslandStateResolver
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialConfig
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialType
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal fun isActuallyVisible(view: View): Boolean {
    if (view.windowVisibility != View.VISIBLE) {
        return false
    }
    var current: View? = view
    while (current != null) {
        if (current.visibility != View.VISIBLE || current.alpha <= 0.01f) return false
        current = current.parent as? View
    }
    return true
}

internal class IslandSoftCommitQueue(
    private val materialForType: (IslandType) -> MaterialConfig,
    private val commitVisibleSoftTarget: (Any, View, IslandType, java.lang.reflect.Field, java.lang.reflect.Field) -> Boolean,
) {
    fun hasPending(): Boolean = pendingSoftCommits.isNotEmpty()

    private val pendingSoftCommits = Collections.synchronizedMap(
        WeakHashMap<View, PendingSoftCommit>()
    )

    fun armVisibleSoftCommit(
        view: View,
        expectedType: IslandType,
        backgroundViewField: java.lang.reflect.Field,
        outerDrawableField: java.lang.reflect.Field,
    ) {
        synchronized(pendingSoftCommits) {
            if (pendingSoftCommits.containsKey(view)) return
        }

        val targetRef = WeakReference(view)
        lateinit var preDrawListener: ViewTreeObserver.OnPreDrawListener
        lateinit var attachListener: View.OnAttachStateChangeListener

        preDrawListener = ViewTreeObserver.OnPreDrawListener {
            val target = targetRef.get() ?: return@OnPreDrawListener true
            val actualType = IslandStateResolver.forView(target) ?: expectedType
            if (actualType != expectedType ||
                materialForType(actualType).type != MaterialType.SOFT
            ) {
                cancelVisibleSoftCommit(target)
                return@OnPreDrawListener true
            }
            val owner = findOwningContentView(target)
            if (owner == null) return@OnPreDrawListener true
            val ownerState = runCatching {
                findField(owner.javaClass, "state")?.get(owner)
            }.getOrNull()
            val ownerType = IslandStateResolver.fromState(ownerState)
            if (IslandStateResolver.isNoContent(ownerState) ||
                (ownerType != null && ownerType != expectedType)
            ) {
                cancelVisibleSoftCommit(target)
                return@OnPreDrawListener true
            }
            if (!isActuallyVisible(target)) return@OnPreDrawListener true

            commitVisibleSoftTarget(
                owner,
                target,
                actualType,
                backgroundViewField,
                outerDrawableField,
            )
            cancelVisibleSoftCommit(target)
            true
        }
        attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(target: View) {
                registerVisibleSoftPreDraw(target)
            }

            override fun onViewDetachedFromWindow(target: View) {
                cancelVisibleSoftCommit(target)
            }
        }
        val pending = PendingSoftCommit(
            preDrawListener = preDrawListener,
            attachListener = attachListener,
        )
        pendingSoftCommits[view] = pending
        view.addOnAttachStateChangeListener(attachListener)
        if (view.isAttachedToWindow) registerVisibleSoftPreDraw(view)
    }

    private fun registerVisibleSoftPreDraw(view: View) {
        val pending = pendingSoftCommits[view] ?: return
        val observer = view.viewTreeObserver
        val previousObserver = pending.observer?.get()
        if (!observer.isAlive || previousObserver === observer) return
        previousObserver?.takeIf(ViewTreeObserver::isAlive)
            ?.removeOnPreDrawListener(pending.preDrawListener)
        observer.addOnPreDrawListener(pending.preDrawListener)
        pending.observer = WeakReference(observer)
    }

    fun cancelVisibleSoftCommit(view: View) {
        val pending = pendingSoftCommits.remove(view) ?: return
        pending.observer?.get()?.takeIf(ViewTreeObserver::isAlive)
            ?.removeOnPreDrawListener(pending.preDrawListener)
        view.removeOnAttachStateChangeListener(pending.attachListener)
    }

    private fun findOwningContentView(view: View): Any? {
        var current: View? = view
        while (current != null) {
            var clazz: Class<*>? = current.javaClass
            while (clazz != null) {
                if (clazz.name == CONTENT_VIEW_CLASS) return current
                clazz = clazz.superclass
            }
            current = current.parent as? View
        }
        return null
    }


    private data class PendingSoftCommit(
        val preDrawListener: ViewTreeObserver.OnPreDrawListener,
        val attachListener: View.OnAttachStateChangeListener,
        var observer: WeakReference<ViewTreeObserver>? = null,
    )

    private companion object {
        private const val CONTENT_VIEW_CLASS =
            "miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView"
    }
}
