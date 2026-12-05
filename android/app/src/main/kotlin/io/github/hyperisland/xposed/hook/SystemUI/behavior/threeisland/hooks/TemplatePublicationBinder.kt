// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template.IslandTemplateCutout
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog
import io.github.libxposed.api.XposedInterface

/** Suppresses native `setTo` while an explicit relayout publication is in progress. */
internal object TemplatePublicationBinder {
    fun install(context: IslandHookContext) {
        val access = context.access
        val write = access.templateWrite
        context.registrar.before(write.method,
            "three_islands_template_cutout_write") { param ->
            // The callback can carry widths from an obsolete summary/expanded state. Enforce
            // only this exact builder's leased parent, including the main camera seat.
            runCatching {
                val cutout = write.cutout.get(param.thisObject) as? View ?: return@runCatching
                cutout.parent?.let(IslandTemplateCutout::width)?.let { param.args[0] = it }
            }.onFailure { DebugLog.w("ThreeIslands", "native template cutout write", it) }
        }
        context.registrar.runtime(access.widthTween, "three_islands_native_width_set_to",
            XposedInterface.Hooker { chain ->
                if (!context.runtime.templatePublication.active) {
                    chain.proceed()
                } else {
                    access.widthSetTo.invoke(chain.thisObject, *chain.args.toTypedArray())
                }
            })
    }
}
