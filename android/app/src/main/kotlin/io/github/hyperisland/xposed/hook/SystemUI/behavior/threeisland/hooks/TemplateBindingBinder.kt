// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog

/** Native template ownership: rebinding invalidates our frames and must not be animated over. */
internal object TemplateBindingBinder {
    fun install(context: IslandHookContext) {
        val access = context.access
        val registrar = context.registrar
        val runtime = context.runtime

        registrar.after(
            access.method(access.content, "initBigIslandView"),
            "three_islands_template_init",
        ) { param ->
            runtime.templates.templateBound(param.thisObject)
        }
        registrar.after(
            access.method(access.fake, "setFakeSecondLayout"),
            "three_islands_template_fake_rebind",
        ) { param ->
            runCatching { access.call(param.thisObject, "getRealView") }
                .onSuccess { view -> view?.let { runtime.templates.templateBound(it, param.thisObject) } }
                .onFailure { DebugLog.e(TAG, "resolve rebound fake template", it) }
        }
    }

    private const val TAG = "ThreeIslands"
}
