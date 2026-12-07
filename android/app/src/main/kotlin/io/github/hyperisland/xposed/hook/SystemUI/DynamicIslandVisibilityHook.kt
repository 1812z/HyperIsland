package io.github.hyperisland.xposed.hook.SystemUI

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.graphics.Region
import android.service.notification.StatusBarNotification
import android.view.View
import android.widget.FrameLayout
import io.github.hyperisland.xposed.log
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Publishes SystemUI's semantic island show/hide transitions without frame polling. */
object DynamicIslandVisibilityHook : BaseHook() {
    private const val TAG = "HyperIsland[IslandVisibility]"
    private const val GLOBAL_REGION_KEY = "__status_bar_island_region__"
    private const val EVENT_COORDINATOR_CLASS =
        "miui.systemui.dynamicisland.event.DynamicIslandEventCoordinator"
    private const val CONTENT_VIEW_CLASS =
        "miui.systemui.dynamicisland.window.content.DynamicIslandContentView"
    private const val WINDOW_VIEW_CLASS =
        "miui.systemui.dynamicisland.window.DynamicIslandWindowView"
    private const val STATUS_BAR_ISLAND_CONTROLLER_CLASS =
        "com.android.systemui.statusbar.StatusBarIslandControllerImpl"
    private const val DYNAMIC_ISLAND_CONTROLLER_CLASS =
        "com.android.systemui.statusbar.notification.DynamicIslandController"
    private const val ANIMATION_CONTROLLER_CLASS =
        "miui.systemui.dynamicisland.anim.DynamicIslandAnimationController"
    private val occupiedStates = setOf("BigIsland", "SmallIsland", "Expanded", "ShowOnceBigIsland")

    private val hookedCoordinatorClassLoaders = ConcurrentHashMap.newKeySet<Int>()
    private val hookedContentClassLoaders = ConcurrentHashMap.newKeySet<Int>()
    private val hookedStatusBarClassLoaders = ConcurrentHashMap.newKeySet<Int>()
    private val hookedRegionClassLoaders = ConcurrentHashMap.newKeySet<Int>()
    private val hookedAnimationClassLoaders = ConcurrentHashMap.newKeySet<Int>()
    private val listeners = ConcurrentHashMap.newKeySet<(Event) -> Unit>()
    private val visibleEventsByView = Collections.synchronizedMap(WeakHashMap<Any, Event>())
    private val visibilityByKey = ConcurrentHashMap<String, Boolean>()
    private val slotHookClasses = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    private val slotListeners = ConcurrentHashMap.newKeySet<(Set<String>) -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val slotReadPending = AtomicBoolean()

    @Volatile
    private var slotWindow: SlotWindow? = null

    @Volatile
    private var globalVisibility: Boolean? = null

    @Volatile
    var available = false
        private set

    @Volatile
    private var lifecycleAvailable = false

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        hookStatusBarIslandCount(module, param.defaultClassLoader)
        hookStatusBarIslandRegion(module, param.defaultClassLoader)
        hookContentLifecycle(module, param.defaultClassLoader)
        hookCoordinator(module, param.defaultClassLoader)
        hookAnimationFallback(module, param.defaultClassLoader)
        hookSlotUpdates(module, param.defaultClassLoader)
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) { classLoader ->
            hookStatusBarIslandCount(module, classLoader)
            hookStatusBarIslandRegion(module, classLoader)
            hookContentLifecycle(module, classLoader)
            hookCoordinator(module, classLoader)
            hookAnimationFallback(module, classLoader)
            hookSlotUpdates(module, classLoader)
        }
    }

    private class SlotAccess(loader: ClassLoader) {
        val windowClass = loader.loadClass(WINDOW_VIEW_CLASS)
        val contentClass = loader.loadClass(CONTENT_VIEW_CLASS)
        private val coordinatorClass = loader.loadClass(EVENT_COORDINATOR_CLASS)
        val fromContent = contentClass.getMethod("getDynamicIslandEventCoordinator")
        val fromCoordinator = coordinatorClass.getMethod("getWindowView")
        val attach = windowClass.getDeclaredMethod("onAttachedToWindow")
        private val state = contentClass.getMethod("getState")
        val setState = checkNotNull(contentClass.superclass).getDeclaredMethod("setState", state.returnType)
        private val key = contentClass.getMethod("getIslandKey")
        private val slots = listOf(
            "getCurrentBigIslandState", "getCurrentSmallIslandState",
            "getCurrentExpandedState", "getCurrentTempShowBigIslandState",
        ).map { windowClass.getMethod(it) }
        fun occupied(window: View): List<OccupiedSlot> = slots.mapNotNull { slot ->
            val content = slot.invoke(window) ?: return@mapNotNull null
            val stateName = state.invoke(content)?.javaClass?.simpleName ?: return@mapNotNull null
            if (stateName !in occupiedStates) return@mapNotNull null
            val islandKey = key.invoke(content) as? String ?: return@mapNotNull null
            OccupiedSlot(content, stateName, islandKey)
        }
    }

    private class OccupiedSlot(val content: Any, val state: String, val key: String)

    private class SlotWindow(window: View, val access: SlotAccess) {
        val view = WeakReference(window)
    }

    private fun hookSlotUpdates(module: XposedModule, loader: ClassLoader) {
        if (!HookUtils.isIslandLoaderReady(loader)) return
        val access = runCatching { SlotAccess(loader) }.getOrElse {
            logError(module, "island slot access unavailable: ${it.message}")
            return
        }
        synchronized(slotHookClasses) {
            if (slotHookClasses.size >= 32 || !slotHookClasses.add(access.windowClass)) return
        }
        val handles = mutableListOf<HookHandle>()
        try {
            handles += module.profiledHook("DynamicIslandVisibilityHook", access.attach).intercept { chain ->
                val result = chain.proceed()
                (chain.thisObject as? View)?.let { observeSlots(it, access) }
                result
            }
            handles += module.profiledHook("DynamicIslandVisibilityHook", access.setState).intercept { chain ->
                val result = chain.proceed()
                val content = chain.thisObject
                if (access.contentClass.isInstance(content)) {
                    try {
                        val coordinator = access.fromContent.invoke(content)
                        val window = coordinator?.let { access.fromCoordinator.invoke(it) } as? View
                        if (window != null) observeSlots(window, access)
                    } catch (e: ReflectiveOperationException) {
                        logFailureOnce(module, "slot-window") { "island slot window unavailable: ${e.message}" }
                    }
                }
                result
            }
        } catch (e: Throwable) {
            handles.asReversed().forEach { handle ->
                try {
                    handle.unhook()
                } catch (unhookError: Exception) {
                    logFailureOnce(module, "slot-unhook") { "island slot unhook failed: ${unhookError.message}" }
                }
            }
            synchronized(slotHookClasses) { slotHookClasses.remove(access.windowClass) }
            logError(module, "island slot hook failed: ${e.message}")
        }
    }

    private fun observeSlots(window: View, access: SlotAccess) {
        if (!window.isAttachedToWindow) return
        if (slotWindow?.view?.get() !== window) slotWindow = SlotWindow(window, access)
        requestSlotRead()
    }

    internal fun requestSlotRead() {
        if (!hasSlotWindow()) return
        // Slot changes from one native event can update several content views in succession.
        if (!slotReadPending.compareAndSet(false, true)) return
        mainHandler.post {
            slotReadPending.set(false)
            currentSlotKeys()?.let { keys ->
                slotListeners.forEach { listener -> listener(keys) }
            }
        }
    }

    // An empty set means an attached window was read successfully and has no occupied slots.
    internal fun currentSlotKeys(expectedWindow: View? = null): Set<String>? =
        readOccupiedSlots(expectedWindow)?.mapTo(mutableSetOf()) { it.key }

    private fun readOccupiedSlots(expectedWindow: View? = null): List<OccupiedSlot>? {
        val tracked = slotWindow ?: return null
        val window = tracked.view.get()?.takeIf { it.isAttachedToWindow } ?: return null
        if (expectedWindow != null && window !== expectedWindow) return null
        return runCatching { tracked.access.occupied(window) }.getOrNull()
    }

    internal fun visitSmallAndExpandedSlots(action: (String, FrameLayout, Boolean) -> Unit) {
        for (slot in readOccupiedSlots().orEmpty()) {
            val expanded = slot.state == "Expanded"
            if (!expanded && slot.state != "SmallIsland") continue
            val real = invokeNoArg(slot.content, if (expanded) "getExpandedView" else "getSmallIslandView")
            val fake = invokeNoArg(slot.content, "getFakeView")?.let {
                invokeNoArg(it, if (expanded) "getFakeExpandedView" else "getFakeSmallIsland")
            }
            if (real is FrameLayout) action(slot.key, real, expanded)
            if (fake is FrameLayout) action(slot.key, fake, expanded)
        }
    }

    internal fun hasSlotWindow(): Boolean =
        slotWindow?.view?.get()?.isAttachedToWindow == true

    internal fun addSlotListener(listener: (Set<String>) -> Unit) {
        slotListeners.add(listener)
    }

    private fun hookStatusBarIslandRegion(module: XposedModule, classLoader: ClassLoader) {
        val classLoaderId = System.identityHashCode(classLoader)
        if (!hookedRegionClassLoaders.add(classLoaderId)) return
        try {
            val clazz = try {
                classLoader.loadClass(DYNAMIC_ISLAND_CONTROLLER_CLASS)
            } catch (_: ClassNotFoundException) {
                hookedRegionClassLoaders.remove(classLoaderId)
                return
            }
            val methods = clazz.declaredMethods.filter { method ->
                method.name == "onIslandViewChanged" && method.parameterCount == 1 &&
                    method.parameterTypes[0] == Bundle::class.java
            }
            methods.forEach { method ->
                module.profiledHook("DynamicIslandVisibilityHook", method).intercept { chain ->
                    val bundle = chain.args.getOrNull(0) as? Bundle
                    if (bundle?.getString("action_key") == "action_back_island_width_changed") {
                        val region = bundle.getParcelable(
                            "extra_back_island_region",
                            Region::class.java,
                        )
                        dispatchGlobalVisibility(region != null && !region.isEmpty)
                    }
                    chain.proceed()
                }
            }
            log(module) { "hooked status bar island region (cl=$classLoaderId, methods=${methods.size})" }
        } catch (e: Throwable) {
            hookedRegionClassLoaders.remove(classLoaderId)
            logError(module, "status bar region hook failed cl=$classLoaderId: ${e.message}")
        }
    }

    private fun hookStatusBarIslandCount(module: XposedModule, classLoader: ClassLoader) {
        val classLoaderId = System.identityHashCode(classLoader)
        if (!hookedStatusBarClassLoaders.add(classLoaderId)) return
        try {
            val clazz = try {
                classLoader.loadClass(STATUS_BAR_ISLAND_CONTROLLER_CLASS)
            } catch (_: ClassNotFoundException) {
                hookedStatusBarClassLoaders.remove(classLoaderId)
                return
            }
            val methods = clazz.declaredMethods.filter { method ->
                if (method.name != "onIslandCountChanged" || method.parameterCount != 3) return@filter false
                val (first, middle, last) = method.parameterTypes
                middle == Int::class.javaPrimitiveType &&
                    ((first == Boolean::class.javaPrimitiveType && last == String::class.java) ||
                        (first == String::class.java && last == Boolean::class.javaPrimitiveType))
            }
            methods.forEach { method ->
                module.profiledHook("DynamicIslandVisibilityHook", method).intercept { chain ->
                    val result = chain.proceed()
                    // Registration also happens for hidden content updates.
                    requestSlotRead()
                    result
                }
            }
            log(module) { "hooked status bar island count (cl=$classLoaderId, methods=${methods.size})" }
        } catch (e: Throwable) {
            hookedStatusBarClassLoaders.remove(classLoaderId)
            logError(module, "status bar count hook failed cl=$classLoaderId: ${e.message}")
        }
    }

    private fun hookContentLifecycle(module: XposedModule, classLoader: ClassLoader) {
        val classLoaderId = System.identityHashCode(classLoader)
        if (!hookedContentClassLoaders.add(classLoaderId)) return
        try {
            val clazz = try {
                classLoader.loadClass(CONTENT_VIEW_CLASS)
            } catch (_: ClassNotFoundException) {
                hookedContentClassLoaders.remove(classLoaderId)
                return
            }
            var hookedMethods = 0
            clazz.declaredMethods
                .filter { method ->
                    method.parameterCount == 0 &&
                        (method.name == "showIslandLayout" || method.name == "hideIslandLayout")
                }
                .forEach { method ->
                    val visible = method.name == "showIslandLayout"
                    module.profiledHook("DynamicIslandVisibilityHook", method).intercept { chain ->
                        chain.thisObject?.let { view ->
                            dispatchView(view, visible)
                        }
                        chain.proceed()
                    }
                    hookedMethods++
                }
            if (hookedMethods > 0) {
                lifecycleAvailable = true
                available = true
            }
            log(module) { "hooked content lifecycle (cl=$classLoaderId, methods=$hookedMethods)" }
        } catch (e: Throwable) {
            hookedContentClassLoaders.remove(classLoaderId)
            logError(module, "content lifecycle hook failed cl=$classLoaderId: ${e.message}")
        }
    }

    fun addListener(listener: (Event) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (Event) -> Unit) {
        listeners.remove(listener)
    }

    private fun hookCoordinator(module: XposedModule, classLoader: ClassLoader) {
        val classLoaderId = System.identityHashCode(classLoader)
        if (!hookedCoordinatorClassLoaders.add(classLoaderId)) return
        try {
            val clazz = try {
                classLoader.loadClass(EVENT_COORDINATOR_CLASS)
            } catch (_: ClassNotFoundException) {
                hookedCoordinatorClassLoaders.remove(classLoaderId)
                return
            }
            val methods = clazz.declaredMethods.filter { method ->
                method.name == "onStateChange" && method.parameterCount == 2 &&
                    method.parameterTypes[0] == String::class.java
            }
            methods.forEach { method ->
                module.profiledHook("DynamicIslandVisibilityHook", method).intercept { chain ->
                    val transition = chain.args.getOrNull(0) as? String
                    val view = chain.args.getOrNull(1)
                    if (transition != null && view != null) {
                        dispatch(transition, view)
                    }
                    chain.proceed()
                }
            }
            if (methods.isNotEmpty()) {
                available = true
            }
            log(module) { "hooked onStateChange (cl=$classLoaderId, methods=${methods.size})" }
        } catch (e: Throwable) {
            hookedCoordinatorClassLoaders.remove(classLoaderId)
            logError(module, "hook failed cl=$classLoaderId: ${e.message}")
        }
    }

    private fun hookAnimationFallback(module: XposedModule, classLoader: ClassLoader) {
        val classLoaderId = System.identityHashCode(classLoader)
        if (!hookedAnimationClassLoaders.add(classLoaderId)) return
        try {
            val clazz = try {
                classLoader.loadClass(ANIMATION_CONTROLLER_CLASS)
            } catch (_: ClassNotFoundException) {
                hookedAnimationClassLoaders.remove(classLoaderId)
                return
            }
            clazz.declaredMethods
                .filter { it.name == "onStateChange" && it.parameterCount >= 1 }
                .forEach { method ->
                    module.profiledHook("DynamicIslandVisibilityHook", method).intercept { chain ->
                        val result = chain.proceed()
                        dispatchLegacyState(chain.args.getOrNull(0))
                        result
                    }
                }
        } catch (e: Throwable) {
            hookedAnimationClassLoaders.remove(classLoaderId)
            logError(module, "fallback hook failed cl=$classLoaderId: ${e.message}")
        }
    }

    private fun dispatch(transition: String, view: Any) {
        val visible = when (transition) {
            "hidden_to_big", "hidden_to_small", "hidden_to_expanded",
            "temp_hidden_to_show" -> true

            "big_to_hidden", "small_to_hidden", "expanded_to_hidden",
            "show_to_temp_hidden", "app_to_hidden", "sub_app_to_hidden",
            "mini_window_to_hidden", "sub_mini_window_to_hidden" -> false
            else -> return
        }
        dispatchView(view, visible)
    }

    private fun dispatchGlobalVisibility(visible: Boolean) {
        val previous = globalVisibility
        if (previous == visible) return
        globalVisibility = visible
        //diag("source=statusBarIslandRegion visible=$visible")
        val event = Event(
            key = GLOBAL_REGION_KEY,
            visible = visible,
            notificationId = null,
            sourcePackage = null,
            sourceChannel = null,
            global = true,
        )
        listeners.forEach { listener -> runCatching { listener(event) } }
    }

    private fun dispatchView(view: Any, visible: Boolean) {
        if (visible && invokeNoArg(view, "getState")?.javaClass?.simpleName !in occupiedStates) return
        val previousEvent = if (visible) null else visibleEventsByView[view]
        if (previousEvent != null) {
            visibleEventsByView.remove(view)
            dispatchViewEvent(previousEvent.copy(visible = false))
            return
        }

        val data = invokeNoArg(view, "getCurrentIslandData")
        val extras = data?.let { invokeNoArg(it, "getExtras") as? Bundle }
        val sbn = extras?.getParcelable("miui.sbn", StatusBarNotification::class.java)
        val notificationExtras = sbn?.notification?.extras
        val key = (invokeNoArg(view, "getIslandKey") as? String)
            ?: (data?.let { invokeNoArg(it, "getKey") } as? String)
            ?: sbn?.key
            ?: return
        val event = Event(
            key = key,
            visible = visible,
            notificationId = sbn?.id ?: notificationIdFromKey(key),
            sourcePackage = notificationExtras?.getString("hyperisland_source_pkg")
                ?: extras?.getString("hyperisland_source_pkg")
                ?: extras?.getString("miui.pkg.name")
                ?: sbn?.packageName,
            sourceChannel = notificationExtras?.getString("hyperisland_source_channel")
                ?: extras?.getString("hyperisland_source_channel"),
        )
        if (visible) visibleEventsByView[view] = event
        dispatchViewEvent(event)
    }

    private fun dispatchViewEvent(event: Event) {
        val previous = visibilityByKey.put(event.key, event.visible)
        if (previous == event.visible && !(event.visible && event.isForwardedToast)) return
        listeners.forEach { listener -> runCatching { listener(event) } }
    }

    private fun dispatchLegacyState(state: Any?) {
        state ?: return
        val stateName = invokeNoArg(state, "getState")?.javaClass?.simpleName ?: return
        val visible = when {
            stateName == "Deleted" -> false
            stateName in occupiedStates -> true
            else -> return
        }
        val data = sequenceOf("getCurrentIslandData", "getIslandData", "getData")
            .mapNotNull { invokeNoArg(state, it) }
            .firstOrNull()
        val extras = (data?.let { invokeNoArg(it, "getExtras") }
            ?: invokeNoArg(state, "getExtras")) as? Bundle
        val sbn = extras?.getParcelable("miui.sbn", StatusBarNotification::class.java)
        val notificationExtras = sbn?.notification?.extras
        val key = (data?.let { invokeNoArg(it, "getKey") } as? String)
            ?: extras?.getString("key")
            ?: extras?.getString("miui.notif.key")
            ?: return
        listeners.forEach { listener ->
            runCatching {
                listener(
                    Event(
                        key = key,
                        visible = visible,
                        notificationId = notificationIdFromKey(key),
                        sourcePackage = notificationExtras?.getString("hyperisland_source_pkg")
                            ?: extras?.getString("hyperisland_source_pkg")
                            ?: extras?.getString("miui.pkg.name")
                            ?: key.split('|').getOrNull(1)?.takeIf { it.contains('.') },
                        sourceChannel = notificationExtras?.getString("hyperisland_source_channel")
                            ?: extras?.getString("hyperisland_source_channel"),
                    ),
                )
            }
        }
    }

    private fun invokeNoArg(target: Any, name: String): Any? = runCatching {
        var clazz: Class<*>? = target.javaClass
        while (clazz != null) {
            clazz.declaredMethods.firstOrNull { it.name == name && it.parameterCount == 0 }
                ?.let { method ->
                    method.isAccessible = true
                    return@runCatching method.invoke(target)
                }
            clazz = clazz.superclass
        }
        null
    }.getOrNull()

    private fun notificationIdFromKey(key: String): Int? =
        key.split('|').getOrNull(2)?.toIntOrNull()

    private inline fun diag(message: () -> String) {
        log { "$TAG ${message()}" }
    }

    data class Event(
        val key: String,
        val visible: Boolean,
        val notificationId: Int?,
        val sourcePackage: String?,
        val sourceChannel: String?,
        val global: Boolean = false,
    ) {
        val isForwardedToast: Boolean get() = sourceChannel == "toast"
    }
}
