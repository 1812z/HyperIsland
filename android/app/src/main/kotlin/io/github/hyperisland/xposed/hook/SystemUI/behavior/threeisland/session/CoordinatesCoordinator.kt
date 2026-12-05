// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandSlot
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.FullIslandFrame

/** Read-only coordinate projections used by native animation and hit-region callbacks. */
internal class CoordinatesCoordinator(private val runtime: IslandSessionState) : CoordinatesActions {
    private val host get() = runtime.host

    override fun nativeCoordinateX(session: IslandSession, view: Any): Float? {
        val x = runtime.smallX(session, view) ?: return null
        val screenWidth = runtime.spectrum.renderingReturnTarget(session, view)?.screenWidth
            ?: session.scene.layout?.screenWidth
            ?: host.screenWidth(session.owner)
            ?: return null
        val width = runtime.sideWidth(session, view).takeIf { it > 0 } ?: return null
        return x + width / 2f - screenWidth / 2f
    }

    override fun nativeSmallTargetX(session: IslandSession): Int? {
        val small = host.current(session.owner, IslandSlot.SMALL)
        return small?.let { runtime.smallX(session, it) }
    }

    override fun smallX(session: IslandSession, view: Any): Int? = runtime.smallX(session, view)

    override fun returningFrame(session: IslandSession, view: Any, x: Int): FullIslandFrame? =
        runtime.spectrum.returningFrame(session, view, x)

    override fun smallRegionViews(session: IslandSession): List<Any> =
        listOfNotNull(host.current(session.owner, IslandSlot.SMALL)) + session.slot.extras

    override fun needsRevealTarget(session: IslandSession): Boolean =
        host.current(session.owner, IslandSlot.BIG) == null &&
            session.scheduler.hasHidden && runtime.summarySwipeEnabled(session)

    override fun extrasForLookup(session: IslandSession, operation: String, packageName: String?): List<Any> =
        session.slot.extras.filter { extra ->
            operation != "hasIsland" || host.packageName(extra) == packageName
        }

    override fun containsExtra(session: IslandSession, view: Any): Boolean = view in session.slot.extras

    /** Side media publishes its paired frame width; all other summaries keep the native width. */
    override fun publishedSmallWidth(session: IslandSession, view: Any): Int? {
        if (!runtime.enabled(session) || runtime.nativeSmallWidthRead.active) return null
        if (runtime.circularSide(session, view)) return runtime.budgetSmallWidth(view)
        runtime.spectrum.renderingReturnFrame(session, view)?.let { return it.width }
        return session.scene.fullFrames[view]?.takeIf {
            session.scene.musicSmall === view && it.full
        }?.width
    }
}
