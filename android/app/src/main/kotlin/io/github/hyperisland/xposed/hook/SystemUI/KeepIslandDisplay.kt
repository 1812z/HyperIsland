package io.github.hyperisland.xposed.hook

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.PowerManager
import android.view.Display
import android.view.Surface

internal fun defaultDisplayState(context: Context): Int? = runCatching {
    context.getSystemService(DisplayManager::class.java)
        ?.getDisplay(Display.DEFAULT_DISPLAY)
        ?.state
}.getOrNull()

internal fun isDozeDisplayState(context: Context, state: Int?): Boolean {
    if (state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND) return true
    if (state != null && state != Display.STATE_UNKNOWN) return false
    val powerManager = context.getSystemService(PowerManager::class.java)
    return powerManager?.isInteractive == false
}

internal fun isLandscape(context: Context): Boolean {
    if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
        return true
    }
    val rotation = runCatching {
        context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.rotation
    }.getOrNull()
    return rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
}

internal class KeepIslandDisplay(private val mainHandler: Handler) {
    private var registered = false

    fun register(context: Context, onStateChanged: (Int?) -> Unit) {
        if (registered) return
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return
        registered = true
        displayManager.registerDisplayListener(
            object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit

                override fun onDisplayRemoved(displayId: Int) = Unit


                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    mainHandler.post {
                        onStateChanged(defaultDisplayState(context))
                    }
                }
            },
            mainHandler,
        )
    }
}
