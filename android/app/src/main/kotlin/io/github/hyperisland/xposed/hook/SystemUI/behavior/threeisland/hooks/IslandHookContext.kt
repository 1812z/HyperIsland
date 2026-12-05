// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.hooks

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeIslandAccess
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.NativeIslandHost
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session.IslandSessionState

internal class IslandHookContext(
    val access: NativeIslandAccess,
    val host: NativeIslandHost,
    val runtime: IslandSessionState,
    val registrar: IslandHookRegistrar,
    val refreshSettings: () -> Unit,
)
