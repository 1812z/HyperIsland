package io.github.hyperisland.xposed.hook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import io.github.hyperisland.utils.PrivacyIslandSide
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal enum class PrivacyDotHost { KEEP_ISLAND, INDEPENDENT_ISLAND, OTHER }

/**
 * 隐私圆点叠加层。
 *
 * 在选定侧靠近挖孔的位置显示一颗圆点，颜色取优先级最高的活跃权限。
 */
internal object PrivacyDotOverlay {

    private const val FALLBACK_DIAMETER_DP = 7f
    private const val MIN_DIAMETER_DP = 4f
    private const val MAX_DIAMETER_DP = 12f
    private const val MAX_AREAS = 128
    const val ANIMATION_DURATION_MS = 180L

    private data class Appearance(
        val color: Int,
        val side: PrivacyIslandSide,
        val primaryHost: PrivacyDotHost,
        val showOnOtherIslands: Boolean,
    )

    private data class Frame(val appearance: Appearance, val alpha: Float, val otherIslandsAlpha: Float)

    private var target: Appearance? = null
    private var frame: Frame? = null
    private var animator: ValueAnimator? = null
    private val colorEvaluator = ArgbEvaluator()
    private val dots = Collections.synchronizedMap(WeakHashMap<FrameLayout, WeakReference<PrivacyDotView>>())

    fun setColor(
        color: Int?,
        side: PrivacyIslandSide = PrivacyIslandSide.RIGHT,
        primaryHost: PrivacyDotHost = PrivacyDotHost.KEEP_ISLAND,
        showOnOtherIslands: Boolean = false,
    ) {
        val next = color?.let { Appearance(it, side, primaryHost, showOnOtherIslands) }
        if (target == next) return
        target = next
        transitionToTarget()
    }

    private fun transitionToTarget() {
        val previous = animator
        animator = null
        previous?.cancel()

        val current = frame
        val next = target
        if (current != null &&
            (current.appearance.side != next?.side || current.appearance.primaryHost != next.primaryHost)
        ) {
            // Finish fading the old dot before moving it.
            animate(current, current.copy(alpha = 0f, otherIslandsAlpha = 0f)) {
                drawFrame(null)
                transitionToTarget()
            }
        } else if (next != null) {
            animate(
                current ?: Frame(next, 0f, 0f),
                Frame(next, 1f, if (next.showOnOtherIslands) 1f else 0f),
            )
        }
    }

    private fun animate(from: Frame, to: Frame, finished: () -> Unit = {}) {
        if (from == to || !ValueAnimator.areAnimatorsEnabled()) {
            drawFrame(to)
            finished()
            return
        }
        val animation = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ANIMATION_DURATION_MS
            addUpdateListener {
                val fraction = it.animatedValue as Float
                val color = if (from.appearance.color == to.appearance.color) to.appearance.color
                    else colorEvaluator.evaluate(fraction, from.appearance.color, to.appearance.color) as Int
                drawFrame(
                    Frame(
                        to.appearance.copy(color = color),
                        from.alpha + (to.alpha - from.alpha) * fraction,
                        from.otherIslandsAlpha + (to.otherIslandsAlpha - from.otherIslandsAlpha) * fraction,
                    ),
                )
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator !== animation) return
                    animator = null
                    drawFrame(to)
                    finished()
                }
            })
        }
        animator = animation
        animation.start()
    }

    private fun drawFrame(next: Frame?) {
        if (frame == next) return
        frame = next
        updateDots()
    }

    private fun updateDots() {
        val snapshot = synchronized(dots) { dots.values.mapNotNull { it.get() } }
        snapshot.forEach { dot ->
            (dot.parent as? FrameLayout)?.let { parent -> apply(parent, dot, refreshSize = false) }
        }
    }

    fun attach(area: FrameLayout, side: PrivacyIslandSide, host: PrivacyDotHost?) {
        val dot = synchronized(dots) {
            val existing = dots[area]?.get()
            if (existing != null && existing.parent === area) {
                existing
            } else {
                if (dots.size >= MAX_AREAS && area !in dots) return
                PrivacyDotView(area.context, side).also { view ->
                    area.addView(view, FrameLayout.LayoutParams(1, 1))
                    dots[area] = WeakReference(view)
                }
            }
        }
        if (host != null) dot.host = host
        apply(area, dot)
    }

    private fun apply(area: FrameLayout, dot: PrivacyDotView, refreshSize: Boolean = true) {
        val current = frame
        if (current == null || current.appearance.side != dot.side) {
            dot.visibility = View.GONE
            return
        }
        val alpha = if (dot.host == current.appearance.primaryHost) current.alpha else current.otherIslandsAlpha
        if (alpha <= 0f) {
            dot.visibility = View.GONE
            return
        }

        if (refreshSize || dot.visibility != View.VISIBLE) updateSize(area, dot)
        dot.setDotColor(current.appearance.color)
        dot.alpha = alpha
        dot.visibility = View.VISIBLE
    }

    private fun updateSize(area: FrameLayout, dot: PrivacyDotView) {
        val density = area.resources.displayMetrics.density
        val diameter = resolveDiameter(area, density)
        val position = if (dot.side == PrivacyIslandSide.LEFT) Gravity.END else Gravity.START
        val gravity = position or Gravity.CENTER_VERTICAL
        val params = dot.layoutParams as FrameLayout.LayoutParams
        if (params.width != diameter || params.height != diameter || params.gravity != gravity) {
            params.width = diameter
            params.height = diameter
            params.gravity = gravity
            dot.layoutParams = params
        }
    }

    /** 使用所在侧的文字字号。 */
    private fun resolveDiameter(area: ViewGroup, density: Float): Int {
        val textSize = firstTextView(area, 0)?.textSize
        val raw = textSize?.let { it * 0.5f } ?: (FALLBACK_DIAMETER_DP * density)
        return raw.coerceIn(MIN_DIAMETER_DP * density, MAX_DIAMETER_DP * density)
            .toInt()
            .coerceAtLeast(1)
    }

    private fun firstTextView(view: View, depth: Int): TextView? {
        if (view is TextView) return view
        if (view !is ViewGroup || depth > 4) return null
        for (index in 0 until view.childCount) {
            firstTextView(view.getChildAt(index), depth + 1)?.let { return it }
        }
        return null
    }

    private class PrivacyDotView(context: android.content.Context, val side: PrivacyIslandSide) : View(context) {
        var host = PrivacyDotHost.OTHER
        private val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL }
        private var dotColor: Int? = null

        init {
            background = circle
            visibility = View.GONE
            translationZ = 100f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun setDotColor(color: Int) {
            if (dotColor == color) return
            dotColor = color
            circle.setColor(color)
        }
    }

}
