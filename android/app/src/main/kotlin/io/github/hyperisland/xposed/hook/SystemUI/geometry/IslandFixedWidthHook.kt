package io.github.hyperisland.xposed.hook.SystemUI.geometry

import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.view.View
import io.github.hyperisland.pet.CatDenSettings
import io.github.hyperisland.pet.isSeparatePetIslandKey
import io.github.hyperisland.utils.IslandWidthPreferences
import io.github.hyperisland.utils.KEEP_ISLAND_MASTER_KEY
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.hook.KeepIslandHook
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.Method
import java.util.WeakHashMap
import kotlin.math.roundToInt

/** Rewrites the native measurement for a matching notification before SystemUI publishes it. */
internal object IslandFixedWidthHook : BaseHook() {
    private const val TAG = "HyperIsland[IslandFixedWidth]"
    private const val CONTENT_PACKAGE = "miui.systemui.dynamicisland.window.content"
    private const val MODEL_PACKAGE = "miui.systemui.dynamicisland.model"
    private const val MAX_HOOKED_CLASSES = 64

    private data class Rule(val widthDp: Int, val matches: (String) -> Boolean)

    @Volatile private var rules = emptyList<Rule>()
    private val hookedClasses = WeakHashMap<Class<*>, Unit>()

    override fun getTag() = TAG
    override val configChangeKey = IslandWidthPreferences.KEEP_ENABLED_KEY

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        listOf(
            IslandWidthPreferences.KEEP_WIDTH_KEY, KEEP_ISLAND_MASTER_KEY,
            CatDenSettings.FIXED_WIDTH_ENABLED, CatDenSettings.FIXED_WIDTH,
            CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.DISPLAY_MODE,
        ).forEach { ConfigManager.addChangeListener(it, ::onConfigChanged) }
        onConfigChanged()
        HookUtils.hookDynamicClassLoaders(module, param.defaultClassLoader) { loader ->
            install(module, loader)
        }
    }

    override fun onConfigChanged() {
        rules = buildList {
            if (ConfigManager.getBoolean(IslandWidthPreferences.KEEP_ENABLED_KEY, false) &&
                ConfigManager.getBoolean(KEEP_ISLAND_MASTER_KEY, true)
            ) {
                add(Rule(readWidth(IslandWidthPreferences.KEEP_WIDTH_KEY), KeepIslandHook::isKeepIslandKey))
            }
            if (ConfigManager.getBoolean(CatDenSettings.FIXED_WIDTH_ENABLED, false) &&
                ConfigManager.getBoolean(CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.SHOW_ON_ISLAND_DEFAULT) &&
                CatDenSettings.displayMode(ConfigManager.getString(CatDenSettings.DISPLAY_MODE)) == CatDenSettings.SEPARATE
            ) {
                add(Rule(readWidth(CatDenSettings.FIXED_WIDTH), ::isSeparatePetIslandKey))
            }
        }
    }

    private fun readWidth(key: String): Int = IslandWidthPreferences.clamp(
        ConfigManager.getInt(key, IslandWidthPreferences.DEFAULT_DP).toLong(),
    )

    private fun install(module: XposedModule, loader: ClassLoader) {
        try {
            val content = loader.loadClass("$CONTENT_PACKAGE.DynamicIslandContentView")
            synchronized(hookedClasses) {
                if (content in hookedClasses || hookedClasses.size >= MAX_HOOKED_CLASSES) return
                val calculate = content.getDeclaredMethod("calculateBigIslandWidth")
                val islandKey = NotificationKeyAccess(content)
                val paramsClass = loader.loadClass("$MODEL_PACKAGE.IslandContentViewCalculationParams")
                val resultClass = loader.loadClass("$MODEL_PACKAGE.IslandContentViewCalculationResult")
                val access = MeasurementAccess(paramsClass, resultClass)
                val pendingWidthPx = ThreadLocal<Int>()
                val helpers = listOf("Phone" to false, "Pad" to true).mapNotNull { (device, tablet) ->
                    try {
                        val method = loader.loadClass("$CONTENT_PACKAGE.helpers.DynamicIslandContentView${device}Helper")
                            .getDeclaredMethod("calculateBigIslandWidth", paramsClass)
                        method.takeIf { it.returnType == resultClass }?.let { it to tablet }
                    } catch (_: ReflectiveOperationException) {
                        null
                    }
                }
                if (helpers.isEmpty()) return

                hookedClasses[content] = Unit
                helpers.forEach { (method, tablet) ->
                    hookMeasurement(module, method, pendingWidthPx, access, tablet)
                }
                module.profiledHook("IslandFixedWidthHook", calculate).intercept { chain ->
                    val activeRules = rules
                    val previous = pendingWidthPx.get()
                    if (activeRules.isEmpty() && previous == null) return@intercept chain.proceed()
                    val view = chain.thisObject as? View
                    val width = if (view == null || activeRules.isEmpty()) null else runCatching {
                        val key = islandKey.read(view) ?: return@runCatching null
                        val rule = activeRules.firstOrNull { it.matches(key) } ?: return@runCatching null
                        (rule.widthDp * view.resources.displayMetrics.density).roundToInt()
                    }.getOrNull()
                    if (width == null && previous == null) return@intercept chain.proceed()

                    // A nested calculation for a different island must start with its own rule.
                    if (width == null) pendingWidthPx.remove() else pendingWidthPx.set(width)
                    try {
                        chain.proceed()
                    } finally {
                        if (previous == null) pendingWidthPx.remove() else pendingWidthPx.set(previous)
                    }
                }
            }
        } catch (error: ReflectiveOperationException) {
            logFailureOnce(module, "measurement-signature") { "Island measurement unavailable: ${error.message}" }
        } catch (error: LinkageError) {
            logFailureOnce(module, "measurement-linkage") { "Island measurement unavailable: ${error.message}" }
        }
    }

    private class NotificationKeyAccess(content: Class<*>) {
        private val islandKey = content.getMethod("getIslandKey")
        private val currentData = content.getMethod("getCurrentIslandData")
        private val extras = runCatching { currentData.returnType.getMethod("getExtras") }.getOrNull()

        fun read(view: View): String? {
            val key = islandKey.invoke(view) as? String
            if (key != null && '|' in key) return key
            val getExtras = extras ?: return null
            val data = currentData.invoke(view) ?: return null
            return (getExtras.invoke(data) as? Bundle)
                ?.getParcelable("miui.sbn", StatusBarNotification::class.java)?.key
        }
    }

    private fun hookMeasurement(
        module: XposedModule,
        method: Method,
        pendingWidthPx: ThreadLocal<Int>,
        access: MeasurementAccess,
        tablet: Boolean,
    ) {
        // Let layout modes that plan the entire row publish their own geometry after this hook.
        module.profiledHook("IslandFixedWidthHook", method)
            .setPriority(XposedInterface.PRIORITY_DEFAULT - 1)
            .intercept { chain ->
                val width = pendingWidthPx.get() ?: return@intercept chain.proceed()
                pendingWidthPx.remove()
                val native = chain.proceed() ?: return@intercept null
                val params = chain.args[0] ?: return@intercept native
                runCatching { access.resize(native, params, width, tablet) }
                    .onFailure { error ->
                        logFailureOnce(module, "measurement-result") { "Fixed width unavailable: ${error.message}" }
                    }.getOrDefault(native)
            }
    }

    private class MeasurementAccess(paramsClass: Class<*>, resultClass: Class<*>) {
        private val screenWidth = paramsClass.getMethod("getScreenWidth")
        private val cutoutWidth = paramsClass.getMethod("getCutoutWidth")
        private val rtl = paramsClass.getMethod("isRtl")
        private val single = LayoutAccess(resultClass, "")
        private val dual = LayoutAccess(resultClass, "HasSmallIsland")
        private val margin = resultClass.getMethod("getBigIslandMarginWidth")
        private val constructor = resultClass.getConstructor(*Array(9) { Int::class.javaPrimitiveType!! })

        fun resize(native: Any, params: Any, requested: Int, tablet: Boolean): Any {
            val screen = screenWidth.readInt(params)
            val marginWidth = margin.readInt(native)
            val center = if (tablet) marginWidth else cutoutWidth.readInt(params)
            val originalSingle = single.read(native)
            val originalDual = dual.read(native)
            val fixedSingle = FixedIslandWidthGeometry.single(requested, screen, center, originalSingle)
            val fixedDual = if (tablet) originalDual else FixedIslandWidthGeometry.besideSmallIsland(
                requested, screen, center, rtl.invoke(params) == true, originalDual,
            )
            if (fixedSingle == originalSingle && fixedDual == originalDual) return native
            return constructor.newInstance(
                fixedSingle.width, fixedSingle.leading, fixedSingle.trailing, fixedSingle.x, marginWidth,
                fixedDual.width, fixedDual.leading, fixedDual.trailing, fixedDual.x,
            )
        }
    }

    private class LayoutAccess(type: Class<*>, suffix: String) {
        private val width = type.getMethod("getBigIslandViewWidth$suffix")
        private val leading = type.getMethod("getBigIslandLeftWidth$suffix")
        private val trailing = type.getMethod("getBigIslandRightWidth$suffix")
        private val x = type.getMethod("getBigIslandX$suffix")

        fun read(result: Any) = IslandHorizontalLayout(
            width.readInt(result), leading.readInt(result), trailing.readInt(result), x.readInt(result),
        )
    }

    private fun Method.readInt(receiver: Any): Int = invoke(receiver) as Int
}
