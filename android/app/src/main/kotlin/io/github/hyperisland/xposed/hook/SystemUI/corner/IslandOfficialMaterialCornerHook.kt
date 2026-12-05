package io.github.hyperisland.xposed.hook.SystemUI.corner

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.IslandBlurRuntime
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.lifecycle.IslandStateResolver
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.MaterialType
import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassController
import io.github.hyperisland.xposed.hook.SystemUI.behavior.IslandStyleHooks
import io.github.hyperisland.xposed.utils.ClassLoaderAttemptGate
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Clips stock material hosts and restores their providers and clipping when disabled. */
object IslandOfficialMaterialCornerHook : BaseHook() {
    private const val BACKGROUND = "miui.systemui.dynamicisland.DynamicIslandBackgroundView"
    private const val CONTENT = "miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView"
    private const val MAX_PLUGIN_HOOKS = 32
    private const val MAX_CLIP_VIEWS = 64
    private val main = Handler(Looper.getMainLooper())
    private val reconcile = Runnable { reconcileHooks() }
    private var module: XposedModule? = null
    private var baseLoader: WeakReference<ClassLoader>? = null
    @Volatile private var active: Binding? = null

    override fun getTag() = "HyperIsland[OfficialMaterialCorner]"

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return
        this.module = module
        baseLoader = WeakReference(param.defaultClassLoader)
        IslandCornerHook.onConfigChanged()
        onConfigChanged()
    }

    override fun onConfigChanged() {
        if (active == null && !IslandCornerHook.hasConfiguredRadius()) return
        main.removeCallbacks(reconcile)
        main.post(reconcile)
    }

    private fun reconcileHooks() {
        val module = module ?: return
        val previous = active
        if (!IslandCornerHook.hasConfiguredRadius()) {
            active = null
            previous?.close()
            return
        }
        if (previous != null) {
            runCatching { previous.refresh() }.onFailure {
                logFailureOnce(module, "material-corner-refresh") { "material corner refresh failed: ${it.message}" }
            }
            return
        }
        val binding = Binding(module)
        active = binding
        runCatching { binding.start() }.onFailure {
            active = null
            binding.close()
            logWarn(module, "material corner install failed: ${it.message}")
        }
    }

    internal fun stockClipToOutline(view: View): Boolean =
        if (active?.ownsClipping(view) == true) false else view.clipToOutline

    private fun radius(view: View, type: IslandType): Float? {
        val radius = IslandCornerHook.configuredPx(view, type == IslandType.EXPAND) ?: return null
        if (IslandBlurRuntime.configStore.materialFor(type).type != MaterialType.DEFAULT) return null
        return radius
    }

    private class Binding(private val module: XposedModule) : AutoCloseable {
        private val pluginHooks = linkedMapOf<Class<*>, HookHandle>()
        private val loaderAttempts = ClassLoaderAttemptGate()
        private val forcedClipping = WeakHashMap<View, Unit>()
        private var stopObserving: (() -> Unit)? = null
        private var smallSetter: HookHandle? = null
        @Volatile private var smallOutlines: CornerOutlineOverrides? = null
        private val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) = restoreClipping(view)
        }

        fun start() {
            stopObserving = HookUtils.observeIslandLoaders { loader ->
                if (active === this) {
                    main.postAtTime({ if (active === this) hookPlugin(loader) }, this, SystemClock.uptimeMillis())
                }
            }
            baseLoader?.get()?.let(::hookPlugin)
            IslandStyleHooks.windows().forEach { it.javaClass.classLoader?.let(::hookPlugin) }
            refresh()
        }

        fun refresh() {
            configureSmallSetter()
            synchronized(forcedClipping) { forcedClipping.keys.toList() }.forEach { view ->
                val type = IslandStateResolver.forView(view)
                if (type == null || radius(view, type) == null) restoreClipping(view)
            }
            CornerOutlineOverrides.islandViews().forEach { view ->
                if (view.javaClass.name == BACKGROUND) view.invalidate()
                val type = IslandStateResolver.forView(view) ?: return@forEach
                prepareMaterialHost(view, type)
            }
        }

        private fun configureSmallSetter() {
            if (!IslandCornerHook.hasConfiguredIslandRadius()) {
                closeSmallSetter()
                return
            }
            if (smallSetter != null) return
            val outlines = CornerOutlineOverrides { view -> radius(view, IslandType.SMALL) }
            val result = runCatching {
                val setter = View::class.java.getDeclaredMethod("setOutlineProvider", ViewOutlineProvider::class.java)
                module.profiledHook("IslandOfficialMaterialCornerHook", setter).intercept { chain ->
                    val view = chain.thisObject as? View ?: return@intercept chain.proceed()
                    val provider = chain.args.firstOrNull() as? ViewOutlineProvider ?: return@intercept chain.proceed()
                    if (active !== this || !isSmallHost(view) ||
                        radius(view, IslandType.SMALL) == null
                    ) return@intercept chain.proceed()
                    val wrapped = outlines.wrap(view, provider)
                    if (wrapped === provider) chain.proceed() else chain.proceed(arrayOf(wrapped))
                }
            }
            result.onSuccess {
                smallSetter = it
                smallOutlines = outlines
            }.onFailure {
                outlines.close()
                logFailureOnce(module, "small-corner-setter") { "small material corner hook unavailable: ${it.message}" }
            }
        }

        private fun isSmallHost(view: View): Boolean = runCatching {
            if (view.id == View.NO_ID || view.resources.getResourceEntryName(view.id) != "small_island_view") {
                return@runCatching false
            }
            generateSequence(view.parent as? View) { it.parent as? View }.take(4)
                .any { it.javaClass.name.startsWith("miui.systemui.dynamicisland.") }
        }.getOrDefault(false)

        fun ownsClipping(view: View): Boolean = synchronized(forcedClipping) { forcedClipping.containsKey(view) }

        private fun restoreClipping(view: View) {
            synchronized(forcedClipping) { forcedClipping.remove(view) } ?: return
            view.removeOnAttachStateChangeListener(detachListener)
            if (!SoftGlassController.isManaged(view)) view.clipToOutline = false
            view.invalidateOutline()
        }

        private fun prepareMaterialHost(view: View, type: IslandType) {
            if (radius(view, type) == null) {
                restoreClipping(view)
                return
            }
            if (type == IslandType.SMALL) smallOutlines?.apply(view)
            if (!view.clipToOutline) {
                synchronized(forcedClipping) {
                    if (!forcedClipping.containsKey(view)) {
                        if (forcedClipping.size >= MAX_CLIP_VIEWS) return
                        forcedClipping[view] = Unit
                        view.addOnAttachStateChangeListener(detachListener)
                    }
                    view.clipToOutline = true
                }
            }
            view.invalidateOutline()
        }

        private fun hookPlugin(loader: ClassLoader) {
            if (active !== this || !HookUtils.isIslandLoaderReady(loader) || !loaderAttempts.enter(loader)) return
            installPluginHook(loader, BACKGROUND, "background-corner") { clazz ->
                val draw = clazz.getDeclaredMethod("onDraw", Canvas::class.java)
                module.profiledHook("IslandOfficialMaterialCornerHook", draw).intercept { chain ->
                    val host = chain.thisObject as? ViewGroup ?: return@intercept chain.proceed()
                    val canvas = chain.args.firstOrNull() as? Canvas ?: return@intercept chain.proceed()
                    if (active !== this) return@intercept chain.proceed()
                    val clip = runCatching { outlinePath(host) }.getOrNull() ?: return@intercept chain.proceed()
                    val save = canvas.save()
                    try {
                        canvas.clipPath(clip)
                        chain.proceed()
                    } finally {
                        canvas.restoreToCount(save)
                    }
                }
            }
            installPluginHook(loader, CONTENT, "material-corner") { clazz ->
                val update = clazz.getDeclaredMethod("updateBackgroundBg", View::class.java, Boolean::class.javaPrimitiveType!!)
                module.profiledHook("IslandOfficialMaterialCornerHook", update).intercept { chain ->
                    val result = chain.proceed()
                    if (active === this) runCatching {
                        val view = chain.args.firstOrNull() as? View ?: return@runCatching
                        val type = IslandStateResolver.forView(view) ?: return@runCatching
                        prepareMaterialHost(view, type)
                    }
                    result
                }
            }
        }

        private fun installPluginHook(
            loader: ClassLoader,
            name: String,
            logKey: String,
            install: (Class<*>) -> HookHandle,
        ) {
            if (pluginHooks.size >= MAX_PLUGIN_HOOKS) return
            runCatching {
                val clazz = loader.loadClass(name)
                if (clazz in pluginHooks) return@runCatching
                pluginHooks[clazz] = install(clazz)
            }.onFailure { error ->
                logFailureOnce(module, logKey) { "$logKey hook unavailable: ${error.message}" }
            }
        }

        private fun outlinePath(host: ViewGroup): Path? {
            val content = (0 until host.childCount).asSequence().map(host::getChildAt)
                .firstOrNull { it.javaClass.name.contains("DynamicIslandContentView") } ?: return null
            val state = findMethod(content.javaClass, "getState")?.invoke(content)
            val type = IslandStateResolver.fromState(state) ?: return null
            val radius = radius(host, type) ?: return null
            fun coordinate(name: String) =
                (findMethod(host.javaClass, name)?.invoke(host) as? Number)?.toFloat() ?: error("Missing $name")
            val stroke = coordinate("getStokeWidth")
            val rect = RectF(coordinate("getActualLeft") - stroke, coordinate("getActualTop") - stroke,
                coordinate("getActualWidth") + stroke, coordinate("getActualHeight") + stroke)
            if (rect.isEmpty) return null
            val outerRadius = (radius + stroke).coerceIn(0f, minOf(rect.width(), rect.height()) / 2f)
            return Path().apply { addRoundRect(rect, outerRadius, outerRadius, Path.Direction.CW) }
        }

        private fun unhook(handle: HookHandle) {
            runCatching { handle.unhook() }
                .onFailure { logWarn(module, "material corner unload failed: ${it.message}") }
        }

        private fun closeSmallSetter() {
            smallSetter?.let(::unhook)
            smallSetter = null
            smallOutlines?.close()
            smallOutlines = null
        }

        override fun close() {
            stopObserving?.invoke()
            stopObserving = null
            main.removeCallbacksAndMessages(this)
            pluginHooks.values.toList().asReversed().forEach(::unhook)
            pluginHooks.clear()
            closeSmallSetter()
            synchronized(forcedClipping) { forcedClipping.keys.toList() }.forEach(::restoreClipping)
            CornerOutlineOverrides.islandViews().filter { it.javaClass.name == BACKGROUND }.forEach(View::invalidate)
        }
    }
}
