// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandSlot
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandFeature
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandResultGeometry
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasureContext
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasurementOutcome
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasurementRender
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.IslandLayoutPolicy

/** Measurement pipeline: capture the native size, plan pure geometry, lease templates, project. */
internal class MeasurementCoordinator(private val runtime: IslandSessionState) : MeasurementActions {
    private val host get() = runtime.host

    override fun afterMeasure(view: Any, input: Any, result: Any, helper: Any): IslandResultGeometry? {
        val session = runtime.sessionForView(view) ?: return null
        if (!runtime.enabled(session)) return null
        return runtime.boundary.core(session, IslandFeature.MEASUREMENT, "measure three islands") {
            runtime.spectrum.renderingReturnFrame(session, view)?.takeIf { it.full }?.let { frame ->
                return@core IslandResultGeometry(frame.width, frame.content.left, frame.content.right,
                    frame.x, 0, frame.width, frame.content.left, frame.content.right, frame.x)
            }
            val nativeScene = host.sceneOf(session.owner, input, host.orientationOf(session.owner))
            session.scene.contentSizes.remove(view)
            host.measuredContentSize(view, input)?.let {
                session.scene.contentSizes[view] = it.fitted(nativeScene.maxWidth)
            }
            session.spectrum.returnContents = session.scene.contentSizes.entries.mapNotNull { (item, size) ->
                host.key(item)?.let { it to size }
            }.toMap()
            if (!session.scene.layoutIntent || !runtime.enabled(session)) return@core null
            val big = host.current(session.owner, IslandSlot.BIG)
            // A side-media measurement carries cutout=0. It must never publish that
            // value into the main template, including after media is promoted to BIG.
            val mainCutout = big?.let {
                runtime.nativeCutoutRead.run { host.fixedCutoutWidth(it) }
            }
            val scene = nativeScene.let {
                if (big === view && mainCutout != null) it.copy(cutoutWidth = mainCutout) else it
            }
            val flags = runtime.flags(session)
            var outcome = outcomeFromSession(session)
            if (big === view) {
                session.scene.rowAvailable = scene.rowAvailable
                session.scene.rowGap = scene.gap
                val measured = IslandLayoutPolicy.measure(MeasureContext(
                    removePlaceholder = runtime.preferences.removePlaceholder,
                    scene = scene,
                    big = view,
                    primary = host.current(session.owner, IslandSlot.SMALL),
                    stagedExtras = session.slot.extras,
                    contentSizes = session.scene.contentSizes.toMap(),
                    nativeSmallWidth = runtime::budgetSmallWidth,
                    keyOf = host::key,
                    seatLeft = { candidate -> session.seats.left(host.key(candidate)) },
                    displayOrder = session.scene.displayOrder,
                    flags = flags,
                    minBigWidth = host.minimumBigWidth(helper),
                    nativeResult = host.nativeResult(result),
                    nativeMusicRight = runtime.preferences.threeIslands &&
                        host.current(session.owner, IslandSlot.SMALL)?.let(runtime::spectrumTarget) == true,
                ))
                val previousMusic = session.scene.musicSmall
                session.scene.layout = measured.layout
                session.scene.fullFrames.clear()
                session.scene.fullFrames.putAll(measured.fullFrames)
                session.scene.displayOrder = measured.displayOrder
                session.scene.portraitContent = measured.portraitContent
                session.scene.musicSmall = null
                session.slot.extras = measured.stagedExtras
                outcome = runtime.spectrum.afterMeasure(session, measured, scene, view)
                session.scene.musicSmall = outcome.musicSmall
                session.scene.fullFrames.clear()
                session.scene.fullFrames.putAll(outcome.fullFrames)
                if (previousMusic != null && previousMusic !== outcome.musicSmall) {
                    // Drop the old paired template before the native publication that
                    // follows this helper result. The next Small render then owns the cover.
                    runtime.templates.releaseFullPosition(session, previousMusic)
                }
            } else {
                outcome = outcomeFromSession(session)
            }
            IslandLayoutPolicy.requests(outcome, flags.rowMode)
                .forEach { runtime.templates.acquire(session, it) }
            val render = IslandLayoutPolicy.render(
                outcome = outcome,
                view = view,
                big = big,
                isSummary = view in runtime.summaries(session),
                nativeMarginWidth = host.nativeResult(result).marginWidth,
                nativeCutoutWidth = scene.cutoutWidth,
            )
            when (render) {
                MeasurementRender.Skip -> null
                MeasurementRender.Invalidate -> {
                    session.scene.layout = null
                    session.scene.fullFrames.clear()
                    null
                }
                is MeasurementRender.Apply -> render.geometry
            }
        }
    }

    private fun outcomeFromSession(session: IslandSession): MeasurementOutcome = MeasurementOutcome(
        layout = session.scene.layout,
        fullFrames = session.scene.fullFrames.toMap(),
        displayOrder = session.scene.displayOrder,
        stagedExtras = session.slot.extras,
        musicSmall = session.scene.musicSmall,
        portraitContent = session.scene.portraitContent,
        layoutIntent = session.scene.layoutIntent,
        templateRequests = emptyList(),
    )
}
