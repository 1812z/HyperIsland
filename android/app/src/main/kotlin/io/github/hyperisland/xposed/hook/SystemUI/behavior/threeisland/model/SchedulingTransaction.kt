// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.FullIslandFrame
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.ThreeIslandLayout

/** One host `handleEvent` call. Snapshots are taken before the host mutates any handler. */
internal class SchedulingTransaction(
    val session: IslandSession,
    val visible: List<Any>,
    val expandedKey: String?,
    val eventView: Any? = null,
) {
    var oldStates = emptyMap<Any, Any?>()
    val oldLayout: ThreeIslandLayout? = session.scene.layout
    val oldFullFrames: Map<Any, FullIslandFrame> = session.scene.fullFrames.toMap()
    var settled = false
    var forcePublication = false
}
