// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandResultGeometry

/** Session capability; contains no host assembly or coordinator implementation. */
internal interface MeasurementActions {
    fun afterMeasure(view: Any, input: Any, result: Any, helper: Any): IslandResultGeometry?
}
