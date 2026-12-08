package io.github.hyperisland.xposed.hook

import io.github.hyperisland.xposed.diagnostics.profiledHook
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.behavior.SingleIslandDispatchHook
import io.github.hyperisland.xposed.hook.SystemUI.DynamicIslandVisibilityHook
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

internal class KeepIslandHandoff(
    private val mainHandler: Handler,
    private val privacy: KeepIslandPrivacy,
    private val contextProvider: () -> Context?,
    private val trackingEnabled: () -> Boolean,
    private val isPosted: () -> Boolean,
    private val canPrepareClose: () -> Boolean,
    private val hasActiveRealIslands: () -> Boolean,
    private val hidesKeepIsland: (String) -> Boolean,
    private val markRealIslandVisible: (Context, String) -> Unit,
    private val onRealIslandLeft: (String) -> Unit,
    private val refreshKeepIsland: () -> Unit,
    private val reportFailure: (XposedModule, String, () -> String) -> Unit,
    private val diag: (() -> String) -> Unit,
) {
    val inProgress: Boolean get() = closeHandoff != null

    fun forgetTrackedKey(key: String) {
        handoffTrackedKeys.remove(key)
    }

    fun reset() {
        clearCloseHandoff()
        removedKeepSlot = null
        handoffTrackedKeys.clear()
    }

    @Volatile
    private var closeHandoff: CloseHandoff? = null
    @Volatile
    private var removedKeepSlot: RemovedKeepSlot? = null
    private var closeHandoffTimeout: Runnable? = null
    private val handoffTrackedKeys = ConcurrentHashMap.newKeySet<String>()
    private val closeHookClasses = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    private val immediateRemovalKey = ThreadLocal<String>()

    private class CloseHandoff(window: Any, val keepKey: String, val returningKeys: Set<String>) {
        val window = WeakReference(window)
    }

    private class RemovedKeepSlot(window: Any, val key: String) {
        val window = WeakReference(window)
    }

    private class AppCloseAccess(loader: ClassLoader) {
        val controller = loader.loadClass(ISLAND_PACKAGE + "window.DynamicIslandWindowViewController")
        private val window = loader.loadClass(ISLAND_PACKAGE + "window.DynamicIslandWindowView")
        private val content = loader.loadClass(ISLAND_PACKAGE + "window.content.DynamicIslandContentView")
        private val appExpanded = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandState\$AppExpanded")
        private val subAppExpanded = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandState\$SubAppExpanded")
        private val state = content.getMethod("getState")
        private val islandData = content.getMethod("getCurrentIslandData")
        val dataKey = islandData.returnType.getMethod("getKey")
        val getWindow = runCatching { controller.getMethod("getView") }.getOrNull()
        val findView = window.getMethod("getViewFromList", String::class.java)
        val sendEvent = controller.getMethod(
            "sendWindowAnimEvent", String::class.java, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, Bundle::class.java,
        )
        val removeIsland = controller.getMethod("removeDynamicIslandView", String::class.java)
        val removeData = window.getMethod(
            "removeDynamicIslandData", islandData.returnType,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
        )
        val exitApp = window.getMethod("appExit", content)
        val enterApp = window.getMethod("appEnter", content)
        val clearAfterDelete = window.getMethod(
            "clearAfterDelete", islandData.returnType, String::class.java, Boolean::class.javaPrimitiveType,
        )
        private val coordinator = window.getMethod("getEventCoordinator")
        private val event = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandEvent")
        val addEvent = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandEvent\$AddDynamicIsland")
        val dispatchEvent = coordinator.returnType.getMethod("dispatchEvent", event, content)
        val eventWindow = coordinator.returnType.getMethod("getWindowView")
        val getController = window.getMethod("getWindowViewController")
        private val inRebuild = runCatching {
            coordinator.returnType.getMethod("getInConfigRebuild")
        }.getOrNull()
        private val appIslands = runCatching {
            window.getMethod("getCurrentAppExpandedState", String::class.java)
        }.getOrNull()
        private val big = window.getMethod("getCurrentBigIslandState")
        private val small = window.getMethod("getCurrentSmallIslandState")

        fun key(view: Any?): String? = view?.let { islandData.invoke(it) }
            ?.let { dataKey.invoke(it) as? String }

        fun slots(window: Any) = listOfNotNull(big.invoke(window), small.invoke(window))

        fun isRebuilding(window: Any): Boolean =
            inRebuild != null && coordinator.invoke(window)?.let { inRebuild.invoke(it) == true } == true

        fun isInApp(view: Any): Boolean {
            val current = state.invoke(view)
            return appExpanded.isInstance(current) || subAppExpanded.isInstance(current)
        }

        fun isEmbedded(view: Any): Boolean = when (state.invoke(view)?.javaClass?.simpleName) {
            "AppExpanded", "SubAppExpanded", "MiniWindowExpanded", "SubMiniWindowExpanded" -> true
            else -> false
        }

        fun returningKeys(window: Any, pkg: String): Set<String> {
            val candidates = appIslands?.invoke(window, pkg) as? List<*> ?: return emptySet()
            if (candidates.none { it != null && appExpanded.isInstance(state.invoke(it)) }) {
                return emptySet()
            }
            return candidates.asSequence().mapNotNull(::key)
                .filterNot(KeepIslandHook::isKeepIslandKey).take(MAX_CLOSE_KEYS).toSet()
        }
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        if (!HookUtils.isIslandLoaderReady(loader)) return
        val access = runCatching { AppCloseAccess(loader) }.getOrElse {
            reportFailure(module, "close-access") { "app-close handoff unavailable: ${it.message}" }
            return
        }
        synchronized(closeHookClasses) {
            if (closeHookClasses.size >= 32 || !closeHookClasses.add(access.controller)) return
        }
        val handles = mutableListOf<HookHandle>()
        try {
            handles += module.profiledHook("KeepIslandHook", access.removeData).intercept { chain ->
                val immediate = immediateRemovalKey.get()
                val removed = removedKeepSlot?.takeIf { it.window.get() === chain.thisObject }
                if (immediate == null && removed == null) return@intercept chain.proceed()
                val key = runCatching { chain.args[0]?.let { access.dataKey.invoke(it) } as? String }.getOrNull()
                when {
                    key != null && key == immediate -> chain.proceed(arrayOf(chain.args[0], chain.args[1], true))
                    key != null && key == removed?.key -> {
                        // The later dismiss notification may repeat removal. The native cleanup also
                        // releases app-animation lifetimes, so skip it if the old slot is already gone.
                        val absent = runCatching { access.findView.invoke(chain.thisObject, key) == null }
                            .getOrDefault(false)
                        if (absent) null else chain.proceed()
                    }
                    else -> chain.proceed()
                }
            }
            handles += module.profiledHook("KeepIslandHook", access.dispatchEvent).intercept { chain ->
                val incoming = chain.args[1]
                if (incoming != null && access.addEvent.isInstance(chain.args[0]) &&
                    Looper.myLooper() == mainHandler.looper
                ) {
                    runCatching {
                        val window = access.eventWindow.invoke(chain.thisObject) as? View
                        if (window != null) prepareIncomingIsland(access, window, incoming)
                    }.onFailure {
                        reportFailure(module, "incoming-island") { "incoming island handoff failed: ${it.message}" }
                    }
                }
                chain.proceed()
            }
            handles += module.profiledHook("KeepIslandHook", access.exitApp).intercept { chain ->
                val result = chain.proceed()
                val handoff = closeHandoff
                if (handoff != null && handoff.window.get() === chain.thisObject) {
                    // Keep notification writes out of the native animation call stack.
                    mainHandler.post { finishCloseHandoff(access, handoff, expired = false) }
                }
                result
            }
            handles += module.profiledHook("KeepIslandHook", access.enterApp).intercept { chain ->
                val result = chain.proceed()
                val view = chain.args[0]
                if (trackingEnabled() && view != null && handoffTrackedKeys.isNotEmpty()) {
                    runCatching {
                        val key = access.key(view)
                        if (key != null && key in handoffTrackedKeys && access.isInApp(view)) {
                            onRealIslandLeft(key)
                        }
                    }.onFailure {
                        reportFailure(module, "close-reentry") { "app-close reentry failed: ${it.message}" }
                    }
                }
                result
            }
            handles += module.profiledHook("KeepIslandHook", access.clearAfterDelete).intercept { chain ->
                val result = chain.proceed()
                val key = chain.args[1] as? String
                val window = chain.thisObject
                if (key != null && window != null) {
                    val handoff = closeHandoff
                    if ((KeepIslandHook.isKeepIslandKey(key) && key == immediateRemovalKey.get()) ||
                        (handoff != null && handoff.keepKey == key && handoff.window.get() === window)
                    ) {
                        removedKeepSlot = RemovedKeepSlot(window, key)
                    }
                    if (key in handoffTrackedKeys) {
                        runCatching {
                            if (!access.isRebuilding(window)) onRealIslandLeft(key)
                        }.onFailure {
                            reportFailure(module, "close-delete") { "app-close deletion cleanup failed: ${it.message}" }
                        }
                    }
                }
                result
            }
            handles += module.profiledHook("KeepIslandHook", access.sendEvent).intercept { chain ->
                val event = chain.args[0]
                if (trackingEnabled() && isPosted() && !SingleIslandDispatchHook.isActive() && chain.args[1] == false &&
                    (event == "request_close_position" || event == "close_app_start")
                ) {
                    val pkg = (chain.args[3] as? Bundle)?.getString("packageName")
                    val controller = chain.thisObject
                    if (!pkg.isNullOrEmpty() && controller != null) {
                        val prepare = {
                            runCatching { prepareCloseHandoff(access, controller, pkg) }
                                .onFailure {
                                    reportFailure(module, "close-prepare") { "app-close handoff failed: ${it.message}" }
                                }
                            Unit
                        }
                        if (Looper.myLooper() == mainHandler.looper) {
                            prepare()
                        } else {
                            mainHandler.post { prepare() }
                        }
                    }
                }
                chain.proceed()
            }
        } catch (e: Throwable) {
            handles.asReversed().forEach { runCatching { it.unhook() } }
            synchronized(closeHookClasses) { closeHookClasses.remove(access.controller) }
            reportFailure(module, "close-install") { "app-close handoff install failed: ${e.message}" }
        }
    }

    private fun prepareIncomingIsland(access: AppCloseAccess, window: View, incoming: Any) {
        val key = access.key(incoming) ?: return
        if (KeepIslandHook.isKeepIslandKey(key) && removedKeepSlot?.window?.get() === window) removedKeepSlot = null
        if (immediateRemovalKey.get() != null || SingleIslandDispatchHook.isActive() ||
            !window.isAttachedToWindow || access.isRebuilding(window) || access.isEmbedded(incoming)
        ) return
        privacy.yieldForIncomingIsland(key, window) { privacyKey ->
            access.getController.invoke(window)?.let { removeIslandWithoutAnimation(access, it, privacyKey) }
        }
        if (!trackingEnabled() || !isPosted() || closeHandoff != null || !hidesKeepIsland(key)) return
        val currentSlots = access.slots(window)
        val keepKey = currentSlots.firstNotNullOfOrNull { access.key(it)?.takeIf(KeepIslandHook::isKeepIslandKey) }
            ?: return
        val controller = access.getController.invoke(window) ?: return
        val context = contextProvider() ?: return
        // The window dispatches AddDynamicIsland after its foreground/mini-window checks.
        // Slot allocation and animation for this event have yet to run.
        removeIslandWithoutAnimation(access, controller, keepKey)
        markRealIslandVisible(context, key)
        DynamicIslandVisibilityHook.requestSlotRead()
        diag {
            val removed = access.slots(window).none { access.key(it) == keepKey }
            "incoming island handoff key=$key removedBeforeLayout=$removed"
        }
    }

    private fun removeIslandWithoutAnimation(access: AppCloseAccess, controller: Any, key: String) {
        immediateRemovalKey.set(key)
        try {
            access.removeIsland.invoke(controller, key)
        } finally {
            immediateRemovalKey.remove()
        }
    }

    private fun prepareCloseHandoff(access: AppCloseAccess, controller: Any, pkg: String) {
        if (SingleIslandDispatchHook.isActive() || !trackingEnabled() ||
            !isPosted() || closeHandoff != null || contextProvider() == null
        ) return
        if (!canPrepareClose()) return
        val window = access.getWindow?.invoke(controller) as? View ?: return
        if (!window.isAttachedToWindow || window.resources.configuration.smallestScreenWidthDp >= 600) return
        if (access.isRebuilding(window)) return
        val keepKey = access.slots(window).firstNotNullOfOrNull { access.key(it)?.takeIf(KeepIslandHook::isKeepIslandKey) }
            ?: return
        val returningKeys = access.returningKeys(window, pkg)
        if (returningKeys.isEmpty()) return

        val handoff = CloseHandoff(window, keepKey, returningKeys)
        closeHandoff = handoff
        // A position request can be abandoned without a matching appExit callback.
        val timeout = Runnable { finishCloseHandoff(access, handoff, expired = true) }
        closeHandoffTimeout = timeout
        mainHandler.postDelayed(timeout, CLOSE_HANDOFF_TIMEOUT_MS)
        removeIslandWithoutAnimation(access, controller, keepKey)
        diag {
            val removed = access.slots(window).none { access.key(it) == keepKey }
            "app-close handoff prepared pkg=$pkg key=$keepKey removedBeforePrediction=$removed"
        }
    }

    private fun finishCloseHandoff(access: AppCloseAccess, handoff: CloseHandoff, expired: Boolean) {
        if (closeHandoff !== handoff) return
        val shown = runCatching {
            handoff.window.get()?.let(access::slots).orEmpty()
                .mapNotNull(access::key).filter(handoff.returningKeys::contains)
        }.getOrDefault(emptyList())
        if (shown.isEmpty() && !expired) return
        clearCloseHandoff()
        val context = contextProvider() ?: return
        if (shown.isNotEmpty() && trackingEnabled()) {
            shown.forEach { key ->
                if (handoffTrackedKeys.size < MAX_CLOSE_KEYS) {
                    handoffTrackedKeys.add(key)
                    markRealIslandVisible(context, key)
                }
            }
        } else if (!hasActiveRealIslands()) {
            refreshKeepIsland()
        }
        diag { "app-close handoff finished expired=$expired visible=${shown.size}" }
    }

    private fun clearCloseHandoff() {
        closeHandoffTimeout?.let(mainHandler::removeCallbacks)
        closeHandoffTimeout = null
        closeHandoff = null
    }

    private companion object {
        private const val CLOSE_HANDOFF_TIMEOUT_MS = 2000L
        private const val MAX_CLOSE_KEYS = 32
        private const val ISLAND_PACKAGE = "miui.systemui.dynamicisland."
    }
}
