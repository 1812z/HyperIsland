// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandSlot
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandFeature
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.SchedulingTransaction
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template.IslandRelayoutDriver
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.DebugLog

/** Pre-draw relayout: settle once with the new view tree, then publish on the host's path. */
internal class RelayoutCoordinator(private val runtime: IslandSessionState) : RelayoutActions {
    private val host get() = runtime.host

    override fun prepare(session: IslandSession) {
        if (!runtime.schedulingEnabled(session)) {
            runtime.settlement.restore(session)
            return
        }
        runtime.settlement.reconcileNative(session, refresh = true)
        val tx = SchedulingTransaction(
            session,
            runtime.summaries(session),
            host.current(session.owner, IslandSlot.EXPANDED)?.let(runtime::key),
        )
        tx.oldStates = session.slot.extras.associateWith { host.state(it) }
        tx.forcePublication = true
        runtime.context.withTransaction(tx) {
            session.interaction.gesture.begin(null)
            runtime.settlement.returnToQueue(session)
            runtime.relayoutPublication.run {
                runtime.settlement.settle(tx)
                host.handler(session.owner, IslandSlot.HIDDEN)?.let(host::stop)
            }
        }
    }

    override fun publish(session: IslandSession) {
        if (!runtime.schedulingEnabled(session)) return
        // Geometry measurement cannot restore root alpha/clip/translation after a configuration
        // change. Publish once, after the new layout, in both native and module-owned modes.
        val visible = (runtime.summaries(session) + listOfNotNull(
            host.current(session.owner, IslandSlot.EXPANDED), host.current(session.owner, IslandSlot.SHOW_ONCE),
        )).distinct().filter { runtime.key(it) != null }
        val windowState = visible.firstOrNull()?.let(host::windowState)
        if (windowState == null) {
            host.updateTouchRegion(session.owner)
            return
        }
        val previous = host.configChange(windowState)
        val handler = host.handler(session.owner, IslandSlot.HIDDEN) ?: return
        try {
            host.setConfigChange(windowState, true)
            runtime.relayoutPublication.run {
                visible.forEach { view ->
                    host.addState(handler, view, null)
                    host.setLastState(view, host.state(view))
                }
                // One native batch drives controller state, templates, alpha and clipping.
                // Do not publish a second direct ViewModel callback for those same views.
                host.stop(handler)
            }
        } finally {
            host.setConfigChange(windowState, previous)
        }
        host.updateTouchRegion(session.owner)
        DebugLog.i(TAG, "frame relayout published summaries=${visible.size}")
    }

    override fun request(session: IslandSession) {
        if (runtime.retiring() || !runtime.schedulingEnabled(session) && session.slot.extras.isEmpty()) return
        val window = host.windowOf(session.owner) as? View ?: return
        if (session.template.relayout?.window !== window) {
            session.template.relayout?.retire()
            session.template.relayout = IslandRelayoutDriver(
                window,
                ready = {
                    !runtime.retiring() && session.lifecycle.suspended == 0 &&
                        runtime.context.transaction == null && !host.inConfigRebuild(session.owner)
                },
                prepare = { prepare(session) },
                publish = { publish(session) },
                failure = { error ->
                    session.health.fail(IslandFeature.TEMPLATE)
                    DebugLog.e(TAG, "frame relayout failed; restore native geometry", error)
                    runCatching { runtime.settlement.restore(session) }
                        .onFailure { DebugLog.e(TAG, "frame restoration failed", it) }
                },
            )
        }
        session.template.relayout?.request()
    }

    private companion object { const val TAG = "ThreeIslands" }
}
