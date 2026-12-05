// SPDX-License-Identifier: GPL-3.0-only
// Adapted from HyperTweak (TakeKazeX and contributors) for HyperIsland, 2026-12-05.
package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.session

import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.SchedulingTransaction
import io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland.model.IslandSession

/**
 * The single ThreadLocal container for host callback context. Every scope restores the previous
 * value so a nested native callback cannot inherit a stale owner or transaction.
 */
internal class CallbackContext {
    private class Frame {
        var transaction: SchedulingTransaction? = null
        var nativeSession: IslandSession? = null
        var measuringView: Any? = null
        var animatingView: Any? = null
        var renderingView: Any? = null

        fun clear() {
            transaction = null
            nativeSession = null
            measuringView = null
            animatingView = null
            renderingView = null
        }
    }

    private val local = ThreadLocal<Frame?>()

    val transaction: SchedulingTransaction? get() = local.get()?.transaction
    val nativeSession: IslandSession? get() = local.get()?.nativeSession
    val measuringView: Any? get() = local.get()?.measuringView
    val animatingView: Any? get() = local.get()?.animatingView
    val renderingView: Any? get() = local.get()?.renderingView

    fun setTransaction(transaction: SchedulingTransaction?) {
        val frame = frame()
        frame.transaction = transaction
        if (frame.isEmpty()) local.remove()
    }

    fun <T> withTransaction(transaction: SchedulingTransaction?, block: () -> T): T =
        scoped(block) { it.transaction = transaction }

    fun <T> withNativeSession(session: IslandSession, block: () -> T): T =
        scoped(block) { it.nativeSession = session }

    fun <T> withMeasuring(view: Any?, block: () -> T): T =
        scoped(block) { it.measuringView = view }

    fun <T> withAnimating(view: Any?, block: () -> T): T =
        scoped(block) { it.animatingView = view }

    fun <T> withRendering(view: Any?, block: () -> T): T =
        scoped(block) { it.renderingView = view }

    fun clearIfIdle() {
        local.get()?.let { if (it.isEmpty()) local.remove() }
    }

    private fun frame(): Frame = local.get() ?: Frame().also { local.set(it) }

    private inline fun <T> scoped(block: () -> T, change: (Frame) -> Unit): T {
        val frame = frame()
        val previous = Snapshot(frame)
        change(frame)
        try {
            return block()
        } finally {
            previous.restore(frame)
            if (frame.isEmpty()) local.remove()
        }
    }

    private class Snapshot(frame: Frame) {
        private val transaction = frame.transaction
        private val nativeSession = frame.nativeSession
        private val measuring = frame.measuringView
        private val animating = frame.animatingView
        private val rendering = frame.renderingView

        fun restore(frame: Frame) {
            frame.transaction = transaction
            frame.nativeSession = nativeSession
            frame.measuringView = measuring
            frame.animatingView = animating
            frame.renderingView = rendering
        }
    }

    private fun Frame.isEmpty(): Boolean =
        transaction == null && nativeSession == null && measuringView == null && animatingView == null && renderingView == null
}
