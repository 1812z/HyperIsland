package io.github.hyperisland.xposed.hook.SystemUI.animation

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.animation.PathInterpolator
import io.github.hyperisland.data.ExpandedCollapsePreferences as Keys
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.logError
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.hypot
import kotlin.math.abs
import kotlin.math.tanh
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.exp

/** A temporary whole-island arc, added to stock motion only after a swipe commits collapse. */
internal object ExpandedParabolicAnimationHook {
    private data class Direction(val x: Float, val y: Float, val time: Long)
    private class Flight(val targets: List<WeakReference<View>>) {
        var x = 0f
        var y = 0f
        var animator: ValueAnimator? = null
        fun move(nx: Float, ny: Float) {
            writing.set(true)
            try {
                targets.forEach { it.get()?.let { view ->
                    view.translationX += nx - x
                    view.translationY += ny - y
                } }
                x = nx
                y = ny
            } finally {
                writing.remove()
            }
        }
    }
    private val trackers = WeakHashMap<View, VelocityTracker>()
    private val releases = WeakHashMap<View, Direction>()
    // Separate snapshots: the parabolic hook consumes releases independently of
    // transition-hook ordering. Rebound must also work with gesture following off.
    private val transitionSpeeds = WeakHashMap<View, Direction>()
    private val touchDetach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            trackers.remove(v)?.recycle()
            releases.remove(v)
            transitionSpeeds.remove(v)
            v.removeOnAttachStateChangeListener(this)
        }
    }
    private val flights = WeakHashMap<View, Flight>()
    private val targetFlights = WeakHashMap<View, Flight>()
    private val writing = ThreadLocal<Boolean>()
    private val translationHooks = mutableMapOf<String, HookHandle>()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var enabled = false
    private val hooked = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    private val detach = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = stop(v)
    }

    private fun stop(view: View) {
        val flight = flights.remove(view) ?: return
        flight.animator?.cancel()
        flight.move(0f, 0f)
        flight.targets.forEach { it.get()?.let { target ->
            if (targetFlights[target] === flight) targetFlights.remove(target)
        } }
        view.removeOnAttachStateChangeListener(detach)
    }

    fun setEnabled(enabled: Boolean) {
        if (this.enabled == enabled) return
        this.enabled = enabled
        if (!enabled) mainHandler.post {
            if (this.enabled) return@post
            // Restore translations while the interceptors are still installed.
            flights.keys.toList().forEach(::stop)
            releases.clear()
            uninstallTranslationHooks()
        }
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        installVelocityTracking(module, loader)
        runCatching {
            val clazz = loader.loadClass("miui.systemui.dynamicisland.anim.DynamicIslandAnimationDelegate")
            synchronized(hooked) { if (hooked.contains(clazz)) return@runCatching }
            val methods = clazz.declaredMethods.filter {
                it.name in setOf("expandedToBigIslandAnimation", "expandedToSmallIslandAnimation") && it.parameterCount == 1
            }
            methods.forEach { method ->
                module.profiledHook("ExpandedParabolicAnimationHook", method).intercept { chain ->
                    if (!enabled || Looper.myLooper() != mainHandler.looper) return@intercept chain.proceed()
                    val view = chain.args[0] as? View ?: return@intercept chain.proceed()
                    var host: View? = view
                    var direction: Direction? = null
                    while (host != null) {
                        releases.remove(host)?.let { direction = it }
                        host = host.parent as? View
                    }
                    val release = direction
                    val result = chain.proceed()
                    runCatching {
                        if (!enabled ||
                            release == null || android.os.SystemClock.uptimeMillis() - release.time > 250L ||
                            hypot(release.x, release.y) <= 0f || !view.isAttachedToWindow ||
                            view.resources.configuration.smallestScreenWidthDp >= 600) return@runCatching
                        launch(module, view, release)
                    }
                    result
                }
            }
            // An upward commit may reset swipe geometry before dispatching collapse.
            // Keep the UP-only velocity snapshot through that reset; DOWN/CANCEL,
            // detach, consumption and the 250ms expiry own its lifetime instead.
            clazz.declaredMethods.filter { it.name == "resetSwipe" && it.parameterCount == 1 }.forEach { method ->
                module.profiledHook("ExpandedParabolicAnimationHook", method).intercept { chain ->
                    var host = chain.args[0] as? View
                    while (host != null) {
                        val release = releases[host]
                        if (release != null && android.os.SystemClock.uptimeMillis() - release.time > 250L) {
                            releases.remove(host)
                        }
                        transitionSpeeds.remove(host)
                        host = host.parent as? View
                    }
                    chain.proceed()
                }
            }
            synchronized(hooked) { hooked.add(clazz) }
        }
    }

    internal fun takeVerticalTransitionSpeed(view: View): Float {
        var host: View? = view
        var speed = 0f
        val now = android.os.SystemClock.uptimeMillis()
        while (host != null) {
            val sample = transitionSpeeds.remove(host)
            if (sample != null && now - sample.time in 0L..250L) {
                val density = host.resources.displayMetrics.density.coerceAtLeast(.1f)
                val value = abs(sample.y) / density
                if (value.isFinite()) speed = maxOf(speed, value)
            }
            host = host.parent as? View
        }
        return speed
    }

    internal fun installVelocityTracking(module: XposedModule, loader: ClassLoader) {
        runCatching {
            val clazz = loader.loadClass("miui.systemui.dynamicisland.window.DynamicIslandWindowView")
            synchronized(hooked) { if (hooked.contains(clazz)) return@runCatching }
            // Capture before SystemUI dispatches UP and commits its asynchronous state change.
            val method = clazz.getMethod("dispatchTouchEvent", MotionEvent::class.java)
            module.profiledHook("ExpandedParabolicAnimationHook", method).intercept { chain ->
                runCatching {
                    val window = chain.thisObject as? View ?: return@runCatching
                    if (!clazz.isInstance(window)) return@runCatching
                    val event = chain.args[0] as? MotionEvent ?: return@runCatching
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        trackers.remove(window)?.recycle()
                        releases.remove(window)
                        transitionSpeeds.remove(window)
                        window.removeOnAttachStateChangeListener(touchDetach)
                        if ((enabled || ExpandedLivelyAnimationHook.isReboundEnabled()) &&
                            trackers.size < 32) {
                            trackers[window] = VelocityTracker.obtain()
                            window.addOnAttachStateChangeListener(touchDetach)
                        }
                    }
                    val tracker = trackers[window] ?: return@runCatching
                    tracker.addMovement(event)
                    val rebound = ExpandedLivelyAnimationHook.isReboundEnabled()
                    val parabolicRelease = enabled && event.actionMasked == MotionEvent.ACTION_UP
                    if (parabolicRelease || (rebound &&
                            (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_UP))) {
                        tracker.computeCurrentVelocity(1000)
                        val id = event.getPointerId(event.actionIndex)
                        val sample = Direction(tracker.getXVelocity(id), tracker.getYVelocity(id),
                            android.os.SystemClock.uptimeMillis())
                        if (rebound && (transitionSpeeds.containsKey(window) || transitionSpeeds.size < 32)) {
                            transitionSpeeds[window] = sample
                        }
                        if (parabolicRelease && (releases.containsKey(window) || releases.size < 32)) {
                            releases[window] = sample
                        }
                    }
                    if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        trackers.remove(window)?.recycle()
                        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                            releases.remove(window)
                            transitionSpeeds.remove(window)
                        }
                    }
                }
                chain.proceed()
            }
            synchronized(hooked) { hooked.add(clazz) }
        }
    }

    private fun installTranslationHooks(module: XposedModule): Boolean = runCatching {
        if (translationHooks.size == 2) return true
        listOf("setTranslationX", "setTranslationY").forEach { name ->
            if (name in translationHooks) return@forEach
            val setter = View::class.java.getDeclaredMethod(name, Float::class.javaPrimitiveType!!)
            translationHooks[name] = module.profiledHook("ExpandedParabolicAnimationHook", setter).intercept { chain ->
                if (Looper.myLooper() != mainHandler.looper) return@intercept chain.proceed()
                if (writing.get() == true) return@intercept chain.proceed()
                val target = chain.thisObject as? View ?: return@intercept chain.proceed()
                val flight = targetFlights[target] ?: return@intercept chain.proceed()
                val args = chain.args.toTypedArray()
                args[0] = (args[0] as Number).toFloat() + if (name == "setTranslationX") flight.x else flight.y
                chain.proceed(args)
            }
        }
    }.onFailure {
        uninstallTranslationHooks()
        module.logError("HyperIsland[Parabolic]", "translation hook install failed: ${it.message}")
    }.isSuccess

    private fun uninstallTranslationHooks() {
        translationHooks.entries.removeAll { (_, handle) -> runCatching { handle.unhook() }.isSuccess }
    }

    private fun launch(module: XposedModule, view: View, direction: Direction) {
        stop(view)
        if (flights.size >= 32) return
        fun getter(target: Any, name: String) = findMethod(target.javaClass, name)?.invoke(target)
        val background = getter(view, "getBackgroundView") as? View ?: return
        val targets = mutableListOf(background)
        // State collapse can hand drawing to fake content. Move both hosts together.
        (getter(view, "getFakeView") as? View)?.let { targets += it }
        // Glow is drawn in external window containers, so move its effect Views too.
        listOf("getExpandedView", "getBigIslandView").forEach { name ->
            getter(view, name)?.let { glow ->
                listOf("getMGlowEffectUpperView", "getMGlowEffectBottomView").forEach { effect ->
                    (getter(glow, effect) as? View)?.let { if (it !in targets) targets += it }
                }
            }
        }
        if (!enabled || !installTranslationHooks(module)) return
        val flight = Flight(targets.map { WeakReference(it) })
        flights[view] = flight
        targets.forEach { targetFlights[it] = flight }
        view.addOnAttachStateChangeListener(detach)
        // Do not normalize the gesture into a fixed-distance throw: that turns a tiny
        // diagonal movement into a full-strength launch as soon as a threshold is crossed.
        // Both axes respond continuously in dp, and gentle stays close to the island.
        val density = view.resources.displayMetrics.density
        val (limitDp, response) = when (ConfigManager.getString(Keys.THROW_STRENGTH, "balanced")) {
            "gentle" -> 6f to .04f
            "strong" -> 22f to .12f
            "powerful" -> 36f to .18f
            "maximum" -> 52f to .24f
            else -> 12f to .07f
        }
        val limit = limitDp * density
        // Velocity is px/s; project 80ms of release momentum into the existing distance tiers.
        val projectedX = direction.x * .08f
        val projectedY = direction.y * .08f
        // Stronger horizontal response, retaining the selected tier's distance limit.
        val horizontalLimit = limit * 1.5f
        val enhancedX = horizontalLimit * tanh(projectedX * response * 4f / horizontalLimit)
        val desiredY = limit * tanh(projectedY * response / limit)
        // Keep upward throws within the available top margin. Axis envelopes are
        // independent: horizontal velocity must not change the vertical excursion.
        val location = IntArray(2)
        background.getLocationOnScreen(location)
        val rectTop = maxOf((getter(background, "getActualTop") as? Number)?.toFloat() ?: 0f,
            (getter(view, "getIslandViewMarginTop") as? Number)?.toFloat() ?: 0f)
        val availableTop = (location[1] + rectTop - 2f * density).coerceAtLeast(0f)
        val upwardEnvelope = (-desiredY).coerceAtLeast(0f)
        val fit = if (upwardEnvelope > 0f) (availableTop / upwardEnvelope).coerceIn(0f, 1f) else 1f
        // Top clearance only constrains vertical motion. Applying it to X also
        // suppresses horizontal throws near the status bar even with a fast release.
        val dx = enhancedX
        val dy = desiredY * fit
        val curve = ConfigManager.getString(Keys.CURVE, "balanced")
        val returnOvershoot = ConfigManager.getBoolean(Keys.RETURN_OVERSHOOT, Keys.DEFAULT_RETURN_OVERSHOOT)
        fun smooth(progress: Float): Float {
            val t = progress.coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
        val baseDuration = when (curve) { "snappy" -> 360L; "gentle" -> 520L; else -> 440L }
        val hasOvershoot = returnOvershoot && (dx != 0f || desiredY != 0f)
        val damping = ConfigManager.getInt(Keys.OVERSHOOT_DAMPING,
            Keys.DEFAULT_OVERSHOOT_DAMPING.toInt()) / 100f
        val settlingDuration = ConfigManager.getInt(Keys.OVERSHOOT_DURATION,
            Keys.DEFAULT_OVERSHOOT_DURATION.toInt())
        val flightDuration = baseDuration + if (hasOvershoot) settlingDuration.toLong() else 0L
        val outwardSeconds = baseDuration * .30f / 1000f
        // One analytic damped spring carries velocity through the target. No
        // restart or zero-speed waypoint at arrival; the excursion is determined
        // by each axis's momentum and damping rather than a fixed dp endpoint.
        fun springTravel(amplitude: Float, velocity: Float, seconds: Float): Float {
            if (amplitude == 0f || !velocity.isFinite()) return 0f
            if (seconds < outwardSeconds) return amplitude * smooth(seconds / outwardSeconds)
            val elapsed = seconds - outwardSeconds
            val momentum = tanh(abs(velocity) / density / 2400f)
            val omega = when (curve) { "snappy" -> 16f; "gentle" -> 11f; else -> 13f }
            val decay = omega * (damping - .20f * momentum).coerceAtLeast(.20f)
            val phase = omega * elapsed
            val position = amplitude * exp(-decay * elapsed) *
                (cos(phase) + decay / omega * sin(phase))
            // Remove only the already-decayed tail, with zero final velocity.
            val remaining = flightDuration / 1000f - seconds
            return position * smooth(remaining / .12f)
        }
        val reference = WeakReference(view)
        flight.animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = flightDuration
            interpolator = when (curve) {
                "snappy" -> PathInterpolator(.2f, 0f, .2f, 1f)
                "gentle" -> PathInterpolator(.4f, 0f, .3f, 1f)
                else -> PathInterpolator(.3f, 0f, .25f, 1f)
            }
            addUpdateListener {
                // Preserve the original vertical timing. Horizontal rebound uses real
                // elapsed time: the easing curve otherwise rushes its middle return leg.
                val t = interpolator.getInterpolation(
                    (it.currentPlayTime.toFloat() / baseDuration).coerceIn(0f, 1f))
                // Independent axis excursions, ending exactly at stock position.
                val travel = 4f * t * (1f - t)
                val seconds = it.currentPlayTime / 1000f
                val x = if (hasOvershoot) springTravel(dx, direction.x, seconds) else dx * travel
                val rawY = if (hasOvershoot) springTravel(desiredY, direction.y, seconds) else dy * travel
                // Limit only upward screen travel, not the downward return overshoot.
                // Soft compression avoids the velocity discontinuity of hard clamping.
                val y = if (hasOvershoot && rawY < 0f) {
                    if (availableTop > 0f) -availableTop * tanh(-rawY / availableTop) else 0f
                } else rawY
                flight.move(x, y)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    reference.get()?.let { if (flights[it] === flight) stop(it) }
                }
            })
            start()
        }
    }
}
