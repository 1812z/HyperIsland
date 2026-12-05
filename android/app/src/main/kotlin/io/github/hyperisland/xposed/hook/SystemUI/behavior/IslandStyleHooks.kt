package io.github.hyperisland.xposed.hook.SystemUI.behavior

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.inspector.WindowInspector
import io.github.hyperisland.utils.IslandBehaviorConfig
import io.github.hyperisland.xposed.ConfigManager

/** Serializes the handoff between styles on the same thread as the native island state machine. */
internal object IslandStyleHooks {
    const val WINDOW_CLASS = "miui.systemui.dynamicisland.window.DynamicIslandWindowView"
    private const val ANIMATION_WAIT_MS = 900L
    private const val RETRY_MS = 32L
    private val main = Handler(Looper.getMainLooper())
    private val reconcile = Runnable { applyStyle() }
    private var applied = IslandBehaviorConfig.DEFAULT
    private var waitingFor: String? = null
    private var waitUntil = 0L

    fun onConfigChanged() {
        main.removeCallbacks(reconcile)
        main.post(reconcile)
    }

    fun windows(): List<View> = runCatching { WindowInspector.getGlobalWindowViews() }
        .getOrDefault(emptyList()).filter { it.javaClass.name == WINDOW_CLASS }

    private fun applyStyle() {
        val next = IslandBehaviorConfig.style(ConfigManager.getString(
            IslandBehaviorConfig.STYLE_KEY, IslandBehaviorConfig.DEFAULT,
        ))
        if (applied != next && (applied == IslandBehaviorConfig.SINGLE || next == IslandBehaviorConfig.SINGLE)) {
            val now = SystemClock.uptimeMillis()
            if (waitingFor != next) {
                waitingFor = next
                waitUntil = now + ANIMATION_WAIT_MS
            }
            if (now < waitUntil && SingleIslandDispatchHook.hasWindowAnimation()) {
                main.postDelayed(reconcile, RETRY_MS)
                return
            }
        }
        waitingFor = null
        if (next != IslandBehaviorConfig.SINGLE) SingleIslandDispatchHook.setEnabled(false)
        if (next != IslandBehaviorConfig.THREE) ThreeIslandStyleHook.setEnabled(false)
        applied = next
        if (next == IslandBehaviorConfig.SINGLE) SingleIslandDispatchHook.setEnabled(true)
        if (next == IslandBehaviorConfig.THREE) ThreeIslandStyleHook.setEnabled(true)
    }
}
