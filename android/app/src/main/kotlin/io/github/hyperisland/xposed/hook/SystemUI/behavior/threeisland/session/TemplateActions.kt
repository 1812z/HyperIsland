// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.TemplateWidthRequest

/** Session capability; contains no host assembly or coordinator implementation. */
internal interface TemplateActions {
    fun acquire(session: IslandSession, request: TemplateWidthRequest): Unit
    fun releaseFullPosition(session: IslandSession, view: Any): Unit
    fun departFullPosition(session: IslandSession, view: Any): Unit
    fun animationEvent(session: IslandSession, view: Any, tag: String, type: String): Unit
    fun templateBound(view: Any, binding: Any = view): Unit
    /** Width to add back to a side budget whose camera-facing padding a lease removed. */
    fun releasedPadding(factory: Any, leftSide: Boolean): Int
}
