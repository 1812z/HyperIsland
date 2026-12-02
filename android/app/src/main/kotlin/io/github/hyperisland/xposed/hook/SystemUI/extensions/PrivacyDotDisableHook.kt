package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.view.View
import android.widget.ImageView
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam

/** Hides the native status-bar privacy dot and its control center transition. */
object PrivacyDotDisableHook : BaseHook() {

    private const val TAG = "HyperIsland[PrivacyDotDisable]"
    private const val SYSTEM_UI = "com.android.systemui"
    private const val CONTROL_CENTER = "$SYSTEM_UI.controlcenter.shade"

    @Volatile
    private var dotViewIds: IntArray? = null

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        val loader = param.defaultClassLoader
        runCatching { hookStatusBarDotBinding(module, loader) }
            .onFailure { logWarn(module, "Unable to hook status-bar dot binding: ${it.message}") }
        runCatching { hookControlCenterDotBinding(module, loader) }
            .onFailure { logWarn(module, "Unable to hook control center dot binding: ${it.message}") }
        runCatching { hookControlCenterDotAnchor(module, loader) }
            .onFailure { logWarn(module, "Unable to hook control center dot anchor: ${it.message}") }
        hookDotVisibility(module)
    }

    private fun hookStatusBarDotBinding(module: XposedModule, loader: ClassLoader) {
        val controller = loader.loadClass("$SYSTEM_UI.statusbar.phone.MiuiHomePrivacyController")
        val dotField = controller.getDeclaredField("mDotView").apply { isAccessible = true }
        val bindDot = controller.getDeclaredMethod("initFolme\$2")
        module.profiledHook(TAG, bindDot).intercept { chain ->
            val result = chain.proceed()
            // Folme animates View alpha. The ImageView's drawable alpha is independent of it.
            (dotField.get(chain.thisObject) as? ImageView)?.imageAlpha = 0
            result
        }
        log(module) { "Installed native status-bar dot binding hook" }
    }

    private fun hookControlCenterDotBinding(module: XposedModule, loader: ClassLoader) {
        val container = loader.loadClass("$CONTROL_CENTER.MiuiFakePrivacyContainerView")
        val dotField = container.getDeclaredField("mIconDot").apply { isAccessible = true }
        // The layout include assigns the container's ID after onFinishInflate.
        val attach = container.getDeclaredMethod("onAttachedToWindow")
        module.profiledHook(TAG, attach).intercept { chain ->
            val result = chain.proceed()
            val view = chain.thisObject as View
            val transitionContainerId = view.resources.getIdentifier("normal_fake_privacy_container", "id", SYSTEM_UI)
            if (transitionContainerId != 0 && view.id == transitionContainerId) {
                (dotField.get(view) as? ImageView)?.imageAlpha = 0
            }
            result
        }
    }

    private fun hookControlCenterDotAnchor(module: XposedModule, loader: ClassLoader) {
        val controller = loader.loadClass("$CONTROL_CENTER.ControlCenterHeaderExpandController")
        val anchor = controller.getDeclaredField("privacyDotAnchor").apply { isAccessible = true }
        val translationX = controller.getDeclaredField("normalControlPrivacyTranslationX").apply { isAccessible = true }
        val translationY = controller.getDeclaredField("normalControlPrivacyTranslationY").apply { isAccessible = true }
        module.profiledHook(TAG, controller.getDeclaredMethod("updateLocation")).intercept { chain ->
            val result = chain.proceed()
            val instance = chain.thisObject
            // The stock calculation uses the dot's bounds even when its image is transparent.
            anchor.set(instance, null)
            translationX.setInt(instance, 0)
            translationY.setInt(instance, 0)
            result
        }
    }

    private fun hookDotVisibility(module: XposedModule) {
        val setVisibility = View::class.java.getDeclaredMethod("setVisibility", Int::class.javaPrimitiveType)
        module.profiledHook(TAG, setVisibility).intercept { chain ->
            val view = chain.thisObject as View
            if (chain.args[0] == View.VISIBLE && view.id != View.NO_ID &&
                view.id in resolveDotViewIds(module, view)
            ) {
                chain.proceed(arrayOf(View.INVISIBLE))
            } else {
                chain.proceed()
            }
        }
    }

    private fun resolveDotViewIds(module: XposedModule, view: View): IntArray {
        dotViewIds?.let { return it }
        if (view.context.packageName != SYSTEM_UI) return EMPTY_IDS
        return synchronized(this) {
            dotViewIds ?: listOf(
                "privacy_dot_image",
                "fullscreen_dot_hot_area",
                "privacy_dot_top_left_container",
                "privacy_dot_top_right_container",
                "privacy_dot_bottom_left_container",
                "privacy_dot_bottom_right_container",
            ).map { view.resources.getIdentifier(it, "id", SYSTEM_UI) }
                .filter { it != 0 }
                .toIntArray()
                .also {
                    dotViewIds = it
                    log(module) { "Resolved ${it.size} SystemUI privacy dot view IDs" }
                }
        }
    }

    private val EMPTY_IDS = IntArray(0)
}
