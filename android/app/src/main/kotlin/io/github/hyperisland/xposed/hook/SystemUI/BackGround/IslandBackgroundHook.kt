package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findField
import io.github.hyperisland.xposed.hook.SystemUI.IslandTransitionVisualHook
import android.os.Looper
import android.os.Handler
import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.IslandBlurRuntime
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.MaskBlurCleanup
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialType
import io.github.hyperisland.xposed.hook.SystemUI.outline.IslandOutlineHook
import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassController
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Hook 超级岛背景视图，替换默认背景 Drawable 为自定义图片或 GIF。
 *
 * 核心原则：**只对配置了自定义背景的岛类型替换 drawable，绝不影响其他类型的岛外形。**
 * 但遮罩处理采用"全有或全无"策略——只要有一个类型配了自定义背景（anyCustomBgConfigured），
 * 所有类型的遮罩都由本 Hook 管理：
 *   - 有自定义背景的类型 → 清除遮罩（透明，让自定义背景透出）
 *   - 无自定义背景的类型 → loadCustomDrawable 返回纯黑图片（替代系统遮罩）
 *   - 无任何自定义背景时 → 完全跟随系统，不做任何修改
 *
 * 原因：container 是共享视图，清除 container 遮罩后，非自定义类型无法依赖系统遮罩，
 * 必须通过 loadCustomDrawable 返回纯黑图片，走相同渲染管线。
 *
 * 架构分析（来自 JADX 反编译）：
 *   View 层级（来自 DynamicIslandViewBinding）：
 *     DynamicIslandBackgroundView (rootView, 绘制岛外形)
 *       └── DynamicIslandContentView (id=island_content)
 *            ├── smallIslandView (FrameLayout, id=small_island_view)
 *            ├── bigIslandView (DynamicIslandBigIslandView, id=big_island_view)
 *            ├── expandedView (DynamicIslandExpandedView, from ViewStub)
 *            └── container (FrameLayout, id=container)
 *
 *   遮罩来源（来自 JADX updateBackgroundBg）：
 *     - blur 开启时：setMiViewBlurModeCompat(view, 1) + setMiBackgroundBlendColors → 暗色叠加
 *     - blur 关闭时：view.setBackgroundDrawable(dynamic_island_background) → 黑色遮罩
 *     - tablet 路径：view.setBackground(null) + clearMiBlurBlendEffect
 *
 * Hook 策略（anyCustomBgConfigured=true 时）：
 *   1. hookUpdateDarkLightMode → 识别岛类型，存入 ThreadLocal + lastIslandType
 *   2. hookSetDrawable → 替换 drawable（自定义背景 or 纯黑图片）
 *   3. hookAlphaAnimation → 设 alpha=1.0
 *   4. hookUpdateBackgroundBg → 拦截所有类型的遮罩设置（清除遮罩）
 *   5. OS3: hook containerScheduleUpdate → 清除 container 遮罩
 *   6. OS4: hook IslandPropertyUpdater → 清除新版 container/island_mask 层
 *
 * ★ 关键：当任意类型有自定义背景时，所有遮罩都由本 Hook 控制。
 *   非自定义类型用真正的纯黑图片替代系统遮罩，避免 container 清空后变透明。
 *   当没有任何自定义背景时，完全跟随系统，不做任何修改。
 */
object IslandBackgroundHook : BaseHook() {

    private const val TAG = "HyperIsland[IslandBg]"

    private const val KEY_SMALL_BLUR_ENABLED = "pref_island_blur_small_enabled"
    private const val KEY_BIG_BLUR_ENABLED = "pref_island_blur_big_enabled"
    private const val KEY_EXPAND_BLUR_ENABLED = "pref_island_blur_expand_enabled"


    /** Pre-resolved accessors used by animation hot paths. */
    private data class ManagedLayerAccess(
        val stateMethod: Method?,
        val stateField: Field?,
        val containerMethod: Method,
        val maskMethod: Method?,
        val cleanup: MaskBlurCleanup,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val backgroundViews = Collections.synchronizedMap(WeakHashMap<View, Boolean>())
    private val refreshImages = Runnable {
        synchronized(backgroundViews) { backgroundViews.keys.toList() }.forEach { view ->
            if (!view.isAttachedToWindow) return@forEach
            val type = targets.resolveTypeForBackgroundView(view) ?: return@forEach
            if (usesSystemBackground(view, type.name)) {
                restoreMediaOuterDrawable(view)
            } else if (!shouldOwnOuterDrawable(type)) {
                stockDrawables.restoreReplacedDrawable(view)
            } else {
                restoreCustomBackground(view, type.name)
            }
        }
        IslandBlurHook.refreshImageBackgrounds()
        IslandTransitionVisualHook.refreshImageBackgrounds()
    }

    private fun scheduleImageRefresh() {
        mainHandler.removeCallbacks(refreshImages)
        mainHandler.post(refreshImages)
    }

    /** 按实际目标 Class 去重，避免委托 ClassLoader 对同一方法重复安装 Hook。 */
    private val hookedBackgroundClasses = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    )

    /** OS3 and OS4 use different animation property writers; deduplicate them independently. */
    private val hookedOs3AnimationClasses = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    )
    private val hookedOs4PropertyUpdaterClasses = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    )
    private val hookedOs4ContentClasses = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    )
    /** 在 updateDarkLightMode → setDrawable 调用链中传递岛类型 */
    private val islandTypeHolder = ThreadLocal<IslandType>()
    private val stateOwner = ThreadLocal<Any>()

    /** 上一次确定的岛类型（在 islandTypeHolder 被清除后供其他 hook 使用） */
    @Volatile
    private var lastIslandType: IslandType? = null


    private val cachedBlurEnabled = ConcurrentHashMap<IslandType, Boolean>()
    private val clearedSharedLayers = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Any, Boolean>())
    )


    // Hook closures retain their own binding. Registries must not pin plugin generations.
    private val maskCleanups = Collections.synchronizedMap(
        WeakHashMap<Class<*>, WeakReference<MaskBlurCleanup>>()
    )

    @Volatile
    private var hookModule: XposedModule? = null

    private val stockDrawables = IslandStockDrawables()

    internal fun rememberSuppressedSystemDrawable(view: View, drawable: Drawable) =
        stockDrawables.rememberSuppressedSystemDrawable(view, drawable)

    internal fun restoreMediaOuterDrawable(view: View) = stockDrawables.restoreMediaOuterDrawable(view)

    internal fun restoreSuppressedSystemDrawable(view: View) =
        stockDrawables.restoreSuppressedSystemDrawable(view)

    private val targets = IslandBackgroundTargets { lastIslandType }
    private val images = IslandBackgroundImages(
        mainHandler,
        isBlurEnabled = ::anyBlurEnabled,
        onImageChanged = ::scheduleImageRefresh,
        reportError = { module, message -> logError(module, message) },
    )

    private fun hasBgFileForType(type: IslandType): Boolean = images.hasBgFileForType(type, hookModule)

    private fun anyCustomBgConfigured(): Boolean = images.anyCustomBgConfigured(hookModule)

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        hookModule = module
        images.reloadBackgroundSources(module)
        hookDynamicClassLoaders(module)
    }

    /**
     * Hook 所有 ClassLoader 构造方法，在加载时尝试识别并 Hook DynamicIsland 相关类。
     */
    private fun hookDynamicClassLoaders(module: XposedModule) {
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) { cl ->
            onClassLoaderLoaded(module, cl)
        }
    }

    /**
     * 当新的 ClassLoader 加载时，尝试识别并 Hook DynamicIsland 相关类。
     */
    private fun onClassLoaderLoaded(module: XposedModule, classLoader: ClassLoader) {
        try {
            val bgViewClass = try {
                classLoader.loadClass("miui.systemui.dynamicisland.DynamicIslandBackgroundView")
            } catch (_: ClassNotFoundException) {
                return
            }
            val contentViewClass = runCatching {
                classLoader.loadClass("miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView")
            }.getOrNull() ?: return
            val stateClass = runCatching {
                classLoader.loadClass("miui.systemui.dynamicisland.event.DynamicIslandState")
            }.getOrNull() ?: return
            if (!hookedBackgroundClasses.add(bgViewClass)) return

            hookSetDrawable(module, bgViewClass)
            hookAlphaAnimation(module, bgViewClass)

            try {
                // HyperOS 4: the new property updater restores container/mask layers.
                // Detect the ABI instead of reading ro.* properties, which change between betas.
                val os4Updater = findOs4PropertyUpdater(classLoader)
                hookUpdateDarkLightMode(
                    module,
                    contentViewClass,
                    stateClass,
                    clearOs4InitialLayers = os4Updater != null,
                )
                hookUpdateBackgroundBg(module, contentViewClass)

                if (os4Updater != null) {
                    runCatching {
                        classLoader.loadClass(
                            "miui.systemui.dynamicisland.window.content.DynamicIslandContentView",
                        )
                    }.getOrNull()?.let { realContentClass ->
                        hookOs4InitialContentLayers(module, realContentClass)
                    }
                    hookOs4PropertyUpdater(module, os4Updater, contentViewClass)
                } else {
                    // HyperOS 3: containerScheduleUpdate() itself is the final mask writer.
                    runCatching {
                        classLoader.loadClass(
                            "miui.systemui.dynamicisland.anim.DynamicIslandAnimationDelegate",
                        )
                    }.getOrNull()?.let { animationClass ->
                        hookOs3ContainerUpdate(module, animationClass, contentViewClass)
                    }
                }
            } catch (e: Throwable) {
                logError(module, "Failed to hook updateDarkLightMode/updateBackgroundBg: ${e.message}")
            }

        } catch (e: Throwable) {
            logError(module, "Hook setup failed for CL: ${e.message}")
        }
    }

    /**
     * 获取当前岛类型（优先 ThreadLocal，回退到 lastIslandType）。
     */
    private fun getCurrentIslandType(): IslandType? {
        return islandTypeHolder.get() ?: lastIslandType
    }

    /**
     * Hook DynamicIslandBackgroundView.setDrawable(Drawable)。
     *
     * ★ 仅当当前岛类型有自定义背景时替换 drawable，不影响其他类型。
     * 替换后，精准清除当前类型主视图的遮罩（不遍历所有子 View，避免跨类型干扰）。
     * 额外的遮罩清除由 hookUpdateBackgroundBg 和 hookContainerScheduleUpdate 处理。
     */
    private fun hookSetDrawable(module: XposedModule, bgViewClass: Class<*>) {
        try {
            val setDrawableMethod = bgViewClass.getDeclaredMethod("setDrawable", Drawable::class.java)

            module.profiledHook("IslandBackgroundHook", setDrawableMethod).intercept { chain ->
                val bgView = chain.thisObject as? View
                // updateDarkLightMode(state) receives the destination before the shared
                // ContentView.state field is updated. Its ThreadLocal is authoritative here;
                // preferring the old field misclassifies DEFAULT EXPAND as the previous BIG/SOFT.
                val type = getCurrentIslandType()
                    ?: bgView?.let(targets::resolveTypeForBackgroundView)
                if (usesSystemBackground(bgView)) {
                    bgView?.let {
                        stockDrawables.forget(it)
                    }
                    return@intercept chain.proceed()
                }

                // updateDarkLightMode() creates dynamic_island_background_big_island_dark
                // when another island disappears and BIG is re-asserted. Reject that
                // outer drawable before it reaches DynamicIslandBackgroundView; clearing
                // only container/fake layers cannot affect this independent draw slot.
                if (chain.args.getOrNull(0) is Drawable && type != null &&
                    isSystemSoftGlass(type)
                ) {
                    if (bgView != null) rememberSuppressedSystemDrawable(bgView, chain.args[0] as Drawable)
                    return@intercept null
                }

                val result = chain.proceed()
                if (bgView != null) {
                    synchronized(backgroundViews) {
                        if (backgroundViews.size < 64) backgroundViews[bgView] = true
                    }
                    stockDrawables.forget(bgView)
                }

                if (type != null && shouldOwnOuterDrawable(type)) {
                    val customDrawable = bgView?.let {
                        images.loadCustomDrawable(type, it, module, getStokeWidth(it, bgViewClass))
                    }

                    if (customDrawable != null) {
                        try {
                            val drawableField = findField(bgViewClass, "drawable")
                                ?: return@intercept null
                            val renderDrawable = IslandOutlineHook.withOutline(
                                customDrawable,
                                chain.args.getOrNull(0) as? Drawable,
                                type == IslandType.EXPAND,
                                type.name,
                            )
                            stockDrawables.rememberReplacedDrawable(bgView, chain.args.getOrNull(0) as? Drawable, renderDrawable)
                            stockDrawables.setWeakCallback(renderDrawable, bgView)
                            drawableField.set(chain.thisObject, renderDrawable)
                        } catch (e: Exception) {
                            logError(module, "Reflection set drawable failed: ${e.message}")
                        }

                        // Each state owns either its image or an independent black
                        // fallback, so clearing a shared stale mask cannot expose alpha.
                        if (bgView is ViewGroup) {
                            clearMaskForCurrentType(bgView, type)
                        }
                    }
                }

                result
            }

        } catch (e: Throwable) {
            logError(module, "Failed to hook setDrawable: ${e.message}")
        }
    }

    internal fun usesSystemBackground(backgroundView: View?, typeName: String? = null): Boolean {
        if (MediaCardBackgroundPolicy.overrideEnabled()) return false
        val type = typeName ?: islandTypeHolder.get()?.name
            ?: backgroundView?.let(targets::resolveTypeForBackgroundView)?.name
        if (type != IslandType.EXPAND.name) return false
        val owner = stateOwner.get() ?: (backgroundView as? ViewGroup)?.let(targets::findRealContentView)
        return MediaCardBackgroundPolicy.usesSystemBackground(type, owner)
    }

    private fun clearMaskForCurrentType(bgView: ViewGroup, currentType: IslandType) {
        // 遍历到 DynamicIslandContentView
        for (i in 0 until bgView.childCount) {
            val contentView = bgView.getChildAt(i)
            if (contentView !is ViewGroup) continue

            // 遍历 contentView 的子 View，找匹配当前类型的那个
            for (j in 0 until contentView.childCount) {
                val child = contentView.getChildAt(j)
                val childType = targets.getIslandTypeForView(child)

                // ★ 只清除类型完全匹配的主视图，跳过 container 和不匹配的类型
                if (childType == currentType) {
                    clearMaskForView(child)
                }
            }
        }
    }

    /**
     * Hook DynamicIslandBaseContentView.updateDarkLightMode。
     *
     * 通过 DynamicIslandState 子类名判断岛类型，存入 ThreadLocal + lastIslandType。
     */
    private fun hookUpdateDarkLightMode(
        module: XposedModule,
        contentViewClass: Class<*>,
        stateClass: Class<*>,
        clearOs4InitialLayers: Boolean,
    ) {
        try {
            val method = contentViewClass.getDeclaredMethod(
                "updateDarkLightMode",
                stateClass,
                String::class.java,
                Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            )
            val containerMethod = if (clearOs4InitialLayers) {
                contentViewClass.getMethod("getContainer").apply { isAccessible = true }
            } else {
                null
            }
            val maskMethod = if (clearOs4InitialLayers) {
                runCatching {
                    contentViewClass.getMethod("getMask").apply { isAccessible = true }
                }.getOrNull()
            } else {
                null
            }

            module.profiledHook("IslandBackgroundHook", method).intercept { chain ->
                val state = chain.args[0]
                val stateName = state?.javaClass?.simpleName ?: ""
                val stateFullName = state?.javaClass?.name ?: ""

                val type = targets.resolveIslandType(stateName, stateFullName)

                if (type != null) {
                    islandTypeHolder.set(type)
                    chain.thisObject?.let(stateOwner::set)
                    lastIslandType = type
                }

                try {
                    val result = chain.proceed()
                    // OS4's real container starts with dynamic_island_background from XML.
                    // Restored islands can become visible without an IslandPropertyUpdater
                    // frame, so remove that initial host in the first state transaction.
                    if (type != null && clearOs4InitialLayers && shouldClearSharedMask(type) &&
                        !MediaCardBackgroundPolicy.usesSystemBackground(type.name, chain.thisObject)
                    ) {
                        val contentView = chain.thisObject
                        if (contentView != null) noteClearedSharedLayers(contentView)
                        runCatching { containerMethod?.invoke(contentView) as? View }
                            .getOrNull()
                            ?.let { clearSharedContainer(it, type) }
                        runCatching { maskMethod?.invoke(contentView) as? View }
                            .getOrNull()
                            ?.let(::clearMaskForView)
                    }
                    result
                } finally {
                    islandTypeHolder.remove()
                    stateOwner.remove()
                }
            }

        } catch (e: Throwable) {
            logError(module, "Failed to hook updateDarkLightMode: ${e.message}")
        }
    }


    /**
     * Hook DynamicIslandBackgroundView.alphaAnimation(float)。
     *
     * ★ 仅当当前岛类型有自定义背景时设 alpha=1.0 并跳过 Folme 动画。
     */
    private fun hookAlphaAnimation(module: XposedModule, bgViewClass: Class<*>) {
        try {
            val alphaMethod = bgViewClass.getDeclaredMethod("alphaAnimation", Float::class.javaPrimitiveType)

            module.profiledHook("IslandBackgroundHook", alphaMethod).intercept { chain ->
                val type = getCurrentIslandType()

                if (type != null && shouldClearMaskForType(type) &&
                    !usesSystemBackground(chain.thisObject as? View)
                ) {
                    val bgView = chain.thisObject
                    try {
                        val alphaField = findField(bgViewClass, "backgroundAlpha")
                            ?: return@intercept chain.proceed()
                        alphaField.setFloat(bgView, 1.0f)

                        val scheduleMethod = findMethod(bgViewClass, "scheduleUpdate")
                            ?: return@intercept chain.proceed()
                        scheduleMethod.invoke(bgView)
                    } catch (e: Exception) {
                        logError(module, "alphaAnimation override failed: ${e.message}, falling back")
                        chain.proceed()
                    }
                    return@intercept null
                }

                chain.proceed()
                null
            }

        } catch (e: Throwable) {
            logError(module, "Failed to hook alphaAnimation: ${e.message}")
        }
    }


    /**
     * 清除 View 的暗色遮罩：设置 background=null + blur mode=0 + 清除 blend colors。
     *
     * ★ 必须同时设 blur mode=0，否则残留的 blur mode 会导致系统继续施加模糊效果，
     *   在某些设备上表现为半透明暗色叠加覆盖自定义背景。
     */
    private fun clearMaskForView(view: View) {
        view.background = null
        disableBlurAndClearBlend(view)
    }

    internal fun clearManagedVisualMask(view: View) {
        clearMaskForView(view)
    }

    /** Commits shared-layer transparency only after the real SOFT target owns its renderer. */
    internal fun clearCommittedSoftLayers(contentView: Any, typeName: String) {
        val type = when (typeName) {
            "SMALL" -> IslandType.SMALL
            "BIG" -> IslandType.BIG
            "EXPAND" -> IslandType.EXPAND
            else -> return
        }
        if (MediaCardBackgroundPolicy.usesSystemBackground(type.name, contentView) ||
            !hasCommittedVisual(contentView, type)
        ) return
        noteClearedSharedLayers(contentView)
        runCatching {
            contentView.javaClass.getMethod("getContainer").invoke(contentView) as? View
        }.getOrNull()?.let { clearSharedContainer(it, type) }
        runCatching {
            contentView.javaClass.getMethod("getMask").invoke(contentView) as? View
        }.getOrNull()?.let(::clearMaskForView)
    }

    internal fun restoreMediaSharedLayers(contentView: Any) {
        if (!clearedSharedLayers.remove(contentView)) return
        runCatching {
            val delegate = contentView.javaClass.getMethod("getAnimatorDelegate").invoke(contentView)
                ?: return@runCatching
            delegate.javaClass.getMethod("containerScheduleUpdate").invoke(delegate)
        }
    }

    private fun noteClearedSharedLayers(contentView: Any) {
        synchronized(clearedSharedLayers) {
            if (clearedSharedLayers.size < 64) clearedSharedLayers.add(contentView)
        }
    }

    /**
     * 禁用 blur 并清除 blend colors。
     * blur mode 设为 0 + 清除 blend colors，确保无暗色叠加残留。
     * ★ 反射对象缓存，避免每次调用都做类加载+方法查找。
     */
    private fun disableBlurAndClearBlend(view: View) {
        maskCleanupFor(view)?.clear(view)
    }

    private fun maskCleanupFor(view: View): MaskBlurCleanup? {
        var ancestor: View? = view
        while (ancestor != null) {
            var type: Class<*>? = ancestor.javaClass
            while (type != null) {
                maskCleanups[type]?.get()?.let { cleanup ->
                    return cleanup
                }
                type = type.superclass
            }
            ancestor = ancestor.parent as? View
        }
        return null
    }

    private fun bindMaskCleanup(contentClass: Class<*>): MaskBlurCleanup {
        synchronized(maskCleanups) {
            maskCleanups[contentClass]?.get()?.let { return it }
            val cleanup = MaskBlurCleanup.resolve(contentClass)
            maskCleanups.entries.removeAll { it.value.get() == null }
            if (maskCleanups.size < 32) maskCleanups[contentClass] = WeakReference(cleanup)
            return cleanup
        }
    }

    private fun clearMaskForView(view: View, cleanup: MaskBlurCleanup, checkFrameworkState: Boolean = false) {
        if (view.background != null) view.background = null
        cleanup.clear(view, checkFrameworkState)
    }

    private fun anyBlurEnabled(): Boolean {
        return isBlurEnabledForType(IslandType.SMALL) ||
            isBlurEnabledForType(IslandType.BIG) ||
            isBlurEnabledForType(IslandType.EXPAND)
    }

    /**
     * 统一辅助方法：将自定义 drawable 应用到 backgroundView 并安排重绘。
     *
     * 1. 通过反射设置 drawable 字段
     * 2. 设置 backgroundAlpha = 1.0
     * 3. 取消 Folme 动画（设 backgroundAlpha 直接覆盖）
     * 4. 调用 scheduleUpdate() 触发重绘
     * 5. 精准清除当前类型主视图的遮罩
     */
    private fun applyDrawableToBgView(
        bgView: View,
        bgViewClass: Class<*>,
        type: IslandType,
        module: XposedModule,
        customDrawable: Drawable
    ) {
        try {
            val drawable = customDrawable
            val drawableField = findField(bgViewClass, "drawable") ?: return
            val stockDrawable = drawableField.get(bgView) as? Drawable
            val renderDrawable = IslandOutlineHook.withOutline(
                drawable,
                stockDrawable,
                type == IslandType.EXPAND,
                type.name,
            )
            stockDrawables.rememberReplacedDrawable(bgView, stockDrawable, renderDrawable)
            stockDrawables.setWeakCallback(renderDrawable, bgView)
            drawableField.set(bgView, renderDrawable)
        } catch (e: Exception) {
            logError(module, "applyDrawable failed: ${e.message}")
        }

        try {
            val alphaField = findField(bgViewClass, "backgroundAlpha")
            alphaField?.setFloat(bgView, 1.0f)
        } catch (_: Exception) {}

        try {
            val scheduleMethod = findMethod(bgViewClass, "scheduleUpdate")
            scheduleMethod?.invoke(bgView)
        } catch (_: Exception) {}

        if (bgView is ViewGroup) {
            clearMaskForCurrentType(bgView, type)
        }
    }

    /** Restores this state's image or black fallback after another state releases the shared slot. */
    internal fun restoreCustomBackground(backgroundView: View, typeName: String) {
        val type = when (typeName) {
            "SMALL" -> IslandType.SMALL
            "BIG" -> IslandType.BIG
            "EXPAND" -> IslandType.EXPAND
            else -> return
        }
        if (usesSystemBackground(backgroundView, typeName)) return
        val module = hookModule ?: return
        val drawable = images.loadCustomDrawable(
            type,
            backgroundView,
            module,
            getStokeWidth(backgroundView, backgroundView.javaClass),
        ) ?: return
        applyDrawableToBgView(
            backgroundView,
            backgroundView.javaClass,
            type,
            module,
            drawable,
        )
    }

    /** Creates an independent image drawable for a fake transition island. */
    internal fun createTransitionBackground(view: View, typeName: String): Drawable? {
        if (MediaCardBackgroundPolicy.usesSystemBackground(typeName, MediaCardBackgroundPolicy.contentOwner(view))) {
            return null
        }
        val type = when (typeName) {
            "SMALL" -> IslandType.SMALL
            "BIG" -> IslandType.BIG
            "EXPAND" -> IslandType.EXPAND
            else -> return null
        }
        val module = hookModule ?: return null
        return images.loadCustomDrawable(type, view, module, allowBlurFallback = true)
    }


    internal fun sameBackground(first: Drawable?, second: Drawable): Boolean =
        images.sameBackground(first, second)

    internal fun updateStockOutline(
        backgroundView: Any?,
        stockDrawable: Drawable?,
        typeName: String?,
    ) {
        val view = backgroundView as? View ?: return
        val stock = stockDrawable ?: return
        val type = getCurrentIslandType() ?: return
        if (type.name != typeName) return
        val drawableField = findField(view.javaClass, "drawable") ?: return
        val current = runCatching { drawableField.get(view) as? Drawable }.getOrNull()
        val updated = IslandOutlineHook.refreshOutline(
            current,
            stock,
            type == IslandType.EXPAND,
            type.name,
        ) ?: return
        stockDrawables.setWeakCallback(updated, view)
        runCatching { drawableField.set(view, updated) }
        view.invalidate()
    }

    /**
     * Hook DynamicIslandBaseContentView.updateBackgroundBg(View, boolean)。
     *
     * ★ 根据 View 自身类型判断是否需要跳过原方法：
     *   - View 属于有自定义背景的类型 → 跳过原方法，清除遮罩（background + blur + blend）
     *   - View 属于无自定义背景的类型 → 执行原方法，完全跟随系统
     *
     * 这样只配 BIG 背景时，updateBackgroundBg(smallIslandView) 仍走原方法，
     * smallIslandView 的遮罩正常设置，不会变透明。
     */
    private fun hookUpdateBackgroundBg(module: XposedModule, contentViewClass: Class<*>) {
        try {
            val cleanup = bindMaskCleanup(contentViewClass)
            val method = contentViewClass.getDeclaredMethod(
                "updateBackgroundBg",
                View::class.java,
                Boolean::class.javaPrimitiveType
            )

            module.profiledHook("IslandBackgroundHook", method).intercept { chain ->
                val view = chain.args[0] as? View ?: return@intercept chain.proceed()
                val viewType = targets.getIslandTypeForView(view)
                if (MediaCardBackgroundPolicy.usesSystemBackground(viewType?.name, chain.thisObject)) {
                    return@intercept chain.proceed()
                }

                if (viewType != null && hasBgFileForType(viewType)) {
                    clearMaskForView(view, cleanup)
                    return@intercept null
                }

                if (viewType != null && isBlurEnabledForType(viewType)) {
                    // The native BlurDrawable lives on DynamicIslandBackgroundView.
                    // Any stock background on this content view is above it and would
                    // make the blur appear opaque until another feature clears it.
                    clearMaskForView(view, cleanup)
                    return@intercept null
                }

                // 无自定义背景 → 执行原方法
                chain.proceed()
                null
            }

        } catch (e: Throwable) {
            logError(module, "Failed to hook updateBackgroundBg: ${e.message}")
        }
    }

    /**
     * HyperOS 3 path.
     *
     * OS3 restores the shared container background from
     * DynamicIslandAnimationDelegate.containerScheduleUpdate(). Keep this path intact for OS3;
     * OS4 is handled at IslandPropertyUpdater below.
     */
    private fun hookOs3ContainerUpdate(
        module: XposedModule,
        animDelegateClass: Class<*>,
        contentViewClass: Class<*>,
    ) {
        if (!hookedOs3AnimationClasses.add(animDelegateClass)) return
        try {
            val viewField = animDelegateClass.getDeclaredField("view").apply { isAccessible = true }
            val access = createManagedLayerAccess(contentViewClass, includeOs4Mask = false)
            val method = animDelegateClass.declaredMethods.firstOrNull {
                it.name == "containerScheduleUpdate" && it.parameterCount == 0
            } ?: return
            method.isAccessible = true
            module.profiledHook("IslandBackgroundHook", method).intercept { chain ->
                val result = chain.proceed()
                if (!anyManagedOuterVisual()) return@intercept result
                runCatching { viewField.get(chain.thisObject) }
                    .getOrNull()
                    ?.let { clearManagedLayers(it, access) }
                result
            }
        } catch (e: Throwable) {
            hookedOs3AnimationClasses.remove(animDelegateClass)
            logError(module, "Failed to hook OS3 containerScheduleUpdate: ${e.message}")
        }
    }

    /** The class moved packages in some OS4 beta builds, so probe both binary names. */
    private fun findOs4PropertyUpdater(classLoader: ClassLoader): Class<*>? {
        return sequenceOf(
            "miui.systemui.dynamicisland.anim.ui.animator.IslandPropertyUpdater",
            "miui.systemui.dynamicisland.anim.p110ui.animator.IslandPropertyUpdater",
        ).mapNotNull { name -> runCatching { classLoader.loadClass(name) }.getOrNull() }
            .firstOrNull()
    }

    /** Removes OS4's XML-provided black container before a restored island can be shown. */
    private fun hookOs4InitialContentLayers(module: XposedModule, contentClass: Class<*>) {
        if (!hookedOs4ContentClasses.add(contentClass)) return
        val method = runCatching { contentClass.getDeclaredMethod("onFinishInflate") }
            .getOrNull() ?: return
        val containerMethod = runCatching { contentClass.getMethod("getContainer") }
            .getOrNull() ?: return
        val maskMethod = runCatching { contentClass.getMethod("getMask") }.getOrNull()
        method.isAccessible = true
        module.profiledHook("IslandBackgroundHook", method).intercept { chain ->
            val result = chain.proceed()
            // With mixed stock/custom states, wait for updateDarkLightMode where the state is
            // known. Clearing at inflation is safe only when every state owns the shared host.
            if (MediaCardBackgroundPolicy.overrideEnabled() &&
                IslandType.entries.all(::shouldClearSharedMask) &&
                IslandType.entries.none(::isSystemSoftGlass)
            ) {
                val contentView = chain.thisObject
                if (contentView != null) noteClearedSharedLayers(contentView)
                runCatching { containerMethod.invoke(contentView) as? View }
                    .getOrNull()
                    ?.let(::clearMaskForView)
                runCatching { maskMethod?.invoke(contentView) as? View }
                    .getOrNull()
                    ?.let(::clearMaskForView)
            }
            result
        }
    }

    /**
     * HyperOS 4 path.
     *
     * New OS4 builds moved all per-frame writes into IslandPropertyUpdater. Hooking the delegate
     * is too early/indirect now: updateContainer() can restore the stock Drawable, MiBlur blend,
     * bionics material and island_mask after it. Clear them directly after the final writer.
     */
    private fun hookOs4PropertyUpdater(
        module: XposedModule,
        updaterClass: Class<*>,
        contentViewClass: Class<*>,
    ) {
        if (!hookedOs4PropertyUpdaterClasses.add(updaterClass)) return
        try {
            val viewField = updaterClass.getDeclaredField("view").apply { isAccessible = true }
            val access = createManagedLayerAccess(contentViewClass, includeOs4Mask = true)
            val methods = updaterClass.declaredMethods.filter {
                it.name == "updateContainer" && it.parameterCount == 1
            }
            if (methods.isEmpty()) error("updateContainer(IslandAnimProperties) not found")
            methods.forEach { method ->
                method.isAccessible = true
                module.profiledHook("IslandBackgroundHook", method).intercept { chain ->
                    val result = chain.proceed()
                    if (!anyManagedOuterVisual()) return@intercept result
                    runCatching { viewField.get(chain.thisObject) }
                        .getOrNull()
                        ?.let { clearManagedLayers(it, access) }
                    result
                }
            }
        } catch (e: Throwable) {
            hookedOs4PropertyUpdaterClasses.remove(updaterClass)
            logError(module, "Failed to hook OS4 IslandPropertyUpdater: ${e.message}")
        }
    }

    /** Clears only layers owned by the currently rendered state. */
    private fun clearManagedLayers(contentView: Any, access: ManagedLayerAccess) {
        val state = runCatching { access.stateMethod?.invoke(contentView) }.getOrNull()
            ?: runCatching { access.stateField?.get(contentView) }.getOrNull()
        val resolvedType = targets.resolveIslandType(
            state?.javaClass?.simpleName.orEmpty(),
            state?.javaClass?.name.orEmpty(),
        )
        if (resolvedType != null) {
            targets.managedContentTypes[contentView] = resolvedType
        }
        // Hidden/Deleted are animation states, not proof that drawing has stopped. OS4 keeps
        // shrinking the previous island after entering them, so continue clearing the masks for
        // that previous SMALL/BIG/EXPAND type until the View instance is discarded.
        val type = resolvedType ?: targets.managedContentTypes[contentView] ?: return
        if (MediaCardBackgroundPolicy.usesSystemBackground(type.name, contentView) ||
            !shouldClearSharedMask(type)
        ) return

        val container = runCatching { access.containerMethod.invoke(contentView) as? View }
            .getOrNull() ?: return
        val checkFrameworkState = access.maskMethod != null &&
            IslandBlurRuntime.configStore.materialFor(type.blurType).type == MaterialType.LIQUID
        noteClearedSharedLayers(contentView)
        clearMaskForView(container, access.cleanup, checkFrameworkState)

        // OS3 did not use island_mask as the final per-frame visual writer. OS4 does, and its
        // gradient/bionics state is independent from View.background, so clear all three states.
        runCatching { access.maskMethod?.invoke(contentView) as? View }
            .getOrNull()
            ?.let { clearMaskForView(it, access.cleanup, checkFrameworkState) }
    }


    private fun createManagedLayerAccess(
        contentViewClass: Class<*>,
        includeOs4Mask: Boolean,
    ): ManagedLayerAccess {
        val stateMethod = runCatching {
            contentViewClass.getMethod("getState").apply { isAccessible = true }
        }.getOrNull()
        val stateField = if (stateMethod == null) {
            contentViewClass.getDeclaredField("state").apply { isAccessible = true }
        } else {
            null
        }
        val containerMethod = contentViewClass.getMethod("getContainer").apply {
            isAccessible = true
        }
        val maskMethod = if (includeOs4Mask) {
            runCatching {
                contentViewClass.getMethod("getMask").apply { isAccessible = true }
            }.getOrNull()
        } else {
            null
        }
        return ManagedLayerAccess(stateMethod, stateField, containerMethod, maskMethod, bindMaskCleanup(contentViewClass))
    }


    private fun shouldClearMaskForType(type: IslandType): Boolean {
        return hasBgFileForType(type) ||
            (!isSystemSoftGlass(type) && isBlurEnabledForType(type))
    }

    private fun shouldOwnOuterDrawable(type: IslandType): Boolean {
        if (isSystemSoftGlass(type)) return false
        return hasBgFileForType(type) ||
            (!isBlurEnabledForType(type) && anyCustomBgConfigured())
    }

    private fun anyManagedOuterVisual(): Boolean {
        return anyCustomBgConfigured() || anyBlurEnabled() || anySystemSoftGlass()
    }

    private fun clearSharedContainer(container: View, type: IslandType) {
        if (!shouldClearSharedMask(type)) return
        // Both generations may restore blend/bionics state without assigning a Drawable, so
        // background == null alone is not a reliable indication that the mask is gone.
        clearMaskForView(container)
    }

    private fun shouldClearSharedMask(type: IslandType): Boolean {
        // SOFT owns the concrete state View, while container/island_mask are independent
        // shared black layers written by IslandPropertyUpdater. Clear those hosts exactly
        // like the Gaussian path; this never touches the Bionics material on the child View.
        if (isSystemSoftGlass(type)) {
            return true
        }
        // LiquidGlassDrawable is installed only on an active blur state, so the same blur key
        // deliberately covers both the plain glass/blur pipeline and custom image backgrounds.
        return isBlurEnabledForType(type) || anyCustomBgConfigured()
    }

    /** Shared masks may be removed only after this ContentView owns a drawable/material. */
    private fun hasCommittedVisual(contentView: Any?, type: IslandType): Boolean {
        if (!isSystemSoftGlass(type)) return true
        val root = contentView as? View ?: return false
        if (SoftGlassController.hasManagedDescendant(root)) return true
        val backgroundView = targets.findBackgroundAncestor(root) ?: return false
        return IslandBlurRuntime.outerBlurRegistry.hasActiveVisual(backgroundView)
    }

    private fun isBlurEnabledForType(type: IslandType): Boolean {
        cachedBlurEnabled[type]?.let { return it }
        val blurKey = when (type) {
            IslandType.SMALL -> KEY_SMALL_BLUR_ENABLED
            IslandType.BIG -> KEY_BIG_BLUR_ENABLED
            IslandType.EXPAND -> KEY_EXPAND_BLUR_ENABLED
        }
        val runtimeStore = IslandBlurRuntime.configStore
        val enabled = runtimeStore.materialFor(type.blurType).type != MaterialType.SOFT &&
            (ConfigManager.getBoolean(blurKey, false) ||
                runtimeStore.blurFor(type.blurType).isActive)
        return enabled.also { cachedBlurEnabled[type] = it }
    }

    private fun isSystemSoftGlass(type: IslandType): Boolean =
        IslandBlurRuntime.configStore.materialFor(type.blurType).type == MaterialType.SOFT

    private fun anySystemSoftGlass(): Boolean {
        return IslandType.entries.any(::isSystemSoftGlass)
    }

    private fun getStokeWidth(bgView: View, bgViewClass: Class<*>): Int =
        runCatching { findField(bgViewClass, "stokeWidth")?.getInt(bgView) }.getOrNull() ?: 0

    override fun onConfigChanged() {
        cachedBlurEnabled.clear()
        targets.managedContentTypes.clear()
        images.onConfigChanged(hookModule)
    }

}
