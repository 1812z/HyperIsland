// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.SchedulingTransaction
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.SummaryIslandScheduler

/** Session capability; contains no host assembly or coordinator implementation. */
internal interface SettlementActions {
    fun commitSwipe(session: IslandSession, before: List<Any>, change: SummaryIslandScheduler.Change): Unit
    fun selectSummaries(session: IslandSession): List<Any>
    fun claimSmall(session: IslandSession, target: Any): Unit
    fun returnToQueue(session: IslandSession): Unit
    fun settle(tx: SchedulingTransaction): Unit
    /** Revoke module projections without publishing or changing native handler state. */
    fun clearLayout(session: IslandSession): Unit
    /** Repair native ownership before publishing; does not flush the host state list itself. */
    fun reconcileNative(session: IslandSession, refresh: Boolean = false): Boolean
    fun restore(session: IslandSession): Unit
    fun swipeCapacity(session: IslandSession, visible: List<Any>): Int
}
