// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Method

/** Parameter view shared by before/after binders. */
internal class HookParam(
    val thisObject: Any,
    val args: Array<Any?>,
    initialResult: Any? = null,
    private val after: Boolean = false,
) {
    var result: Any? = initialResult
        set(value) {
            field = value
            if (!after) overridden = true
        }

    internal var overridden = false
}

/** One place for stable hook ids and before/after adapters. */
internal class IslandHookRegistrar(private val module: XposedModule) : AutoCloseable {
    private val handles = mutableListOf<XposedInterface.HookHandle>()

    fun runtime(method: Method, id: String, hooker: XposedInterface.Hooker) {
        handles += module.profiledHook("ThreeIslandStyleHook/$id", method).intercept(hooker)
    }

    fun before(method: Method, id: String, block: (HookParam) -> Unit) {
        runtime(method, id, XposedInterface.Hooker { chain ->
            val self = chain.thisObject ?: return@Hooker chain.proceed()
            val args = chain.args.toTypedArray()
            val param = HookParam(self, args)
            block(param)
            if (param.overridden) param.result else chain.proceed(args)
        })
    }

    fun after(method: Method, id: String, block: (HookParam) -> Unit) {
        runtime(method, id, XposedInterface.Hooker { chain ->
            val self = chain.thisObject
            val result = chain.proceed()
            if (self == null) return@Hooker result
            val param = HookParam(self, chain.args.toTypedArray(), result, after = true)
            block(param)
            param.result
        })
    }

    override fun close() {
        handles.asReversed().forEach { handle ->
            runCatching { handle.unhook() }
                .onFailure { DebugLog.w("ThreeIslands", "unhook native callback", it) }
        }
        handles.clear()
    }
}
