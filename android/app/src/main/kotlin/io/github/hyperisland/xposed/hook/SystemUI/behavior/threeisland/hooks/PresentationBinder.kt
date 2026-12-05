// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandFeature
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session.TemplateAnimation
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog
import io.github.libxposed.api.XposedInterface

/** Render-only state projection, template alignment and gesture-animator routing. */
internal object PresentationBinder {
    fun install(context: IslandHookContext) {
        val runtime = context.runtime
        val host = context.host
        val access = context.access
        val registrar = context.registrar
        val material = ThreeIslandMaterialBinder(context)

        registrar.after(access.method(access.coordinator, "setShadow"),
            "three_islands_borrowed_shadow") { param ->
            val session = runtime.sessions[param.thisObject] ?: return@after
            runtime.boundary.core(session, IslandFeature.PRESENTATION, "clear borrowed summary shadows") {
                runtime.presentation.clearBorrowedShadows(session)
            }
        }

        registrar.runtime(
            access.method(access.content, "doBigIslandAnim"),
            "three_islands_template_publication",
            XposedInterface.Hooker { chain ->
                val view = chain.args[8] ?: return@Hooker chain.proceed()
                val decision = try {
                    runtime.presentation.bigIslandAnimation(view, chain.args.toTypedArray())
                } catch (error: Throwable) {
                    DebugLog.e("ThreeIslands", "align native template animation", error)
                    TemplateAnimation.Passthrough
                }
                when (decision) {
                    TemplateAnimation.Suppress -> null
                    TemplateAnimation.Passthrough -> chain.proceed()
                    is TemplateAnimation.Redirect ->
                        if (runtime.relayoutPublication.active) {
                            runtime.templatePublication.run { chain.proceed(decision.args) }
                        } else {
                            chain.proceed(decision.args)
                        }
                }
            },
        )

        registrar.after(
            access.method(access.content, "getFixedCutoutWidth"),
            "three_islands_fixed_cutout",
        ) { param ->
            val real = host.realContent(param.thisObject) ?: return@after
            val session = runtime.sessionForView(real)
            runtime.presentation.fixedCutoutWidth(session, real)?.let { param.result = it }
        }

        listOf("onPressSmallIsland", "resetPressSmallIsland").forEach { name ->
            registrar.before(
                access.method(access.gestureAnimator, name),
                "three_islands_press_$name",
            ) { param ->
                val view = host.animationView(param.thisObject) ?: return@before
                val session = runtime.sessionForView(view) ?: return@before
                runtime.boundary.core(session, IslandFeature.PRESENTATION, "press full native template") {
                    val target = runtime.presentation.pressTarget(session, view, name) ?: return@core
                    if (target == "onPressBigIsland") {
                        host.pressBigIsland(param.thisObject, view)
                    } else {
                        host.resetPressBigIsland(param.thisObject, view)
                    }
                    param.result = null
                }
            }
        }

        listOf("getState", "getLastState").forEach { name ->
            registrar.after(
                access.method(access.content, name),
                "three_islands_render_state_$name",
            ) { param ->
                if (runtime.renderingState.get() !== param.thisObject) return@after
                val session = runtime.sessionForView(param.thisObject) ?: return@after
                runtime.boundary.core(session, IslandFeature.PRESENTATION, "native large media state") {
                    runtime.presentation.projectedRenderState(session, param.thisObject, param.result)
                        ?.let { param.result = it }
                }
            }
        }

        registrar.runtime(
            access.method(access.anim, "onStateChange"),
            "three_islands_render_context",
            XposedInterface.Hooker { chain ->
                val view = chain.args.firstOrNull() ?: return@Hooker chain.proceed()
                runtime.context.withAnimating(view) {
                    val session = runtime.sessionForView(view)
                    session?.let { runtime.presentation.beforeStateChange(it, view) }
                    val result = chain.proceed()
                    session?.let { runtime.presentation.afterStateChange(it, view) }
                    if (session != null) material.refresh(view)
                    result
                }
            },
        )

        // A hidden or deleted full template keeps its lease until this view's exit transition ends.
        registrar.after(access.delegateLifecycle, "three_islands_template_departure") { param ->
            runCatching {
                val view = access.delegateView.get(param.thisObject) ?: return@runCatching
                val session = runtime.sessionForView(view) ?: return@runCatching
                val type = (param.args[2] as? Enum<*>)?.name ?: return@runCatching
                if (type == "ANIM_FINISH" || type == "ANIM_CANCEL") material.refresh(view)
                if (session.presentation.departures.isEmpty()) return@runCatching
                val tag = param.args[1] as? String ?: return@runCatching
                runtime.templates.animationEvent(session, view, tag, type)
            }.onFailure { DebugLog.e("ThreeIslands", "track full template departure", it) }
        }

        // A full or side-media template releases its camera-facing padding, but the host still
        // subtracts it from the holder's text budget; without it the timer text overflows by that
        // padding and the holder scales the digits down by a fixed factor.
        access.templateSideWidths.forEach { (leftSide, writer) ->
            registrar.before(writer, "three_islands_template_side_width_${if (leftSide) "left" else "right"}") { param ->
                runCatching {
                    val width = param.args[1] as? Int ?: return@runCatching
                    val padding = runtime.templates.releasedPadding(param.thisObject ?: return@runCatching, leftSide)
                    if (padding > 0) param.args[1] = width + padding
                }.onFailure { DebugLog.e("ThreeIslands", "restore released template padding budget", it) }
            }
        }

        registrar.before(access.method(access.resolver, "resolve"), "three_islands_transition_resolve") { param ->
            val view = runtime.context.animatingView ?: return@before
            val session = runtime.sessionForView(view) ?: return@before
            runtime.boundary.core(session, IslandFeature.PRESENTATION, "resolve full native template") {
                val (before, after) = runtime.presentation.resolveState(
                    session, view, param.args[0], param.args[1],
                )
                param.args[0] = before
                param.args[1] = after
            }
        }
        listOf("getCurrentBigIslandX", "getCurrentBigIslandWidth").forEach { name ->
            registrar.after(access.method(access.content, name), "three_islands_geometry_$name") { param ->
                val session = runtime.sessionForView(param.thisObject) ?: return@after
                runtime.boundary.core(session, IslandFeature.PRESENTATION, "full template geometry") {
                    runtime.presentation.currentBigIslandGeometry(session, param.thisObject, name)
                        ?.let { param.result = it }
                }
            }
        }


    }
}
