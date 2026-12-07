package io.github.hyperisland.xposed.hook.SystemUI.extensions

import io.github.hyperisland.data.SystemUiEffectLevel
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.util.WeakHashMap

object SystemUiEffectLevelHook : BaseHook() {
    private const val TAG = "HyperIsland[SystemUiEffectLevel]"
    private val hookedClasses = WeakHashMap<Class<*>, Unit>()

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        val level = ConfigManager.getInt(SystemUiEffectLevel.KEY, SystemUiEffectLevel.SYSTEM)
        if (level !in SystemUiEffectLevel.levels) return

        install(module, param.defaultClassLoader, level)
        HookUtils.hookDynamicClassLoaders(module, param.defaultClassLoader) { loader ->
            install(module, loader, level)
        }
    }

    private fun install(module: XposedModule, loader: ClassLoader, level: Int) {
        val deviceUtils = try {
            loader.loadClass("miuix.device.DeviceUtils")
        } catch (_: ClassNotFoundException) {
            return
        }
        synchronized(hookedClasses) {
            if (deviceUtils in hookedClasses) return
            try {
                // These six levels belong to V1. The V2 getter uses a different scale.
                val getter = deviceUtils.getDeclaredMethod("getComputilityLevel")
                module.profiledHook(TAG, getter).intercept { level }
                hookedClasses[deviceUtils] = Unit
                log(module) { "SystemUI V1 effect level overridden to $level" }
            } catch (error: Exception) {
                logFailureOnce(module, "install") { "SystemUI V1 effect level hook unavailable: ${error.message}" }
            }
        }
    }
}
