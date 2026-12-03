package io.github.hyperisland.xposed.hook

import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference

internal object LockscreenNotificationShade {
    private const val KEYGUARD = 1
    private const val SHADE_LOCKED = 2

    @Volatile private var readActive: (() -> Boolean?)? = null

    fun install(module: XposedModule, classLoader: ClassLoader) {
        val panelClass = classLoader.loadClass("com.android.systemui.shade.NotificationPanelExpandController")
        val statusController = panelClass.getDeclaredField("statusBarStateControllerExt").apply { isAccessible = true }
        val statusFlow = statusController.type.getDeclaredField("statusBarState").apply { isAccessible = true }
        val statusValue = statusFlow.type.getMethod("getValue")
        val getTracking = panelClass.getMethod("getTracking")
        val trackingValue = getTracking.returnType.getMethod("getValue")

        panelClass.declaredConstructors.forEach { constructor ->
            module.profiledHook("TempHiddenBehaviorHook", constructor).intercept { chain ->
                val result = chain.proceed()
                chain.thisObject?.let { panel ->
                    val panelRef = WeakReference(panel)
                    readActive = {
                        panelRef.get()?.let { current ->
                            val state = (statusValue.invoke(statusFlow.get(statusController.get(current))) as Number).toInt()
                            when (state) {
                                // The host calls show(false) on KEYGUARD too. Its visible,
                                // appearance and height signals also describe the lock screen.
                                KEYGUARD -> trackingValue.invoke(getTracking.invoke(current)) as Boolean
                                SHADE_LOCKED -> true
                                else -> null
                            }
                        }
                    }
                }
                result
            }
        }
    }

    fun isActive(): Boolean? = runCatching { readActive?.invoke() }.getOrNull()
}

