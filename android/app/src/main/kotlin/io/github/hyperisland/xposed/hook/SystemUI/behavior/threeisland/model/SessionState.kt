// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandGestureScope
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandSlotLeases
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.IslandTemplateRebinds
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.FullIslandFrame
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.IslandContentSize
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.layout.ThreeIslandLayout
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy.spectrum.SmallIslandSpectrum
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.spectrum.IslandLyricGuard
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template.IslandRelayoutDriver
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.template.IslandTemplateWidthLease
import java.util.WeakHashMap

/** Hidden-queue lease for the extra small islands this module schedules. */
internal class SlotLeaseState {
    val slot = IslandSlotLeases<Any>()
    var extras: List<Any>
        get() = slot.tasks
        set(value) {
            slot.stage(value)
        }
    val extra: Any? get() = extras.firstOrNull()
}

/** Scheduling diagnostics and capacity transition bookkeeping. */
internal class SchedulerState {
    var loggedKey: String? = null
    var moreCapacity = false
    var admissionLog: String? = null
}

/** Everything produced by a measurement pass and read by presentation/coordinates. */
internal class SceneState {
    var layout: ThreeIslandLayout? = null
    var layoutIntent = false
    var displayOrder = emptyList<String>()
    var rowAvailable = 0
    var rowGap = 0
    var portraitContent: IslandContentSize? = null
    var musicSmall: Any? = null
    val contentSizes = WeakHashMap<Any, IslandContentSize>()
    val fullFrames = LinkedHashMap<Any, FullIslandFrame>()
}

/** Gesture ownership and the positions captured before a task returns to the queue. */
internal class InteractionState {
    val gesture = IslandGestureScope()
    var swipePreview: Any? = null
    var summaryTracking: Boolean? = null
    val departingPositions = WeakHashMap<Any, Int>()
}

/** The native states this module may project from SmallIsland to BigIsland. */
internal class PresentationState {
    var expanded: Any? = null
    var big: Any? = null
    val fullPresentation = WeakHashMap<Any, Boolean>()
    val fullOrigins = WeakHashMap<Any, Int>()
    /** Full templates leaving the row keep their lease until their own exit animation ends. */
    val departures = WeakHashMap<Any, TemplateDeparture>()
}

/** One deferred full-template release; [tag] pairs the exit transition's start and end. */
internal class TemplateDeparture {
    var tag: String? = null
}

/** Template leases, configuration bindings and the relayout driver are per owner. */
internal class TemplateState {
    var relayout: IslandRelayoutDriver? = null
    val templateWidths = IslandTemplateWidthLease()
    val configurationBindings = IslandTemplateRebinds()
}

internal class SessionLifecycle {
    var suspended = 0
    var reconciling = false
}

/** Core failure disables the session; soft failure only degrades one feature. */
internal class SessionHealth {
    val failedFeatures = linkedSetOf<IslandFeature>()
    var coreFailed = false
    val failed: Boolean get() = coreFailed

    fun fail(feature: IslandFeature) {
        failedFeatures += feature
        if (!feature.soft) coreFailed = true
    }

    fun degrade(feature: IslandFeature) {
        failedFeatures += feature
    }

    fun isDegraded(feature: IslandFeature): Boolean = feature in failedFeatures

    /** A settings change is a fresh start: retry features that failed under the old policy. */
    fun reset(): Boolean {
        if (failedFeatures.isEmpty() && !coreFailed) return false
        failedFeatures.clear()
        coreFailed = false
        return true
    }
}

/** Spectrum-only state; never promotes a media failure to a session failure. */
internal class SpectrumState {
    @Volatile var returnGeometry: SmallIslandSpectrum.ReturnGeometry? = null
    @Volatile var returnTarget: MediaReturnTarget? = null
    @Volatile var returnContents: Map<String, IslandContentSize> = emptyMap()
    var lastLog: String? = null
    var lyricGuard: IslandLyricGuard? = null
    var lyricOwner: Any? = null
}
