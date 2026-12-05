package io.github.hyperisland.xposed.hook

import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.logDebug
import io.github.hyperisland.xposed.logError
import io.github.hyperisland.xposed.logWarn
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam

/**
 * Hook基类，提供统一的配置管理和生命周期
 */
abstract class BaseHook {

    private val configChangeListener: () -> Unit = {
        onConfigChanged()
    }

    private var configListenerRegistered = false
    private val loggedFailures = mutableSetOf<String>()

    /** Bound diagnostic work too, even when many unrelated loaders are constructed. */
    protected fun logFailureOnce(module: XposedModule, key: String, message: () -> String) {
        synchronized(loggedFailures) {
            if (loggedFailures.contains(key) || loggedFailures.size >= 64) return
            loggedFailures.add(key)
        }
        log(module) { message() }
    }

    /**
     * 获取Hook的标签，用于日志记录
     */
    abstract fun getTag(): String

    /**
     * Hook初始化方法
     */
    abstract fun onInit(module: XposedModule, param: PackageLoadedParam)

    /**
     * 配置变化回调
     */
    open fun onConfigChanged() {}

    protected open val configChangeKey: String? = null

    /**
     * 确保ConfigManager已初始化并注册监听器
     */
    protected fun ensureConfigManager(module: XposedModule) {
        ConfigManager.init(module)
        if (!configListenerRegistered) {
            val key = configChangeKey
            if (key == null) ConfigManager.addChangeListener(configChangeListener)
            else ConfigManager.addChangeListener(key, configChangeListener)
            configListenerRegistered = true
        }
    }

    /**
     * 获取日志实例（开关判断由 io.github.hyperisland.xposed.logDebug 内部完成）。
     * message 是 lambda：关闭调试开关时字符串根本不拼接。
     */
    protected inline fun log(module: XposedModule, message: () -> String) =
        module.logDebug(getTag(), message)

    /**
     * 获取警告日志实例
     */
    protected fun logWarn(module: XposedModule, message: String) = module.logWarn(getTag(), message)

    /**
     * 获取错误日志实例
     */
    protected fun logError(module: XposedModule, message: String) = module.logError(getTag(), message)

    /**
     * Hook入口点，确保配置管理器初始化后调用onInit
     */
    fun init(module: XposedModule, param: PackageLoadedParam) {
        ensureConfigManager(module)
        if (isDisabledByDebugHookManager()) {
            log(module) { "skipped: force-disabled by debug hook manager" }
            return
        }
        log(module) { "initializing for ${param.packageName}" }
        try {
            onInit(module, param)
        } catch (e: Throwable) {
            logError(module, "init failed: ${e.message}")
        }
    }

    /**
     * 「调试模式 + Hook 管理」的统一拦截点：勾选的 Hook 连 onInit 都不进。
     *
     * 因为所有 Hook 都必须经过 [init]，新增 Hook 不需要在任何名单里登记就会自动受控；
     * 总开关 `pref_debug_mode` 关闭时整份停用名单直接失效。
     */
    private fun isDisabledByDebugHookManager(): Boolean {
        if (!ConfigManager.isDebugModeEnabled()) return false
        return ConfigManager.isDebugHookDisabled(javaClass.simpleName)
    }
}
