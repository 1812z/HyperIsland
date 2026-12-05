package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland

import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.logDebug
import io.github.hyperisland.xposed.logError
import io.github.hyperisland.xposed.logWarn

internal object DebugLog {
    private const val TAG = "HyperIsland[ThreeIslandStyleHook]"

    @Suppress("UNUSED_PARAMETER")
    fun isEnabled(priority: Int) = ConfigManager.isDebugLogEnabled()

    fun d(tag: String, message: String) = logDebug(TAG) { "$tag $message" }
    fun i(tag: String, message: String) = d(tag, message)
    fun w(tag: String, message: String, error: Throwable? = null) {
        if (error == null) logWarn(TAG, "$tag $message") else logWarn(TAG, "$tag $message", error)
    }
    fun e(tag: String, message: String, error: Throwable) = logError(TAG, "$tag $message", error)
}
