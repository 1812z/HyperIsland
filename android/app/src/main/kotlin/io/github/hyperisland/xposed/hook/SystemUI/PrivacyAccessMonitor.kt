package io.github.hyperisland.xposed.hook

import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.SystemClock
import android.os.UserHandle
import io.github.hyperisland.utils.PrivacyPermission
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/** Ordered from highest to lowest priority for the collapsed dot. */
internal enum class PrivacyAccess(
    val permission: PrivacyPermission,
    val color: String,
    val systemIcon: String,
    val fallbackIcon: String,
    vararg val operations: String,
) {
    CAMERA(PrivacyPermission.CAMERA, "#FFFF453A", "ic_privacy_icon_camera", "ic_menu_camera",
        "camera"),
    MICROPHONE(PrivacyPermission.MICROPHONE, "#FFFF9F0A", "ic_privacy_icon_mic", "ic_btn_speak_now",
        "record_audio", "record_audio_hotword", "record_audio_sandboxed"),
    LOCATION(PrivacyPermission.LOCATION, "#FF32D74B", "ic_privacy_icon_location", "ic_menu_mylocation",
        "fine_location", "coarse_location", "monitor_location", "monitor_location_high_power"),
}

private class PrivacyIndicatorPolicy(private val context: Context) {
    private val showPackage = runCatching {
        Class.forName("android.permission.PermissionManager").getMethod(
            "shouldShowPackageForIndicatorCached", Context::class.java, String::class.java,
        )
    }.getOrNull()
    private val getPermissionFlags = runCatching {
        PackageManager::class.java.getMethod(
            "getPermissionFlags", String::class.java, String::class.java, UserHandle::class.java,
        )
    }.getOrNull()
    private val getUidImportance = runCatching {
        ActivityManager::class.java.getMethod("getUidImportance", Int::class.javaPrimitiveType)
    }.getOrNull()
    private val activityManager = context.getSystemService(ActivityManager::class.java)

    fun shouldShow(category: PrivacyAccess, op: String, uid: Int, packageName: String): Boolean {
        if (packageName.isBlank() || packageName in INTERNAL_PACKAGES) return false
        if (runCatching { showPackage?.invoke(null, context, packageName) }.getOrNull() == false) {
            return false
        }
        if (category != PrivacyAccess.LOCATION) return true

        // Match the foreground location indicator without depending on its fine-location-only
        // AppOps subscription. Monitor ops inherit the user's fine or coarse permission.
        val importance = runCatching { getUidImportance?.invoke(activityManager, uid) as? Int }.getOrNull()
        if (importance != null && importance > ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE) {
            return false
        }
        return when (op) {
            AppOpsManager.OPSTR_FINE_LOCATION ->
                isSensitiveLocation(Manifest.permission.ACCESS_FINE_LOCATION, uid, packageName)
            AppOpsManager.OPSTR_COARSE_LOCATION ->
                isSensitiveLocation(Manifest.permission.ACCESS_COARSE_LOCATION, uid, packageName)
            else -> isSensitiveLocation(Manifest.permission.ACCESS_FINE_LOCATION, uid, packageName) ||
                isSensitiveLocation(Manifest.permission.ACCESS_COARSE_LOCATION, uid, packageName)
        }
    }

    private fun isSensitiveLocation(permission: String, uid: Int, packageName: String): Boolean {
        val flags = runCatching {
            getPermissionFlags?.invoke(
                context.packageManager, permission, packageName, UserHandle.getUserHandleForUid(uid),
            ) as? Int
        }.getOrNull() ?: return true
        val granted = context.checkPermission(permission, -1, uid) == PackageManager.PERMISSION_GRANTED
        val sensitiveFlag = if (granted) USER_SENSITIVE_WHEN_GRANTED else USER_SENSITIVE_WHEN_DENIED
        return flags and sensitiveFlag != 0
    }

    private companion object {
        val INTERNAL_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            // Carrier calls have separate presentation in the control center.
            "com.android.phone",
            "com.android.server.telecom",
            // Some HyperOS builds omit the internal AI engine from their privacy UI.
            "com.xiaomi.aicr",
        )
        const val USER_SENSITIVE_WHEN_GRANTED = 1 shl 8
        const val USER_SENSITIVE_WHEN_DENIED = 1 shl 9
    }
}

internal data class PrivacyAccessSnapshot(
    private val accesses: List<Pair<PrivacyAccess, String>> = emptyList(),
) {
    val categories: List<PrivacyAccess> = accesses.map { it.first }
    val packageName: String = accesses.lastOrNull()?.second.orEmpty()
    val dotAccess: PrivacyAccess?
        get() = categories.minByOrNull { it.ordinal }

    fun forPermissions(permissions: Set<PrivacyPermission>): PrivacyAccessSnapshot =
        PrivacyAccessSnapshot(accesses.filter { it.first.permission in permissions })
}

internal class PrivacyAccessMonitor(
    private val handler: Handler,
    private val onChanged: (PrivacyAccessSnapshot, Boolean) -> Unit,
) {
    private data class Key(val op: String, val uid: Int, val packageName: String)
    private data class Access(var active: Boolean = false, var notedUntil: Long = 0L)

    private val categoryByOp = PrivacyAccess.entries
        .flatMap { category -> category.operations.map { "android:$it" to category } }
        .toMap()
    private val accesses = LinkedHashMap<Key, Access>()
    private var snapshot = PrivacyAccessSnapshot()
    private var expiryAt: Long? = null
    private val expiry = Runnable {
        expiryAt = null
        val now = SystemClock.uptimeMillis()
        accesses.entries.removeAll { (_, access) -> !access.active && access.notedUntil <= now }
        publish(started = false)
        scheduleExpiry()
    }

    fun start(context: Context, onFailure: (String, Throwable) -> Unit) {
        val appOps = context.getSystemService(AppOpsManager::class.java) ?: return
        // Vendors may omit an op supported by other Android versions. One missing op must not
        // prevent AppOpsManager from registering the rest of the list.
        val toCode = AppOpsManager::class.java.getMethod("strOpToOp", String::class.java)
        val ops = categoryByOp.keys.filter { name ->
            runCatching { (toCode.invoke(null, name) as Int) >= 0 }.getOrDefault(false)
        }.toTypedArray()
        if (ops.isEmpty()) return

        val executor = Executor { handler.post(it) }
        val policy = PrivacyIndicatorPolicy(context)
        runCatching {
            val listener = AppOpsManager.OnOpActiveChangedListener::class.java
            val watcher = createWatcher(listener, "onOpActiveChanged") { args ->
                val activeIndex = when (args.size) {
                    4 -> 3
                    7 -> 4
                    8 -> {
                        if (args[4] != DEFAULT_DEVICE_ID) return@createWatcher
                        5
                    }
                    else -> return@createWatcher
                }
                val active = args[activeIndex] as? Boolean ?: return@createWatcher
                if (activeIndex > 3) {
                    val flags = args[activeIndex + 1] as? Int ?: return@createWatcher
                    val chainId = args[activeIndex + 2] as? Int ?: return@createWatcher
                    if (chainId != NO_ATTRIBUTION_CHAIN && flags != 0 &&
                        flags and VISIBLE_ATTRIBUTION_FLAGS == 0
                    ) return@createWatcher
                }
                eventKey(args)?.let { onAccess(it, active, policy) }
            } as AppOpsManager.OnOpActiveChangedListener
            appOps.startWatchingActive(ops, executor, watcher)
        }.onFailure { onFailure("active", it) }

        runCatching {
            val listener = Class.forName("android.app.AppOpsManager\$OnOpNotedListener")
            val watcher = createWatcher(listener, "onOpNoted") { args ->
                if (args.size !in 6..7 || args.last() != AppOpsManager.MODE_ALLOWED ||
                    (args.size == 7 && args[4] != DEFAULT_DEVICE_ID)
                ) return@createWatcher
                val flags = args[args.lastIndex - 1] as? Int ?: return@createWatcher
                if (flags != 0 && flags and INDICATOR_NOTE_FLAGS == 0) return@createWatcher
                eventKey(args)?.let { onAccess(it, active = null, policy = policy) }
            }
            AppOpsManager::class.java.getMethod(
                "startWatchingNoted", Array<String>::class.java, Executor::class.java, listener,
            ).invoke(appOps, ops, executor, watcher)
        }.onFailure { onFailure("noted", it) }
    }

    private fun createWatcher(
        listener: Class<*>,
        callbackName: String,
        onEvent: (Array<out Any?>) -> Unit,
    ): Any = Proxy.newProxyInstance(listener.classLoader, arrayOf(listener)) { instance, method, args ->
        when (method.name) {
            callbackName -> {
                args?.let(onEvent)
                null
            }
            "equals" -> instance === args?.firstOrNull()
            "hashCode" -> System.identityHashCode(instance)
            "toString" -> "HyperIslandPrivacyWatcher($callbackName)"
            else -> null
        }
    }

    private fun eventKey(args: Array<out Any?>): Key? {
        val op = args[0] as? String ?: return null
        val uid = args[1] as? Int ?: return null
        val packageName = args[2] as? String ?: return null
        return Key(op, uid, packageName)
    }

    private fun onAccess(key: Key, active: Boolean?, policy: PrivacyIndicatorPolicy) {
        val category = categoryByOp[key.op] ?: return

        val now = SystemClock.uptimeMillis()
        val previous = accesses[key]
        if (previous == null && (active == false || accesses.size >= MAX_ACCESSES)) return
        if (previous == null && !policy.shouldShow(category, key.op, key.uid, key.packageName)) return
        val wasVisible = previous != null
        val access = previous ?: Access().also { accesses[key] = it }
        if (active == null) access.notedUntil = now + NOTED_DURATION_MS else access.active = active

        val visible = access.active || access.notedUntil > now
        if (!visible) accesses.remove(key)
        if (visible != wasVisible) publish(started = visible)
        scheduleExpiry()
    }

    private fun publish(started: Boolean) {
        // Deduplicate aliases while preserving each category's most recent start order.
        val visible = accesses.keys.toList().asReversed()
            .map { categoryByOp.getValue(it.op) to it.packageName }
            .distinctBy { it.first }.asReversed()
        val next = PrivacyAccessSnapshot(visible)
        if (next == snapshot) return
        snapshot = next
        onChanged(next, started)
    }

    private fun scheduleExpiry() {
        val next = accesses.values.asSequence()
            .filterNot { it.active }
            .minOfOrNull { it.notedUntil }
        if (next == expiryAt) return
        handler.removeCallbacks(expiry)
        expiryAt = next
        if (next != null) handler.postAtTime(expiry, next)
    }

    private companion object {
        const val NOTED_DURATION_MS = 5_000L
        const val MAX_ACCESSES = 256
        const val DEFAULT_DEVICE_ID = 0
        const val NO_ATTRIBUTION_CHAIN = -1
        // SystemUI keeps the accessor (0x1) and trusted chains (0x8).
        const val VISIBLE_ATTRIBUTION_FLAGS = 0x1 or 0x8
        // PermissionUsageHelper counts self, untrusted proxies, and trusted recipients.
        const val INDICATOR_NOTE_FLAGS = 0x1 or 0x4 or 0x8
    }
}
