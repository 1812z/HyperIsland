// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.FullIslandFrame

/** Dynamic carousel capacity, independent of Android views and preference reads. */
internal object SummarySwipePolicy {
    /**
     * Three seats are always available without More. With More, one extra queued summary is
     * admitted only when the next natural width still fits the measured row.
     */
    fun capacity(
        moreEnabled: Boolean,
        hasNext: Boolean,
        nextWidth: Int?,
        frames: Collection<FullIslandFrame>,
        rowGap: Int,
        rowAvailable: Int,
        visibleCount: Int,
    ): Int {
        if (!moreEnabled || frames.isEmpty()) return 3
        if (!hasNext) return visibleCount.coerceAtLeast(2)
        val used = frames.sumOf { it.width.toLong() } + rowGap.toLong() * frames.size
        return if (nextWidth != null && nextWidth > 0 && used + nextWidth <= rowAvailable) {
            visibleCount + 1
        } else {
            visibleCount.coerceAtLeast(2)
        }
    }
}
