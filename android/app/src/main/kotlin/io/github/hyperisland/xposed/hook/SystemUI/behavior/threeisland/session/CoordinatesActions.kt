// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.FullIslandFrame

/** Session capability; contains no host assembly or coordinator implementation. */
internal interface CoordinatesActions {
    fun nativeCoordinateX(session: IslandSession, view: Any): Float?
    fun nativeSmallTargetX(session: IslandSession): Int?
    fun smallX(session: IslandSession, view: Any): Int?
    fun returningFrame(session: IslandSession, view: Any, x: Int): FullIslandFrame?
    fun smallRegionViews(session: IslandSession): List<Any>
    fun needsRevealTarget(session: IslandSession): Boolean
    fun extrasForLookup(session: IslandSession, operation: String, packageName: String?): List<Any>
    fun containsExtra(session: IslandSession, view: Any): Boolean
    fun publishedSmallWidth(session: IslandSession, view: Any): Int?
}
