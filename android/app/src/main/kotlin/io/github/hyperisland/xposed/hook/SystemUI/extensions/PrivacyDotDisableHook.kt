package io.github.hyperisland.xposed.hook.SystemUI.extensions

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.view.View
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.reflect.Field
import java.util.Collections

/**
 * 禁用状态栏右上角的隐私圆点。
 *
 * 状态栏上的隐私提示在 HyperOS 上有两套实现，两边都拦：
 *
 * 1. MIUI 自己的「隐私光斑」窗口 —— `MiuiPrivacyFlaresDotController`：
 *    一个独立的 `PrivacyDotWindowView` 窗口，里面装 `mPrivacyCapsule`（胶囊，带应用图标的
 *    RemoteViews）、`mPrivacyDot`（圆点 ImageView）、`mPrivacyDotHotArea`（圆点热区）。
 *    圆点是靠 `show(...)` / `showPrivacyDotAndHideCapsule()` 这两个入口配合 miuix 动画显示出来的，
 *    圆点出现时把 `mPrivacyDot` 与热区强制 GONE，胶囊本身不动（只关圆点，不影响胶囊里的应用图标）。
 *    入口由 `MiuiPrivacyControllerImpl.updateDotVisibility()` 驱动，也一起兜住。
 *
 * 2. AOSP 那套四角隐私点 —— `PrivacyDotViewControllerImpl`：
 *    持有 `tl/tr/bl/br` 四个角上的圆点 View，每次状态变化走 `setNextViewState(ViewState)`。
 *    在它之后把四个 View 强制 GONE。SystemUI 若没用这套就是空转，没有副作用。
 *
 * 只改可见性，不动窗口、不动控制器状态：系统该记的隐私记录、点击弹出的隐私对话框都照旧，
 * 只是右上角不再画那颗点。开关关着时这个 Hook 连 init 都不进（零注入）。
 */
object PrivacyDotDisableHook : BaseHook() {

    private const val TAG = "HyperIsland[PrivacyDotDisable]"
    private const val PREF_ENABLED = "pref_disable_status_bar_privacy_dot"

    /** MIUI 隐私光斑窗口控制器：圆点、胶囊、热区都在这里。 */
    private const val FLARES_CONTROLLER =
        "com.android.systemui.statusbar.privacy.MiuiPrivacyFlaresDotController"

    /** MIUI 隐私总控制器：`updateDotVisibility()` 决定什么时候把圆点放出来。 */
    private const val MIUI_PRIVACY_CONTROLLER =
        "com.android.systemui.statusbar.privacy.MiuiPrivacyControllerImpl"

    /** AOSP 四角隐私点控制器（兜底）。 */
    private const val AOSP_DOT_CONTROLLER =
        "com.android.systemui.statusbar.events.PrivacyDotViewControllerImpl"

    /** MIUI 圆点窗口里的两个 View 字段。 */
    private val FLARES_DOT_FIELDS = arrayOf("mPrivacyDot", "mPrivacyDotHotArea")

    /** AOSP 四角圆点字段。 */
    private val AOSP_DOT_FIELDS = arrayOf("tl", "tr", "bl", "br")

    private val fieldCache = Collections.synchronizedMap(HashMap<String, Field>())

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (!ConfigManager.getBoolean(PREF_ENABLED, false)) {
            log(module) { "disabled by preference, skip" }
            return
        }
        val loader = param.defaultClassLoader
        hookFlaresController(module, loader)
        hookMiuiPrivacyController(module, loader)
        hookAospDotController(module, loader)
    }

    /** MIUI：圆点窗口的两个显示入口 + 圆点热区。 */
    private fun hookFlaresController(module: XposedModule, loader: ClassLoader) {
        val clazz = loadClass(loader, FLARES_CONTROLLER) ?: return
        clazz.declaredMethods
            .filter { method ->
                (method.name == "show" && method.parameterTypes.size == 6) ||
                    (method.name == "showPrivacyDotAndHideCapsule" &&
                        method.parameterTypes.isEmpty())
            }
            .forEach { method ->
                hookAfter(module, method) { instance -> hideFields(instance, FLARES_DOT_FIELDS) }
            }
    }

    /** MIUI：总控刷新圆点可见性时再兜一次。 */
    private fun hookMiuiPrivacyController(module: XposedModule, loader: ClassLoader) {
        val clazz = loadClass(loader, MIUI_PRIVACY_CONTROLLER) ?: return
        clazz.declaredMethods
            .filter { it.name == "updateDotVisibility" && it.parameterTypes.isEmpty() }
            .forEach { method ->
                hookAfter(module, method) { instance ->
                    val flares = readField(instance, "mPrivacyFlaresDotController")
                    hideFields(flares, FLARES_DOT_FIELDS)
                }
            }
    }

    /** AOSP：每次状态更新后把四角圆点强制隐藏。 */
    private fun hookAospDotController(module: XposedModule, loader: ClassLoader) {
        val clazz = loadClass(loader, AOSP_DOT_CONTROLLER) ?: return
        clazz.declaredMethods
            .filter { it.name == "setNextViewState" && it.parameterTypes.size == 1 }
            .forEach { method ->
                hookAfter(module, method) { instance -> hideFields(instance, AOSP_DOT_FIELDS) }
            }
    }

    /** 在目标方法执行完之后再压一次可见性，保证动画/状态机都抢不过它。 */
    private inline fun hookAfter(
        module: XposedModule,
        method: java.lang.reflect.Method,
        crossinline action: (Any?) -> Unit,
    ) {
        method.isAccessible = true
        module.profiledHook(TAG, method).intercept { chain ->
            val result = chain.proceed()
            runCatching { action(chain.thisObject) }
                .onFailure { logWarn(module, "hide privacy dot failed: ${it.message}") }
            result
        }
    }

    private fun hideFields(target: Any?, names: Array<String>) {
        if (target == null) return
        names.forEach { name ->
            val view = readField(target, name) as? View ?: return@forEach
            if (view.visibility != View.GONE) view.visibility = View.GONE
        }
    }

    private fun readField(target: Any?, name: String): Any? {
        if (target == null) return null
        return runCatching { field(target, name)?.get(target) }.getOrNull()
    }

    private fun field(target: Any, name: String): Field? {
        val key = target.javaClass.name + "#" + name
        fieldCache[key]?.let { return it }
        val field = runCatching {
            target.javaClass.getDeclaredField(name).apply { isAccessible = true }
        }.getOrNull() ?: return null
        fieldCache[key] = field
        return field
    }

    private fun loadClass(loader: ClassLoader, name: String): Class<*>? =
        runCatching { loader.loadClass(name) }.getOrNull()
}
