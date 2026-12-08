package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import io.github.hyperisland.xposed.diagnostics.profiledHook
import android.os.Handler
import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.lifecycle.IslandStateResolver
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialConfig
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialType
import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassController
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal class IslandContentVisibilityObserver(
    private val mainHandler: Handler,
    private val cleanup: IslandNoContentCleanup,
    private val needsObservation: () -> Boolean,
    private val lastType: (Any) -> IslandType?,
    private val islandTempHidden: () -> Boolean,
    private val notificationPanelTempHide: () -> Boolean,
    private val tempHideRecoveryPending: () -> Boolean,
    private val materialForType: (IslandType) -> MaterialConfig,
    private val commitVisibleSoftTarget: (Any, View, IslandType, java.lang.reflect.Field, java.lang.reflect.Field) -> Boolean,
    private val hideEdgeHighlight: (View) -> Unit,
    private val onRecovered: () -> Unit,
) {
    private val controllerVisibility = Collections.synchronizedMap(
        WeakHashMap<Any, Boolean>()
    )
    private val controllerTargets = Collections.synchronizedMap(
        WeakHashMap<Any, WeakReference<View>>()
    )
    private val pendingVisibilityChecks = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    )

    fun install(
        module: XposedModule,
        classLoader: ClassLoader,
        stateField: java.lang.reflect.Field,
        backgroundViewField: java.lang.reflect.Field,
        outerDrawableField: java.lang.reflect.Field,
    ) {
        val controllerClass = runCatching {
            Class.forName(CONTENT_VIEW_CONTROLLER_CLASS, false, classLoader)
        }.getOrNull() ?: return
        val currentIslandVisible = findMethod(controllerClass, "currentIslandVisible") ?: return
        val getView = findMethod(controllerClass, "getView") ?: return
        val contentClass = Class.forName(
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentView", false, classLoader,
        )
        val small = findMethod(contentClass, "getSmallIslandView")
        val big = findMethod(contentClass, "getBigIslandView")
        val expanded = findMethod(contentClass, "getExpandedView")
        val isAnimating = findMethod(contentClass, "isAnimating")
        fun concreteView(owner: Any, type: IslandType): View? = runCatching {
            when (type) {
                IslandType.SMALL -> small
                IslandType.BIG -> big
                IslandType.EXPAND -> expanded
            }?.invoke(owner) as? View
        }.getOrNull()
        controllerClass.declaredMethods
            .filter { method ->
                method.name == "onViewAttached" &&
                    method.parameterCount == 1 &&
                    method.parameterTypes[0] == Boolean::class.javaPrimitiveType
            }
            .forEach { method ->
                module.profiledHook("IslandBlurHook", method).intercept { chain ->
                    val result = chain.proceed()
                    if (chain.args.getOrNull(0) == false) {
                        val contentView = runCatching { getView.invoke(chain.thisObject) }.getOrNull()
                        cleanup.finishNoContentCleanup(contentView, "no-content-detached")
                        controllerVisibility.remove(chain.thisObject)
                        controllerTargets.remove(chain.thisObject)
                        pendingVisibilityChecks.remove(chain.thisObject)
                    }
                    result
                }
            }
        controllerClass.declaredMethods
            .filter { it.name == "onPreDraw" && it.parameterCount == 0 }
            .forEach { method ->
                module.profiledHook("IslandBlurHook", method).intercept { chain ->
                    if (!needsObservation()) return@intercept chain.proceed()
                    val result = chain.proceed()
                    val controller = chain.thisObject
                    val visible = runCatching {
                        currentIslandVisible.invoke(controller) as? Boolean
                    }.getOrNull()
                    val previouslyVisible = if (visible != null) {
                        controllerVisibility.put(controller, visible)
                    } else {
                        null
                    }
                    val contentView = runCatching { getView.invoke(controller) }.getOrNull()
                    val stateType = contentView?.let { owner ->
                        runCatching {
                            IslandStateResolver.fromState(
                                stateField.get(owner),
                            )
                        }.getOrNull() ?: lastType(owner)
                    }
                    val stateConcrete = if (contentView != null && stateType != null) {
                        concreteView(contentView, stateType)
                    } else {
                        null
                    }
                    var type = stateType
                    var concrete = stateConcrete
                    var visibleConcrete = stateConcrete?.takeIf(::isActuallyVisible)
                    if (visibleConcrete == null && contentView != null) {
                        for (candidate in RENDER_ORDER) {
                            if (candidate == stateType) continue
                            val child = concreteView(contentView, candidate) ?: continue
                            if (!isActuallyVisible(child)) continue
                            type = candidate
                            concrete = child
                            visibleConcrete = child
                            break
                        }
                    }
                    val previousTarget = controllerTargets[controller]?.get()
                    val targetChanged = visibleConcrete != null && previousTarget !== visibleConcrete
                    if (targetChanged && visibleConcrete != null) {
                        controllerTargets[controller] = WeakReference(visibleConcrete)
                    }
                    val noContent = contentView != null && cleanup.contains(contentView)
                    if (visible == false && noContent && !islandTempHidden() && runCatching {
                            isAnimating?.invoke(contentView) as? Boolean
                        }.getOrNull() != true && pendingVisibilityChecks.size < 128 &&
                        pendingVisibilityChecks.add(controller)
                    ) {
                        // Covers direct removal where Folme never starts and has no completion
                        // callback. Allow two frames for a deferred Folme start before release.
                        mainHandler.postDelayed({
                            pendingVisibilityChecks.remove(controller)
                            if (!cleanup.contains(contentView)) return@postDelayed
                            val visibleNow = runCatching {
                                currentIslandVisible.invoke(controller) as? Boolean
                            }.getOrNull()
                            val animatingNow = runCatching {
                                isAnimating?.invoke(contentView) as? Boolean
                            }.getOrNull() == true
                            if (visibleNow == false && !animatingNow && !islandTempHidden()) {
                                cleanup.finishNoContentCleanup(contentView, "no-content-not-rendered")
                            }
                        }, 32L)
                    }
                    if (previouslyVisible != false && visible == false) {
                        val backgroundView = runCatching {
                            backgroundViewField.get(contentView) as? View
                        }.getOrNull()
                        if (backgroundView != null) {
                            hideEdgeHighlight(backgroundView)
                        }
                        if (concrete != null && SoftGlassController.isManaged(concrete)) {
                            if (islandTempHidden()) {
                                if (notificationPanelTempHide()) {
                                    SoftGlassController.pauseAfterDraw(concrete)
                                } else {
                                    SoftGlassController.pauseRendering(concrete)
                                }
                            } else {
                                // SystemUI's own currentIslandVisible() is authoritative. A
                                // sibling hidden by EXPAND must no longer submit a compact crop.
                                SoftGlassController.retireAfterDraw(concrete)
                            }
                        }
                    } else if (visible == true &&
                        (previouslyVisible != true || tempHideRecoveryPending() || targetChanged)
                    ) {
                        // This is the source pre-draw edge for both first appearance and temporary
                        // hide recovery. Acquire before the frame instead of repairing afterwards.
                        if (contentView != null && visibleConcrete != null && type != null && type == stateType &&
                            materialForType(type).type == MaterialType.SOFT
                        ) {
                            commitVisibleSoftTarget(
                                contentView,
                                visibleConcrete,
                                type,
                                backgroundViewField,
                                outerDrawableField,
                            )
                            onRecovered()
                        }
                    }
                    result
                }
            }
    }

    private companion object {
        private const val CONTENT_VIEW_CONTROLLER_CLASS =
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentViewController"

        private val RENDER_ORDER = arrayOf(IslandType.EXPAND, IslandType.BIG, IslandType.SMALL)
    }
}
