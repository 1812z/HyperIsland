package io.github.hyperisland.xposed.hook

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.app.Application
import android.content.Context
import io.github.hyperisland.utils.HyperOsVersionUtil
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.utils.SceneBehavior
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

object TempHiddenBehaviorHook : BaseHook() {

    private const val TAG = "HyperIsland[TempHiddenBehavior]"
    private const val WINDOW_VIEW_CONTROLLER_CLASS =
        "miui.systemui.dynamicisland.window.DynamicIslandWindowViewController"
    private const val PREF_LANDSCAPE_DISABLE_FULLSCREEN =
        "pref_temp_hide_fullscreen_landscape_disable"

    private val hookedClassLoaders = ConcurrentHashMap.newKeySet<Int>()
    private val invokingWithFilteredArgs = ThreadLocal.withInitial { false }

    private var appContext: Context? = null
    private var customizeHiding = false
    private var useLegacySceneHiding = false

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        customizeHiding = ConfigManager.getBoolean("pref_temp_hide_behavior_enabled", false)
        useLegacySceneHiding = customizeHiding && HyperOsVersionUtil.getMajorVersion() == 3
        if (customizeHiding) hookApplicationOnCreate(module, param)
        runCatching { LockscreenNotificationShade.install(module, param.defaultClassLoader) }
            .onFailure { logFailureOnce(module, "lockscreen-notification-shade") {
                "host lockscreen shade state unavailable: ${it.message}"
            } }
        hookClasses(module, param.defaultClassLoader)
        io.github.hyperisland.xposed.utils.HookUtils.hookDynamicClassLoaders(
            module,
            ClassLoader.getSystemClassLoader()
        ) { classLoader -> hookClasses(module, classLoader) }
    }

    private fun hookApplicationOnCreate(module: XposedModule, param: PackageLoadedParam) {
        try {
            val method = param.defaultClassLoader
                .loadClass("android.app.Application")
                .getDeclaredMethod("onCreate")
            module.profiledHook("TempHiddenBehaviorHook", method).intercept { chain ->
                val result = chain.proceed()
                val app = chain.thisObject as? Application
                if (app != null && appContext == null) {
                    appContext = app.applicationContext
                }
                result
            }
            log(module) { "hooked Application.onCreate" }
        } catch (e: Throwable) {
            logError(module, "Application.onCreate hook failed: ${e.message}")
        }
    }

    private fun hookClasses(module: XposedModule, classLoader: ClassLoader) {
        val clId = System.identityHashCode(classLoader)
        if (!hookedClassLoaders.add(clId)) return
        var hookedAny = false
        hookedAny = hookWindowViewController(module, classLoader) || hookedAny
        if (!hookedAny) hookedClassLoaders.remove(clId)
    }

    private fun hookWindowViewController(module: XposedModule, classLoader: ClassLoader): Boolean {
        val clazz = runCatching { classLoader.loadClass(WINDOW_VIEW_CONTROLLER_CLASS) }.getOrNull()
            ?: return false
        var count = 0
        if (customizeHiding) {
            hookStatusBarAppearance(module, clazz) { count++ }
            hookBooleanMethod(module, clazz, "screenPinningActive", HideBehavior.SCREEN_PINNING) { count++ }
            hookCanEnterAppState(module, clazz) { count++ }
        }
        if (useLegacySceneHiding) {
            // OS3 consumes the raw panel state for both island visibility and the touch region.
            hookBooleanMethod(module, clazz, "lockScreen", HideBehavior.SCREEN_LOCKED) { count++ }
            hookBooleanMethod(module, clazz, "notificationAppearance", HideBehavior.NOTIFICATION_CENTER) { count++ }
            hookLegacyNotificationPanelHeight(module, clazz) { count++ }
        }
        val customizeSceneHiding = customizeHiding && !useLegacySceneHiding
        runCatching {
            val scenes = TempHideSceneHook(clazz)
            count += scenes.install(module, customizeSceneHiding)
            if (customizeSceneHiding) count += scenes.installAutoExpandWithHiding(module)
        }.onFailure { logError(module, "scene hooks unavailable: ${it.message}") }
        log(module) { "hooked windowViewController temp hide methods=$count" }
        return count > 0
    }

    private fun hookCanEnterAppState(
        module: XposedModule,
        clazz: Class<*>,
        onHooked: () -> Unit,
    ) {
        clazz.declaredMethods
            .filter {
                it.name == "canEnterAppState" &&
                    it.returnType == Boolean::class.javaPrimitiveType
            }
            .forEach { method ->
                module.profiledHook("TempHiddenBehaviorHook", method).intercept { chain ->
                    val enabled = HideBehavior.FOREGROUND_APP.enabled()
                    log(module) { "${clazz.simpleName}.canEnterAppState enabled=$enabled blocked=${!enabled}" }
                    if (enabled) chain.proceed() else false
                }
                onHooked()
            }
    }

    private fun hookBooleanMethod(
        module: XposedModule,
        clazz: Class<*>,
        methodName: String,
        behavior: HideBehavior,
        onHooked: () -> Unit,
    ) {
        clazz.declaredMethods
            .filter { it.name == methodName && it.parameterCount == 1 && it.parameterTypes[0] == Boolean::class.javaPrimitiveType }
            .forEach { method ->
                module.profiledHook("TempHiddenBehaviorHook", method).intercept { chain ->
                    if (invokingWithFilteredArgs.get() == true) return@intercept chain.proceed()
                    // 模块自己发起的临时隐藏（例如截屏时隐藏超级岛）不受场景开关约束，直接放行。
                    if (TempHideOverride.isActive()) return@intercept chain.proceed()
                    val original = chain.args.getOrNull(0)
                    val blocked = original == true && !behavior.enabled()
                    log(module) { "${clazz.simpleName}.$methodName original=$original behavior=${behavior.name} enabled=${behavior.enabled()} blocked=$blocked" }
                    if (blocked) {
                        invokeWithFilteredArgs(method, chain.thisObject, false)
                    } else {
                        chain.proceed()
                    }
                }
                onHooked()
        }
    }

    private fun hookLegacyNotificationPanelHeight(
        module: XposedModule,
        clazz: Class<*>,
        onHooked: () -> Unit,
    ) {
        val method = clazz.declaredMethods.firstOrNull {
            it.name == "notificationPanelExpandHeightChanged" &&
                it.parameterTypes.contentEquals(arrayOf(Float::class.javaPrimitiveType, Float::class.javaPrimitiveType))
        } ?: return
        module.profiledHook("TempHiddenBehaviorHook", method).intercept { chain ->
            val height = chain.args.getOrNull(0) as? Float
            val threshold = chain.args.getOrNull(1) as? Float
            if (invokingWithFilteredArgs.get() == true || TempHideOverride.isActive() ||
                height == null || height <= 0f || threshold == null || HideBehavior.NOTIFICATION_CENTER.enabled()
            ) {
                chain.proceed()
            } else {
                invokeWithFilteredArgs(method, chain.thisObject, 0f, threshold)
            }
        }
        onHooked()
    }

    private fun hookStatusBarAppearance(
        module: XposedModule,
        clazz: Class<*>,
        onHooked: () -> Unit,
    ) {
        clazz.declaredMethods
            .filter { it.name == "statusBarAppearance" && it.parameterCount == 1 && it.parameterTypes[0] == Boolean::class.javaPrimitiveType }
            .forEach { method ->
                module.profiledHook("TempHiddenBehaviorHook", method).intercept { chain ->
                    if (invokingWithFilteredArgs.get() == true) return@intercept chain.proceed()
                    // 模块自己发起的临时隐藏（例如截屏时隐藏超级岛）不受场景开关约束，直接放行。
                    if (TempHideOverride.isActive()) return@intercept chain.proceed()
                    val original = chain.args.getOrNull(0) as? Boolean
                    val fullscreenEnabled = HideBehavior.FULLSCREEN.enabled()
                    val landscapeDisable = ConfigManager.getBoolean(
                        PREF_LANDSCAPE_DISABLE_FULLSCREEN,
                        false
                    )
                    val interceptionCandidate = original == true && !fullscreenEnabled
                    val isLandscape = interceptionCandidate && landscapeDisable &&
                        appContext?.let(SceneBehavior::isLandscape) == true
                    val blocked = interceptionCandidate && !isLandscape
                    if (blocked) {
                        invokeWithFilteredArgs(method, chain.thisObject, false)
                    } else {
                        chain.proceed()
                    }
                }
                onHooked()
            }
    }

    private fun invokeWithFilteredArgs(method: Method, target: Any?, vararg args: Any?): Any? {
        invokingWithFilteredArgs.set(true)
        return try {
            method.isAccessible = true
            method.invoke(target, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        } finally {
            invokingWithFilteredArgs.set(false)
        }
    }

    private enum class HideBehavior(private val prefKey: String) {
        SCREEN_PINNING("pref_temp_hide_screen_pinning"),
        SCREEN_LOCKED("pref_temp_hide_screen_locked"),
        NOTIFICATION_CENTER("pref_temp_hide_notification_center"),
        FULLSCREEN("pref_temp_hide_fullscreen"),
        FOREGROUND_APP("pref_temp_hide_foreground_app");

        fun enabled(): Boolean = ConfigManager.getBoolean(prefKey, true)
    }
}
