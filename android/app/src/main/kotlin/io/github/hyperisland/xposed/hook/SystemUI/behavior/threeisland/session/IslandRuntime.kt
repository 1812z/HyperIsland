// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.IslandSettings
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandHostPorts
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeMediaRenderContract
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeMusicSpectrum

/** Per-generation composition root. Lazy capabilities preserve the existing initialization order. */
internal class IslandRuntime(
    host: IslandHostPorts,
    preferences: IslandSettings,
    retiring: () -> Boolean,
    musicSpectrum: NativeMusicSpectrum?,
    mediaRender: NativeMediaRenderContract?,
) : IslandSessionState(host, preferences, retiring, musicSpectrum, mediaRender) {
    override val compact by lazy { CompactCoordinator(this) }
    override val spectrum by lazy { SpectrumCoordinator(this) }
    override val templates by lazy { TemplateCoordinator(this) }
    override val relayout by lazy { RelayoutCoordinator(this) }
    override val settlement by lazy { SettlementCoordinator(this) }
    override val measurement by lazy { MeasurementCoordinator(this) }
    override val gestures by lazy { GestureCoordinator(this) }
    override val coordinates by lazy { CoordinatesCoordinator(this) }
    override val presentation by lazy { PresentationCoordinator(this) }

    init {
        boundary.restorer = { settlement.restore(it) }
    }
}
