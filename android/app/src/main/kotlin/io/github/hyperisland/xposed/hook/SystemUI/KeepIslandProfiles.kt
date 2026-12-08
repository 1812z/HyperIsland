package io.github.hyperisland.xposed.hook

import android.app.KeyguardManager
import android.os.BatteryManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import io.github.hyperisland.xposed.ConfigManager

internal class KeepIslandProfiles(
    private val mainHandler: Handler,
    private val enabledKey: String,
    private val prefix: String,
    private val onSceneChanged: (Context) -> Unit,
    private val onBatteryChanged: (Context) -> Unit,
) {
    private var sceneStateReceiverRegistered = false

    @Volatile
    private var powerConnected = false

    @Volatile
    private var keyguardLocked = false

    private fun activeProfileScene(): KeepIslandProfileScene = when {
        keyguardLocked && !ConfigManager.getBoolean(PREF_KEY_LOCKED_FOLLOW_DEFAULT, true) ->
            KeepIslandProfileScene.LOCKED
        powerConnected && !ConfigManager.getBoolean(PREF_KEY_CHARGING_FOLLOW_DEFAULT, true) ->
            KeepIslandProfileScene.CHARGING
        else -> KeepIslandProfileScene.DEFAULT
    }

    fun profileKey(baseKey: String): String {
        val scene = activeProfileScene()
        if (scene == KeepIslandProfileScene.DEFAULT) return baseKey
        val suffix = if (baseKey == enabledKey) "enabled" else baseKey.removePrefix(prefix)
        return prefix + scene.keyPrefix + suffix
    }

    fun register(context: Context) {
        if (sceneStateReceiverRegistered) return
        sceneStateReceiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val oldScene = activeProfileScene()
                when (intent?.action) {
                    Intent.ACTION_POWER_CONNECTED -> powerConnected = true
                    Intent.ACTION_POWER_DISCONNECTED -> powerConnected = false
                    Intent.ACTION_BATTERY_CHANGED -> {
                        powerConnected = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                    }
                    Intent.ACTION_SCREEN_OFF -> keyguardLocked = true
                    Intent.ACTION_USER_PRESENT -> keyguardLocked = false
                    Intent.ACTION_SCREEN_ON -> keyguardLocked = isKeyguardLocked(context)
                    else -> return
                }
                mainHandler.post {
                    if (oldScene != activeProfileScene()) {
                        onSceneChanged(context)
                    }
                    if (intent.action == Intent.ACTION_BATTERY_CHANGED) onBatteryChanged(context)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val stickyIntent = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        powerConnected = stickyIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        keyguardLocked = isKeyguardLocked(context)
    }

    private fun isKeyguardLocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private enum class KeepIslandProfileScene(val keyPrefix: String) {
        DEFAULT(""),
        CHARGING("charging_"),
        LOCKED("locked_"),
    }

    private companion object {
        private const val PREF_KEY_CHARGING_FOLLOW_DEFAULT =
            "pref_keep_island_charging_follow_default"
        private const val PREF_KEY_LOCKED_FOLLOW_DEFAULT =
            "pref_keep_island_locked_follow_default"
    }
}
