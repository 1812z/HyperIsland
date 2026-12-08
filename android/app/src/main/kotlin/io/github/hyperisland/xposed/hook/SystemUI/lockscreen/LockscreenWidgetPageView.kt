package io.github.hyperisland.xposed.hook.SystemUI.lockscreen

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserManager
import android.view.ViewOutlineProvider
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.hyperisland.R
import io.github.hyperisland.xposed.ConfigManager
import java.lang.reflect.Proxy
import java.util.ArrayList
import kotlin.math.roundToInt

/**
 * Lock-screen widget page hosted inside the SystemUI process.
 *
 * SystemUI already holds `android.permission.BIND_APPWIDGET`, so it can create an [AppWidgetHost]
 * directly; a separate app/Activity would be blocked by widget bind restrictions. The view is added
 * as a child of `MiuiKeyguardMoveLeftViewContainer`, which the stock keyguard gesture pipeline
 * translates, blurs and dims frame-by-frame. Only the explicit long-press reorder gesture animates
 * a widget cell locally; page swipes continue to use the stock translation path.
 */
internal class LockscreenWidgetPageView(context: Context) : FrameLayout(context) {

    private val appWidgetManager: AppWidgetManager = AppWidgetManager.getInstance(context)
    private val widgetHost = AppWidgetHost(context, HOST_ID)
    private val userManager = context.getSystemService(UserManager::class.java)
    private val store = WidgetStore(context)
    private val cells = ArrayList<WidgetCell>()
    private val column: GridLayout
    private val scroll: ScrollView
    private val emptyHint: TextView
    private val addButton: TextView
    private var deleteZone: TextView? = null
    private var deleteZoneDanger = false
    private var listening = false
    private var widgetDragActive = false
    private var pendingOrder: MutableList<WidgetCell>? = null
    private var pendingDragIndex = -1
    private val dragClipStates = ArrayList<Triple<ViewGroup, Boolean, Boolean>>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val unlockRetry = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || !listening) return
            if (widgetsReady()) {
                runCatching { widgetHost.startListening() }
                loadWidgets()
            } else {
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val density = resources.displayMetrics.density

    private val widgetPicker = LockscreenWidgetPicker(
        this, appWidgetManager, ::widgetsReady, ::addWidget, ::dp, ::isDarkMode,
        ::primaryTextColor, ::secondaryTextColor, ::roundedBackground, ::circle,
    )
    private val gestures by lazy {
        LockscreenWidgetGestures(
            context, scroll, { widgetPicker.isVisible }, { widgetDragActive }, ::dp,
            dispatchToChildren = { event -> super.dispatchTouchEvent(event) },
            requestParentDisallowIntercept = { disallow -> super.requestDisallowInterceptTouchEvent(disallow) },
        )
    }

    init {
        applyPageBackground()
        // Keep the touch stream even when DOWN lands on page background or header whitespace.
        // Horizontal gestures explicitly return false after classification to reach SystemUI.
        isClickable = true
        isFocusable = false
        clipChildren = false
        clipToPadding = false

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(38f), dp(38f), dp(16f), dp(8f))
        }
        val title = TextView(context).apply {
            text = ConfigManager.getString(KEY_TITLE, defaultPageTitle(context))
            setTextColor(primaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        addButton = TextView(context).apply {
            text = "+"
            setTextColor(primaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            gravity = Gravity.CENTER
            background = circle(Color.argb(46, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply { marginEnd = dp(10f) }
            setOnClickListener { widgetPicker.showPicker() }
        }
        header.addView(title)
        header.addView(addButton)

        emptyHint = TextView(context).apply {
            text = EMPTY_HINT
            setTextColor(secondaryTextColor())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(dp(24f), dp(56f), dp(24f), dp(56f))
        }

        column = GridLayout(context).apply {
            columnCount = GRID_COLUMNS
            orientation = GridLayout.HORIZONTAL
            useDefaultMargins = false
            alignmentMode = GridLayout.ALIGN_BOUNDS
            clipChildren = false
            clipToPadding = false
            setPadding(dp(16f), dp(4f), dp(16f), dp(48f))
            addView(
                emptyHint,
                GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, GRID_COLUMNS),
                ),
            )
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(header, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
            addView(column, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ))
        }

        scroll = ScrollView(context).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        deleteZone = TextView(context).apply {
            text = "×"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            gravity = Gravity.CENTER
            alpha = 0f
            scaleX = 0.72f
            scaleY = 0.72f
            visibility = INVISIBLE
            elevation = dp(12f).toFloat()
            background = circle(Color.argb(220, 90, 90, 96))
            contentDescription = "拖到这里删除小组件"
        }.also { zone ->
            addView(zone, LayoutParams(dp(64f), dp(64f)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(30f)
            })
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (listening) return
        listening = true
        if (widgetsReady()) {
            runCatching { widgetHost.startListening() }
            loadWidgets()
        } else {
            emptyHint.visibility = VISIBLE
            mainHandler.postDelayed(unlockRetry, 1000L)
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        restoreDragClipping()
        hideDeleteZone(immediate = true)
        widgetPicker.restoreImeWindow()
        if (!listening) return
        listening = false
        runCatching { widgetHost.stopListening() }
        mainHandler.removeCallbacksAndMessages(null)
        gestures.onDetach()
    }

    private fun allowDragOutsideViewport(cell: WidgetCell) {
        restoreDragClipping()
        var ancestor = cell.parent
        while (ancestor is ViewGroup) {
            dragClipStates += Triple(ancestor, ancestor.clipChildren, ancestor.clipToPadding)
            ancestor.clipChildren = false
            ancestor.clipToPadding = false
            ancestor = ancestor.parent
        }
    }

    private fun restoreDragClipping() {
        dragClipStates.forEach { (view, children, padding) ->
            view.clipChildren = children
            view.clipToPadding = padding
        }
        dragClipStates.clear()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = gestures.dispatchTouchEvent(event)

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // A vertical scroll must stay inside this page; a horizontal swipe must remain visible
        // to the stock KeyguardMoveHelper; a long-press drag owns the stream until it ends.
        if (widgetDragActive || gestures.verticalGesture) {
            super.requestDisallowInterceptTouchEvent(true)
        } else {
            // RemoteViews may ask to keep the stream, but the page has not established a drag.
            // Let SystemUI see horizontal swipes until a vertical scroll is confirmed.
            super.requestDisallowInterceptTouchEvent(false)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPageBackground()
        cells.forEach {
            refreshHostView(it)
            it.applyCardBackground()
        }
        rebuildGrid()
    }

    private fun refreshHostView(cell: WidgetCell) {
        val info = safeAppWidgetInfo(cell.appWidgetId) ?: return
        val replacement = runCatching {
            widgetHost.createView(context, cell.appWidgetId, info)
        }.getOrNull() ?: return
        normalizeHostView(replacement)
        replacement.clipToOutline = true
        replacement.outlineProvider = roundedOutline(dp(22f).toFloat())
        cell.removeView(cell.hostView)
        cell.hostView = replacement
        cell.addView(replacement, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configureWidgetInteraction(replacement)
        cell.materialView.visibility = INVISIBLE
        cell.updateFallbackBackground(replacement)
        WidgetMaterialEffect.apply(replacement)
        replacement.requestLayout()
        replacement.invalidate()
    }

    private fun normalizeHostView(hostView: AppWidgetHostView) {
        if (hostView.paddingLeft != 0 || hostView.paddingTop != 0 ||
            hostView.paddingRight != 0 || hostView.paddingBottom != 0
        ) {
            hostView.setPadding(0, 0, 0, 0)
        }
    }

    private fun applyPageBackground() {
        // Keep the stock negative-page blur visible behind the widgets.
        background = null
    }

    private fun isDarkMode(): Boolean =
        resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES

    private fun primaryTextColor(): Int = if (isDarkMode()) Color.WHITE else Color.rgb(28, 28, 30)

    private fun defaultPageTitle(context: Context): String = runCatching {
        context.createPackageContext(
            "io.github.hyperisland",
            Context.CONTEXT_IGNORE_SECURITY,
        ).getString(R.string.lockscreen_widgets)
    }.getOrDefault("Widgets")

    private fun secondaryTextColor(): Int = if (isDarkMode()) {
        Color.argb(155, 255, 255, 255)
    } else {
        Color.argb(155, 28, 28, 30)
    }

    // ── Widget lifecycle ──────────────────────────────────────────────────────

    private fun loadWidgets() {
        if (!widgetsReady()) {
            mainHandler.removeCallbacks(unlockRetry)
            mainHandler.postDelayed(unlockRetry, 1000L)
            return
        }
        column.removeAllViews()
        cells.clear()
        store.ids().forEach { id ->
            val info = safeAppWidgetInfo(id)
            if (info == null) {
                store.remove(id)
            } else {
                attachExisting(id, info)
            }
        }
        rebuildGrid()
        LockscreenWidgetPageHook.runtimeLog { "widget cells loaded=${cells.size}" }
    }

    private fun attachExisting(appWidgetId: Int, info: AppWidgetProviderInfo) {
        val hostView = runCatching { widgetHost.createView(context, appWidgetId, info) }
            .getOrNull() ?: return
        addCell(appWidgetId, info, hostView, persist = false)
    }

    private fun addWidget(info: AppWidgetProviderInfo) {
        if (!widgetsReady()) return
        val provider = info.provider ?: return
        val appWidgetId = runCatching { widgetHost.allocateAppWidgetId() }.getOrElse { return }
        val bound = runCatching {
            appWidgetManager.bindAppWidgetIdIfAllowed(appWidgetId, provider)
        }.getOrElse { false }
        if (!bound) {
            runCatching { widgetHost.deleteAppWidgetId(appWidgetId) }
            return
        }
        val hostView = runCatching { widgetHost.createView(context, appWidgetId, info) }.getOrNull()
        if (hostView == null) {
            runCatching { widgetHost.deleteAppWidgetId(appWidgetId) }
            return
        }
        addCell(appWidgetId, info, hostView, persist = true)
        launchConfigureIfNeeded(appWidgetId, info)
    }

    private fun addCell(
        appWidgetId: Int,
        info: AppWidgetProviderInfo,
        hostView: AppWidgetHostView,
        persist: Boolean,
    ) {
        val cell = WidgetCell(appWidgetId)
        cell.hostView = hostView
        val metrics = widgetMetrics(info)
        val cardPadding = dp(8f)
        cell.setPadding(cardPadding, cardPadding, cardPadding, cardPadding)
        normalizeHostView(hostView)
        hostView.clipToOutline = true
        hostView.outlineProvider = roundedOutline(dp(22f).toFloat())
        cell.addView(hostView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        configureWidgetInteraction(hostView)
        cell.materialView.visibility = INVISIBLE
        cell.updateFallbackBackground(hostView)
        WidgetMaterialEffect.apply(hostView)
        cell.applyCardBackground()
        cell.spanX = metrics.spanX
        cell.spanY = metrics.spanY
        cells.add(cell)
        rebuildGrid()
        if (persist) persistOrder()
        refreshEmptyState()
    }

    /**
     * Route only activity PendingIntents through SystemUI's keyguard-aware starter. Returning
     * false for broadcasts/services is intentional: media controls and other inline widget
     * actions must keep the normal RemoteViews path and work without opening an app.
     */
    private fun configureWidgetInteraction(hostView: AppWidgetHostView) {
        runCatching {
            val handlerClass = Class.forName("android.widget.RemoteViews\$InteractionHandler")
            val setter = AppWidgetHostView::class.java.getMethod(
                "setInteractionHandler",
                handlerClass,
            )
            val handler = Proxy.newProxyInstance(
                handlerClass.classLoader,
                arrayOf(handlerClass),
            ) { proxy, method, args ->
                // Object methods must not be answered with `false` — RemoteViews/framework code
                // calls hashCode/equals/toString on the handler and would get a ClassCastException.
                if (method.declaringClass == Any::class.java) {
                    when (method.name) {
                        "hashCode" -> System.identityHashCode(proxy)
                        "equals" -> proxy === args?.firstOrNull()
                        "toString" -> "HyperIslandWidgetInteractionHandler"
                        else -> null
                    }
                } else if (method.name != "onInteraction" || args == null || args.size < 2) {
                    false
                } else {
                    val view = args[0] as? android.view.View
                    val pendingIntent = args[1] as? PendingIntent
                    if (view == null || pendingIntent == null) false
                    else LockscreenWidgetPageHook.handleWidgetInteraction(view, pendingIntent, args.getOrNull(2))
                }
            }
            setter.invoke(hostView, handler)
            LockscreenWidgetPageHook.runtimeLog { "widget interaction handler installed" }
        }.onFailure {
            LockscreenWidgetPageHook.runtimeLog { "widget interaction handler unavailable: ${it.message}" }
        }
    }

    private fun removeCell(cell: WidgetCell) {
        if (!cells.remove(cell)) return
        column.removeView(cell)
        runCatching { widgetHost.deleteAppWidgetId(cell.appWidgetId) }
        rebuildGrid()
        persistOrder()
        refreshEmptyState()
    }

    private fun launchConfigureIfNeeded(appWidgetId: Int, info: AppWidgetProviderInfo) {
        val configure = info.configure ?: return
        runCatching {
            context.startActivity(
                Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE).apply {
                    component = configure
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }
    }

    private fun persistOrder() {
        store.save(cells.map { it.appWidgetId })
    }

    private fun refreshEmptyState() {
        emptyHint.visibility = if (cells.isEmpty()) VISIBLE else GONE
    }

    private fun rebuildGrid() {
        column.removeAllViews()
        val slots = computeGridSlots(cells)
        cells.forEach { cell ->
            val slot = slots[cell] ?: return@forEach
            val unit = widgetCellWidth()
            val gap = dp(8f)
            column.addView(
                cell,
                gridParams(
                    cell.spanX,
                    cell.spanY,
                    unit * cell.spanX + gap * (cell.spanX - 1),
                    unit * cell.spanY + gap * (cell.spanY - 1),
                    slot,
                ),
            )
        }
        column.addView(
            emptyHint,
            GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, GRID_COLUMNS),
            ),
        )
        refreshEmptyState()
    }

    private fun gridParams(
        spanX: Int,
        spanY: Int,
        width: Int,
        height: Int,
        slot: Pair<Int, Int>,
    ) =
        GridLayout.LayoutParams(
            GridLayout.spec((slot.second - column.paddingTop) / (widgetCellWidth() + dp(8f)), spanY),
            GridLayout.spec((slot.first - column.paddingLeft) / (widgetCellWidth() + dp(8f)), spanX),
        ).apply {
            this.width = width
            this.height = height
            rightMargin = dp(8f)
            bottomMargin = dp(8f)
        }

    private fun reorderByDrag(cell: WidgetCell, rawX: Float, rawY: Float) {
        val order = pendingOrder ?: return
        val from = pendingDragIndex
        if (from < 0) return
        val slots = computeGridSlots(order)
        val location = IntArray(2).also(column::getLocationOnScreen)
        val draggedLeft = location[0] + cell.left + cell.translationX
        val draggedTop = location[1] + cell.top + cell.translationY
        val targetCell = order.asSequence().filter { it !== cell }.mapNotNull { candidate ->
            val slot = slots[candidate] ?: return@mapNotNull null
            val left = (location[0] + slot.first).toFloat()
            val top = (location[1] + slot.second).toFloat()
            val overlapX = (minOf(draggedLeft + cell.width, left + candidate.width) -
                maxOf(draggedLeft, left)).coerceAtLeast(0f)
            val overlapY = (minOf(draggedTop + cell.height, top + candidate.height) -
                maxOf(draggedTop, top)).coerceAtLeast(0f)
            val overlap = overlapX * overlapY
            if (overlap > candidate.width * candidate.height * 0.35f) candidate to overlap else null
        }.maxByOrNull { it.second }?.first ?: return
        val target = order.indexOf(targetCell)
        if (target < 0 || target == from) return
        val insertion = if (cell.spanX == GRID_COLUMNS) {
            val targetRow = slots[targetCell]?.second
            val rowIndices = order.indices.filter { index ->
                order[index] !== cell && slots[order[index]]?.second == targetRow
            }
            if (rawY >= gestures.pageDownY) (rowIndices.maxOrNull() ?: target) + 1
            else rowIndices.minOrNull() ?: target
        } else {
            if (target > from) target + 1 else target
        }
        order.removeAt(from)
        val adjusted = if (insertion > from) insertion - 1 else insertion
        if (adjusted == from) {
            order.add(from, cell)
            return
        }
        order.add(adjusted.coerceIn(0, order.size), cell)
        pendingDragIndex = adjusted.coerceIn(0, order.lastIndex)
        animateAvoidance(cell)
    }

    private fun computeGridSlots(order: List<WidgetCell>): HashMap<WidgetCell, Pair<Int, Int>> {
        val result = HashMap<WidgetCell, Pair<Int, Int>>()
        val occupied = ArrayList<BooleanArray>()
        fun fits(row: Int, col: Int, w: Int, h: Int): Boolean {
            if (col + w > GRID_COLUMNS) return false
            while (occupied.size < row + h) occupied += BooleanArray(GRID_COLUMNS)
            for (r in row until row + h) for (c in col until col + w) if (occupied[r][c]) return false
            return true
        }
        order.forEach { item ->
            var row = 0
            var col = 0
            while (!fits(row, col, item.spanX, item.spanY)) {
                col++
                if (col >= GRID_COLUMNS) { col = 0; row++ }
            }
            while (occupied.size < row + item.spanY) occupied += BooleanArray(GRID_COLUMNS)
            for (r in row until row + item.spanY) for (c in col until col + item.spanX) occupied[r][c] = true
            result[item] = column.paddingLeft + col * (widgetCellWidth() + dp(8f)) to
                column.paddingTop + row * (widgetCellWidth() + dp(8f))
        }
        return result
    }

    private fun widgetCellWidth(): Int {
        val contentWidth = resources.displayMetrics.widthPixels - dp(32f)
        return ((contentWidth - dp(8f) * 3) / GRID_COLUMNS).coerceAtLeast(dp(48f))
    }

    private fun animateAvoidance(dragged: WidgetCell) {
        val order = pendingOrder ?: return
        val slots = computeGridSlots(order)
        // The actual GridLayout hierarchy stays untouched for the entire touch stream.
        // Only siblings move to their provisional slots; this cannot cancel the drag target.
        order.forEach { item ->
            if (item === dragged) return@forEach
            val slot = slots[item] ?: return@forEach
            item.animate().cancel()
            item.animate()
                .translationX((slot.first - item.left).toFloat())
                .translationY((slot.second - item.top).toFloat())
                .setDuration(180L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.4f))
                .start()
        }
    }


    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun widgetsReady(): Boolean =
        runCatching { userManager?.isUserUnlocked == true }.getOrDefault(false)

    internal fun acceptsPageGesture(): Boolean = widgetsReady()

    internal fun isPickerVisible(): Boolean = widgetPicker.isVisible

    private fun safeAppWidgetInfo(appWidgetId: Int): AppWidgetProviderInfo? {
        if (!widgetsReady()) return null
        return runCatching { appWidgetManager.getAppWidgetInfo(appWidgetId) }.getOrNull()
    }

    private fun dp(value: Float): Int = (value * density).roundToInt().coerceAtLeast(1)

    private fun widgetMetrics(info: AppWidgetProviderInfo?): WidgetMetrics {
        if (info == null) return WidgetMetrics(dp(48f), dp(48f), 1, 1)
        val contentWidth = resources.displayMetrics.widthPixels - dp(32f)
        val gap = dp(8f)
        val cellWidth = ((contentWidth - gap * 3) / 4).coerceAtLeast(dp(48f))
        val cellHeight = cellWidth
        val spanX = widgetSpan(info.minWidth, 4)
        val spanY = widgetSpan(info.minHeight, 4)
        val width = cellWidth * spanX + gap * (spanX - 1)
        val height = cellHeight * spanY + gap * (spanY - 1)
        return WidgetMetrics(width, height, spanX, spanY)
    }

    /** Android launcher convention: one cell is 70dp with 30dp widget padding. */
    private fun widgetSpan(minSizePx: Int, maxSpan: Int): Int =
        kotlin.math.ceil((minSizePx + dp(30f)) / (dp(70f).toFloat())).toInt()
            .coerceIn(1, maxSpan)

    private fun roundedBackground(color: Int, radius: Float): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
        }

    private fun roundedOutline(radius: Float): ViewOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: android.graphics.Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
    }

    private fun circle(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun showDeleteZone() {
        val zone = deleteZone ?: return
        zone.animate().cancel()
        zone.visibility = VISIBLE
        zone.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f)).start()
    }

    private fun hideDeleteZone(immediate: Boolean = false) {
        val zone = deleteZone ?: return
        deleteZoneDanger = false
        zone.animate().cancel()
        if (immediate) {
            zone.alpha = 0f
            zone.scaleX = 0.72f
            zone.scaleY = 0.72f
            zone.visibility = INVISIBLE
        } else {
            zone.animate().alpha(0f).scaleX(0.72f).scaleY(0.72f).setDuration(160L)
                .withEndAction { zone.visibility = INVISIBLE }.start()
        }
    }

    private fun isOverDeleteZone(rawX: Float, rawY: Float): Boolean {
        val zone = deleteZone ?: return false
        if (zone.visibility != VISIBLE || zone.alpha < 0.5f) return false
        val location = IntArray(2).also(zone::getLocationOnScreen)
        return rawX >= location[0] && rawX <= location[0] + zone.width &&
            rawY >= location[1] && rawY <= location[1] + zone.height
    }

    private fun updateDeleteZone(rawX: Float, rawY: Float) {
        val over = isOverDeleteZone(rawX, rawY)
        if (over == deleteZoneDanger) return
        deleteZoneDanger = over
        val zone = deleteZone ?: return
        val from = if (over) Color.argb(220, 90, 90, 96) else Color.rgb(90, 90, 96)
        val to = if (over) Color.rgb(220, 55, 58) else Color.argb(220, 90, 90, 96)
        val drawable = zone.background as? GradientDrawable ?: return
        ValueAnimator.ofObject(ArgbEvaluator(), from, to).apply {
            duration = 180L
            addUpdateListener { drawable.setColor(it.animatedValue as Int) }
            start()
        }
        zone.animate().scaleX(if (over) 1.14f else 1f).scaleY(if (over) 1.14f else 1f)
            .setDuration(160L).start()
    }

    private inner class WidgetCell(val appWidgetId: Int) : FrameLayout(context) {
        lateinit var hostView: AppWidgetHostView
        val materialView = View(context)
        var spanX: Int = 1
        var spanY: Int = 1
        private var dragOriginX = 0f
        private var dragOriginY = 0f
        private var dragging = false
        var reorderPending = false
        private var movedAfterLongPress = false
        private var longPressTriggered = false
        private var gestureCancelled = false
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var downX = 0f
        private var downY = 0f
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val materialBackground = WidgetMaterialBackground { isDarkMode() }
        private val longPressRunnable = Runnable {
            if (!isAttachedToWindow || longPressTriggered || gestures.horizontalGesture || gestureCancelled ||
                kotlin.math.hypot(lastRawX - downX, lastRawY - downY) > touchSlop
            ) return@Runnable
            LockscreenWidgetPageHook.clearWidgetClick()
            longPressTriggered = true
            dragOriginX = downX
            dragOriginY = downY
            dragging = true
            movedAfterLongPress = false
            startDrag()
            requestDisallowInterceptTouchEvent(true)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            cancelChildTouch()
        }

        init {
            addView(materialView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            applyCardBackground()
            isClickable = true
        }

        fun applyCardBackground() {
            background = null
            if (materialView.background !== materialBackground) {
                materialView.background = materialBackground
            }
            materialView.clipToOutline = true
            materialView.outlineProvider = roundedOutline(dp(22f).toFloat())
            clipToOutline = true
            outlineProvider = roundedOutline(dp(22f).toFloat())
            materialBackground.invalidateSelf()
        }

        fun updateFallbackBackground(hostView: AppWidgetHostView) {
            // A system-material widget owns its own translucent surface. Keeping the local
            // fallback underneath it makes HyperOS blur that fallback again and darkens it.
            val frame = hostView.findViewById<View>(android.R.id.widget_frame)
            val hasProviderSurface = frame?.background != null || hostView.background != null
            if (hasProviderSurface) materialView.visibility = INVISIBLE
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            normalizeHostView(hostView)
            applyCardBackground()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = false

        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (longPressTriggered) return onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    lastRawX = downX
                    lastRawY = downY
                    gestureCancelled = false
                    longPressTriggered = false
                    // RemoteViews may dispatch PendingIntent.send synchronously while the
                    // ACTION_UP event is being delivered. Arm before the child sees the stream.
                    LockscreenWidgetPageHook.markWidgetClick()
                    postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (kotlin.math.abs(dx) > touchSlop && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.15f) {
                        removeCallbacks(longPressRunnable)
                        LockscreenWidgetPageHook.clearWidgetClick()
                        gestureCancelled = true
                        return super.dispatchTouchEvent(ev)
                    }
                    if (kotlin.math.abs(dy) > touchSlop) {
                        removeCallbacks(longPressRunnable)
                        LockscreenWidgetPageHook.clearWidgetClick()
                        gestureCancelled = true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    gestureCancelled = true
                }
            }
            val handled = super.dispatchTouchEvent(ev)
            // RemoteViews posts the click (and therefore PendingIntent.send) rather than running
            // it inline, so drop the marker only after that queued work has had a chance to run.
            when (ev.actionMasked) {
                MotionEvent.ACTION_UP ->
                    postDelayed(
                        { LockscreenWidgetPageHook.clearWidgetClick() },
                        LockscreenWidgetPageHook.WIDGET_CLICK_CLEAR_DELAY_MS,
                    )
                MotionEvent.ACTION_CANCEL -> LockscreenWidgetPageHook.clearWidgetClick()
            }
            return handled
        }

        private fun cancelChildTouch() {
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            hostView.dispatchTouchEvent(cancel)
            cancel.recycle()
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragOriginX = ev.rawX
                    dragOriginY = ev.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!longPressTriggered) return true
                    if (!movedAfterLongPress &&
                        kotlin.math.hypot(ev.rawX - downX, ev.rawY - downY) < dp(6f)
                    ) return true
                    movedAfterLongPress = true
                    translationX = ev.rawX - dragOriginX
                    translationY = ev.rawY - dragOriginY
                    updateDeleteZone(ev.rawX, ev.rawY)
                    if (!deleteZoneDanger) reorderByDrag(this, ev.rawX, ev.rawY)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPressRunnable)
                    if (dragging) {
                        val delete = ev.actionMasked == MotionEvent.ACTION_UP && deleteZoneDanger
                        finishDrag(ev.actionMasked == MotionEvent.ACTION_UP, delete)
                    }
                    longPressTriggered = false
                    dragging = false
                    movedAfterLongPress = false
                    requestDisallowInterceptTouchEvent(false)
                }
            }
            return true
        }

        private fun startDrag() {
            dragging = true
            widgetDragActive = true
            allowDragOutsideViewport(this)
            pendingOrder = cells.toMutableList()
            pendingDragIndex = cells.indexOf(this)
            showDeleteZone()
            translationZ = dp(16f).toFloat()
            animate().cancel()
            animate()
                .scaleX(0.94f)
                .scaleY(0.94f)
                .setDuration(150L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
                .start()
        }

        private fun finishDrag(commit: Boolean, delete: Boolean = false) {
            widgetDragActive = false
            if (delete) {
                hideDeleteZone()
                animate().cancel()
                animate().alpha(0f).scaleX(0.72f).scaleY(0.72f)
                    .setDuration(180L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(1.4f))
                    .withEndAction {
                        alpha = 1f
                        scaleX = 1f
                        scaleY = 1f
                        removeCell(this)
                    }
                    .start()
                pendingOrder = null
                pendingDragIndex = -1
                restoreDragClipping()
                return
            }
            hideDeleteZone()
            val order = pendingOrder
            val targetSlot = if (commit && order != null) computeGridSlots(order)[this] else null
            if (!commit) {
                pendingOrder = cells.toMutableList()
                animateAvoidance(this)
            }
            animate().cancel()
            animate()
                .scaleX(1f)
                .scaleY(1f)
                .translationX((targetSlot?.first ?: left) - left.toFloat())
                .translationY((targetSlot?.second ?: top) - top.toFloat())
                .setDuration(180L)
                .setInterpolator(android.view.animation.DecelerateInterpolator(1.4f))
                .withEndAction {
                    translationZ = 0f
                    if (commit && order != null) {
                        cells.clear()
                        cells.addAll(order)
                        rebuildGrid()
                        persistOrder()
                    }
                    cells.forEach { item ->
                        item.animate().cancel()
                        item.translationX = 0f
                        item.translationY = 0f
                    }
                    pendingOrder = null
                    pendingDragIndex = -1
                    restoreDragClipping()
                }
                .start()
        }
    }

    private class WidgetStore(context: Context) {
        private val prefs: SharedPreferences =
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        fun ids(): List<Int> = prefs.getString(KEY_IDS, null)
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            .orEmpty()

        fun save(ids: List<Int>) {
            prefs.edit().putString(KEY_IDS, ids.joinToString(",")).apply()
        }

        fun remove(appWidgetId: Int) {
            save(ids().filterNot { it == appWidgetId })
        }
    }

    companion object {
        private const val GRID_COLUMNS = 4
        private const val HOST_ID = 0x4849534C
        private const val PREFS_NAME = "hyperisland_lockscreen_widgets"
        private const val KEY_IDS = "widget_ids"
        const val PAGE_TAG = "hyperisland_lockscreen_widget_page"
        private const val KEY_TITLE = "pref_lockscreen_negative_page_title"
        private const val EMPTY_HINT = "还没有小组件\n点击右上角 + 添加"
    }

    private data class WidgetMetrics(
        val width: Int,
        val height: Int,
        val spanX: Int,
        val spanY: Int,
    )
}
