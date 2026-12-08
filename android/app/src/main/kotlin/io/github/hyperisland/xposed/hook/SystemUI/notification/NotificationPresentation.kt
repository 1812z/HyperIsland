package io.github.hyperisland.xposed.hook.SystemUI.notification

import android.R
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import io.github.hyperisland.utils.resolveDynamicHighlightColor

internal fun resolveHighlightColor(
    context: Context,
    iconMode: String,
    notifIcon: Icon?,
    largeIcon: Icon?,
    appIconRaw: Icon?,
    manualHighlightColor: String?,
    dynamicMode: String,
): String? {
    val mode = dynamicMode.trim().lowercase()
    if (mode != "on" && mode != "dark" && mode != "darker") {
        return manualHighlightColor
    }
    val fallback = Icon.createWithResource(context, R.drawable.ic_dialog_info)
    val iconForColor = when (iconMode) {
        "notif_small" -> notifIcon ?: fallback
        "notif_large" -> largeIcon ?: notifIcon ?: fallback
        "app_icon" -> appIconRaw ?: fallback
        else -> largeIcon ?: notifIcon ?: fallback
    }

    return iconForColor.resolveDynamicHighlightColor(context, mode) ?: manualHighlightColor
}

internal fun isMediaNotification(notif: Notification, extras: Bundle): Boolean {
    if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true
    val template = extras.getString(Notification.EXTRA_TEMPLATE) ?: return false
    return template.contains("MediaStyle", ignoreCase = true)
}

internal fun resolveNotificationActions(
    context: Context,
    pkg: String,
    notif: Notification,
): List<Notification.Action> {
    val fallbackIntent = notif.contentIntent ?: createLaunchAppIntent(context, pkg)
    return notif.actions?.take(2)?.map { action ->
        if (action.hasRemoteInput() && fallbackIntent != null) {
            Notification.Action.Builder(action.getIcon(), action.title, fallbackIntent).build()
        } else {
            action
        }
    } ?: emptyList()
}

internal fun createLaunchAppIntent(context: Context, pkg: String): PendingIntent? {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    } ?: return null
    return PendingIntent.getActivity(
        context,
        pkg.hashCode(),
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

private fun Notification.Action.hasRemoteInput(): Boolean {
    return remoteInputs?.isNotEmpty() == true
}
