// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.TouchInput
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession

/** Session capability; contains no host assembly or coordinator implementation. */
internal interface GestureActions {
    fun routeWindowTouch(session: IslandSession, touch: TouchInput): Unit
    fun claimNativeClick(session: IslandSession, view: Any): Unit
    fun performClick(session: IslandSession): Boolean
    fun shouldBlockCollapse(session: IslandSession, reason: String): Boolean
    fun shouldCaptureSwipe(session: IslandSession): Boolean
    fun handleAppEvent(session: IslandSession, visible: List<Any>, event: Any): Boolean
    fun handleSwipe(session: IslandSession, x: Float, y: Float): Boolean
    fun resetSwipe(session: IslandSession): Boolean
}
