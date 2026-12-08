package io.github.hyperisland.xposed.hook.SystemUI.lockscreen

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.VelocityTracker
import android.widget.ScrollView

internal class LockscreenWidgetGestures(
    private val context: Context,
    private val scroll: ScrollView,
    private val pickerVisible: () -> Boolean,
    private val widgetDragActive: () -> Boolean,
    private val dp: (Float) -> Int,
    private val dispatchToChildren: (MotionEvent) -> Boolean,
    private val requestParentDisallowIntercept: (Boolean) -> Unit,
) {
    fun onDetach() {
        pageVelocity?.recycle()
        pageVelocity = null
        touchInScroll = false
        touchInSystemGesture = false
        horizontalGesture = false
        horizontalForwarded = false
        verticalGesture = false
    }

    var horizontalGesture = false
        private set
    private var horizontalForwarded = false
    var verticalGesture = false
        private set
    private var pageDownX = 0f
    var pageDownY = 0f
        private set
    private var pageChildCancelled = false
    private var touchInScroll = false
    private var touchInSystemGesture = false
    private var scrollDownY = 0f
    private var pageVelocity: VelocityTracker? = null

    fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (pickerVisible()) {
            // The picker is a modal surface. Lock the complete stream at DOWN so the
            // keyguard pager cannot reclaim it when the finger crosses its gesture band.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                requestParentDisallowIntercept(true)
            }
            val handled = dispatchToChildren(event)
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) requestParentDisallowIntercept(false)
            return handled
        }
        if (widgetDragActive()) {
            val handled = dispatchToChildren(event)
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) resetPageGesture()
            return handled
        }
        if (verticalGesture && event.actionMasked != MotionEvent.ACTION_UP &&
            event.actionMasked != MotionEvent.ACTION_CANCEL
        ) return sendToScroll(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pageDownX = event.rawX
                pageDownY = event.rawY
                horizontalGesture = false
                verticalGesture = false
                pageChildCancelled = false
                // Classify gestures across the whole screen-backed page, including the header
                // and widget cards. Only the bottom system-gesture inset is excluded.
                // Leave the bottom gesture handle/nav strip to SystemUI. It must never start
                // the nested ScrollView, otherwise the white handle becomes unresponsive.
                touchInSystemGesture = event.rawY >= context.resources.displayMetrics.heightPixels - dp(80f)
                touchInScroll = !touchInSystemGesture
                if (touchInSystemGesture) {
                    // Do not dispatch the DOWN into ScrollView/RemoteViews. Returning false
                    // keeps the bottom edge gesture owned by the SystemUI root (the white
                    // handle), while all other regions remain eligible for page scrolling.
                    resetPageGesture()
                    return false
                }
                val scrollPosition = IntArray(2).also(scroll::getLocationOnScreen)
                scrollDownY = (event.rawY - scrollPosition[1])
                    .coerceIn(1f, (scroll.height - 2).coerceAtLeast(1).toFloat())
                pageVelocity?.recycle()
                pageVelocity = VelocityTracker.obtain().also { it.addMovement(event) }
                // Hold the full stream in the page until its direction is known. This prevents
                // the shade/header interceptor from stealing vertical moves in the upper half.
                // Horizontal confirmation below releases the parent for the stock pager.
                requestParentDisallowIntercept(true)
            }
            MotionEvent.ACTION_MOVE -> {
                pageVelocity?.addMovement(event)
                if (horizontalGesture) {
                    LockscreenWidgetPageHook.forwardHorizontal(event, pageDownX, pageDownY)
                    // The stock helper is fed directly below; dispatching this same event
                    // through the view tree would update the translation a second time and
                    // produces visible flicker while the finger is moving.
                    return true
                }
                if (!touchInScroll) return dispatchToChildren(event)
                val dx = event.rawX - pageDownX
                val dy = event.rawY - pageDownY
                if (kotlin.math.hypot(dx, dy) > touchSlop()) {
                    pageVelocity?.computeCurrentVelocity(1000)
                    val vx = kotlin.math.abs(pageVelocity?.xVelocity ?: 0f)
                    val vy = kotlin.math.abs(pageVelocity?.yVelocity ?: 0f)
                    val vertical = kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.1f ||
                        (vy > vx * 1.35f && kotlin.math.abs(dy) > touchSlop() / 2f)
                    val horizontal = kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.1f ||
                        (vx > vy * 1.35f && kotlin.math.abs(dx) > touchSlop() / 2f)
                    if (vertical && !horizontal) {
                        verticalGesture = true
                        cancelDescendantTouch(event)
                        requestParentDisallowIntercept(true)
                        sendToScroll(event, start = true)
                        return true
                    }
                    if (horizontal && !vertical) {
                        horizontalGesture = true
                        cancelDescendantTouch(event)
                        // Keep the ancestor out of this stream. Horizontal events are forwarded
                        // directly to KeyguardPanelViewInjector to avoid duplicate animation.
                        requestParentDisallowIntercept(true)
                        if (!horizontalForwarded) {
                            val down = MotionEvent.obtain(event).apply {
                                action = MotionEvent.ACTION_DOWN
                                setLocation(pageDownX, pageDownY)
                            }
                            LockscreenWidgetPageHook.forwardHorizontal(down, pageDownX, pageDownY)
                            down.recycle()
                            horizontalForwarded = true
                        }
                        LockscreenWidgetPageHook.forwardHorizontal(event, pageDownX, pageDownY)
                        // Keep forwarding the current event after releasing interception. The
                        // parent can now take over on the next dispatch pass without losing the
                        // first visible horizontal displacement.
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasVertical = verticalGesture
                val wasHorizontal = horizontalGesture
                if (wasVertical) sendToScroll(event)
                if (wasHorizontal && horizontalForwarded) {
                    LockscreenWidgetPageHook.forwardHorizontal(event, pageDownX, pageDownY)
                }
                resetPageGesture()
                if (wasVertical) return true
                if (wasHorizontal) return true
            }
        }
        return dispatchToChildren(event)
    }

    private fun resetPageGesture() {
        horizontalGesture = false
        verticalGesture = false
        pageChildCancelled = false
        touchInScroll = false
        touchInSystemGesture = false
        pageVelocity?.recycle()
        pageVelocity = null
        requestParentDisallowIntercept(false)
    }

    private fun sendToScroll(source: MotionEvent, start: Boolean = false): Boolean {
        val position = IntArray(2).also(scroll::getLocationOnScreen)
        if (start) {
            val down = MotionEvent.obtain(source).apply {
                action = MotionEvent.ACTION_DOWN
                setLocation(pageDownX - position[0], scrollDownY)
            }
            scroll.onTouchEvent(down)
            down.recycle()
        }
        val copy = MotionEvent.obtain(source).apply {
            setLocation(source.rawX - position[0], scrollDownY + source.rawY - pageDownY)
        }
        scroll.onTouchEvent(copy)
        copy.recycle()
        return true
    }

    private fun touchSlop(): Float = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private fun cancelDescendantTouch(source: MotionEvent) {
        if (pageChildCancelled) return
        pageChildCancelled = true
        val cancel = MotionEvent.obtain(source)
        cancel.action = MotionEvent.ACTION_CANCEL
        dispatchToChildren(cancel)
        cancel.recycle()
    }
}
