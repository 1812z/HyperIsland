// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

internal sealed interface TemplateAnimation {
    /** `calculateBigIslandWidth` is animating native two-slot widths; swallow this call. */
    data object Suppress : TemplateAnimation
    data object Passthrough : TemplateAnimation
    data class Redirect(val args: Array<Any?>, val view: Any) : TemplateAnimation
}
