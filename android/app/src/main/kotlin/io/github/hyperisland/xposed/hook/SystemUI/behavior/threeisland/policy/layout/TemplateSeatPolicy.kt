// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout


/** Whether a native template keeps its physical camera seat between the two content areas. */
internal enum class TemplateSeatMode { NORMAL, CAMERA_RELEASING }

internal object TemplateSeatPolicy {
    /**
     * Landscape full rows and an admitted portrait side-media template have no camera between
     * their areas. Portrait main, expanded/big promotion and compact non-full templates keep it.
     */
    fun modeFor(isSideMusic: Boolean, rowMode: Boolean, frame: FullIslandFrame?): TemplateSeatMode =
        if (isSideMusic || (rowMode && frame?.full == true)) TemplateSeatMode.CAMERA_RELEASING
        else TemplateSeatMode.NORMAL
}
