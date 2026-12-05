// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.policy

import java.util.WeakHashMap

/** Only bindings expected from a configuration rebuild need deferred geometry publication. */
internal class IslandTemplateRebinds {
    private val pending = WeakHashMap<Any, Boolean>()
    fun expect(template: Any) { pending[template] = true }
    fun bound(template: Any): Boolean = pending.remove(template) == true
}
