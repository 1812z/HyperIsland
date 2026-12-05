package io.github.hyperisland.xposed.hook.SystemUI.behavior

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inspector.WindowInspector
import io.github.hyperisland.utils.IslandBehaviorConfig
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.ThreeIslandPreferences
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks.IslandHookContext
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks.IslandHookPlan
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks.IslandHookRegistrar
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeIslandAccess
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeIslandDiscovery
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeIslandHost
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session.IslandRuntime
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template.IslandCameraSeat
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template.IslandTemplateCutout
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.Executors

internal object ThreeIslandStyleHook : BaseHook() {
    private const val OWNER = "ThreeIslandStyleHook"
    private const val WINDOW = "miui.systemui.dynamicisland.window.DynamicIslandWindowView"
    private const val MAX_BINDINGS = 8
    private val main = Handler(Looper.getMainLooper())
    private val reconcile = Runnable { reconcileStyle() }
    private var module: XposedModule? = null
    private var baseLoader: WeakReference<ClassLoader>? = null
    private var active: Generation? = null

    override val configChangeKey = IslandBehaviorConfig.STYLE_KEY
    override fun getTag() = "HyperIsland[$OWNER]"

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        this.module = module
        baseLoader = WeakReference(param.defaultClassLoader)
        onConfigChanged()
    }

    override fun onConfigChanged() {
        main.removeCallbacks(reconcile)
        main.post(reconcile)
    }

    private fun reconcileStyle() {
        val module = module ?: return
        val enabled = ConfigManager.getString(IslandBehaviorConfig.STYLE_KEY) == IslandBehaviorConfig.THREE &&
            !SingleIslandDispatchHook.isActive()
        if (enabled == (active != null)) return
        if (enabled) {
            active = Generation(module).also { generation ->
                // Call start after publishing the generation for synchronous loader notifications.
                main.post { if (active === generation) generation.start() }
            }
        } else {
            val generation = active ?: return
            active = null
            generation.close()
        }
    }

    private fun windows(): List<View> = runCatching { WindowInspector.getGlobalWindowViews() }
        .getOrDefault(emptyList()).filter { it.javaClass.name == WINDOW }

    private class Generation(private val module: XposedModule) : AutoCloseable {
        private val candidates = WeakHashMap<Class<*>, Unit>()
        private val bindings = mutableListOf<Binding>()
        private val discovery = Executors.newSingleThreadExecutor()
        private var stopObserving: (() -> Unit)? = null

        fun start() {
            stopObserving = HookUtils.observeIslandLoaders { loader -> main.post { bind(loader) } }
            windows().forEach { it.javaClass.classLoader?.let(::bind) }
            baseLoader?.get()?.let(::bind)
        }

        private fun bind(loader: ClassLoader) {
            if (active !== this || candidates.size >= MAX_BINDINGS) return
            val window = runCatching { Class.forName(WINDOW, false, loader) }.getOrNull() ?: return
            if (candidates.put(window, Unit) != null) return
            val pluginLoader = window.classLoader ?: return
            discovery.execute {
                val contract = runCatching { NativeIslandAccess(NativeIslandDiscovery.resolve(pluginLoader)) }
                main.post {
                    if (active !== this) return@post
                    contract.onSuccess { access ->
                        val binding = Binding(module, access)
                        runCatching { binding.install() }
                            .onSuccess {
                                bindings += binding
                                windows().filter(access.window::isInstance).forEach(binding::attach)
                                DebugLog.i(OWNER, "installed for ${window.classLoader}")
                            }
                            .onFailure {
                                binding.close()
                                DebugLog.w(OWNER, "three-island install failed", it)
                            }
                    }.onFailure { DebugLog.w(OWNER, "three-island contract unavailable", it) }
                }
            }
        }

        override fun close() {
            stopObserving?.invoke()
            stopObserving = null
            discovery.shutdownNow()
            bindings.asReversed().forEach(Binding::close)
            bindings.clear()
            candidates.clear()
            IslandCameraSeat.clear()
            IslandTemplateCutout.clear()
        }
    }

    private class Binding(module: XposedModule, private val access: NativeIslandAccess) : AutoCloseable,
        View.OnAttachStateChangeListener {
        private val registrar = IslandHookRegistrar(module)
        private val host = NativeIslandHost(access, ThreeIslandPreferences)
        @Volatile private var retiring = false
        private val runtime = IslandRuntime(host, ThreeIslandPreferences, { retiring }, null, null)
        private val observedWindows = WeakHashMap<View, Unit>()
        private val refresh = Runnable {
            if (!retiring) runtime.sessions.snapshot().forEach { session ->
                session.health.reset()
                runtime.relayout.request(session)
            }
        }

        fun install() {
            val plan = IslandHookPlan(IslandHookContext(access, host, runtime, registrar, ::refreshSettings))
            plan.validate()
            plan.install()
            val attached = access.window.getDeclaredMethod("onAttachedToWindow").apply { isAccessible = true }
            registrar.after(attached, "three_islands_window_attached") { param ->
                attach(param.thisObject as View)
            }
        }

        fun attach(window: View) {
            if (retiring || observedWindows.put(window, Unit) != null) return
            val owner = runCatching { host.windowCoordinator(window) }
                .onFailure { DebugLog.w(OWNER, "resolve attached window coordinator", it) }
                .getOrNull()
            if (owner == null || runtime.sessions.getOrCreate(owner) == null) {
                observedWindows.remove(window)
                return
            }
            window.addOnAttachStateChangeListener(this)
            refreshSettings()
        }

        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            view.removeOnAttachStateChangeListener(this)
            observedWindows.remove(view)
            val owner = runCatching { host.windowCoordinator(view) }.getOrNull() ?: return
            runtime.sessions[owner]?.let(::restore)
            runtime.sessions.remove(owner)
        }

        private fun refreshSettings() {
            main.removeCallbacks(refresh)
            main.post(refresh)
        }

        private fun restore(session: IslandSession) {
            session.template.relayout?.retire()
            session.template.relayout = null
            runCatching { runtime.settlement.restore(session) }
                .onFailure { DebugLog.e(OWNER, "restore native slots", it) }
        }

        override fun close() {
            if (retiring) return
            retiring = true
            main.removeCallbacks(refresh)
            registrar.close()
            observedWindows.keys.toList().forEach { it.removeOnAttachStateChangeListener(this) }
            observedWindows.clear()
            runtime.sessions.snapshot().forEach(::restore)
            runtime.sessions.clear()
        }
    }
}
