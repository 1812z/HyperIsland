// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandResultGeometry

/** Camera-seated main template capability; independent of scheduling and handler ownership. */
internal interface CompactActions {
    /**
     * Final helper result for one measured content view. [claimed] is the session layout's
     * geometry, if any; otherwise placeholder removal may rewrite the native result.
     */
    fun afterMeasure(view: Any, input: Any, result: Any, claimed: IslandResultGeometry?): IslandResultGeometry?

    /** Redirected `doBigIslandAnim` arguments when they publish this view's camera-seated geometry. */
    fun translation(view: Any, args: Array<Any?>): Array<Any?>?

    /** A stateless camera template owns its own area pair, independently of row leases. */
    fun holds(view: Any): Boolean

    /** Drop the view's geometry and area lease; the host's next animation returns it to native. */
    fun forget(view: Any): Unit

    /** Apply a switch change to views that are not republished by the frame relayout. */
    fun refresh(): Unit

    /** Restore every touched template before hooks are removed. */
    fun retire(): Unit
}
