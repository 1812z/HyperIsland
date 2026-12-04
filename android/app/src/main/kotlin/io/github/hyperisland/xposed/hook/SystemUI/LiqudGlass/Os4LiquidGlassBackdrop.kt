package io.github.hyperisland.xposed.hook.SystemUI.LiqudGlass

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.os.Handler
import android.os.Looper
import android.view.SurfaceControl
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import io.github.hyperisland.utils.HyperOsVersionUtil
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.SystemUiReflection.findMethod
import io.github.hyperisland.xposed.log
import io.github.hyperisland.xposed.logWarn
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.floor
import kotlin.math.roundToInt

/** Samples the window's Pass Window Blur texture in HWUI via a backdrop RenderEffect. */
@SuppressLint("BlockedPrivateApi")
internal class Os4LiquidGlassBackdrop private constructor(
    host: View,
    private val canDraw: () -> Boolean,
    private val api: Api,
) {
    private val host = WeakReference(host)
    private val shader = RuntimeShader(BACKDROP_SHADER)
    private val blurNode = RenderNode("HyperIslandLiquidGlassBlur")
    private val lensNode = RenderNode("HyperIslandLiquidGlassLens")
    private val bounds = Rect()
    private val outline = Outline()
    private val path = Path()
    private val localToTexture = Matrix()
    private val textureToLocal = Matrix()
    private val rotation = Matrix()
    private val mapped = RectF()
    private val matrixValues = FloatArray(9)
    private val lastMatrixValues = FloatArray(9)
    private var effectDirty = true
    private var lensConfig: LiquidGlassConfig? = null
    private var lensRadius = -1f
    private var lensBlendColor = Color.TRANSPARENT
    private var source: WeakReference<PassSource>? = null
    private var requestedRadius = 0
    private var pendingAttach: Runnable? = null
    private var preDrawObserver: WeakReference<ViewTreeObserver>? = null
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        val view = this.host.get()
        if (view == null || !canDraw()) {
            stop()
        } else if (!bounds.isEmpty) {
            renderSafely { updateEffect(view) }
        }
        true
    }
    var failed = false
        private set

    fun prepare(blurRadius: Float) {
        if (failed) return
        val view = host.get() ?: return
        val radius = (blurRadius * view.resources.displayMetrics.density / MI_BLUR_SIGMA_FACTOR)
            .roundToInt().coerceIn(0, 400)
        val current = source?.get()
        requestedRadius = radius
        if (current?.radius == radius && current.parent === view.rootView) {
            cancelPendingAttach()
            return
        }
        renderSafely {
            val root = view.rootView as? FrameLayout ?: error("unsupported island window root")
            val existing = findSource(root, radius, current, this)
            if (existing != null) {
                cancelPendingAttach()
                bindSource(view, existing, radius, reused = existing !== current)
            } else {
                scheduleAttach(view)
            }
            true
        }
    }

    fun draw(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        config: LiquidGlassConfig,
        blendColor: Int,
        alpha: Float,
    ): Boolean {
        if (failed || !canvas.isHardwareAccelerated) return false
        val view = host.get() ?: return false
        val blurSource = source?.get() ?: return false
        if (!blurSource.isLaidOut || blurSource.radius != requestedRadius) return false

        return renderSafely {
            val width = rect.width().toInt()
            val height = rect.height().toInt()
            val sizeChanged = bounds.width() != width || bounds.height() != height
            val cornerChanged = lensRadius != cornerRadius
            if (sizeChanged || cornerChanged || lensConfig !== config || lensBlendColor != blendColor) {
                lensConfig = config
                lensRadius = cornerRadius
                lensBlendColor = blendColor
                updateLens(width, height, config, cornerRadius, blendColor)
                if (sizeChanged || cornerChanged) updateClip(width, height, cornerRadius)
                effectDirty = true
            }
            if (sizeChanged || bounds.left.toFloat() != rect.left || bounds.top.toFloat() != rect.top) {
                bounds.set(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
                blurNode.setPosition(bounds)
            }
            if (sizeChanged || !blurNode.hasDisplayList()) recordNodes(width, height)
            if (!updateEffect(view)) return@renderSafely false
            blurNode.alpha = alpha
            canvas.drawRenderNode(blurNode)
            true
        }
    }

    private fun scheduleAttach(view: View) {
        if (pendingAttach != null) return
        val task = Runnable {
            pendingAttach = null
            val target = host.get() ?: return@Runnable
            if (!canDraw()) return@Runnable
            renderSafely {
                val root = target.rootView as? FrameLayout ?: error("unsupported island window root")
                val radius = requestedRadius
                val existing = findSource(root, radius, source?.get(), this)
                val next = existing ?: createSource(root, radius, api)
                bindSource(target, next, radius, reused = existing != null)
                target.invalidate()
                true
            }
        }
        // Attaching a View during a Drawable draw would mutate the active traversal.
        pendingAttach = task
        view.post(task)
    }

    private fun bindSource(view: View, next: PassSource, radius: Int, reused: Boolean) {
        val previous = source?.get()
        next.acquire(this, radius)
        if (previous === next) return
        source = WeakReference(next)
        previous?.release(this)
        api.chooseBlurContainer.invoke(blurNode, next.sourceNode)
        api.setViewBlurMode.invoke(blurNode, 1)
        if (preDrawObserver == null) {
            val observer = view.viewTreeObserver
            observer.addOnPreDrawListener(preDraw)
            preDrawObserver = WeakReference(observer)
        }
        log { "$TAG Pass Window Blur bound source=${next.id} reused=$reused radius=$radius" }
    }

    private fun cancelPendingAttach() {
        pendingAttach?.let { host.get()?.removeCallbacks(it) }
        pendingAttach = null
    }

    fun stop() {
        cancelPendingAttach()
        preDrawObserver?.get()?.takeIf { it.isAlive }?.removeOnPreDrawListener(preDraw)
        preDrawObserver = null
        val passView = source?.get() ?: return
        source = null
        blurNode.alpha = 0f
        runCatching { api.setViewBlurMode.invoke(blurNode, 0) }
        runCatching { api.chooseBlurContainer.invoke(blurNode, null) }
        passView.release(this)
    }

    fun release() {
        stop()
        runCatching { api.setBackdropEffect.invoke(lensNode, null) }
        lensNode.discardDisplayList()
        blurNode.discardDisplayList()
    }

    private fun updateLens(width: Int, height: Int, config: LiquidGlassConfig, radius: Float, blendColor: Int) {
        val minSize = minOf(width, height).toFloat()
        shader.setFloatUniform("uSize", width.toFloat(), height.toFloat())
        shader.setFloatUniform("uCornerRadius", radius)
        shader.setFloatUniform("uRefractionHeight", (minSize * config.edgeWidth * 1.25f).coerceAtLeast(1f))
        shader.setFloatUniform("uRefractionAmount", -minSize * config.refraction * 2f)
        shader.setFloatUniform("uDepthEffect", config.depthEffect)
        shader.setFloatUniform("uDispersion", config.dispersion * 0.12f)
        shader.setColorUniform("uBlendColor", blendColor)
    }

    private fun updateClip(width: Int, height: Int, radius: Float) {
        outline.setRoundRect(0, 0, width, height, radius)
        lensNode.setOutline(outline)
        lensNode.clipToOutline = true
        path.rewind()
        path.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW)
        api.setBlurPath.invoke(blurNode, path)
    }

    private fun recordNodes(width: Int, height: Int) {
        lensNode.setPosition(0, 0, width, height)
        lensNode.beginRecording(width, height)
        lensNode.endRecording()
        blurNode.setHasOverlappingRendering(false)
        val recording = blurNode.beginRecording(width, height)
        try {
            recording.drawRenderNode(lensNode)
        } finally {
            blurNode.endRecording()
        }
    }

    private fun updateEffect(view: View): Boolean {
        val root = view.rootView
        localToTexture.reset()
        view.transformMatrixToGlobal(localToTexture)
        root.transformMatrixToLocal(localToTexture)
        localToTexture.preTranslate((bounds.left - view.scrollX).toFloat(), (bounds.top - view.scrollY).toFloat())
        // HWUI's backdrop input uses the device-space bounding box of the lens node.
        val transform = view.rootSurfaceControl?.bufferTransformHint ?: SurfaceControl.BUFFER_TRANSFORM_IDENTITY
        val width = root.width.toFloat()
        val height = root.height.toFloat()
        when (transform) {
            SurfaceControl.BUFFER_TRANSFORM_ROTATE_90 -> {
                rotation.setRotate(90f)
                rotation.postTranslate(height, 0f)
            }
            SurfaceControl.BUFFER_TRANSFORM_ROTATE_180 -> {
                rotation.setRotate(180f)
                rotation.postTranslate(width, height)
            }
            SurfaceControl.BUFFER_TRANSFORM_ROTATE_270 -> {
                rotation.setRotate(270f)
                rotation.postTranslate(0f, width)
            }
            else -> rotation.reset()
        }
        localToTexture.postConcat(rotation)
        mapped.set(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat())
        localToTexture.mapRect(mapped)
        localToTexture.postTranslate(-floor(mapped.left.coerceAtLeast(0f)), -floor(mapped.top.coerceAtLeast(0f)))
        localToTexture.getValues(matrixValues)
        if (!effectDirty && matrixValues.contentEquals(lastMatrixValues)) return true
        if (!localToTexture.invert(textureToLocal)) return false
        matrixValues.copyInto(lastMatrixValues)
        shader.setFloatUniform("uToTexture", matrixValues)
        textureToLocal.getValues(matrixValues)
        shader.setFloatUniform("uToLocal", matrixValues)
        api.setBackdropEffect.invoke(lensNode, RenderEffect.createRuntimeShaderEffect(shader, "uBackdrop"))
        effectDirty = false
        return true
    }

    private inline fun renderSafely(block: () -> Boolean): Boolean = runCatching(block).getOrElse { error ->
        failed = true
        stop()
        host.get()?.postInvalidateOnAnimation()
        logWarn("$TAG Pass Window Blur failed: ${error.cause?.message ?: error.message}")
        false
    }

    /** A window can render several islands. Only simultaneously used radii need separate sources. */
    private class PassSource(context: Context, private val api: Api) : View(context) {
        val id = Integer.toHexString(System.identityHashCode(this))
        val clients = WeakHashMap<Os4LiquidGlassBackdrop, Unit>()
        lateinit var sourceNode: RenderNode
            private set
        var radius = -1
            private set
        private var started = false
        private var closed = false
        private val closeIfIdle = Runnable { if (clients.isEmpty()) close() }

        init {
            setBackgroundColor(Color.TRANSPARENT)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun start(radius: Int) {
            // ViewRootImpl owns the capture cadence and texture scale for the whole window.
            check(api.setPassWindowBlur.invoke(this, true) == true) { "Pass Window Blur rejected" }
            api.disableContainBelow.invoke(this, true)
            setRadius(radius)
            api.setBlurMode.invoke(this, 1)
            sourceNode = api.getRenderNode.invoke(this) as RenderNode
            // Private consumer RenderNodes have no View to report their mode to HWUI.
            val viewRoot = checkNotNull(api.getViewRoot.invoke(this))
            api.recordBlurUsage.invoke(viewRoot, this, 1, 1, false)
            started = true
            mainHandler.postDelayed(closeIfIdle, HANDOFF_TIMEOUT_MS)
            log { "$TAG Pass Window Blur source started source=$id radius=$radius" }
        }

        fun acquire(client: Os4LiquidGlassBackdrop, radius: Int) {
            check(started && !closed)
            setRadius(radius)
            mainHandler.removeCallbacks(closeIfIdle)
            clients[client] = Unit
        }

        private fun setRadius(radius: Int) {
            if (this.radius == radius) return
            api.setBlurRadius.invoke(this, radius)
            this.radius = radius
        }

        fun release(client: Os4LiquidGlassBackdrop) {
            if (clients.remove(client) != null && clients.isEmpty() && !closed) {
                mainHandler.postDelayed(closeIfIdle, HANDOFF_TIMEOUT_MS)
            }
        }

        override fun onVisibilityAggregated(isVisible: Boolean) {
            super.onVisibilityAggregated(isVisible)
            if (!isVisible && started) close()
        }

        override fun onDetachedFromWindow() {
            close()
            super.onDetachedFromWindow()
        }

        fun close() {
            if (closed) return
            closed = true
            mainHandler.removeCallbacks(closeIfIdle)
            clients.keys.toList().forEach { it.stop() }
            val root = parent as? FrameLayout
            if (root != null) {
                sources[root]?.let { entries ->
                    entries.removeAll { it.get() == null || it.get() === this }
                    if (entries.isEmpty()) sources.remove(root)
                }
                runCatching { api.setBlurMode.invoke(this, 0) }
                runCatching { api.setPassWindowBlur.invoke(this, false) }
                mainHandler.post { (parent as? FrameLayout)?.removeView(this) }
            }
            if (started) log { "$TAG Pass Window Blur source stopped source=$id" }
        }
    }

    private class Api {
        private val view = View::class.java
        private val node = RenderNode::class.java
        private val viewRoot = Class.forName("android.view.ViewRootImpl")
        private val int = Int::class.javaPrimitiveType!!
        private val boolean = Boolean::class.javaPrimitiveType!!
        val getViewRoot = requireNotNull(findMethod(view, "getViewRootImpl"))
        val setPassWindowBlur = requireNotNull(findMethod(view, "setPassWindowBlurEnabled", boolean))
        val disableContainBelow = requireNotNull(findMethod(view, "disableMiBackgroundContainBelow", boolean))
        val setBlurMode = requireNotNull(findMethod(view, "setMiBackgroundBlurMode", int))
        val setBlurRadius = requireNotNull(findMethod(view, "setMiBackgroundBlurRadius", int))
        val getRenderNode = requireNotNull(findMethod(view, "getRenderNode"))
        val chooseBlurContainer = requireNotNull(findMethod(node, "chooseBackgroundBlurContainer", node))
        val setViewBlurMode = requireNotNull(findMethod(node, "setViewBlurMode", int))
        val setBlurPath = requireNotNull(findMethod(node, "setMiBackgroundBlurPath", Path::class.java))
        val setBackdropEffect = requireNotNull(findMethod(node, "setBackdropRenderEffect", RenderEffect::class.java))
        val recordBlurUsage = requireNotNull(findMethod(viewRoot, "recordMiBlurUsedStatus", view, int, int, boolean))

        init {
            check(findMethod(viewRoot, "getSupportedMiBlur")?.invoke(null) == true) { "MiBlur disabled" }
        }
    }

    companion object {
        private const val TAG = "HyperIsland[LiquidGlassBackdrop]"
        private const val MI_BLUR_SIGMA_FACTOR = 0.45f
        private const val HANDOFF_TIMEOUT_MS = 200L
        private const val MAX_SOURCES_PER_WINDOW = 4
        private const val MAX_WINDOWS = 8
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
        private val sources = WeakHashMap<FrameLayout, MutableList<WeakReference<PassSource>>>()
        private val api by lazy {
            if (HyperOsVersionUtil.getMajorVersion() != 4) null else runCatching { Api() }
                .onFailure { logWarn("$TAG Pass Window Blur unavailable: ${it.message}") }
                .getOrNull()
        }

        fun create(host: View, canDraw: () -> Boolean): Os4LiquidGlassBackdrop? {
            val access = api ?: return null
            return runCatching { Os4LiquidGlassBackdrop(host, canDraw, access) }
                .onFailure { logWarn("$TAG backdrop shader unavailable: ${it.message}") }
                .getOrNull()
        }

        private fun findSource(
            root: FrameLayout,
            radius: Int,
            current: PassSource?,
            client: Os4LiquidGlassBackdrop,
        ): PassSource? {
            var idle: PassSource? = null
            for (entry in sources[root].orEmpty()) {
                val candidate = entry.get() ?: continue
                if (candidate.radius == radius) return candidate
                if (candidate.clients.isEmpty()) idle = candidate
            }
            if (current?.parent === root && current.clients.size == 1 && current.clients.containsKey(client)) {
                return current
            }
            return idle
        }

        private fun createSource(root: FrameLayout, radius: Int, api: Api): PassSource {
            val entries = sources.getOrPut(root) {
                sources.entries.removeAll { (_, entries) -> entries.none { it.get() != null } }
                check(sources.size < MAX_WINDOWS) { "too many active liquid glass windows" }
                ArrayList()
            }
            entries.removeAll { it.get() == null }
            check(entries.size < MAX_SOURCES_PER_WINDOW) { "too many active island backdrop sources" }
            val source = PassSource(root.context, api)
            try {
                root.addView(source, 0, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ))
                source.start(radius)
                entries.add(WeakReference(source))
                return source
            } catch (error: Throwable) {
                source.close()
                throw error
            }
        }

        private val BACKDROP_SHADER = """
            uniform shader uBackdrop;
            uniform float3x3 uToTexture;
            uniform float3x3 uToLocal;
            uniform float2 uSize;
            uniform float uCornerRadius;
            uniform float uRefractionHeight;
            uniform float uRefractionAmount;
            uniform float uDepthEffect;
            uniform float uDispersion;
            layout(color) uniform half4 uBlendColor;

            $LIQUID_GLASS_REFRACTION_GEOMETRY

            float2 project(float2 p, float3x3 transform) {
                // Android Matrix supplies row-major values, which AGSL loads as columns.
                float3 q = float3(p, 1.0) * transform;
                return q.xy / q.z;
            }

            half4 main(float2 coord) {
                float2 local = project(coord, uToLocal);
                float2 halfSize = uSize * 0.5;
                float2 p = local - halfSize;
                float distance = sdRoundedBox(p, halfSize, uCornerRadius);
                if (distance > 0.0) return half4(0.0);

                half4 color = uBackdrop.eval(coord);
                if (-distance < uRefractionHeight && uRefractionAmount != 0.0) {
                    float depth = clamp(-distance / uRefractionHeight, 0.0, 1.0);
                    float fade = 1.0 - depth * depth * (3.0 - 2.0 * depth);
                    float displacement = refractionProfile(1.0 - depth, uDepthEffect) * uRefractionAmount * fade;
                    float2 normal = normalize(gradRoundedBox(p, halfSize, uCornerRadius) +
                        fade * normalize(p + float2(0.0001)));
                    float2 refracted = local + normal * displacement;
                    color = uBackdrop.eval(project(refracted, uToTexture));
                    if (uDispersion > 0.0) {
                        float weight = abs(p.x * p.y) / max(halfSize.x * halfSize.y, 1.0);
                        float2 shift = displacement * normal * uDispersion * (0.4 + 0.6 * weight);
                        color.r = uBackdrop.eval(project(refracted + shift, uToTexture)).r;
                        color.b = uBackdrop.eval(project(refracted - shift, uToTexture)).b;
                    }
                }
                color.rgb = mix(color.rgb, uBlendColor.rgb * color.a, uBlendColor.a);
                return color;
            }
        """.trimIndent()
    }
}
