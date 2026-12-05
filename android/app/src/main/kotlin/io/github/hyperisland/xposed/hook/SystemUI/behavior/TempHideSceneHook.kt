package io.github.hyperisland.xposed.hook

import android.os.Bundle
import android.view.View
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.logError
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.WeakHashMap

internal const val PREF_ALLOW_LOCKSCREEN_AUTO_EXPAND = "pref_temp_hide_allow_lockscreen_auto_expand"

/**
 * Applies scene preferences at the island's hide decision. The plugin still receives the
 * real inputs for keyguard, shade, credential verification and status-bar icon visibility.
 */
internal class TempHideSceneHook(controllerClass: Class<*>) {

    private val getState = method(controllerClass, "getWindowState")
    private val stateClass = getState.returnType
    private val getView = method(controllerClass, "getView")
    private val viewClass = controllerClass.classLoader!!.loadClass(
        "miui.systemui.dynamicisland.window.DynamicIslandWindowView"
    )
    private val getViewController = method(viewClass, "getWindowViewController")
    private val handleAction = method(controllerClass, "handleDynamicIsland", Bundle::class.java)
    private val controlCenterCallbacks = controllerClass.declaredMethods.filter {
        it.parameterCount == 1 && it.name in setOf("controlCenterExpanded", "controlCenterPanelExpandHeightChanged")
    }
    private val lockScreen = method(controllerClass, "lockScreen", Boolean::class.javaPrimitiveType!!)
    private val getTempHidden = method(stateClass, "getTempHidden")
    private val flowClass = getTempHidden.returnType
    private val getFlowValue = flowClass.getMethod("getValue")
    private val isTempHidden = method(stateClass, "isTempHidden", Int::class.javaObjectType)
    private val typeClass = method(stateClass, "getTempHiddenType").returnType
    private val hideTypes = requireNotNull(typeClass.enumConstants).associateBy { (it as Enum<*>).name }
    private val dispatchHide = method(viewClass, "onIslandTempHide", Boolean::class.javaPrimitiveType!!, typeClass)
    private val markHideChanged = method(stateClass, "setTempHiddenChange", Boolean::class.javaObjectType)

    private val interactive = flag("isDeviceInteractive")
    private val locked = flag("getScreenLocked")
    private val bouncer = flag("getBouncerShowing")
    private val shadeVisible = flag("getNotificationVisible")
    private val shadeExpanded = flag("getNotificationAppearance")
    private val shadeSwiped = flag("getNotificationPanelSwipeToAppearance")
    private val controlCenter = flag("getControlCenterExpanded")
    private val controlCenterSwiped = flag("getControlCenterPanelSwipeToAppearance")
    private val iconsVisible = flag("getShowNotificationIcons")
    private val statusBarViewVisible = flag("getStatusBarViewShowing")
    private val statusBarDisappeared = flag("getStatusBarDisappearance")
    // OS3 has no immersive-island exception to status-bar disappearance.
    private val immerseIsland = try {
        flag("getImmerseIslandShow")
    } catch (_: NoSuchMethodException) {
        null
    }
    private val screenPinning = flag("getScreenPinning")
    private val miPlay = flag("getMiPlayShow")
    private val desktopAnimating = flag("getDeskTopAnimating")
    private val kidSpace = flag("getKidSpaceShow")

    private val windows = WeakHashMap<Any, Window>()
    private val nativeRead = ThreadLocal<Boolean>()
    @Volatile private var ready = false

    fun install(module: XposedModule, customizeHiding: Boolean): Int {
        if (customizeHiding) {
            require(flowClass.isInterface)
            require(Scene.entries.all { it.type in hideTypes })
        }
        val hooks = mutableListOf<HookHandle>()
        try {
            hooks += module.profiledHook(OWNER, handleAction).intercept { chain ->
                val bundle = chain.args.firstOrNull() as? Bundle
                if (!ready || bundle == null || bundle.getString("action_key") !in sceneActions) {
                    return@intercept chain.proceed()
                }
                val controller = chain.thisObject!!
                val state = runCatching { getState.invoke(controller) }.getOrNull()
                    ?: return@intercept chain.proceed()
                val window = window(state)
                window.update(bundle)
                val result = chain.proceed()
                if (customizeHiding) runCatching { scheduleRefresh(controller, state, window) }
                result
            }
            if (!customizeHiding) {
                hooks += installLockscreenAutoExpand(module)
                ready = true
                return hooks.size
            }
            runCatching { installNotificationAppearanceFilter(module) }
                .onSuccess { hooks += it }
                .onFailure { module.logError(OWNER, "notification appearance hook unavailable: ${it.message}") }
            (controlCenterCallbacks + lockScreen).forEach { callback ->
                hooks += module.profiledHook(OWNER, callback).intercept { chain ->
                    val result = chain.proceed()
                    if (ready) runCatching {
                        val controller = chain.thisObject!!
                        val state = getState.invoke(controller)!!
                        scheduleRefresh(controller, state, window(state))
                    }
                    result
                }
            }
            hooks += module.profiledHook(OWNER, getTempHidden).intercept { chain ->
                val flow = chain.proceed() ?: return@intercept null
                if (!ready || nativeRead.get() == true || TempHideOverride.isActive() ||
                    Scene.entries.all(Scene::hides)
                ) return@intercept flow
                val state = chain.thisObject!!
                runCatching { window(state).flowWithEffectiveValue(state, flow) }.getOrDefault(flow)
            }
            hooks += module.profiledHook(OWNER, isTempHidden).intercept { chain ->
                if (!ready || TempHideOverride.isActive()) return@intercept chain.proceed()
                // The per-island native exception for properties == 0 reads the native aggregate.
                if (chain.args.firstOrNull() == 0) return@intercept withNativeRead { chain.proceed() }
                val state = chain.thisObject!!
                val hidden = effectiveDecision(state)?.hide
                hidden ?: chain.proceed()
            }
            hooks += module.profiledHook(OWNER, dispatchHide).intercept { chain ->
                val type = chain.args.getOrNull(1) as? Enum<*>
                if (!ready || type?.name == "SHOW_ONCE_PROP_ISLAND") return@intercept chain.proceed()
                val state = runCatching {
                    getState.invoke(getViewController.invoke(chain.thisObject))!!
                }.getOrNull() ?: return@intercept chain.proceed()
                val window = window(state)
                val decision = if (TempHideOverride.isActive()) null else effectiveDecision(state, window)
                val original = chain.args[0] as Boolean
                val hide = decision?.hide ?: original
                if (decision != null) window.lastManagedScene = decision.scene
                window.lastDispatched = hide
                if (original == hide) chain.proceed()
                else chain.proceed(arrayOf(hide, hideTypes.getValue(decision!!.scene.type)))
            }
            ready = true
        } catch (error: Throwable) {
            hooks.asReversed().forEach { runCatching { it.unhook() } }
            throw error
        }
        return hooks.size
    }

    fun installAutoExpandWithHiding(module: XposedModule): Int {
        installLockscreenAutoExpand(module)
        return 1
    }

    private fun installNotificationAppearanceFilter(module: XposedModule): HookHandle {
        val appearance = method(getState.declaringClass, "notificationAppearance", Boolean::class.javaPrimitiveType!!)
        return module.profiledHook(OWNER, appearance).intercept { chain ->
            if (!ready) return@intercept chain.proceed()
            val state = runCatching { getState.invoke(chain.thisObject) }.getOrNull()
                ?: return@intercept chain.proceed()
            val suppressAppearance = chain.args.firstOrNull() == true &&
                !Scene.NOTIFICATIONS.hides() && !TempHideOverride.isActive()
            window(state).notificationAppearanceSuppressed = suppressAppearance
            if (suppressAppearance) chain.proceed(arrayOf(false)) else chain.proceed()
        }
    }

    private fun installLockscreenAutoExpand(module: XposedModule): HookHandle {
        val canExpand = method(
            viewClass, "canExpanded", Boolean::class.javaPrimitiveType!!, View::class.java, String::class.java,
        )
        val commonUtils = viewClass.classLoader!!.loadClass("miui.systemui.util.CommonUtils")
        val isTablet = method(commonUtils, "getIS_TABLET").invoke(commonUtils.getField("INSTANCE").get(null)) as Boolean
        runCatching { module.deoptimize(canExpand) }
        return module.profiledHook(OWNER, canExpand).intercept { chain ->
            // Newer plugins cast the appearance flow to its concrete class inside canExpanded.
            // Let the plugin read its own flow and override only a shade-based rejection.
            val original = chain.proceed()
            if (!ready || chain.args.firstOrNull() != true || chain.args.getOrNull(1) !is View) {
                return@intercept original
            }
            val allowLockscreenExpand = ConfigManager.getBoolean(PREF_ALLOW_LOCKSCREEN_AUTO_EXPAND, false)
            runCatching {
                val state = getState.invoke(getViewController.invoke(chain.thisObject))!!
                val window = window(state)
                val key = chain.args.getOrNull(2) as? String
                if (key?.contains("com.miui.tsmclient") == true) return@intercept original
                val panelBlocksExpansion = (shadeExpanded(state) || window.notificationAppearanceSuppressed) &&
                    !(locked(state) && controlCenter(state))
                if (!panelBlocksExpansion) return@intercept original
                if (original == true && !window.notificationAppearanceSuppressed) return@intercept original

                allowLockscreenExpand && interactive(state) && !controlCenter(state) &&
                    !controlCenterSwiped(state) && activeScene(state, window) == Scene.LOCK_SCREEN &&
                    !(isTablet && miPlay(state))
            }.getOrDefault(original)
        }
    }

    private fun effectiveDecision(state: Any, knownWindow: Window? = null): Decision? {
        if (Scene.entries.all(Scene::hides)) return null
        return runCatching {
            val window = knownWindow ?: window(state)
            if (!interactive(state) || controlCenter(state) || controlCenterSwiped(state) ||
                miPlay(state) || screenPinning(state) || desktopAnimating(state) || kidSpace(state) ||
                (statusBarDisappeared(state) && immerseIsland?.invoke(state) != true) ||
                (!statusBarViewVisible(state) && (window.statusBarViewExplicitlyHidden || iconsVisible(state)))
            ) return null

            val scene = activeScene(state, window) ?: return null
            Decision(scene, scene.hides())
        }.getOrNull()
    }

    private fun activeScene(state: Any, window: Window): Scene? {
        val isLocked = locked(state)
        return Scene.active(
            locked = isLocked,
            bouncer = bouncer(state),
            shadeVisible = shadeVisible(state),
            shadeExpanded = shadeExpanded(state) || window.notificationAppearanceSuppressed,
            shadeSwiped = shadeSwiped(state) || window.shadeHeightActive,
            lockedShadeActive = if (isLocked) LockscreenNotificationShade.isActive() else null,
        )
    }

    private fun scheduleRefresh(controller: Any, state: Any, window: Window) {
        if (window.refreshPosted || (window.lastManagedScene == null && Scene.entries.all(Scene::hides))) return
        val view = getView.invoke(controller) as? View ?: return
        if (!view.isAttachedToWindow) return
        window.refreshPosted = true
        // The native combined Flow can remain true across the whole keyguard/shade transition.
        // Re-evaluate after SystemUI has consumed the latest input even if it emits no event.
        view.post {
            window.refreshPosted = false
            if (!view.isAttachedToWindow) return@post
            runCatching {
                val decision = effectiveDecision(state, window)
                val previousScene = window.lastManagedScene
                if (decision == null && previousScene == null) return@runCatching
                window.lastManagedScene = decision?.scene
                val hide = decision?.hide ?: withNativeRead {
                    getFlowValue.invoke(getTempHidden.invoke(state)) as Boolean
                }
                if (hide != window.lastDispatched) {
                    markHideChanged.invoke(state, true)
                    dispatchHide.invoke(view, hide, hideTypes.getValue((decision?.scene ?: previousScene!!).type))
                }
            }
        }
    }

    private fun window(state: Any): Window = synchronized(windows) {
        windows[state] ?: run {
            if (windows.size >= MAX_WINDOWS) windows.remove(windows.keys.first())
            Window().also { windows[state] = it }
        }
    }

    private inner class Window {
        var shadeHeightActive = false
        var notificationAppearanceSuppressed = false
        var statusBarViewExplicitlyHidden = false
        var refreshPosted = false
        var lastManagedScene: Scene? = null
        var lastDispatched: Boolean? = null
        private var effectiveFlow: WeakReference<Any>? = null

        fun update(bundle: Bundle) {
            when (bundle.getString("action_key")) {
                "action_notification_panel_expand_height" -> {
                    val height = bundle.getFloat("extra_notification_panel_expanded_height")
                    val threshold = bundle.getFloat("extra_notification_panel_expanded_height_thresh")
                    shadeHeightActive = threshold > 0f && height > threshold / 20f
                }
                "action_notification_panel_visible" ->
                    if (!bundle.getBoolean("extra_notification_panel_visible")) shadeHeightActive = false
                "action_set_status_bar_view_visible" ->
                    statusBarViewExplicitlyHidden = !bundle.getBoolean("extra_status_bar_view_visible", true)
                "action_command_queue_disable" -> statusBarViewExplicitlyHidden = false
            }
        }

        fun flowWithEffectiveValue(state: Any, nativeFlow: Any): Any =
            effectiveFlow?.get() ?: run {
                val stateRef = WeakReference(state)
                // Keep native collection and its coroutine lifecycle. Direct reads from
                // layout and animation code need the same result as the window hide event.
                Proxy.newProxyInstance(flowClass.classLoader, arrayOf(flowClass)) { proxy, method, args ->
                    when {
                        method.name == "equals" -> proxy === args?.firstOrNull()
                        method.name == "hashCode" -> System.identityHashCode(proxy)
                        method == getFlowValue && nativeRead.get() != true && !TempHideOverride.isActive() ->
                            stateRef.get()?.let { effectiveDecision(it, this)?.hide }
                                ?: getFlowValue.invoke(nativeFlow)
                        else -> try {
                            method.invoke(nativeFlow, *(args ?: emptyArray()))
                        } catch (error: InvocationTargetException) {
                            throw error.targetException
                        }
                    }
                }.also { effectiveFlow = WeakReference(it) }
            }
    }

    private fun flag(name: String): (Any) -> Boolean {
        val getter = method(stateClass, name)
        if (getter.returnType == Boolean::class.javaPrimitiveType) return { getter.invoke(it) as Boolean }
        val value = getter.returnType.getMethod("getValue")
        return { value.invoke(getter.invoke(it)) as Boolean }
    }

    private inline fun <T> withNativeRead(block: () -> T): T {
        if (nativeRead.get() == true) return block()
        nativeRead.set(true)
        return try {
            block()
        } finally {
            nativeRead.remove()
        }
    }

    private data class Decision(val scene: Scene, val hide: Boolean)

    internal enum class Scene(private val key: String, val type: String) {
        LOCK_SCREEN("pref_temp_hide_screen_locked", "SCREEN_LOCKED"),
        CREDENTIALS("pref_temp_hide_bouncer_showing", "BOUNCER_SHOWING"),
        NOTIFICATIONS("pref_temp_hide_notification_center", "NOTIFICATION_APPEARANCE");

        fun hides(): Boolean = ConfigManager.getBoolean(key, true)

        companion object {
            fun active(
                locked: Boolean,
                bouncer: Boolean,
                shadeVisible: Boolean,
                shadeExpanded: Boolean,
                shadeSwiped: Boolean,
                lockedShadeActive: Boolean? = null,
            ): Scene? = when {
                bouncer -> CREDENTIALS
                (lockedShadeActive ?: ((shadeExpanded || shadeSwiped) && (!locked || shadeVisible))) ->
                    NOTIFICATIONS
                locked -> LOCK_SCREEN
                else -> null
            }
        }
    }

    private companion object {
        const val OWNER = "TempHiddenBehaviorHook"
        const val MAX_WINDOWS = 32
        val sceneActions = setOf(
            "action_bouncer_showing",
            "action_notification_panel_visible",
            "action_notification_panel_expanded",
            "action_notification_panel_expand_height",
            "action_control_center_expanded",
            "action_control_center_blur_ratio",
            "action_set_status_bar_view_visible",
            "action_command_queue_disable",
        )

        fun method(type: Class<*>, name: String, vararg params: Class<*>): Method =
            HookUtils.findMethod(type, name, *params).apply { isAccessible = true }
    }
}
