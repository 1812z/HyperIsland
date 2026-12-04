package io.github.hyperisland.xposed.hook.SystemUI.SoftGlass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.view.View
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model.IslandType
import io.github.hyperisland.xposed.logDebug
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.hyperisland.utils.HyperLightCompatibility

internal class HyperLightSoftGlassSource(
    private val mainHandler: Handler,
    private val onChanged: () -> Unit,
) {
    private val worker by lazy {
        Handler(HandlerThread("HyperIslandHyperLight").apply { start() }.looper)
    }
    private var session: Session? = null
    private var missingContextReported = false
    private val rendererStatus = mutableMapOf<IslandType, String>()

    @Volatile
    var snapshot: Snapshot? = null
        private set

    fun start(context: Context) {
        if (session != null) return
        // Island views can belong to a miui.systemui.plugin context with no Application.
        val appContext = context.applicationContext?.takeIf { it.packageName == SYSTEM_UI_PACKAGE }
            ?: HookUtils.getContext(ClassLoader.getSystemClassLoader())
                ?.takeIf { it.packageName == SYSTEM_UI_PACKAGE }
        if (appContext == null) {
            if (!missingContextReported) logDebug(LOG_TAG) { "fallback: SystemUI application context unavailable" }
            missingContextReported = true
            return
        }
        missingContextReported = false
        val active = Session(appContext)
        session = active
        worker.post(active::start)
    }

    fun stop() {
        missingContextReported = false
        rendererStatus.clear()
        val active = session ?: return
        session = null
        snapshot = null
        worker.post(active::stop)
    }

    fun reportApplied(type: IslandType) {
        val active = snapshot ?: return
        if (rendererStatus.put(type, "applied") != "applied") {
            logDebug(LOG_TAG) { "applied: island=$type revision=${active.revision}" }
        }
    }

    fun reportRendererUnavailable(type: IslandType, reason: String) {
        if (rendererStatus.put(type, reason) != reason) {
            logDebug(LOG_TAG) { "renderer unavailable: island=$type reason=$reason" }
        }
    }

    // Provider calls and observer registration stay off SystemUI's render and main threads.
    private inner class Session(private val context: Context) {
        private val resolver = context.contentResolver
        private var observing = false
        private var versionProblem: String? = null
        private var lastStatus: String? = null
        private var reportedLiveUpdate = false
        private val refresh = Runnable {
            val result = runCatching {
                versionProblem?.let { error(it) }
                resolver.call(CALL_URI, "get_snapshot", null, null)?.let(Snapshot::fromBundle)
                    ?: error("provider returned no snapshot")
            }
            val watching = observing
            mainHandler.post {
                if (session !== this) return@post
                val next = result.getOrNull()
                val failure = result.exceptionOrNull()
                val status = if (failure == null) {
                    "ready: observing=$watching"
                } else {
                    "fallback: ${failure.message ?: failure.javaClass.simpleName}"
                }
                if (lastStatus != status) {
                    lastStatus = status
                    logDebug(LOG_TAG) {
                        if (next == null) status
                        else "$status versionCode=${next.versionCode} revision=${next.revision} blur=${next.blurPercent}%"
                    }
                }
                val previous = snapshot
                if (next?.matches(previous) ?: (previous == null)) return@post
                if (next != null && previous != null && !reportedLiveUpdate) {
                    reportedLiveUpdate = true
                    logDebug(LOG_TAG) { "updated: revision=${next.revision} blur=${next.blurPercent}%" }
                }
                snapshot = next
                if (next == null) rendererStatus.clear()
                onChanged()
            }
        }
        private val observer = object : ContentObserver(worker) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (!worker.hasCallbacks(refresh)) worker.post(refresh)
            }
        }
        private val packageReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = connect()
        }

        fun start() {
            runCatching {
                context.registerReceiver(
                    packageReceiver, HyperLightCompatibility.packageChanges(), null, worker, Context.RECEIVER_NOT_EXPORTED,
                )
            }
            connect()
        }

        fun stop() {
            disconnect()
            runCatching { context.unregisterReceiver(packageReceiver) }
        }

        private fun connect() {
            disconnect()
            versionProblem = when (HyperLightCompatibility.check(context)) {
                HyperLightCompatibility.Missing -> "HyperLight is not installed"
                HyperLightCompatibility.Unsupported -> "requires HyperLight 1.2.5 or later"
                HyperLightCompatibility.Supported -> null
            }
            observing = versionProblem == null &&
                runCatching { resolver.registerContentObserver(NOTIFY_URI, false, observer) }.isSuccess
            worker.post(refresh)
        }

        private fun disconnect() {
            worker.removeCallbacks(refresh)
            runCatching { resolver.unregisterContentObserver(observer) }
        }
    }

    internal class Snapshot(
        private val mask: Long,
        private val offsets: FloatArray,
        private val base: FloatArray,
        val blurPercent: Int,
        val revision: Long,
        val versionCode: Int,
    ) {
        init {
            require(mask ushr PARAM_COUNT == 0L) { "invalid slot_mask" }
            require(offsets.size == PARAM_COUNT) { "invalid slot_offsets length (${offsets.size})" }
            require(offsets.all { it in -50f..50f }) { "slot_offsets contain out-of-range values" }
            require(base.size == PARAM_COUNT) { "invalid unified_base_params length (${base.size})" }
            require(base.all { it.isFinite() }) { "unified_base_params contain non-finite values" }
            require(blurPercent in 0..200) { "invalid glass_blur_percent ($blurPercent)" }
        }

        fun tune(reflectionLightenOverride: Float? = null): FloatArray = base.copyOf().also { params ->
            for (index in params.indices) {
                if (mask and (1L shl index) == 0L) continue
                params[index] = applyOffset(base[index], offsets[index])
            }
            reflectionLightenOverride?.let {
                params[REFLECTION_LIGHTEN] = applyOffset(base[REFLECTION_LIGHTEN], it)
            }
        }

        private fun applyOffset(base: Float, offset: Float): Float =
            if (base == 0f) offset else base * (1f + offset / 10f)

        fun matches(other: Snapshot?): Boolean = other != null &&
            mask == other.mask && blurPercent == other.blurPercent &&
            offsets.contentEquals(other.offsets) && base.contentEquals(other.base)

        companion object {
            private const val REFLECTION_LIGHTEN = 23

            fun fromBundle(bundle: Bundle): Snapshot {
                val version = bundle.getInt("api_version", -1)
                require(version == 1) { "unsupported API version ($version)" }
                require(bundle.getBoolean("soft_glass_enabled")) { "HyperLight soft glass is off" }
                return Snapshot(
                    mask = bundle.getLong("slot_mask", -1),
                    offsets = requireNotNull(bundle.getFloatArray("slot_offsets")) { "slot_offsets missing" },
                    base = requireNotNull(bundle.getFloatArray("unified_base_params")) { "unified_base_params missing" },
                    blurPercent = bundle.getInt("glass_blur_percent", -1),
                    revision = bundle.getLong("revision"),
                    versionCode = bundle.getInt("hl_version_code"),
                )
            }
        }
    }

    companion object {
        const val LOG_TAG = "HyperIsland[HyperLightSync]"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val PARAM_COUNT = 42
        private const val EXTERNAL_MANAGED_TAG = 0x484C5347
        private val CALL_URI = Uri.parse("content://${HyperLightCompatibility.PACKAGE_NAME}.provider.softglass")
        private val NOTIFY_URI = Uri.withAppendedPath(CALL_URI, "snapshot")

        inline fun <T> submit(view: View, synced: Boolean, write: () -> T): T {
            if (!synced) return write()
            val previous = view.getTag(EXTERNAL_MANAGED_TAG)
            view.setTag(EXTERNAL_MANAGED_TAG, true)
            return try {
                write()
            } finally {
                view.setTag(EXTERNAL_MANAGED_TAG, previous)
            }
        }
    }
}
