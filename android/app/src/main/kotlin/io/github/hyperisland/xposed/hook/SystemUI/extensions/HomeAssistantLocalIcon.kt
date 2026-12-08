package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.graphics.drawable.Icon

private const val ICON_MAX_PX = 192

/**
 * 读取用户选择的图标图片。
 *
 * 图片最终进通知 extras 走 Binder，所以强采样到 [ICON_MAX_PX] 以内；文件缺失或无权限返回 null。
 */
internal fun loadCustomIcon(path: String): Icon? {
    if (path.isBlank()) return null
    return runCatching {
        val file = java.io.File(path)
        if (!file.isFile || !file.canRead()) return null
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > ICON_MAX_PX || bounds.outHeight / sampleSize > ICON_MAX_PX) {
            sampleSize *= 2
        }
        val bitmap = android.graphics.BitmapFactory.decodeFile(
            path,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize },
        ) ?: return null
        Icon.createWithBitmap(bitmap)
    }.getOrNull()
}
