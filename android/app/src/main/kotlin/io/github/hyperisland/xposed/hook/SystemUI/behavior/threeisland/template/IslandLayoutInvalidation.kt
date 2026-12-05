// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template

import android.view.View

/** Native premeasurement dirties children without invalidating cached ancestor measurements. */
internal object IslandLayoutInvalidation {
    fun request(view: View) {
        var current = view
        while (true) {
            current.forceLayout()
            val parent = current.parent as? View ?: break
            current = parent
        }
        // Every intermediate container is dirty before asking ViewRootImpl for a traversal.
        current.requestLayout()
        current.invalidate()
    }
}
