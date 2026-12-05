// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.HostRect
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandScene
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MediaReturnTarget
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasurementOutcome
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.FullIslandFrame

/** Session capability; contains no host assembly or coordinator implementation. */
internal interface SpectrumActions {
    fun afterMeasure(
        session: IslandSession,
        outcome: MeasurementOutcome,
        scene: IslandScene,
        big: Any?,
    ): MeasurementOutcome
    fun returningFrame(session: IslandSession, view: Any, x: Int): FullIslandFrame?
    fun planReturn(session: IslandSession, view: Any, main: Any): MediaReturnTarget?
    fun rewriteReturnRect(session: IslandSession, view: Any, rect: HostRect): HostRect?
    fun nativeReturnTarget(session: IslandSession, view: Any): MediaReturnTarget?
    fun renderingReturnTarget(session: IslandSession, view: Any): MediaReturnTarget?
    fun renderingReturnFrame(session: IslandSession, view: Any): FullIslandFrame?
    fun hasReturnTarget(session: IslandSession, view: Any): Boolean
    fun cancelReturn(session: IslandSession, view: Any): Unit
    fun completeReturn(session: IslandSession, view: Any, completed: MediaReturnTarget?): Unit
    fun syncLyricGuard(session: IslandSession, candidate: Any? = null): Unit
    fun releaseLyricGuard(session: IslandSession, view: Any? = null): Unit
}
