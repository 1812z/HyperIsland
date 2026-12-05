// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy

/** The host's global manual flag must not exempt a replacement task from its collapse timer. */
internal object IslandExpansionOwnership {
    fun clearInheritedUserExpansion(userExpanded: Boolean, previous: String?, current: String?): Boolean =
        userExpanded && previous != current
}
