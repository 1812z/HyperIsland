package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import android.app.Notification
import android.app.PendingIntent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View
import io.github.hyperisland.utils.IslandMediaBackgroundConfig
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection
import java.util.WeakHashMap

internal object MediaCardBackgroundPolicy {
    private const val REAL_CONTENT = "miui.systemui.dynamicisland.window.content.DynamicIslandContentView"
    private const val FAKE_CONTENT = "miui.systemui.dynamicisland.window.content.DynamicIslandContentFakeView"
    private const val MAX_BOUND_CARDS = 64
    private val boundCards = WeakHashMap<Any, Boolean>()

    // updateExpandedView receives the destination data before it replaces the card's child.
    fun bindExpandedCard(owner: Any, data: Any) {
        val viewGetter = if (owner.javaClass.name == FAKE_CONTENT) "getFakeView" else "getView"
        if (call(data, viewGetter) !is View) return
        val media = isMedia(data)
        synchronized(boundCards) {
            if (boundCards.size == MAX_BOUND_CARDS && owner !in boundCards) {
                val entries = boundCards.keys.iterator()
                entries.next()
                entries.remove()
            }
            boundCards[owner] = media
        }
    }

    fun overrideEnabled(): Boolean =
        ConfigManager.getBoolean(IslandMediaBackgroundConfig.KEY, IslandMediaBackgroundConfig.DEFAULT)

    fun usesSystemBackground(type: String?, owner: Any?): Boolean {
        if (type != "EXPAND" || owner == null || overrideEnabled()) return false
        synchronized(boundCards) { boundCards[owner] }?.let { return it }
        val real = call(owner, "getRealView") ?: owner
        synchronized(boundCards) { boundCards[real] }?.let { return it }
        return isMedia(call(real, "getCurrentIslandData"))
    }

    fun contentOwner(target: View): View? {
        var view: View? = target
        while (view != null) {
            if (view.javaClass.name == REAL_CONTENT || view.javaClass.name == FAKE_CONTENT) return view
            view = view.parent as? View
        }
        return null
    }

    private fun isMedia(data: Any?): Boolean {
        val extras = call(data, "getExtras") as? Bundle ?: return false
        return runCatching {
            // The same PendingIntent check as DynamicIslandWindowView.isMediaApp().
            extras.getParcelable("miui.pending.intent", PendingIntent::class.java) != null ||
                extras.containsKey("miui.focus.param.media") ||
                extras.getParcelable("miui.sbn", StatusBarNotification::class.java)?.notification?.extras
                    ?.let { it.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                        it.getString(Notification.EXTRA_TEMPLATE)?.contains("MediaStyle") == true } == true
        }.getOrDefault(false)
    }

    private fun call(owner: Any?, name: String): Any? {
        owner ?: return null
        return runCatching { SystemUiReflection.findMethod(owner.javaClass, name)?.invoke(owner) }.getOrNull()
    }
}
