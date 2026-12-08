package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.StatusBarTextColorHook
import io.github.hyperisland.xposed.hook.SystemUI.IslandTransitionVisualHook
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.IslandBlurRuntime
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findField
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.lifecycle.IslandStateResolver
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.BlurConfig
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialConfig
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialType
import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassController
import io.github.hyperisland.xposed.logError
import io.github.hyperisland.xposed.logWarn
import io.github.hyperisland.xposed.log
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.Method
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/** Applies HyperOS native live background blur independently to each island state. */
object IslandBlurHook : BaseHook() {

    private const val TAG = "HyperIsland[IslandBlur]"
    private const val CONTENT_VIEW_CLASS =
        "miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView"
    private const val FAKE_CONTENT_VIEW_CLASS =
        "miui.systemui.dynamicisland.window.content.DynamicIslandContentFakeView"
    private const val BACKGROUND_VIEW_CLASS =
        "miui.systemui.dynamicisland.DynamicIslandBackgroundView"
    private val hookedContentClasses = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    )
    private val hookedPreparationClasses = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    )
    private val softOuterBackgrounds = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    )
    private val refreshTargets = Collections.synchronizedMap(
        WeakHashMap<View, RefreshTarget>()
    )
    private val contentLastTypes = Collections.synchronizedMap(
        WeakHashMap<Any, IslandType>()
    )
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refreshTrackedViews() }
    private val sceneTintListener: (Int) -> Unit = { SoftGlassController.requestSceneBrightnessRefresh() }
    private val islandTypeHolder = ThreadLocal<IslandType>()
    private val preparingTypeHolder = ThreadLocal<IslandType>()
    private val configStore = IslandBlurRuntime.configStore
    private val outerBlurRegistry = IslandBlurRuntime.outerBlurRegistry

    @Volatile
    private var lastIslandType: IslandType? = null

    @Volatile
    private var islandTempHidden = false

    @Volatile
    private var notificationPanelTempHide = false

    @Volatile
    private var tempHideRecoveryPending = false

    private val softCommits = IslandSoftCommitQueue(::materialForType, ::commitVisibleSoftTarget)
    private val noContentCleanup = IslandNoContentCleanup(mainHandler) { content, background, drawableField, reason ->
        deactivateOuterBlur(background, drawableField, reason)
        contentLastTypes.remove(content)
        if (outerBlurRegistry.isEmpty()) lastIslandType = null
    }
    private val visibilityObserver = IslandContentVisibilityObserver(
        mainHandler,
        cleanup = noContentCleanup,
        needsObservation = {
            configStore.anyMaterialEnabled || noContentCleanup.hasPending() || softCommits.hasPending() ||
                !outerBlurRegistry.isEmpty() || tempHideRecoveryPending
        },
        lastType = { contentLastTypes[it] },
        islandTempHidden = { islandTempHidden },
        notificationPanelTempHide = { notificationPanelTempHide },
        tempHideRecoveryPending = { tempHideRecoveryPending },
        materialForType = ::materialForType,
        commitVisibleSoftTarget = ::commitVisibleSoftTarget,
        hideEdgeHighlight = outerBlurRegistry::hideEdgeHighlight,
        onRecovered = { tempHideRecoveryPending = false },
    )

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return
        StatusBarTextColorHook.addReadableTintListener(sceneTintListener)
        SoftGlassController.requestSceneBrightnessRefresh()
        configStore.reload()
        if (configStore.anyHyperLightSync) mainHandler.post { refreshHyperLightSettings() }
        hookPlugin(module, param.defaultClassLoader)
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) { classLoader ->
            hookPlugin(module, classLoader)
        }
    }

    override fun onConfigChanged() {
        configStore.reload()
        SoftGlassController.requestSceneBrightnessRefresh()
        mainHandler.post {
            refreshTrackedSoftGlassViews()
            refreshHyperLightSettings()
            outerBlurRegistry.onConfigChanged()
        }
        mainHandler.removeCallbacks(refreshRunnable)
        if (configStore.anyMaterialEnabled) {
            mainHandler.postDelayed(refreshRunnable, 80L)
        }
    }

    private fun refreshHyperLightSettings() {
        SoftGlassController.refreshHyperLightSettings(configStore.anyHyperLightSync) { type ->
            materialForType(type).takeIf { it.type == MaterialType.SOFT }?.softGlass
        }
    }

    private fun hookPlugin(module: XposedModule, classLoader: ClassLoader) {
        var installStage = "content-class"
        try {
            val contentClass = Class.forName(CONTENT_VIEW_CLASS, false, classLoader)
            installStage = "background-class"
            val backgroundClass = Class.forName(BACKGROUND_VIEW_CLASS, false, classLoader)
            installStage = "state-class"
            val stateClass = Class.forName(
                "miui.systemui.dynamicisland.event.DynamicIslandState",
                false,
                classLoader,
            )
            installStage = "window-class"
            val windowViewClass = Class.forName(
                "miui.systemui.dynamicisland.window.DynamicIslandWindowView",
                false,
                classLoader,
            )
            installStage = "blur-compat"
            val compatClass = sequenceOf(
                "miui.systemui.util.MiBlurCompat",
                "miui.util.MiBlurCompat",
            ).mapNotNull { name ->
                runCatching { Class.forName(name, false, classLoader) }.getOrNull()
            }.firstOrNull() ?: throw ClassNotFoundException("MiBlurCompat")
            // createPackageContext(INCLUDE_CODE) can expose a second, standalone plugin copy.
            // Resolve every class's method signatures before any runtime binding or Hook writes:
            // Class.forName alone does not resolve DynamicIslandData and listener dependencies.
            installStage = "loader-validation"
            val preparationClasses = listOf(
                "miui.systemui.dynamicisland.window.content.DynamicIslandContentView",
                "miui.systemui.dynamicisland.window.content.DynamicIslandContentFakeView",
            ).map { Class.forName(it, false, classLoader) }
            (listOf(contentClass, backgroundClass, stateClass, windowViewClass, compatClass) +
                preparationClasses).forEach { it.declaredMethods }
            if (hookedContentClasses.contains(contentClass)) return
            installStage = "runtime-bind"
            if (!SoftGlassController.bindRuntime(module, contentClass, compatClass)) return
            SoftGlassController.observeWindowLifecycle(module, windowViewClass)
            hookPreparationSources(module, classLoader)
            val updateMethod = contentClass.getDeclaredMethod(
                "updateBackgroundBg",
                View::class.java,
                Boolean::class.javaPrimitiveType,
            )
            val backgroundViewField = contentClass.getDeclaredField("backgroundView").apply {
                isAccessible = true
            }
            val stateField = contentClass.getDeclaredField("state").apply {
                isAccessible = true
            }
            val outerDrawableField = backgroundClass.getDeclaredField("drawable").apply {
                isAccessible = true
            }
            if (!hookedContentClasses.add(contentClass)) return
            hookIslandState(
                module,
                contentClass,
                stateClass,
                updateMethod,
                stateField,
                backgroundViewField,
                outerDrawableField,
            )
            hookBackgroundDrawing(module, backgroundClass, outerDrawableField)
            hookBackgroundAlphaUpdates(module, backgroundClass)
            visibilityObserver.install(
                module,
                classLoader,
                stateField,
                backgroundViewField,
                outerDrawableField,
            )
            noContentCleanup.hookAnimationCompletion(module, classLoader)
            hookTempHiddenLifecycle(module, windowViewClass)
            module.profiledHook("IslandBlurHook", updateMethod).intercept { chain ->
                val view = chain.args.getOrNull(0) as? View
                val contentViewBeforeUpdate = chain.thisObject
                val viewTypeBeforeUpdate = view?.let(IslandStateResolver::forView)
                val typeBeforeUpdate = viewTypeBeforeUpdate
                    ?: islandTypeHolder.get()
                    ?: runCatching {
                        IslandStateResolver.fromState(stateField.get(contentViewBeforeUpdate))
                    }.getOrNull()
                    ?: lastIslandType
                if (view != null && MediaCardBackgroundPolicy.usesSystemBackground(
                        typeBeforeUpdate?.name, contentViewBeforeUpdate,
                    )
                ) {
                    val isReal = contentViewBeforeUpdate?.javaClass?.name != FAKE_CONTENT_VIEW_CLASS
                    val promoted = chain.args.getOrNull(1) as? Boolean ?: false
                    softCommits.cancelVisibleSoftCommit(view)
                    SoftGlassController.release(view, restoreBackground = false, releaseSampling = false)
                    val result = chain.proceed()
                    if (isReal && contentViewBeforeUpdate != null) {
                        refreshTargets[view] = RefreshTarget(
                            WeakReference(contentViewBeforeUpdate), updateMethod, promoted,
                            IslandType.EXPAND, stateField,
                        )
                        if (preparingTypeHolder.get() == null) {
                            synchronizeOuterVisual(
                                contentViewBeforeUpdate, IslandType.EXPAND, stateField,
                                backgroundViewField, outerDrawableField,
                            )
                        }
                    }
                    return@intercept result
                }
                val materialBeforeUpdate = typeBeforeUpdate?.let(::materialForType)
                if (view != null && typeBeforeUpdate != null &&
                    materialBeforeUpdate?.type == MaterialType.SOFT &&
                    contentViewBeforeUpdate is View && contentViewBeforeUpdate.javaClass.name == FAKE_CONTENT_VIEW_CLASS &&
                    SoftGlassController.isSystemBionicsActive(view) &&
                    IslandTransitionVisualHook.handleFakeSoftBackground(contentViewBeforeUpdate, view, typeBeforeUpdate.name)
                ) return@intercept null
                val preparingType = preparingTypeHolder.get()
                val stateTypeBeforeUpdate = islandTypeHolder.get() ?: runCatching {
                    IslandStateResolver.fromState(stateField.get(contentViewBeforeUpdate))
                }.getOrNull() ?: lastIslandType
                // updateExpandedView() initializes EXPAND before changing the ContentView state
                // or replacing its notification child. Mark that structural preparation so it
                // cannot be confused with either a stale callback or a visible EXPAND refresh.
                val preparingDestination = preparingType != null && preparingType == typeBeforeUpdate
                val hiddenPreparation = preparingDestination && stateTypeBeforeUpdate != typeBeforeUpdate
                val staleBeforeUpdate = typeBeforeUpdate != null && stateTypeBeforeUpdate != null &&
                    typeBeforeUpdate != stateTypeBeforeUpdate && !preparingDestination
                if (view != null && materialBeforeUpdate?.type != MaterialType.SOFT &&
                    SoftGlassController.isManaged(view)
                ) {
                    // Remove our old Bionics transaction before SystemUI or the Gaussian path
                    // installs the next material. Doing this afterwards would clear the new one.
                    SoftGlassController.release(
                        view,
                        restoreBackground = false,
                        releaseSampling = false,
                    )
                }
                if (view != null && materialBeforeUpdate?.type != MaterialType.SOFT) {
                    softCommits.cancelVisibleSoftCommit(view)
                }
                val realOwner = contentViewBeforeUpdate?.javaClass?.name != FAKE_CONTENT_VIEW_CLASS
                var directSoftApplied = false
                var deferredSoftCommit = false
                val result = if (view != null && typeBeforeUpdate != null && materialBeforeUpdate?.type == MaterialType.SOFT) {
                    if (staleBeforeUpdate || hiddenPreparation) {
                        // Hidden preparation must not acquire a full-size RenderNode crop.
                        // An already-managed outgoing card may still be drawing its collapse,
                        // however: keep that material until its actual visibility edge.
                        softCommits.cancelVisibleSoftCommit(view)
                        if (SoftGlassController.isManaged(view) && isActuallyVisible(view)) {
                            SoftGlassController.retireAfterDraw(view)
                        } else {
                            SoftGlassController.release(view, restoreBackground = false)
                        }
                        null
                    } else if (realOwner && !isActuallyVisible(view)) {
                        // ShowOnceBigIsland/tempShow is created in a secondary ContentView. Its
                        // updateBackgroundBg callback runs while the concrete View is still
                        // detached/0x0, and the controller-level onPreDraw only observes the
                        // primary ContentView. Installing Bionics now prepares a RenderNode but
                        // cannot acquire a sampler lease; Xiaomi then closes pass blur in the
                        // same transaction and the settled charging island becomes transparent.
                        // Defer both material and lease to this exact View's first visible frame.
                        SoftGlassController.release(view, restoreBackground = false)
                        deferredSoftCommit = true
                        null
                    } else {
                        // Same lifecycle edge as Gaussian, different renderer implementation.
                        directSoftApplied = SoftGlassController.apply(
                            view,
                            typeBeforeUpdate,
                            materialBeforeUpdate.softGlass,
                        )
                        if (directSoftApplied) null else chain.proceed()
                    }
                } else {
                    chain.proceed()
                }
                view ?: return@intercept result
                val contentView = chain.thisObject ?: return@intercept result
                val type = typeBeforeUpdate
                if (type != null && !hiddenPreparation) contentLastTypes[contentView] = type
                refreshTargets[view] = RefreshTarget(
                    contentView = WeakReference(contentView),
                    updateMethod = updateMethod,
                    promoted = chain.args.getOrNull(1) as? Boolean ?: false,
                    type = type,
                    stateField = stateField,
                )
                type ?: return@intercept result
                val backgroundView = runCatching {
                    backgroundViewField.get(contentView) as? View
                }.getOrNull()
                val config = configForType(type)
                val stateType = stateTypeBeforeUpdate
                // The shared state field can still contain BIG while expanded_view is
                // already laid out for a focus notification. The target view is authoritative.
                if (backgroundView == null) return@intercept result

                val material = materialForType(type)
                val staleUpdate = stateType != null && type != stateType && !preparingDestination
                // updateExpandedView() prepares a hidden EXPAND child while SMALL/BIG still owns
                // this shared outer drawable. No material may replace or release that outer here.
                val outerShapeView = if (viewTypeBeforeUpdate != null) {
                    view
                } else {
                    IslandStateResolver.concreteView(contentView, type)
                }
                val active = if (hiddenPreparation) {
                    false
                } else if (material.type == MaterialType.SOFT) {
                    if (deferredSoftCommit) {
                        // Do not mutate the currently visible SMALL/BIG outer layer for a hidden
                        // EXPAND preparation. This callback is ownership metadata only.
                        if (deferredSoftCommit && realOwner) {
                            softCommits.armVisibleSoftCommit(
                                view,
                                type,
                                backgroundViewField,
                                outerDrawableField,
                            )
                        }
                        false
                    } else if (directSoftApplied) {
                        softOuterBackgrounds.add(backgroundView)
                        if (realOwner && !hiddenPreparation && !staleUpdate &&
                            isActuallyVisible(view)
                        ) {
                            SoftGlassController.beginRendering(view)
                        }
                        clearOuterForSoftGlass(
                            backgroundView,
                            outerDrawableField,
                            "soft-glass",
                        )
                        true
                    } else if (staleUpdate) {
                        // OS3 has no Bionics renderer and reaches the Gaussian fallback below.
                        // That fallback owns the shared outer drawable, so a hidden stale state
                        // must not replace the currently visible SMALL/BIG/EXPAND drawable.
                        false
                    } else {
                        // Unsupported Bionics devices use the exact Gaussian host pipeline.
                        val shapeView = outerShapeView ?: return@intercept result
                        softOuterBackgrounds.add(backgroundView)
                        IslandBackgroundHook.clearManagedVisualMask(shapeView)
                        applyOuterBlur(
                            backgroundView,
                            shapeView,
                            type,
                            material.softFallback(),
                            outerDrawableField,
                        )
                    }
                } else if (staleUpdate) {
                    false
                } else if (config.isActive) {
                    val shapeView = outerShapeView ?: return@intercept result
                    softOuterBackgrounds.remove(backgroundView)
                    applyOuterBlur(
                        backgroundView,
                        shapeView,
                        type,
                        config,
                        outerDrawableField,
                    )
                } else {
                    softOuterBackgrounds.remove(backgroundView)
                    deactivateOuterBlur(backgroundView, outerDrawableField, "state-update")
                    // DynamicIslandBackgroundView owns one shared drawable slot. A
                    // previous state's blur restores its old stock drawable, not the
                    // current state's image, so re-install the current image here.
                    IslandBackgroundHook.restoreCustomBackground(backgroundView, type.name)
                    false
                }
                if (active) {
                    backgroundView.invalidate()
                }
                result
            }
            module.log { "native island blur hook installed loader=$classLoader" }
        } catch (e: ClassNotFoundException) {
            // Most process/plugin loaders are irrelevant and legitimately miss the content
            // class. Once that class resolves, every later miss is a real compatibility fault.
            if (installStage != "content-class") {
                module.logWarn("hook installation stopped at $installStage: ${e.message}")
            }
        } catch (e: Throwable) {
            module.logError("hook installation failed at $installStage: ${e.stackTraceToString()}")
        }
    }

    internal fun refreshImageBackgrounds() = refreshTrackedViews()

    private fun refreshTrackedViews() {
        val targets = synchronized(refreshTargets) {
            refreshTargets.entries.mapNotNull { (view, target) ->
                val contentView = target.contentView.get() ?: return@mapNotNull null
                Triple(view, contentView, target)
            }
        }
        targets.forEach { (view, contentView, target) ->
            if (!view.isAttachedToWindow) return@forEach
            val currentType = runCatching {
                IslandStateResolver.fromState(target.stateField.get(contentView))
            }.getOrNull()
            if (target.type == null || currentType != target.type) return@forEach
            runCatching {
                target.updateMethod.invoke(contentView, view, target.promoted)
            }
        }
    }

    private fun hookIslandState(
        module: XposedModule,
        contentClass: Class<*>,
        stateClass: Class<*>,
        updateMethod: Method,
        stateField: java.lang.reflect.Field,
        backgroundViewField: java.lang.reflect.Field,
        outerDrawableField: java.lang.reflect.Field,
    ) {
        val method = contentClass.getDeclaredMethod(
            "updateDarkLightMode",
            stateClass,
            String::class.java,
            Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
        )
        module.profiledHook("IslandBlurHook", method).intercept { chain ->
            val state = chain.args.getOrNull(0)
            val type = IslandStateResolver.fromState(state)
            val noContent = IslandStateResolver.isNoContent(state)
            val contentView = chain.thisObject
            val previousType = contentView?.let { contentLastTypes[it] } ?: lastIslandType
            val useSystemBackground = MediaCardBackgroundPolicy.usesSystemBackground(type?.name, contentView)
            val leavingSoft = noContent && previousType?.let(::materialForType)?.type ==
                MaterialType.SOFT &&
                !MediaCardBackgroundPolicy.usesSystemBackground(previousType.name, contentView)
            if (type != null) {
                if (contentView != null) contentLastTypes[contentView] = type
                islandTypeHolder.set(type)
                lastIslandType = type
                noContentCleanup.cancelNoContentCleanup(contentView)
            }
            try {
                if (useSystemBackground) {
                    val backgroundView = runCatching { backgroundViewField.get(contentView) as? View }.getOrNull()
                    if (backgroundView != null) restoreMediaOuter(backgroundView, outerDrawableField)
                }
                val result = chain.proceed()
                if (useSystemBackground && contentView != null) {
                    releaseAllConcreteSoftGlass(contentView, preserveSystemSampling = true)
                    val expanded = IslandStateResolver.concreteView(contentView, IslandType.EXPAND)
                    if (expanded != null) {
                        val promoted = refreshTargets[expanded]?.promoted ?: false
                        runCatching { updateMethod.invoke(contentView, expanded, promoted) }
                    }
                    mainHandler.post {
                        synchronizeOuterVisual(
                            contentView, IslandType.EXPAND, stateField,
                            backgroundViewField, outerDrawableField,
                        )
                    }
                    return@intercept result
                }
                if (type != null && materialForType(type).isCustom &&
                    materialForType(type).type != MaterialType.SOFT
                ) {
                    mainHandler.removeCallbacks(refreshRunnable)
                    mainHandler.post(refreshRunnable)
                }
                if (type != null) {
                    val material = materialForType(type)
                    if (material.type == MaterialType.SOFT) {
                        // Acquire destination before releasing the previous state, matching the
                        // Gaussian handoff's continuous ownership of the same window surface.
                        refreshConcreteIslandViews(chain.thisObject, updateMethod, type)
                        releaseInactiveConcreteSoftGlass(chain.thisObject, type)
                        synchronizeOuterVisual(
                            chain.thisObject,
                            type,
                            stateField,
                            backgroundViewField,
                            outerDrawableField,
                        )
                    } else {
                        // A default/Gaussian EXPAND must not retain the hidden BIG Bionics
                        // RenderNode; otherwise the continuous pass texture keeps the compact crop.
                        releaseAllConcreteSoftGlass(
                            chain.thisObject,
                            preserveSystemSampling = true,
                        )
                        mainHandler.post {
                            synchronizeOuterVisual(
                                chain.thisObject,
                                type,
                                stateField,
                                backgroundViewField,
                                outerDrawableField,
                            )
                            if (material.isCustom) {
                                refreshConcreteIslandViews(chain.thisObject, updateMethod, type)
                            }
                        }
                    }
                } else if (noContent) {
                    if (leavingSoft) {
                        releaseAllConcreteSoftGlass(contentView)
                        // Hidden/Deleted installs the stock dark outer drawable at the start of
                        // the shrink. The fake Bionics View is the complete SOFT transition, so
                        // remove that black writer while SystemUI owns the sampling lifecycle.
                        val backgroundView = runCatching {
                            backgroundViewField.get(contentView) as? View
                        }.getOrNull()
                        if (backgroundView != null) {
                            clearOuterForSoftGlass(
                                backgroundView,
                                outerDrawableField,
                                "soft-glass-no-content",
                            )
                        }
                    }
                    // SOFT owns no outer BlurDrawable after the source clear above. Polling its
                    // geometry until timeout was an obsolete workaround and only added UI-thread
                    // work. Gaussian materials still need the delayed drawable release below.
                    if (!leavingSoft) {
                        noContentCleanup.scheduleNoContentCleanup(
                            contentView,
                            stateField,
                            backgroundViewField,
                            outerDrawableField,
                        )
                    }
                }
                result
            } finally {
                islandTypeHolder.remove()
            }
        }
    }

    private fun materialForType(type: IslandType): MaterialConfig = configStore.materialFor(type)

    /** Hidden/Deleted starts the disappearance animation; its completion hook performs release. */

    /** Marks View creation methods whose background callback prepares a future logical state. */
    private fun hookPreparationSources(module: XposedModule, classLoader: ClassLoader) {
        sequenceOf(
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentView",
            "miui.systemui.dynamicisland.window.content.DynamicIslandContentFakeView",
        ).mapNotNull { name ->
            runCatching { Class.forName(name, false, classLoader) }.getOrNull()
        }.forEach { clazz ->
            val methods = clazz.declaredMethods.filter { it.name == "updateExpandedView" }
            if (!hookedPreparationClasses.add(clazz)) return@forEach
            methods
                .forEach { method ->
                    method.isAccessible = true
                    module.profiledHook("IslandBlurHook", method).intercept { chain ->
                        val owner = chain.thisObject
                        val data = chain.args.firstOrNull()
                        if (owner != null && data != null) MediaCardBackgroundPolicy.bindExpandedCard(owner, data)
                        preparingTypeHolder.set(IslandType.EXPAND)
                        try {
                            chain.proceed()
                        } finally {
                            preparingTypeHolder.remove()
                        }
                    }
                }
        }
    }

    /** Only the settled real state may own a Bionics RenderNode crop. */
    private fun hookBackgroundDrawing(
        module: XposedModule,
        backgroundClass: Class<*>,
        drawableField: java.lang.reflect.Field,
    ) {
        val setDrawable = backgroundClass.getDeclaredMethod(
            "setDrawable",
            android.graphics.drawable.Drawable::class.java,
        )
        module.profiledHook("IslandBlurHook", setDrawable).intercept { chain ->
            val backgroundView = chain.thisObject as? View ?: return@intercept chain.proceed()
            val transitionType = islandTypeHolder.get()
            if (IslandBackgroundHook.usesSystemBackground(backgroundView, transitionType?.name)) {
                restoreMediaOuter(backgroundView, drawableField)
                return@intercept chain.proceed()
            }
            val softConfigured = if (transitionType != null) {
                materialForType(transitionType).type == MaterialType.SOFT
            } else {
                softOuterBackgrounds.contains(backgroundView)
            }
            val suppressStock = softConfigured
            if (!suppressStock) return@intercept chain.proceed()
            (chain.args.firstOrNull() as? android.graphics.drawable.Drawable)?.let {
                IslandBackgroundHook.rememberSuppressedSystemDrawable(backgroundView, it)
            }
            // updateDarkLightMode writes the opaque outer drawable before any post-hook can run.
            // Reject it at the owning setter so no black drawable can enter a submitted frame.
            drawableField.set(backgroundView, null)
            backgroundView.invalidate()
            null
        }
        val method = backgroundClass.getDeclaredMethod("onDraw", Canvas::class.java)
        module.profiledHook("IslandBlurHook", method).intercept { chain ->
            val backgroundView = chain.thisObject as? View ?: return@intercept chain.proceed()
            if (!configStore.anyBlurEnabled) return@intercept chain.proceed()

            outerBlurRegistry.prepareDraw(backgroundView, drawableField, islandTempHidden)
            // The stock black/custom drawable belongs to SystemUI or the background hook.
            chain.proceed()
        }
    }

    /** Preserves the live blur across SystemUI's explicit temporary-hide lifecycle. */
    private fun hookTempHiddenLifecycle(
        module: XposedModule,
        windowViewClass: Class<*>,
    ) {
        val tempHideMethod = windowViewClass.declaredMethods.firstOrNull { method ->
            method.name == "onIslandTempHide" &&
                method.parameterCount == 2 &&
                method.parameterTypes[0] == Boolean::class.javaPrimitiveType
        } ?: return
        module.profiledHook("IslandBlurHook", tempHideMethod).intercept { chain ->
            val wasHidden = islandTempHidden
            val hidden = chain.args.getOrNull(0) as? Boolean
            when (hidden) {
                true -> {
                    val panelHide = when ((chain.args.getOrNull(1) as? Enum<*>)?.name) {
                        "NOTIFICATION_APPEARANCE", "NOTIFICATION_SWIPE_TO_APPEARANCE",
                        "SHOW_NOTIFICATION_ICONS" -> true
                        else -> false
                    }
                    if (!wasHidden || panelHide || notificationPanelTempHide) {
                        (chain.thisObject as? View)?.let { root ->
                            SoftGlassController.pauseWindow(root, afterDraw = panelHide)
                        }
                    }
                    notificationPanelTempHide = panelHide
                    if (!wasHidden) {
                        tempHideRecoveryPending = false
                        enterTempHidden()
                    }
                }
                false -> if (notificationPanelTempHide) {
                    (chain.thisObject as? View)?.let(SoftGlassController::cancelWindowPauses)
                }
                null -> Unit
            }
            val result = chain.proceed()
            if (hidden == false && wasHidden) {
                // The false callback precedes restoration of visible geometry. Keep
                // the reusable drawable protected until a real target can be drawn.
                islandTempHidden = false
                notificationPanelTempHide = false
                tempHideRecoveryPending = true
                mainHandler.removeCallbacks(refreshRunnable)
                mainHandler.post(refreshRunnable)
                val recoveryViews = outerBlurRegistry.rebuildRecoveryQueue()
                recoveryViews.forEach(View::invalidate)
            }
            result
        }
    }

    /** Prevents an obsolete hide animation from making the current blur transparent. */
    private fun hookBackgroundAlphaUpdates(
        module: XposedModule,
        backgroundClass: Class<*>,
    ) {
        val backgroundAlphaField = backgroundClass.getDeclaredField("backgroundAlpha").apply {
            isAccessible = true
        }
        val method = backgroundClass.getDeclaredMethod("scheduleUpdate").apply {
            isAccessible = true
        }
        module.profiledHook("IslandBlurHook", method).intercept { chain ->
            val backgroundView = chain.thisObject as? View
            if (backgroundView != null && shouldKeepBackgroundOpaque(backgroundView)) {
                runCatching { backgroundAlphaField.setFloat(backgroundView, 1f) }
            }
            chain.proceed()
        }
    }

    private fun shouldKeepBackgroundOpaque(backgroundView: View): Boolean {
        return outerBlurRegistry.shouldKeepOpaque(backgroundView)
    }

    private fun enterTempHidden() {
        islandTempHidden = true
        outerBlurRegistry.enterTempHidden()
    }

    /**
     * Commits SOFT on the concrete View's own first visible frame.
     *
     * The controller exposes only its primary ContentView. ShowOnceBigIsland (charging and
     * similar transient islands) lives in currentTempShow, so a controller-only pre-draw hook
     * can never acquire its sampler lease. A target-local listener covers every real content
     * slot without maintaining a template/event whitelist.
     */
    private fun commitVisibleSoftTarget(
        contentView: Any,
        target: View,
        type: IslandType,
        backgroundViewField: java.lang.reflect.Field,
        outerDrawableField: java.lang.reflect.Field,
    ): Boolean {
        val material = materialForType(type)
        if (material.type != MaterialType.SOFT || !isActuallyVisible(target) ||
            MediaCardBackgroundPolicy.usesSystemBackground(type.name, contentView)
        ) return false

        val backgroundView = runCatching {
            backgroundViewField.get(contentView) as? View
        }.getOrNull()
        val nativeReady = SoftGlassController.isManaged(target) ||
            SoftGlassController.apply(target, type, material.softGlass)
        if (nativeReady) {
            SoftGlassController.beginRendering(target)
            if (backgroundView != null) {
                softOuterBackgrounds.add(backgroundView)
                clearOuterForSoftGlass(backgroundView, outerDrawableField, "target-visible")
            }
            IslandBackgroundHook.clearCommittedSoftLayers(contentView, type.name)
            return true
        }

        // OS3 and unusual View hosts retain the same source lifecycle but use the supported
        // Gaussian host renderer. Do not clear the stock layer until that renderer commits.
        if (backgroundView == null) return false
        softOuterBackgrounds.add(backgroundView)
        val fallbackReady = applyOuterBlur(
            backgroundView,
            target,
            type,
            material.softFallback(),
            outerDrawableField,
        )
        if (fallbackReady && outerBlurRegistry.hasActiveVisual(backgroundView)) {
            IslandBackgroundHook.clearManagedVisualMask(target)
        }
        return fallbackReady
    }

    /** A native three-slot publication may reuse a visible side without re-binding its template. */
    internal fun refreshThreeIslandMaterial(content: View, fake: View?) {
        if (!configStore.anySoftGlass || !content.isAttachedToWindow) return
        if (fake != null && fake.isShown && !isActuallyVisible(content)) {
            IslandTransitionVisualHook.refreshThreeIslandSoftGlass(fake)
            return
        }
        val state = findField(content.javaClass, "state")?.get(content)
        val type = IslandStateResolver.fromState(state)
        if (type == null) {
            if (IslandStateResolver.isNoContent(state)) releaseAllConcreteSoftGlass(content)
            return
        }
        if (materialForType(type).type != MaterialType.SOFT) return
        val target = IslandStateResolver.concreteView(content, type) ?: return
        val backgroundField = findField(content.javaClass, "backgroundView") ?: return
        val background = backgroundField.get(content) as? View ?: return
        val drawableField = findField(background.javaClass, "drawable") ?: return
        if (!isActuallyVisible(target)) {
            if (target.isAttachedToWindow) softCommits.armVisibleSoftCommit(target, type, backgroundField, drawableField)
            return
        }
        if (commitVisibleSoftTarget(content, target, type, backgroundField, drawableField)) {
            target.invalidateOutline()
            releaseInactiveConcreteSoftGlass(content, type)
        }
    }

    /** Restores the 2.4.8 visibility edge that was removed while retaining blur reuse. */
    /** Keeps the shared outer drawable aligned with the settled logical state. */
    private fun synchronizeOuterVisual(
        contentView: Any?,
        type: IslandType,
        stateField: java.lang.reflect.Field,
        backgroundViewField: java.lang.reflect.Field,
        outerDrawableField: java.lang.reflect.Field,
    ) {
        if (contentView == null || runCatching {
                IslandStateResolver.fromState(stateField.get(contentView))
            }.getOrNull() != type
        ) return
        val backgroundView = runCatching {
            backgroundViewField.get(contentView) as? View
        }.getOrNull() ?: return
        if (MediaCardBackgroundPolicy.usesSystemBackground(type.name, contentView)) {
            restoreMediaOuter(backgroundView, outerDrawableField)
            IslandBackgroundHook.restoreMediaSharedLayers(contentView)
            return
        }
        val config = configForType(type)
        val shapeView = IslandStateResolver.concreteView(contentView, type)
        val material = materialForType(type)
        if (material.type == MaterialType.SOFT) {
            val active = shapeView != null && SoftGlassController.isActive(shapeView)
            if (active) {
                clearOuterForSoftGlass(backgroundView, outerDrawableField, "soft-glass-sync")
            }
            return
        }
        if (!config.isActive) {
            deactivateOuterBlur(backgroundView, outerDrawableField, "type-disabled")
            IslandBackgroundHook.restoreCustomBackground(backgroundView, type.name)
            return
        }
        // Expanded content can be inflated after the state/background callback.
        // Absence here is not a lifecycle end; keep the current blur until the
        // concrete target arrives through updateBackgroundBg/refresh.
        if (shapeView == null) return
        applyOuterBlur(backgroundView, shapeView, type, config, outerDrawableField)
    }

    private fun restoreMediaOuter(backgroundView: View, drawableField: java.lang.reflect.Field) {
        softOuterBackgrounds.remove(backgroundView)
        deactivateOuterBlur(backgroundView, drawableField, "media-system-background")
        IslandBackgroundHook.restoreMediaOuterDrawable(backgroundView)
    }

    private fun configForType(type: IslandType): BlurConfig = configStore.blurFor(type)

    /** Re-runs SystemUI's own material writer when module configuration changes. */
    private fun refreshTrackedSoftGlassViews() {
        val targets = synchronized(refreshTargets) {
            refreshTargets.entries.mapNotNull { (view, target) ->
                val contentView = target.contentView.get() ?: return@mapNotNull null
                target.type?.let { type -> Triple(view, contentView, target) }
            }
        }
        targets.forEach { (view, contentView, target) ->
            if (!view.isAttachedToWindow) return@forEach
            val type = target.type ?: return@forEach
            val material = materialForType(type)
            val currentType = runCatching {
                IslandStateResolver.fromState(target.stateField.get(contentView))
            }.getOrNull()
            if (currentType != type) {
                if (SoftGlassController.isManaged(view)) {
                    SoftGlassController.release(
                        view,
                        restoreBackground = false,
                        releaseSampling = false,
                    )
                }
                return@forEach
            }
            if (material.type == MaterialType.SOFT) {
                runCatching { target.updateMethod.invoke(contentView, view, target.promoted) }
            } else {
                if (SoftGlassController.isManaged(view)) {
                    SoftGlassController.release(
                        view,
                        restoreBackground = false,
                        releaseSampling = false,
                    )
                }
                runCatching { target.updateMethod.invoke(contentView, view, target.promoted) }
                val backgroundView = findMethod(contentView.javaClass, "getBackgroundView")
                    ?.let { method ->
                        runCatching { method.invoke(contentView) as? View }.getOrNull()
                    }
                if (backgroundView != null) {
                    softOuterBackgrounds.remove(backgroundView)
                    IslandBackgroundHook.restoreSuppressedSystemDrawable(backgroundView)
                }
            }
        }
    }

    private fun clearOuterForSoftGlass(
        backgroundView: View,
        drawableField: java.lang.reflect.Field,
        reason: String,
    ) {
        deactivateOuterBlur(backgroundView, drawableField, reason)
        runCatching { drawableField.set(backgroundView, null) }
        backgroundView.invalidate()
    }

    /** Clears the shared stock drawable for a real content View owned by SOFT. */
    internal fun clearSoftGlassOuter(contentView: Any, reason: String) {
        val backgroundView = findMethod(contentView.javaClass, "getBackgroundView")
            ?.let { runCatching { it.invoke(contentView) as? View }.getOrNull() }
            ?: return
        val drawableField = findField(backgroundView.javaClass, "drawable") ?: return
        clearOuterForSoftGlass(backgroundView, drawableField, reason)
    }

    private fun applyOuterBlur(
        backgroundView: View,
        shapeView: View,
        type: IslandType,
        config: BlurConfig,
        drawableField: java.lang.reflect.Field,
    ): Boolean = outerBlurRegistry.apply(
        backgroundView,
        shapeView,
        type,
        config,
        drawableField,
        islandTempHidden,
    )

    private fun deactivateOuterBlur(
        backgroundView: View,
        drawableField: java.lang.reflect.Field,
        reason: String = "state-disabled",
    ) = outerBlurRegistry.deactivate(backgroundView, drawableField, reason)

    private data class RefreshTarget(
        val contentView: WeakReference<Any>,
        val updateMethod: Method,
        val promoted: Boolean,
        val type: IslandType?,
        val stateField: java.lang.reflect.Field,
    )


}
