// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandResultGeometry
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasureContext
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasurementOutcome
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.MeasurementRender
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.TemplateWidthRequest

/**
 * Reproduces the host's branch order without touching Android objects:
 * row admission -> stable order -> full row -> portrait -> compact -> native two-slot.
 */
internal object IslandLayoutPolicy {
    fun measure(context: MeasureContext): MeasurementOutcome {
        val scene = context.scene
        val native = listOfNotNull(context.big, context.primary)
        val more = context.flags.landscapeMore
        val rowMode = context.flags.rowMode

        fun size(item: Any): IslandContentSize? =
            if (item === context.big || context.flags.landscapeFull) context.contentSizes[item]?.let {
                if (context.removePlaceholder) it
                else maxOf(it.left, it.right).let { side -> IslandContentSize(side, side) }
            }
            else context.nativeSmallWidth(item).takeIf { it > 0 }?.let { IslandContentSize(it, 0) }

        val selected = if (rowMode) {
            FullIslandRow.admit(native, context.stagedExtras) { items ->
                val sizes = items.mapNotNull(::size)
                sizes.size == items.size && FullIslandRow.calculate(
                    scene.screenWidth, scene.screenHeight, scene.clockWidth, scene.batteryWidth,
                    sizes, scene.gap, scene.safe.left, scene.safe.right,
                ) != null
            }
        } else {
            native
        }
        var extras = if (more) selected.filter { it !in native } else context.stagedExtras
        val all = (native + extras).distinct()
        val initial = all.sortedBy { item ->
            if (item === context.big) 1 else if (context.seatLeft(item) == true) 0 else 2
        }
        val order = (context.displayOrder + initial.mapNotNull(context.keyOf)).distinct()
        val ordered = all.sortedBy { item ->
            order.indexOf(context.keyOf(item)).let { index -> if (index < 0) Int.MAX_VALUE else index }
        }
        val contents = ordered.mapNotNull(::size)
        val row = if (rowMode && contents.size == ordered.size) {
            FullIslandRow.calculate(
                scene.screenWidth, scene.screenHeight, scene.clockWidth, scene.batteryWidth,
                contents, scene.gap, scene.safe.left, scene.safe.right,
            )
        } else {
            null
        }

        val frames = LinkedHashMap<Any, FullIslandFrame>()
        var displayOrder = context.displayOrder
        var portraitContent: IslandContentSize? = null
        var layout: ThreeIslandLayout? = null
        val sideSources = listOfNotNull(context.primary) + extras
        val leftSmallWidth = sideSources.filter { context.seatLeft(it) == true }
            .maxOfOrNull(context.nativeSmallWidth) ?: 0
        val rightSmallWidth = sideSources.filter { context.seatLeft(it) != true }
            .maxOfOrNull(context.nativeSmallWidth) ?: 0
        // The same camera-seated geometry the compact rewrite publishes; the session needs it
        // only to budget side seats. Any later non-main measurement falls back to that rewrite.
        val portrait = if (context.flags.portraitCompact) {
            context.contentSizes[context.big]?.let { content ->
                PortraitIslandLayout.calculate(
                    scene.screenWidth, scene.screenHeight, scene.clockWidth, scene.batteryWidth,
                    content, scene.cutoutWidth,
                    leftSmallWidth, scene.gap,
                    sideSources.any { context.seatLeft(it) == true },
                    sideSources.any { context.seatLeft(it) != true },
                    scene.safe.left, scene.safe.right, rightSmallWidth = rightSmallWidth,
                )?.also { portraitContent = content }
            }
        } else {
            null
        }

        when {
            portrait != null -> layout = portrait
            row != null -> {
                ordered.zip(row).forEach { (item, frame) ->
                    frames[item] = frame.copy(full = item === context.big || context.flags.landscapeFull)
                }
                displayOrder = ordered.mapNotNull(context.keyOf)
                val centre = frames.getValue(context.big)
                val sides = ordered.filter { it !== context.big }.map { frames.getValue(it) }
                layout = ThreeIslandLayout(
                    centre.x, centre.width,
                    sides.firstOrNull { it.x < centre.x }?.x ?: centre.x,
                    sides.firstOrNull { it.x > centre.x }?.x ?: centre.x,
                    true, scene.screenWidth,
                )
            }
            extras.firstOrNull() != null && context.primary != null -> {
                // Natural main text can exceed the three-seat budget. Use the host's balanced
                // width allocation before giving up the queued seat; otherwise every reveal
                // repeats the same impossible natural-width admission.
                layout = ThreeIslandLayout.calculate(
                    scene.screenWidth, scene.screenHeight, scene.clockWidth, scene.batteryWidth,
                    minOf(context.nativeResult.bigWidth, scene.maxWidth), context.minBigWidth,
                    leftSmallWidth,
                    scene.gap, safeLeft = scene.safe.left, safeRight = scene.safe.right,
                    rightSmallWidth = rightSmallWidth,
                )?.takeIf { !context.flags.portraitCompact || it.bigWidth > scene.cutoutWidth + 1 }
                extras = if (layout != null || !context.flags.portraitCompact) extras.take(1) else emptyList()
            }
            context.primary != null && context.nativeMusicRight -> {
                val x = context.nativeResult.bigXWithSmall
                val width = context.nativeResult.bigWidthWithSmall
                val small = context.nativeSmallWidth(context.primary)
                layout = ThreeIslandLayout(
                    x, width, x - scene.gap - small, x + width + scene.gap,
                    false, scene.screenWidth,
                )
            }
            else -> layout = null
        }

        val outcome = MeasurementOutcome(
            layout = layout,
            fullFrames = frames,
            displayOrder = displayOrder,
            stagedExtras = extras,
            musicSmall = null,
            portraitContent = portraitContent,
            layoutIntent = context.layoutIntent,
            templateRequests = emptyList(),
        )
        return outcome.copy(templateRequests = requests(outcome, context.flags.rowMode))
    }

    /**
     * Lease requests for published full templates, recomputed after a spectrum seat has been
     * attached. Camera-seated main templates are leased by the compact coordinator instead.
     */
    fun requests(outcome: MeasurementOutcome, rowMode: Boolean): List<TemplateWidthRequest> =
        outcome.fullFrames.mapNotNull { (view, frame) ->
            if (!frame.full) null
            else TemplateWidthRequest(view, 0, TemplateSeatPolicy.modeFor(outcome.musicSmall === view, rowMode, frame))
        }

    /** Project the shared outcome onto the host's nine-int result for one measured view. */
    fun render(
        outcome: MeasurementOutcome,
        view: Any,
        big: Any?,
        isSummary: Boolean,
        nativeMarginWidth: Int,
        nativeCutoutWidth: Int,
    ): MeasurementRender {
        val layout = outcome.layout ?: return MeasurementRender.Skip
        if (outcome.stagedExtras.isEmpty() && outcome.portraitContent == null && view !in outcome.fullFrames) {
            return MeasurementRender.Skip
        }
        if (!isSummary) return MeasurementRender.Skip
        val frame = outcome.fullFrames[view]
        if (outcome.portraitContent != null && view !== big && frame?.full != true) {
            return MeasurementRender.Skip
        }
        if (frame != null && !frame.full) return MeasurementRender.Skip
        val cutout = if (frame != null) 0 else nativeCutoutWidth
        val width = frame?.width ?: layout.bigWidth
        val x = frame?.x ?: layout.bigX
        if (width < cutout) return MeasurementRender.Invalidate
        val portraitContent = outcome.portraitContent.takeIf { view === big }
        val left = frame?.content?.left ?: portraitContent?.left ?: ((width - cutout) / 2)
        val right = frame?.content?.right ?: portraitContent?.right ?: (width - cutout - left)
        return MeasurementRender.Apply(IslandResultGeometry(
            width = width,
            left = left,
            right = right,
            x = x,
            margin = if (frame != null) 0 else nativeMarginWidth,
            viewWidth = width,
            viewLeft = left,
            viewRight = right,
            viewX = x,
        ))
    }
}
