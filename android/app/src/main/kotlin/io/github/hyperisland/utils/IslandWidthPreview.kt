package io.github.hyperisland.utils

import android.content.Context
import android.content.Intent
import android.os.SystemClock

internal enum class IslandWidthTarget {
    KEEP, PET,
}

internal object IslandWidthPreview {
    const val ACTION = "io.github.hyperisland.action.PREVIEW_ISLAND_WIDTH"
    const val TARGET = "target"
    const val WIDTH_DP = "width_dp"
    const val TIMESTAMP = "timestamp"
    const val CLEAR = 0
    const val UPDATE_INTERVAL_MS = 80L
    const val TIMEOUT_MS = 5_000L

    fun send(context: Context, target: IslandWidthTarget, widthDp: Int) {
        context.sendBroadcast(
            Intent(ACTION).setPackage("com.android.systemui")
                .putExtra(TARGET, target.name)
                .putExtra(WIDTH_DP, widthDp)
                .putExtra(TIMESTAMP, SystemClock.elapsedRealtimeNanos()),
        )
    }
}
