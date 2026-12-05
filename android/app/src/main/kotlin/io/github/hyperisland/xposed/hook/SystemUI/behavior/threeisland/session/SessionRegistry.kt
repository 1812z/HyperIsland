// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.host.IslandHostPorts
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession
import java.util.Collections
import java.util.WeakHashMap

/** Weak owner table shared by every binder; content ownership is resolved through the host. */
internal class SessionRegistry {
    private val sessions = Collections.synchronizedMap(WeakHashMap<Any, IslandSession>())

    operator fun get(owner: Any?): IslandSession? = owner?.let { sessions[it] }

    fun getOrCreate(owner: Any): IslandSession? = synchronized(sessions) {
        sessions[owner] ?: if (sessions.size < MAX_SESSIONS) {
            IslandSession(owner).also { sessions[owner] = it }
        } else null
    }

    fun forContent(host: IslandHostPorts, content: Any): IslandSession? {
        if (!host.isContent(content)) return null
        return host.ownerOf(content)?.let { sessions[it] }
    }

    fun snapshot(): List<IslandSession> = synchronized(sessions) { sessions.values.toList() }

    fun remove(owner: Any) {
        sessions.remove(owner)
    }

    fun clear() = sessions.clear()

    private companion object { const val MAX_SESSIONS = 8 }
}
