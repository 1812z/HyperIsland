// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy

/** Explicit settings/rotation relayout uses setTo; ordinary events and gestures keep to(). */
internal class IslandTemplatePublication {
    private val depth = ThreadLocal<Int>()
    val active: Boolean get() = (depth.get() ?: 0) > 0
    fun <T> run(block: () -> T): T {
        val previous = depth.get()
        depth.set((previous ?: 0) + 1)
        try { return block() } finally {
            if (previous == null) depth.remove() else depth.set(previous)
        }
    }
}
