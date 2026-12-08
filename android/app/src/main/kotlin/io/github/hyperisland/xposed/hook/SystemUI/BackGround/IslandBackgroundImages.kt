package io.github.hyperisland.xposed.hook.SystemUI.BackGround

import java.util.concurrent.Executors
import android.os.SystemClock
import android.os.Handler
import android.content.Context
import android.content.res.Resources
import android.graphics.*
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.View
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.IslandBackgroundFile
import io.github.libxposed.api.XposedModule
import java.io.File
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max

internal class IslandBackgroundImages(
    private val mainHandler: Handler,
    private val isBlurEnabled: () -> Boolean,
    private val onImageChanged: () -> Unit,
    private val reportError: (XposedModule, String) -> Unit,
) {
    fun onConfigChanged(module: XposedModule?) {
        cachedCornerRadius = null
        module?.let(::reloadBackgroundSources)
    }

    private data class FileStamp(val modified: Long, val length: Long)

    private class BackgroundSource(val path: String) {
        var stamp: FileStamp? = null
        var nextProbeAt = 0L
        var image: Bitmap? = null
        var gif: File? = null
    }

    private class HostGif(val stroke: Int) {
        var drawable: RoundedClippingAnimatedDrawable? = null
    }

    private val imageWorker = Executors.newSingleThreadExecutor()

    private val sources = mutableMapOf<IslandType, BackgroundSource>()
    private val hostGifs = WeakHashMap<View, MutableMap<IslandType, HostGif>>()
    private val pendingSourceTypes = mutableSetOf<IslandType>()
    private var pendingGifCount = 0

    @Volatile
    private var cachedBlackBitmap: Bitmap? = null

    /** 缓存圆角半径，运行时不会变 */
    @Volatile
    private var cachedCornerRadius: Float? = null

    @Synchronized
    fun reloadBackgroundSources(module: XposedModule) {
        var changed = false
        for (type in IslandType.entries) {
            val path = ConfigManager.getString(when (type) {
                IslandType.SMALL -> KEY_SMALL_BG
                IslandType.BIG -> KEY_BIG_BG
                IslandType.EXPAND -> KEY_EXPAND_BG
            })
            if (path == sources[type]?.path.orEmpty()) continue
            changed = true
            clearGifType(type)
            if (path.isBlank()) sources.remove(type) else sources[type] = BackgroundSource(path)
            scheduleSourceDecode(type, module)
        }
        if (changed) onImageChanged()
    }

    @Synchronized
    private fun scheduleSourceDecode(type: IslandType, module: XposedModule) {
        val source = sources[type] ?: return
        val now = SystemClock.elapsedRealtime()
        if (now < source.nextProbeAt || !pendingSourceTypes.add(type)) return
        source.nextProbeAt = now + 1_000L
        val previous = source.stamp
        imageWorker.execute {
            val file = IslandBackgroundFile.resolve(source.path)
            val stamp = file?.let { FileStamp(it.lastModified(), it.length()) }
            val gif = file?.takeIf { it.extension.equals("gif", ignoreCase = true) }
            val image = if (stamp != previous && gif == null && file != null) decodeFile(file, module) else null
            synchronized(this) {
                pendingSourceTypes.remove(type)
                if (sources[type] !== source) {
                    scheduleSourceDecode(type, module)
                } else if (stamp != previous && (file == null || gif != null || image != null)) {
                    clearGifType(type)
                    source.stamp = stamp
                    source.gif = gif
                    source.image = image
                    onImageChanged()
                }
            }
        }
    }

    private fun clearGifType(type: IslandType) {
        hostGifs.values.forEach { entries ->
            val old = entries.remove(type)?.drawable
            if (old != null) mainHandler.post { old.stop() }
        }
    }

    @Synchronized
    fun loadCustomDrawable(
        type: IslandType,
        view: View,
        module: XposedModule,
        stokeWidth: Int = 0,
        allowBlurFallback: Boolean = false,
    ): Drawable? {
        scheduleSourceDecode(type, module)
        val source = sources[type]
        source?.image?.let { return RoundedClippingDrawable(it, getCornerRadius(view.context), stokeWidth) }
        val file = source?.gif
        if (file != null) {
            val gif = getHostGif(type, view, file, module, stokeWidth)
            if (gif != null) return gif
        }
        if (anyCustomBgConfigured(module) || allowBlurFallback && isBlurEnabled()) {
            return loadBlackDrawable(view.context, module, stokeWidth)
        }
        return null
    }

    private val gifHostLifecycle = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit

        override fun onViewDetachedFromWindow(view: View) {
            view.removeOnAttachStateChangeListener(this)
            synchronized(this@IslandBackgroundImages) {
                hostGifs.remove(view)?.values?.forEach { it.drawable?.stop() }
            }
        }
    }

    private fun getHostGif(
        type: IslandType,
        view: View,
        file: File,
        module: XposedModule,
        stokeWidth: Int,
    ): RoundedClippingAnimatedDrawable? {
        val entries = hostGifs[view]
        entries?.get(type)?.takeIf { it.stroke == stokeWidth }?.let { return it.drawable }
        if (pendingGifCount >= 16 || entries == null && hostGifs.size >= 32) return null
        val request = HostGif(stokeWidth)
        val host = entries ?: mutableMapOf<IslandType, HostGif>().also {
            hostGifs[view] = it
            view.addOnAttachStateChangeListener(gifHostLifecycle)
        }
        host.put(type, request)?.drawable?.stop()
        pendingGifCount++
        val viewRef = WeakReference(view)
        val radius = getCornerRadius(view.context)
        imageWorker.execute {
            val result = if (viewRef.get() == null) null else decodeAnimatedGif(file, module, radius, stokeWidth)
            mainHandler.post {
                synchronized(this) {
                    pendingGifCount--
                    if (viewRef.get()?.let { hostGifs[it]?.get(type) } === request) {
                        request.drawable = result
                        if (result != null) onImageChanged()
                    }
                }
            }
        }
        return null
    }

    fun anyCustomBgConfigured(module: XposedModule?): Boolean = IslandType.entries.any { hasBgFileForType(it, module) }

    /**
     * 加载纯黑背景 Drawable（512x512 Bitmap + RoundedClippingDrawable）。
     * ★ 用于没有自定义背景的岛类型，避免 container 清空后变透明。
     * ★ Bitmap 缓存复用，每次创建新的 Drawable 实例（Drawable 不可跨 View 共享）。
     */
    private fun loadBlackDrawable(
        context: Context?,
        module: XposedModule,
        stokeWidth: Int = 0
    ): Drawable? {
        val bitmap = getOrCreateBlackBitmap(module) ?: return null
        val cornerRadius = getCornerRadius(context)
        return RoundedClippingDrawable(bitmap, cornerRadius, stokeWidth)
    }

    /**
     * 获取或创建缓存的纯黑 Bitmap（512x512 ARGB_8888）。
     */
    private fun getOrCreateBlackBitmap(module: XposedModule): Bitmap? {
        cachedBlackBitmap?.let { if (!it.isRecycled) return it }
        synchronized(this) {
            cachedBlackBitmap?.let { if (!it.isRecycled) return it }
            return try {
                val bitmap = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.BLACK)
                cachedBlackBitmap = bitmap
                bitmap
            } catch (e: Exception) {
                reportError(module, "Failed to create black bitmap: ${e.message}")
                null
            }
        }
    }


    /**
     * 解码背景文件为圆角裁剪 Drawable。
     */
    private fun decodeFile(file: File, module: XposedModule): Bitmap? {
        return try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, options)
            val srcW = options.outWidth
            val srcH = options.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            val displayMetrics = Resources.getSystem().displayMetrics
            val maxTargetSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, 200f, displayMetrics
            ).toInt().coerceAtLeast(512)

            val sampleSize = calculateInSampleSize(srcW, srcH, maxTargetSize, maxTargetSize)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (e: Exception) {
            reportError(module, "Failed to decode background: ${e.message}")
            null
        }
    }

    private fun decodeAnimatedGif(
        file: File,
        module: XposedModule,
        cornerRadius: Float,
        stokeWidth: Int,
    ): RoundedClippingAnimatedDrawable? {
        return try {
            val source = ImageDecoder.createSource(file)
            var gifWidth = 0
            var gifHeight = 0
            val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
                val size = info.size
                gifWidth = size.width
                gifHeight = size.height
                val displayMetrics = Resources.getSystem().displayMetrics
                val maxTargetSize = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, 200f, displayMetrics
                ).toInt().coerceAtLeast(512)
                val largest = maxOf(gifWidth, gifHeight)
                if (largest > maxTargetSize) {
                    val scale = maxTargetSize.toFloat() / largest
                    gifWidth = (gifWidth * scale).toInt().coerceAtLeast(1)
                    gifHeight = (gifHeight * scale).toInt().coerceAtLeast(1)
                    decoder.setTargetSize(gifWidth, gifHeight)
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            RoundedClippingAnimatedDrawable(drawable, gifWidth, gifHeight, cornerRadius, stokeWidth)
        } catch (e: Exception) {
            reportError(module, "Failed to decode GIF background: ${e.message}")
            null
        }
    }

    /**
     * 获取圆角半径。
     * ★ 结果缓存，运行时圆角不会变，避免每次都做资源查找。
     */
    private fun getCornerRadius(context: Context?): Float {
        cachedCornerRadius?.let { return it }
        val radius = computeCornerRadius(context)
        cachedCornerRadius = radius
        return radius
    }

    private fun computeCornerRadius(context: Context?): Float {
        if (context != null) {
            try {
                val res = context.resources
                val dimenId = res.getIdentifier("island_radius", "dimen", "com.android.systemui")
                if (dimenId > 0) {
                    val radius = res.getDimension(dimenId)
                    if (radius > 0f) return radius
                }
            } catch (_: Exception) {}
        }
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 30f,
            Resources.getSystem().displayMetrics
        )
    }

    private fun calculateInSampleSize(srcW: Int, srcH: Int, dstW: Int, dstH: Int): Int {
        var inSampleSize = 1
        while (maxOf(srcW / inSampleSize, srcH / inSampleSize) > maxOf(dstW, dstH)) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    /**
     * 圆角裁剪 Drawable 包装器。
     */
    private class RoundedClippingDrawable(
        val bitmap: Bitmap,
        private val cornerRadius: Float,
        private val stokeWidth: Int = 0
    ) : Drawable() {

        fun matches(other: RoundedClippingDrawable): Boolean =
            bitmap === other.bitmap && cornerRadius == other.cornerRadius && stokeWidth == other.stokeWidth

        private val clipPath = Path()
        private val rect = RectF()
        private val srcRect = Rect()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFilterBitmap = true
        }

        override fun draw(canvas: Canvas) {
            val bounds = getBounds()
            if (bounds.isEmpty || bitmap.isRecycled) return

            // SystemUI expands DynamicIslandBackgroundView's drawable bounds by stokeWidth,
            // while the content outline and glow aperture keep using the unexpanded island rect.
            val inset = stokeWidth.coerceAtLeast(0).toFloat()
            rect.set(
                bounds.left + inset,
                bounds.top + inset,
                bounds.right - inset,
                bounds.bottom - inset,
            )
            if (rect.isEmpty) return

            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)

            val scale = max(
                rect.width() / bitmap.width.toFloat(),
                rect.height() / bitmap.height.toFloat()
            )
            val srcWidth = (rect.width() / scale).coerceAtMost(bitmap.width.toFloat())
            val srcHeight = (rect.height() / scale).coerceAtMost(bitmap.height.toFloat())
            val srcLeft = ((bitmap.width - srcWidth) / 2f).toInt().coerceAtLeast(0)
            val srcTop = ((bitmap.height - srcHeight) / 2f).toInt().coerceAtLeast(0)
            val srcRight = (srcLeft + srcWidth.toInt()).coerceAtMost(bitmap.width)
            val srcBottom = (srcTop + srcHeight.toInt()).coerceAtMost(bitmap.height)
            srcRect.set(srcLeft, srcTop, srcRight, srcBottom)

            val save = canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bitmap, srcRect, rect, paint)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        override fun getIntrinsicWidth(): Int = bitmap.width
        override fun getIntrinsicHeight(): Int = bitmap.height
    }

    /**
     * 圆角裁剪 AnimatedImageDrawable 包装器，用于 GIF 背景。
     */
    private class RoundedClippingAnimatedDrawable(
        private val child: Drawable,
        private val sourceWidth: Int,
        private val sourceHeight: Int,
        private val cornerRadius: Float,
        private val stokeWidth: Int = 0
    ) : Drawable(), Drawable.Callback {

        private val clipPath = Path()
        private val rect = RectF()
        private val childRect = Rect()

        init {
            child.callback = this
        }

        fun stop() {
            if (child is AnimatedImageDrawable) child.stop()
        }

        private fun start() {
            if (child is AnimatedImageDrawable && !child.isRunning) {
                child.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                child.start()
            }
        }

        override fun draw(canvas: Canvas) {
            val bounds = getBounds()
            if (bounds.isEmpty) return
            start()

            val inset = stokeWidth.coerceAtLeast(0).toFloat()
            rect.set(
                bounds.left + inset,
                bounds.top + inset,
                bounds.right - inset,
                bounds.bottom - inset,
            )
            if (rect.isEmpty) return

            clipPath.reset()
            clipPath.addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)

            val save = canvas.save()
            canvas.clipPath(clipPath)

            val imageW = if (sourceWidth > 0) sourceWidth else child.intrinsicWidth
            val imageH = if (sourceHeight > 0) sourceHeight else child.intrinsicHeight
            if (imageW > 0 && imageH > 0) {
                val scale = max(
                    rect.width() / imageW.toFloat(),
                    rect.height() / imageH.toFloat()
                )
                val drawW = imageW * scale
                val drawH = imageH * scale
                val left = rect.left + (rect.width() - drawW) / 2f
                val top = rect.top + (rect.height() - drawH) / 2f

                canvas.translate(left, top)
                canvas.scale(scale, scale)
                childRect.set(0, 0, imageW, imageH)
            } else {
                childRect.set(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
            }
            child.bounds = childRect
            child.draw(canvas)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { child.alpha = alpha }
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        override fun setColorFilter(colorFilter: ColorFilter?) { child.colorFilter = colorFilter }
        override fun getIntrinsicWidth(): Int = if (sourceWidth > 0) sourceWidth else child.intrinsicWidth
        override fun getIntrinsicHeight(): Int = if (sourceHeight > 0) sourceHeight else child.intrinsicHeight
        override fun invalidateDrawable(who: Drawable) { invalidateSelf() }
        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            scheduleSelf(what, `when`)
        }
        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            unscheduleSelf(what)
        }
    }

    @Synchronized
    fun hasBgFileForType(type: IslandType, module: XposedModule?): Boolean {
        module?.let { scheduleSourceDecode(type, it) }
        return sources[type]?.let { it.image != null || it.gif != null } == true
    }

    fun sameBackground(first: Drawable?, second: Drawable): Boolean =
        first === second || first is RoundedClippingDrawable && second is RoundedClippingDrawable &&
            first.matches(second)

    private companion object {
        private const val KEY_SMALL_BG = "pref_island_bg_small_path"
        private const val KEY_BIG_BG = "pref_island_bg_big_path"
        private const val KEY_EXPAND_BG = "pref_island_bg_expand_path"
    }
}
