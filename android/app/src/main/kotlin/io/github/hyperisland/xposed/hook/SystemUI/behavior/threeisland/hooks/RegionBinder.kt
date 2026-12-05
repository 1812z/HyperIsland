// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import android.graphics.Rect
import android.graphics.Region
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandFeature

/** Touch/window regions must include leased summaries and the reveal target. */
internal object RegionBinder {
    fun install(context: IslandHookContext) {
        val runtime = context.runtime
        val host = context.host
        val access = context.access
        val registrar = context.registrar

        listOf("getSmallBigIslandRegion", "computeIslandRegion").forEach { name ->
            registrar.after(access.method(access.coordinator, name), "three_islands_region_$name") { param ->
                val session = runtime.sessions[param.thisObject] ?: return@after
                runtime.boundary.core(session, IslandFeature.TOUCH, "window region") {
                    val original = param.result as? Region ?: return@core
                    var region: Region? = null
                    fun union(): Region = region ?: Region(original).also { region = it }
                    if (name == "getSmallBigIslandRegion" && runtime.coordinates.needsRevealTarget(session)) {
                        (access.call(session.owner, "getDefaultIslandTouchRegion") as? Region)?.let {
                            union().op(it, Region.Op.UNION)
                        }
                    }
                    runtime.coordinates.smallRegionViews(session).forEach { small ->
                        val x = runtime.coordinates.smallX(session, small) ?: return@forEach
                        val top = host.number(small, "getIslandViewMarginTop")
                        union().op(
                            Rect(
                                x, top,
                                x + runtime.sideWidth(session, small),
                                top + host.number(small, "getIslandViewHeight"),
                            ),
                            Region.Op.UNION,
                        )
                    }
                    region?.let { param.result = it }
                }
            }
        }

        listOf("hasIsland", "getBigIsLandAndSmallIsLandList").forEach { name ->
            registrar.after(access.method(access.coordinator, name), "three_islands_lookup_$name") { param ->
                val session = runtime.sessions[param.thisObject] ?: return@after
                runtime.boundary.core(session, IslandFeature.TOUCH, "include third task") {
                    val matching = runtime.coordinates.extrasForLookup(
                        session, name, param.args.firstOrNull() as? String,
                    )
                    val list = param.result as? List<*> ?: return@core
                    if (matching.any { it !in list }) param.result = (list + matching).distinct()
                }
            }
        }

        registrar.after(access.method(access.coordinator, "isBigOrSmallIsland"),
            "three_islands_is_big_or_small") { param ->
            val session = runtime.sessions[param.thisObject] ?: return@after
            if (runtime.coordinates.containsExtra(session, param.args.firstOrNull() ?: return@after)) {
                param.result = true
            }
        }
    }
}
