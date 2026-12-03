package io.github.hyperisland.pet

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import android.text.Spanned
import android.view.Display
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.TextView
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.KeepIslandHook
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal object CatIslandHook : BaseHook() {
    private const val TAG = "HyperIsland[CatDen]"
    private const val CONTENT_CLASS = "miui.systemui.dynamicisland.window.content.DynamicIslandContentView"
    private const val ANIMATOR_CLASS = "miui.systemui.dynamicisland.anim.DynamicIslandAnimationController"
    private const val WINDOW_CLASS = "miui.systemui.dynamicisland.window.DynamicIslandWindowView"
    private val installed = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>()))
    private val touchInstalled = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>()))
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main.immediate)
    private var current: Session? = null
    private var modelId = ""
    private var atlas: PetAtlas? = null
    private var loadJob: Job? = null

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        install(module, param.defaultClassLoader)
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) { install(module, it) }
    }

    override fun onConfigChanged() {
        main.post {
            current?.refresh(retry = true)
            if (current == null) clearModel()
        }
    }

    private fun install(module: XposedModule, loader: ClassLoader) {
        runCatching {
            val content = loader.loadClass(CONTENT_CLASS)
            val access = Access(content)
            installTouchFeedback(module, loader)
            if (!installed.add(content)) return
            val updateNames = setOf(
                "setCurrentIslandData", "onAttachedToWindow", "showIslandLayout",
                "updateBigIslandView", "updateSmallIslandView",
            )
            val animationState = runCatching {
                loader.loadClass(ANIMATOR_CLASS).getDeclaredMethod("onStateChange", content)
            }.getOrNull()
            val callbacks = content.declaredMethods.filter { it.name in updateNames } + listOfNotNull(animationState)
            callbacks.forEach { method ->
                module.profiledHook(TAG, method).intercept { chain ->
                    val result = chain.proceed()
                    val view = (if (method == animationState) chain.args.firstOrNull() else chain.thisObject) as? View
                    if (view != null && Looper.myLooper() == Looper.getMainLooper()) {
                        runCatching { onContentChanged(view, access, module) }.onFailure { error ->
                            logFailureOnce(module, "update") { "Unable to inspect cat's island: " + error.message }
                        }
                    }
                    result
                }
            }
        }.onFailure {
            if (it !is ClassNotFoundException) {
                logFailureOnce(module, "install") { "Unable to install cat island hook: " + it.message }
            }
        }
    }

    private fun onContentChanged(view: View, access: Access, module: XposedModule) {
        val existing = current?.takeIf { it.owner.get() === view }
        val separate = CatDenSettings.displayMode(ConfigManager.getString(CatDenSettings.DISPLAY_MODE)) ==
            CatDenSettings.SEPARATE
        if (!access.matches(view, separate)) {
            existing?.close()
            return
        }
        if (!view.isAttachedToWindow) return
        if (existing == null || existing.separate != separate) {
            current?.close()
            current = Session(view, access, module, separate)
        }
        current?.refresh()
    }

    private fun clearModel() {
        loadJob?.cancel()
        loadJob = null
        modelId = ""
        atlas = null
    }

    private fun loadModel(id: String, module: XposedModule, retry: Boolean) {
        if (modelId == id && (!retry || atlas != null || loadJob?.isActive == true)) return
        clearModel()
        modelId = id
        loadJob = scope.launch {
            atlas = withContext(Dispatchers.IO) {
                runCatching {
                    ParcelFileDescriptor.AutoCloseInputStream(module.openRemoteFile(petRemoteFile(id))).use {
                        PetAtlas.load(it, sample = 2)
                    }
                }.onFailure { error ->
                    logFailureOnce(module, "model-load") { "Unable to load island pet model: ${error.message}" }
                }.getOrNull()
            }
            current?.refresh()
        }
    }

    private class Access(content: Class<*>) {
        private val currentData = content.getMethod("getCurrentIslandData")
        private val key = currentData.returnType.getMethod("getKey")
        private val extras = runCatching { currentData.returnType.getMethod("getExtras") }.getOrNull()
        private val state = content.getMethod("getState")
        private val big = content.getMethod("getBigIslandView")
        private val small = content.getMethod("getSmallIslandView")
        private val fake = runCatching { content.getMethod("getFakeView") }.getOrNull()
        private val fakeBig = fake?.returnType?.let { runCatching { it.getMethod("getFakeBigIsland") }.getOrNull() }
        private val fakeSmall = fake?.returnType?.let { runCatching { it.getMethod("getFakeSmallIsland") }.getOrNull() }
        private val fakeExpanded = fake?.returnType?.let { runCatching { it.getMethod("getFakeExpandedView") }.getOrNull() }

        fun matches(view: View, separate: Boolean): Boolean {
            val data = currentData.invoke(view) ?: return false
            val notificationKey = key.invoke(data) as? String
            if (!separate) return notificationKey?.let(KeepIslandHook::isKeepIslandKey) == true
            if (notificationKey != null && '|' in notificationKey) {
                val parts = notificationKey.split('|', limit = 4)
                return parts.getOrNull(1) == "com.android.systemui" &&
                    parts.getOrNull(2)?.toIntOrNull() == PET_ISLAND_NOTIFICATION_ID
            }
            val sbn = (extras?.invoke(data) as? Bundle)
                ?.getParcelable("miui.sbn", StatusBarNotification::class.java)
            return sbn?.packageName == "com.android.systemui" && sbn.id == PET_ISLAND_NOTIFICATION_ID
        }

        fun fakeView(view: View): View? = (fake?.invoke(view) as? View)?.takeIf { it.canDrawPet() }

        fun slot(view: View, fakeView: View?): View? {
            if (fakeView != null && fakeBig != null && fakeSmall != null) {
                val bigSlot = (fakeBig.invoke(fakeView) as? View)?.takeIf { it.canDrawPet() }
                val smallSlot = (fakeSmall.invoke(fakeView) as? View)?.takeIf { it.canDrawPet() }
                val expandedSlot = (fakeExpanded?.invoke(fakeView) as? View)?.takeIf { it.canDrawPet() }
                val target = if ((bigSlot?.alpha ?: 0f) >= (smallSlot?.alpha ?: 0f)) bigSlot else smallSlot
                if (target != null || expandedSlot != null || !view.canDrawPet()) {
                    return target?.takeIf { expandedSlot == null || it.alpha > expandedSlot.alpha }
                }
            }
            if (!view.canDrawPet()) return null
            return when (state.invoke(view)?.javaClass?.simpleName) {
                "BigIsland", "ShowOnceBigIsland" -> big.invoke(view) as? View
                "SmallIsland" -> small.invoke(view) as? View
                else -> null
            }?.takeIf { it.canDrawPet() }
        }
    }

    private fun installTouchFeedback(module: XposedModule, loader: ClassLoader) {
        val window = runCatching { loader.loadClass(WINDOW_CLASS) }.getOrNull() ?: return
        if (!touchInstalled.add(window)) return
        runCatching {
            val method = window.getMethod("dispatchTouchEvent", MotionEvent::class.java)
            module.profiledHook(TAG, method).intercept { chain ->
                val view = chain.thisObject as? View
                val event = chain.args.firstOrNull() as? MotionEvent
                if (view != null && event != null && Looper.myLooper() == Looper.getMainLooper()) {
                    if (runCatching { current?.onTouch(view, event) }.getOrNull() == true) {
                        return@intercept true
                    }
                }
                chain.proceed()
            }
        }.onFailure { touchInstalled.remove(window) }
    }

    private class Session(
        view: View,
        private val access: Access,
        private val module: XposedModule,
        val separate: Boolean,
    ) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener,
        ViewTreeObserver.OnGlobalLayoutListener {

        private fun observe(view: View) {
            if (observer?.get()?.isAlive != true) {
                val tree = view.viewTreeObserver
                tree.addOnPreDrawListener(this)
                tree.addOnGlobalLayoutListener(this)
                observer = WeakReference(tree)
            }
        }

        val owner = WeakReference(view)
        private var observer: WeakReference<ViewTreeObserver>? = null
        private var slot = WeakReference<View>(null)
        private var cat: IslandCat? = null
        private var dirty = true
        private var lastTarget = WeakReference<View>(null)
        private var quiet = false
        private val enteredAt = SystemClock.uptimeMillis()
        private val roaming = if (separate) IslandPetRoam() else null
        private var downAt = 0L
        private var downX = 0f
        private var downY = 0f
        private var shelterTouch = WeakReference<View>(null)

        init {
            view.addOnAttachStateChangeListener(this)
        }

        fun refresh(retry: Boolean = false) {
            val view = owner.get() ?: return close()
            val id = ConfigManager.getString(CatDenSettings.MODEL_ID, "")
            val displayMode = if (separate) CatDenSettings.SEPARATE else CatDenSettings.KEEP
            val enabled = isPetModelId(id) &&
                ConfigManager.getBoolean(CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.SHOW_ON_ISLAND_DEFAULT) &&
                CatDenSettings.displayMode(ConfigManager.getString(CatDenSettings.DISPLAY_MODE)) == displayMode
            if (!enabled) {
                stopObserving()
                clearModel()
                return
            }
            if (id != modelId) removeCat()
            loadModel(id, module, retry)
            quiet = ConfigManager.getBoolean(CatDenSettings.QUIET, CatDenSettings.QUIET_DEFAULT)
            dirty = true
            observe(view)
            view.postInvalidateOnAnimation()
        }

        override fun onGlobalLayout() {
            dirty = true
        }

        fun onTouch(window: View, event: MotionEvent): Boolean {
            val captured = shelterTouch.get()
            if (captured != null && captured !== window) return false
            val target = slot.get()
            val drawable = cat
            val canReact = !quiet && target != null && drawable != null &&
                target.rootView === window.rootView && target.canDrawPet()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = 0L
                    shelterTouch.clear()
                    if (!canReact) return false
                    val location = IntArray(2)
                    target.getLocationOnScreen(location)
                    downX = event.rawX
                    downY = event.rawY
                    if (drawable.hit(downX - location[0], downY - location[1])) {
                        downAt = event.eventTime
                        // A peek tap stays in the pet island so its jump out remains visible.
                        if (drawable.sheltering) shelterTouch = WeakReference(window)
                    }
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    if (downAt != 0L && canReact) {
                        val slop = ViewConfiguration.get(target.context).scaledTouchSlop
                        if (kotlin.math.abs(event.rawX - downX) > slop || kotlin.math.abs(event.rawY - downY) > slop) downAt = 0L
                        if (event.actionMasked == MotionEvent.ACTION_UP &&
                            downAt != 0L && event.eventTime - downAt < ViewConfiguration.getLongPressTimeout()
                        ) {
                            val location = IntArray(2)
                            target.getLocationOnScreen(location)
                            drawable.react(downX - location[0])
                            target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        downAt = 0L
                    }
                }
                MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> downAt = 0L
            }
            val consumed = shelterTouch.get() === window
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                shelterTouch.clear()
            }
            return consumed
        }

        override fun onPreDraw(): Boolean {
            runCatching {
                val view = owner.get() ?: return true
                val model = atlas
                val fakeView = if (model != null) access.fakeView(view) else null
                val target = if (model != null && view.display?.state == Display.STATE_ON) access.slot(view, fakeView) else null
                if (target == null || model == null) {
                    lastTarget.clear()
                    removeCat()
                } else if (dirty || lastTarget.get() !== target || fakeView != null) {
                    dirty = false
                    lastTarget = WeakReference(target)
                    render(target, model)
                }
            }.onFailure { stopObserving() }
            return true
        }

        private fun render(target: View, model: PetAtlas) {
            val lane = findCatLane(target, model.aspect, separate)
            if (lane == null) {
                removeCat()
                return
            }
            if (slot.get() !== target) removeCat()
            val drawable = cat ?: IslandCat(target, model, enteredAt, roaming).also {
                slot = WeakReference(target)
                cat = it
                target.overlay.add(it)
            }
            drawable.update(lane, quiet)
        }

        private fun removeCat() {
            downAt = 0L
            cat?.let { drawable ->
                drawable.stop()
                slot.get()?.overlay?.remove(drawable)
            }
            cat = null
            slot.clear()
        }

        private fun stopObserving() {
            observer?.get()?.takeIf { it.isAlive }?.let { tree ->
                tree.removeOnPreDrawListener(this)
                tree.removeOnGlobalLayoutListener(this)
            }
            observer = null
            lastTarget.clear()
            removeCat()
        }

        fun close() {
            stopObserving()
            owner.get()?.removeOnAttachStateChangeListener(this)
            if (current === this) current = null
        }

        override fun onViewAttachedToWindow(v: View) = Unit

        override fun onViewDetachedFromWindow(v: View) {
            close()
        }
    }
}

private fun View.canDrawPet(): Boolean {
    if (!isShown || windowVisibility != View.VISIBLE) return false
    var ancestor: View? = this
    while (ancestor != null) {
        if (ancestor.alpha <= 0.01f) return false
        ancestor = ancestor.parent as? View
    }
    return true
}

private data class CatLane(
    val left: Int,
    val right: Int,
    val bottom: Int,
    val height: Int,
    val spriteWidth: Int,
    val hopRoom: Int = 0,
    val cutouts: List<Rect> = emptyList(),
    val shelter: Rect? = null,
    val otherLane: CatLane? = null,
) {
    val travel = right - left - spriteWidth
    val positionScale = travel.coerceAtLeast(1)
    val hideout = shelter?.let { opening(it, this) }
    val otherHideout = shelter?.let { camera -> otherLane?.let { opening(camera, it) } }

    private fun opening(camera: Rect, lane: CatLane): IslandPetRoam.Shelter {
        val onRight = camera.left >= lane.right
        val hiddenLeft = if (onRight) camera.left else camera.right - spriteWidth
        val peekLeft = hiddenLeft + (if (onRight) -0.55f else 0.55f) * spriteWidth
        return IslandPetRoam.Shelter(
            onRight,
            (hiddenLeft - left).toFloat() / positionScale,
            (peekLeft - left) / positionScale,
            (lane.left - left).toFloat() / positionScale,
            (lane.right - spriteWidth - left).toFloat() / positionScale,
        )
    }
}

/** Find one continuous stretch of floor away from the front camera, text and icons. */
private fun findCatLane(host: View, aspect: Float, separate: Boolean): CatLane? {
    val density = host.resources.displayMetrics.density
    val padding = (3 * density).roundToInt().coerceAtLeast(1)
    val visible = Rect()
    if (!host.getLocalVisibleRect(visible)) return null
    val origin = IntArray(2)
    host.getLocationOnScreen(origin)
    val occupied = mutableListOf<Rect>()
    host.display?.cutout?.boundingRects?.forEach { cutout ->
        occupied += Rect(cutout).apply { offset(-origin[0], -origin[1]) }
    }

    val inset = maxOf(padding, host.height / 4)
    val start = maxOf(visible.left, inset)
    val end = minOf(visible.right, host.width - inset)
    val top = maxOf(visible.top, padding)
    val bottom = minOf(visible.bottom, host.height - padding)
    val maximumHeight = minOf(bottom - top, (26 * density).roundToInt())
    val minimumHeight = (6 * density).roundToInt().coerceAtLeast(1)
    if (end <= start || maximumHeight < minimumHeight) return null
    if (separate) {
        val jumpClearance = minOf((4 * density).roundToInt(), maximumHeight / 5)
        val preferredHeight = minOf((maximumHeight - jumpClearance).coerceAtLeast(minimumHeight),
            ((end - start) / aspect).toInt())
        occupied.sortBy { it.left }
        for (height in preferredHeight downTo minimumHeight) {
            val width = (height * aspect).roundToInt().coerceAtLeast(1)
            val hopRoom = minOf(jumpClearance, bottom - top - height).coerceAtLeast(0)
            val lane = findOpenRun(occupied, start, end, bottom, height, width, padding, hopRoom) ?: continue
            val shelter = occupied.asSequence().filter {
                it.bottom > bottom - height && it.top < bottom && it.left < end && it.right > start
            }.minByOrNull {
                if (it.left >= lane.right) it.left - lane.right else lane.left - it.right
            }
            val otherLane = shelter?.let { camera ->
                val onRight = camera.left >= lane.right
                val otherStart = if (onRight) maxOf(start, camera.right + padding) else start
                val otherEnd = if (onRight) end else minOf(end, camera.left - padding)
                if (otherEnd - otherStart < width) null else {
                    findOpenRun(occupied, otherStart, otherEnd, bottom, height, width, padding, hopRoom)
                        ?.takeIf { if (onRight) it.left == otherStart else it.right == otherEnd }
                }
            }
            return lane.copy(cutouts = occupied, shelter = shelter, otherLane = otherLane)
        }
        return null
    }

    val position = IntArray(2)
    fun collect(view: View) {
        if (view.visibility != View.VISIBLE || view.alpha <= 0f) return
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) collect(view.getChildAt(index))
            return
        }
        val content = when (view) {
            is TextView -> textBounds(view) ?: return
            is ImageView -> {
                if (view.drawable == null) return
                Rect(0, 0, view.width, view.height)
            }
            else -> return
        }
        view.getLocationOnScreen(position)
        content.offset(position[0] - origin[0], position[1] - origin[1])
        occupied += content
    }
    collect(host)

    occupied.sortBy { it.left }
    // Prefer a pet near the height of the island, then shrink only to fit an open lane.
    val step = density.roundToInt().coerceAtLeast(1)
    for (height in maximumHeight downTo minimumHeight step step) {
        val width = (height * aspect).roundToInt().coerceAtLeast(1)
        if (end - start < width || bottom - top < height) continue
        val lane = listOf(bottom, (top + bottom + height) / 2, top + height).distinct().mapNotNull { y ->
            findOpenRun(occupied, start, end, y, height, width, padding)
        }.maxByOrNull { it.right - it.left }
        if (lane != null) return lane
    }
    return null
}

private fun textBounds(view: TextView): Rect? {
    val text = view.text
    if (text.isNullOrEmpty()) return null
    val layout = view.layout
    if (layout == null || layout.lineCount != 1 || text is Spanned || layout.getEllipsisCount(0) != 0 ||
        view.isSelected
    ) {
        return Rect(0, 0, view.width, view.height)
    }
    val x = view.compoundPaddingLeft - view.scrollX
    val left = (x + floor(layout.getLineLeft(0))).toInt()
    val right = (x + ceil(layout.getLineRight(0))).toInt()
    val glyph = Rect()
    view.paint.getTextBounds(text, 0, text.length, glyph)
    return Rect(
        left.coerceIn(0, view.width),
        (view.baseline + glyph.top - view.scrollY).coerceIn(0, view.height),
        right.coerceIn(0, view.width),
        (view.baseline + glyph.bottom - view.scrollY).coerceIn(0, view.height),
    ).takeUnless { it.isEmpty }
}

private fun findOpenRun(
    occupied: List<Rect>,
    start: Int,
    end: Int,
    bottom: Int,
    height: Int,
    width: Int,
    padding: Int,
    hopRoom: Int = 0,
): CatLane? {
    var cursor = start
    var best: CatLane? = null
    for (item in occupied) {
        if (item.bottom <= bottom - height - hopRoom || item.top >= bottom) continue
        val stop = minOf(end, item.left - padding)
        if (stop - cursor >= width && stop - cursor > (best?.let { it.right - it.left } ?: 0)) {
            best = CatLane(cursor, stop, bottom, height, width, hopRoom)
        }
        cursor = maxOf(cursor, item.right + padding)
    }
    if (end - cursor >= width && end - cursor > (best?.let { it.right - it.left } ?: 0)) {
        best = CatLane(cursor, end, bottom, height, width, hopRoom)
    }
    return best
}

private class IslandCat(
    host: View,
    private val atlas: PetAtlas,
    private val enteredAt: Long,
    private val roaming: IslandPetRoam?,
) : Drawable(), Runnable {
    private val host = WeakReference(host)
    private val paint = Paint()
    private val destination = RectF()
    private val visibleSprite = RectF()
    private var lane: CatLane? = null
    private var quiet = false
    private var reactedAt = 0L
    private val sleepMotion = atlas.available(PetMotion.Sleep)
    private val hopMotion = atlas.available(PetMotion.Jump, PetMotion.Wave)
    private val greetMotion = atlas.available(PetMotion.Wave, PetMotion.Jump)
    private val lookMotion = atlas.available(PetMotion.Review, PetMotion.Wait)
    private val rightMotion = atlas.available(PetMotion.WalkRight, PetMotion.Right, PetMotion.WalkLeft, PetMotion.Left, PetMotion.Run)
    private val leftMotion = atlas.available(PetMotion.WalkLeft, PetMotion.Left, PetMotion.WalkRight, PetMotion.Right, PetMotion.Run)


    val sheltering: Boolean get() = !quiet && roaming?.sheltering == true

    fun hit(x: Float, y: Float): Boolean =
        (if (roaming != null) visibleSprite else destination).contains(x, y) &&
            lane?.cutouts.orEmpty().none { it.contains(x.toInt(), y.toInt()) }

    fun react(x: Float) {
        val now = SystemClock.uptimeMillis()
        if (roaming == null) reactedAt = now else roaming.react(now, x < destination.centerX())
        invalidateSelf()
    }

    fun update(newLane: CatLane, quietMode: Boolean) {
        if (lane == newLane && quiet == quietMode) return
        lane = newLane
        if (quiet != quietMode) roaming?.reset(SystemClock.uptimeMillis())
        quiet = quietMode
        setBounds(
            minOf(newLane.left, newLane.shelter?.left ?: newLane.left, newLane.otherLane?.left ?: newLane.left),
            newLane.bottom - newLane.height - newLane.hopRoom,
            maxOf(newLane.right, newLane.shelter?.right ?: newLane.right, newLane.otherLane?.right ?: newLane.right),
            newLane.bottom,
        )
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val target = host.get() ?: return
        val floor = lane ?: return
        if (!target.canDrawPet() || target.display?.state != Display.STATE_ON) return
        val now = SystemClock.uptimeMillis()
        if (roaming != null) {
            drawRoaming(canvas, target, floor, roaming, now)
            return
        }
        val elapsed = now - enteredAt
        val travel = floor.right - floor.left - floor.spriteWidth
        val walking = !quiet && travel >= floor.height / 2
        val passTime = (travel * 65L / target.resources.displayMetrics.density).toLong().coerceAtLeast(800L)
        val halfCycle = passTime + 2_600L
        val time = elapsed % halfCycle
        val right = elapsed / halfCycle % 2L == 0L
        val fraction = (time.toFloat() / passTime).coerceIn(0f, 1f)
        val offset = when {
            !walking -> travel / 2f
            right -> travel * fraction
            else -> travel * (1f - fraction)
        }
        val moving = walking && time < passTime
        val reactionTime = now - reactedAt
        val reacting = !quiet && reactedAt != 0L && reactionTime < 950L
        val idleActionTime = if (walking) time - passTime else elapsed % 12_000L
        val idleAction = when {
            walking && idleActionTime >= 900L && elapsed / halfCycle % 3L == 2L -> PetMotion.Review
            walking && idleActionTime >= 600L && elapsed / halfCycle % 4L == 3L -> PetMotion.Wave
            !walking && idleActionTime >= 10_500L -> if (elapsed / 12_000L % 2L == 0L) PetMotion.Wait else PetMotion.Wave
            else -> PetMotion.Idle
        }
        val motion = when {
            quiet -> PetMotion.Idle
            reacting -> PetMotion.Wave
            moving -> if (right) PetMotion.Right else PetMotion.Left
            else -> idleAction.takeIf(atlas::hasMotion) ?: PetMotion.Idle
        }
        val left = floor.left + offset
        val inset = if (reacting) {
            (kotlin.math.sin(reactionTime / 950.0 * Math.PI) * minOf(floor.height, floor.spriteWidth) * 0.10).toFloat()
        } else 0f
        destination.set(left + inset, floor.bottom - floor.height + inset, left + floor.spriteWidth - inset, floor.bottom - inset)
        paint.alpha = (elapsed * 255 / FADE_TIME).coerceAtMost(255L).toInt()
        val nextFrame = atlas.draw(canvas, destination, motion, when {
            quiet -> null
            reacting -> reactionTime
            walking -> time
            else -> elapsed
        }, paint)

        target.removeCallbacks(this)
        val delay = when {
            elapsed < FADE_TIME -> 32L
            quiet -> return
            reacting -> minOf(nextFrame ?: MOTION_DELAY, MOTION_DELAY, 950L - reactionTime)
            moving -> minOf(nextFrame ?: Long.MAX_VALUE, MOTION_DELAY, passTime - time)
            walking -> minOf(nextFrame ?: Long.MAX_VALUE, halfCycle - time)
            else -> minOf(nextFrame ?: Long.MAX_VALUE, if (idleActionTime < 10_500L) 10_500L - idleActionTime else 12_000L - idleActionTime)
        }.coerceAtLeast(16L)
        target.postDelayed(this, delay)
    }

    private fun drawRoaming(canvas: Canvas, target: View, floor: CatLane, roam: IslandPetRoam, now: Long) {
        if (!quiet) {
            roam.advance(now, floor.positionScale / target.resources.displayMetrics.density, floor.hideout, floor.otherHideout)
        }
        val lift = if (quiet) 0f else floor.hopRoom * roam.lifting
        val offset = when {
            quiet -> floor.travel * 0.5f
            floor.travel == 0 && roam.cameraOnRight == null -> 0f
            else -> floor.positionScale * roam.position
        }
        val left = floor.left + offset
        val bottom = floor.bottom - lift
        destination.set(left, bottom - floor.height, left + floor.spriteWidth, bottom)
        visibleSprite.set(destination)
        val cameraOnRight = roam.cameraOnRight == true
        val edge = floor.shelter?.takeIf { sheltering }?.let { if (cameraOnRight) it.left else it.right }
        if (edge != null) {
            // Mask the far side too, so a wide sprite can disappear behind a narrow lens.
            if (cameraOnRight) visibleSprite.right = minOf(visibleSprite.right, edge.toFloat())
            else visibleSprite.left = maxOf(visibleSprite.left, edge.toFloat())
        }
        if (!quiet && !roam.visible) visibleSprite.setEmpty()
        val motion = when {
            quiet -> sleepMotion
            roam.action == IslandPetRoam.Action.Hop || roam.action == IslandPetRoam.Action.HideJump ||
                roam.action == IslandPetRoam.Action.HideExit -> hopMotion
            roam.action == IslandPetRoam.Action.Greet -> greetMotion
            roam.action == IslandPetRoam.Action.Look || roam.peeking -> lookMotion
            roam.action == IslandPetRoam.Action.Walk && roam.facingRight -> rightMotion
            roam.action == IslandPetRoam.Action.Walk -> leftMotion
            else -> PetMotion.Idle
        }

        val elapsed = now - enteredAt
        paint.alpha = (elapsed * 255 / FADE_TIME).coerceIn(0L, 255L).toInt()
        val mirrored = roam.action == IslandPetRoam.Action.Walk && when (motion) {
            PetMotion.Right, PetMotion.WalkRight, PetMotion.Run -> !roam.facingRight
            PetMotion.Left, PetMotion.WalkLeft -> roam.facingRight
            else -> false
        }
        var frameDelay: Long? = null
        if (!visibleSprite.isEmpty) {
            canvas.save()
            if (edge != null) canvas.clipRect(visibleSprite)
            floor.cutouts.forEach { canvas.clipOutRect(it) }
            if (mirrored) canvas.scale(-1f, 1f, destination.centerX(), destination.centerY())
            val direction = if (cameraOnRight) -1f else 1f
            if (quiet || !roam.peeking || !atlas.drawLook(canvas, destination, petLookDirection(direction, -0.3f), paint)) {
                frameDelay = atlas.draw(canvas, destination, motion, if (quiet) null else roam.elapsed, paint)
            }
            canvas.restore()
        }

        target.removeCallbacks(this)
        if (elapsed < FADE_TIME) {
            target.postDelayed(this, 32)
        } else if (!quiet) {
            val positionDelay = if (roam.moving) 34L else Long.MAX_VALUE
            val delay = minOf(frameDelay ?: Long.MAX_VALUE, positionDelay, roam.remaining).coerceAtLeast(16L)
            target.postDelayed(this, delay)
        }
    }

    override fun run() {
        val target = host.get() ?: return
        if (target.canDrawPet() && target.display?.state == Display.STATE_ON) {
            invalidateSelf()
        }
    }

    fun stop() {
        host.get()?.removeCallbacks(this)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Required by Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private companion object {
        const val FADE_TIME = 160L
        const val MOTION_DELAY = 50L
    }
}
