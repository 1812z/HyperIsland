package io.github.hyperisland.xposed.hook

import java.util.concurrent.Executors
import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.app.Application
import android.app.KeyguardManager
import android.app.PendingIntent
import android.os.BatteryManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import android.view.View
import android.widget.RemoteViews
import io.github.hyperisland.R
import io.github.hyperisland.xposed.hook.SystemUI.behavior.SingleIslandDispatchHook
import io.github.hyperisland.utils.KEEP_ISLAND_MASTER_KEY
import io.github.hyperisland.utils.PrivacyDotScope
import io.github.hyperisland.utils.PrivacyIslandMode
import io.github.hyperisland.utils.PrivacyIslandOptions
import io.github.hyperisland.utils.PrivacyIslandSide
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.SystemUI.DynamicIslandVisibilityHook
import io.github.hyperisland.xposed.hook.SystemUI.data.IslandDataManager
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.islanddispatch.definition.IslandRequest
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.hyperisland.xposed.utils.moduleContext
import io.github.hyperisland.xposed.utils.toRounded
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.io.File
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import org.json.JSONArray

object KeepIslandHook : BaseHook() {

    private const val TAG = "HyperIsland[KeepIsland]"
    private const val PREF_KEY = "pref_keep_island"

    private const val PREF_KEY_PREFIX = "pref_keep_island_"
    private const val PREF_KEY_CHARGING_FOLLOW_DEFAULT =
        "pref_keep_island_charging_follow_default"
    private const val PREF_KEY_LOCKED_FOLLOW_DEFAULT =
        "pref_keep_island_locked_follow_default"

    private const val PREF_KEY_SHOW_NOTIFICATION = "pref_keep_island_show_notification"

    private const val PREF_KEY_AUTO_HIDE = "pref_keep_island_auto_hide"

    private const val PREF_KEY_HIDE_LANDSCAPE = "pref_keep_island_hide_landscape"

    private const val PREF_KEY_HIGHLIGHT_COLOR = "pref_keep_island_highlight_color"

    private const val PREF_KEY_LEFT_HIGHLIGHT = "pref_keep_island_left_highlight"

    private const val PREF_KEY_RIGHT_HIGHLIGHT = "pref_keep_island_right_highlight"

    private const val PREF_KEY_LEFT_CONTENT = "pref_keep_island_left_content"

    private const val PREF_KEY_RIGHT_CONTENT = "pref_keep_island_right_content"

    private const val PREF_KEY_CAROUSEL_INTERVAL = "pref_keep_island_carousel_interval_seconds"

    private const val PREF_KEY_FOCUS_NOTIFICATION = "pref_keep_island_focus_notification"

    private const val PREF_KEY_FOCUS_CONTENT_TYPE = "pref_keep_island_focus_content_type"

    private const val PREF_KEY_EXPAND_TEXT_COLOR_MODE =
        "pref_keep_island_expand_text_color_mode"

    private const val PREF_KEY_NOTIFICATION_TITLE = "pref_keep_island_notification_title"

    private const val PREF_KEY_NOTIFICATION_CONTENT = "pref_keep_island_notification_content"

    private const val PREF_KEY_SHOW_ISLAND_ICON = "pref_keep_island_show_island_icon"

    private const val PREF_KEY_CUSTOM_ICON_PATH = "pref_keep_island_custom_icon_path"


    private const val KEEP_ISLAND_NOTIF_ID = 0x4B494B49

    private const val PRIVACY_ISLAND_NOTIF_ID = 0x50524956
    private const val PRIVACY_ISLAND_CHANNEL = "privacy_island"
    private const val KEEP_ISLAND_CHANNEL = "keep_island"

    const val ACTION_REFRESH_KEEP_ISLAND =
        "io.github.hyperisland.action.REFRESH_KEEP_ISLAND"

    private const val RESTORE_DELAY_MS = 500L
    private const val CLOSE_HANDOFF_TIMEOUT_MS = 2000L
    private const val MAX_CLOSE_KEYS = 32
    private const val ISLAND_PACKAGE = "miui.systemui.dynamicisland."

    private const val DATA_UPDATE_INTERVAL_MS = 1000L

    /** 隐私圆点接管常驻岛的停留时长。 */
    private const val PRIVACY_TAKEOVER_MS = 2000L

    private const val PRIVACY_ICON_DP = 18
    private const val PRIVACY_ICON_GAP_DP = 2
    private const val PRIVACY_ICON_STRIP_HEIGHT_DP = 24

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: android.content.Context? = null
    @Volatile
    private var posted = false

    private var cachedModule: XposedModule? = null

    private val activeRealKeys = ConcurrentHashMap.newKeySet<String>()
    private var keepSlotConflicted = false

    @Volatile
    private var autoHideTrackingEnabled = false

    private var privacyWatcherStarted = false
    @Volatile
    private var privacyInstalled = false
    private var privacyEnabled = false
    private var privacyOptions = PrivacyIslandOptions()
    private var privacyYielding = false
    private var observedPrivacyAccess = PrivacyAccessSnapshot()

    private var privacyAccess = PrivacyAccessSnapshot()

    @Volatile
    private var privacyTakeover: PrivacyTakeover? = null

    // A null value means the independent island is not currently posted.
    private var independentIslandExpanded: Boolean? = null
    private val emptyPrivacyIslandIcon by lazy {
        Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
    }
    private val removeIndependentPrivacyIsland = Runnable {
        appContext?.let { context ->
            if (independentIslandExpanded != null) IslandDispatcher.cancel(context, PRIVACY_ISLAND_NOTIF_ID)
        }
        independentIslandExpanded = null
    }
    private var privacyPhaseRunnable: Runnable? = null
    private val restoreIndependentPrivacyIsland = Runnable {
        val occupied = DynamicIslandVisibilityHook.currentSlotKeys()?.any(::blocksIndependentPrivacyIsland)
        if (privacyYielding && privacyAvoidanceEnabled() && occupied != true) {
            setPrivacyYielding(false)
        }
    }

    private var restoreRunnable: Runnable? = null
    @Volatile
    private var closeHandoff: CloseHandoff? = null
    @Volatile
    private var removedKeepSlot: RemovedKeepSlot? = null
    private var closeHandoffTimeout: Runnable? = null
    private val handoffTrackedKeys = ConcurrentHashMap.newKeySet<String>()
    private val closeHookClasses = Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>())
    private val immediateRemovalKey = ThreadLocal<String>()

    private var periodicDataUpdateRunnable: Runnable? = null

    private var carouselIndex = 0L

    private var lastCarouselAdvanceAt = 0L

    private var cachedContentConfig: ContentConfig? = null

    private val dataChangedListener: () -> Unit = { scheduleContentUpdateFromDataChange() }
    private val islandVisibilityListener: (DynamicIslandVisibilityHook.Event) -> Unit = { event ->
        if (Looper.myLooper() == mainHandler.looper) {
            handleIslandVisibilityEvent(event)
        } else {
            mainHandler.post { handleIslandVisibilityEvent(event) }
        }
    }

    private var dataListenerRegistered = false
    private var islandVisibilityListenerRegistered = false

    private var keepIslandContentCustomized = false

    private var lastContentUpdateAt = 0L

    private var lastContentUpdateSignature: String? = null

    private var cachedPanelFocusContent: FocusContent? = null

    private val cpuTrend = ArrayDeque<Float>()

    private val gpuTrend = ArrayDeque<Float>()

    private val memoryTrend = ArrayDeque<Float>()

    private var lastPerformanceSampleAt = 0L

    private val chargingTrend = ArrayDeque<ChargingSample>()

    private var chargingSessionStartedAt = 0L

    private var lastChargingSampleAt = 0L

    private var chargingSampleIntervalMs = CHARGING_SAMPLE_INTERVAL_MS

    private var chargingChartMode = ChargingChartMode.POWER

    private var chargingSessionIsCharging: Boolean? = null

    private var chargingReceiverRegistered = false

    private var sceneStateReceiverRegistered = false

    @Volatile
    private var powerConnected = false

    @Volatile
    private var keyguardLocked = false

    private var configurationCallbacksRegistered = false

    private var displayListenerRegistered = false
    private var statusBarTintListenerRegistered = false

    override fun getTag() = TAG

    private fun refreshFromSettings() {
        mainHandler.removeCallbacks(settingsRefresh)
        mainHandler.postDelayed(settingsRefresh, 300L)
    }

    private val settingsRefresh = Runnable {
        if (appContext != null) {
            cachedContentConfig = null
            cachedPanelFocusContent = null
            carouselIndex = 0L
            lastCarouselAdvanceAt = System.currentTimeMillis()
            if (privacyInstalled) refreshPrivacyOptions(refreshContent = false)
            if (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) !=
                FOCUS_CONTENT_CHARGING
            ) {
                resetChargingSession()
            }
            evaluateKeepIsland()
            if (posted) {
                appContext?.let { postKeepIsland(it, restore = true) }
                if (hasConfiguredKeepIslandContent()) {
                    schedulePeriodicDataUpdate()
                } else {
                    cancelPeriodicDataUpdate()
                }
            }
        }
    }

    private fun startPrivacyWatcher(context: Context) {
        if (privacyWatcherStarted) return
        privacyWatcherStarted = true
        refreshPrivacyOptions(refreshContent = false)
        runCatching {
            PrivacyAccessMonitor(mainHandler, ::handlePrivacyAccessChanged).start(context) { kind, error ->
                cachedModule?.let { logError(it, "privacy $kind watcher unavailable: ${error.message}") }
            }
        }.onFailure { error ->
            cachedModule?.let { logError(it, "privacy watcher unavailable: ${error.message}") }
        }
    }

    private fun handlePrivacyAccessChanged(snapshot: PrivacyAccessSnapshot, started: Boolean) {
        observedPrivacyAccess = snapshot
        val selectedAccess = snapshot.forPermissions(privacyOptions.permissions)
        if (privacyAccess == selectedAccess) return
        privacyAccess = selectedAccess
        if (!privacyEnabled) {
            cancelPrivacyTakeover(restore = true)
            return
        }
        val context = appContext ?: return
        DynamicIslandVisibilityHook.currentSlotKeys()?.let(::reconcilePrivacyAvoidance)
        val current = privacyTakeover
        if (selectedAccess.categories.isEmpty()) {
            // Leave a short access visible for the full takeover duration.
            if (current?.expanded == true) {
                syncPrivacyDot()
            } else if (current != null) {
                cancelPrivacyTakeover(restore = true, fadeDot = true)
            }
        } else if (started && (privacyOptions.mode == PrivacyIslandMode.INDEPENDENT || canTakeOverKeepIsland(context))) {
            showPrivacyTakeover(context)
        } else {
            renderPrivacyTakeover(context, expanded = current?.expanded == true)
        }
    }

    private fun readPrivacyOptions(): PrivacyIslandOptions =
        PrivacyIslandOptions.decode(ConfigManager.getString(PrivacyIslandOptions.KEY))

    private fun refreshPrivacyOptions(refreshContent: Boolean) {
        val next = readPrivacyOptions()
        val enabled = ConfigManager.getBoolean(PrivacyIslandOptions.ENABLED_KEY, false) &&
                !next.needsKeepIsland(ConfigManager.getBoolean(KEEP_ISLAND_MASTER_KEY, true))
        PrivacyDotOverlay.setGeometry(next.dotGeometry)
        if (next == privacyOptions.copy(dotGeometry = next.dotGeometry) && enabled == privacyEnabled) {
            privacyOptions = next
            return
        }
        val modeChanged = next.mode != privacyOptions.mode
        if (modeChanged) cancelPrivacyTakeover(restore = refreshContent)
        privacyEnabled = enabled
        privacyOptions = next
        mainHandler.removeCallbacks(restoreIndependentPrivacyIsland)
        privacyYielding = privacyAvoidanceEnabled() &&
            (DynamicIslandVisibilityHook.currentSlotKeys()?.any(::blocksIndependentPrivacyIsland) ?: privacyYielding)
        DynamicIslandVisibilityHook.requestSlotRead()
        privacyAccess = observedPrivacyAccess.forPermissions(next.permissions)
        if (!enabled || privacyAccess.categories.isEmpty()) {
            cancelPrivacyTakeover(restore = refreshContent)
            return
        }
        val context = appContext ?: return
        if (modeChanged && next.mode == PrivacyIslandMode.INDEPENDENT) {
            showPrivacyTakeover(context)
        } else {
            renderPrivacyTakeover(context, expanded = privacyTakeover?.expanded == true, refreshContent = refreshContent)
        }
    }

    private fun privacyAvoidanceEnabled(): Boolean = privacyEnabled && privacyOptions.autoYieldEnabled

    private fun blocksIndependentPrivacyIsland(key: String): Boolean =
        privacyDotHost(key) != PrivacyDotHost.INDEPENDENT_ISLAND

    private fun reconcilePrivacyAvoidance(keys: Set<String>) {
        if (!privacyAvoidanceEnabled()) return
        if (keys.any(::blocksIndependentPrivacyIsland)) {
            mainHandler.removeCallbacks(restoreIndependentPrivacyIsland)
            if (!privacyYielding) {
                setPrivacyYielding(true)
            } else if (privacyAccess.dotAccess != null) {
                PrivacyDotAnchorHook.attachAvoidanceSlots(privacyOptions.dotSide)
            }
        } else if (privacyYielding && !mainHandler.hasCallbacks(restoreIndependentPrivacyIsland)) {
            mainHandler.postDelayed(restoreIndependentPrivacyIsland, RESTORE_DELAY_MS)
        }
    }

    private fun setPrivacyYielding(value: Boolean) {
        if (privacyYielding == value) return
        privacyYielding = value
        val context = appContext ?: return
        if (privacyAccess.categories.isNotEmpty()) {
            renderPrivacyTakeover(context, expanded = false)
        } else if (value) {
            cancelPrivacyTakeover(restore = false)
        }
    }

    /** 只有常驻岛真的在显示时才接管：被真实通知挤掉、横屏隐藏、息屏都直接跳过。 */
    private fun canTakeOverKeepIsland(context: Context): Boolean {
        if (!posted || !shouldPostKeepNotification()) return false
        if (defaultDisplayState(context) == Display.STATE_OFF) return false
        return shouldEnableIsland(context)
    }

    private fun showPrivacyTakeover(context: Context) {
        renderPrivacyTakeover(context, expanded = true)
        if (privacyTakeover?.expanded == true) schedulePrivacyDotPhase()
    }

    private fun schedulePrivacyDotPhase() {
        cancelPrivacyPhase()
        val runnable = Runnable {
            privacyPhaseRunnable = null
            val ctx = appContext ?: return@Runnable
            if (privacyAccess.categories.isEmpty()) {
                cancelPrivacyTakeover(restore = true)
            } else {
                renderPrivacyTakeover(ctx, expanded = false)
            }
        }
        privacyPhaseRunnable = runnable
        mainHandler.postDelayed(runnable, PRIVACY_TAKEOVER_MS)
    }

    private fun cancelPrivacyPhase() {
        privacyPhaseRunnable?.let(mainHandler::removeCallbacks)
        privacyPhaseRunnable = null
    }

    private fun renderPrivacyTakeover(context: Context, expanded: Boolean, refreshContent: Boolean = true) {
        val categories = privacyAccess.categories
        if (categories.isEmpty()) {
            cancelPrivacyTakeover(restore = true)
            return
        }
        val packageName = privacyAccess.packageName
        val expandContent = expanded && !privacyYielding
        val permissionNames = if (expandContent && privacyOptions.permissionNameSide != PrivacyIslandSide.HIDDEN) {
            val resources = context.moduleContext().resources
            val separator = runCatching { resources.getString(R.string.privacy_island_name_separator) }
                .getOrDefault(", ")
            categories.joinToString(separator) { access ->
                runCatching { resources.getString(access.permission.labelRes) }
                    .getOrDefault(access.permission.storageValue)
            }
        } else ""
        val applicationName = if (expandContent && privacyOptions.applicationNameSide != PrivacyIslandSide.HIDDEN) {
            applicationLabel(context, packageName)
        } else ""
        val texts = privacyOptions.visibleTexts(permissionNames, applicationName)
        val showExpanded = expandContent && privacyOptions.hasExpandedContent(texts)
        val wasExpanded = privacyTakeover?.expanded == true
        if (!showExpanded) cancelPrivacyPhase()
        val iconSide = if (showExpanded) privacyOptions.iconSide else PrivacyIslandSide.HIDDEN
        val iconStrip = if (iconSide != PrivacyIslandSide.HIDDEN) createPrivacyIcon(context, categories) else null
        val takeover = PrivacyTakeover(
            categories = categories,
            expanded = showExpanded,
            icon = when {
                iconStrip == null -> null
                categories.size == 1 -> iconStrip
                else -> createPrivacyIcon(context, listOf(categories.last()))
            },
            iconStrip = iconStrip,
            iconSide = iconSide,
            color = categories.last().color,
            texts = texts.first.ifBlank { " " } to texts.second,
        )
        privacyTakeover = takeover
        if (privacyYielding) {
            mainHandler.removeCallbacks(removeIndependentPrivacyIsland)
            removeIndependentPrivacyIsland.run()
            PrivacyDotAnchorHook.attachAvoidanceSlots(privacyOptions.dotSide)
        } else if (privacyOptions.mode == PrivacyIslandMode.INDEPENDENT) {
            updateIndependentPrivacyIsland(context, takeover)
        } else if (refreshContent && (showExpanded || wasExpanded)) {
            updateKeepIslandContent(context, force = true)
        }
        syncPrivacyDot()
        diag { "privacy takeover categories=$categories expanded=$showExpanded pkg=$packageName" }
    }

    private fun updateIndependentPrivacyIsland(context: Context, takeover: PrivacyTakeover) {
        mainHandler.removeCallbacks(removeIndependentPrivacyIsland)
        if (!takeover.expanded && independentIslandExpanded == false) return

        val request = IslandRequest(
            title = takeover.texts.first,
            content = takeover.texts.second.ifBlank { " " },
            icon = takeover.icon ?: emptyPrivacyIslandIcon,
            bigIslandLeftImage = takeover.leftIconStrip,
            bigIslandRightImage = takeover.rightIconStrip,
            notifId = PRIVACY_ISLAND_NOTIF_ID,
            timeoutSecs = Int.MAX_VALUE,
            firstFloat = false,
            enableFloat = false,
            showNotification = false,
            preserveStatusBarSmallIcon = false,
            isOngoing = true,
            showIslandIcon = takeover.leftIconStrip != null,
            sourcePackage = "io.github.hyperisland",
            sourceChannelId = PRIVACY_ISLAND_CHANNEL,
            highlightColor = takeover.color.takeIf { takeover.expanded },
            showLeftHighlightColor = takeover.texts.first.isNotBlank(),
            showRightHighlightColor = takeover.texts.second.isNotBlank(),
            islandOnly = true,
            updatable = independentIslandExpanded != null,
        )
        if (IslandDispatcher.post(context, request)) independentIslandExpanded = takeover.expanded
    }

    private fun syncPrivacyDot() {
        val takeover = privacyTakeover
        val access = privacyAccess.dotAccess
        val side = privacyOptions.dotSide
        if (!privacyEnabled || access == null || takeover == null ||
            (takeover.expanded && takeover.hasContentOn(side))
        ) {
            PrivacyDotOverlay.setColor(null)
            return
        }
        val host = if (privacyOptions.mode == PrivacyIslandMode.INDEPENDENT && !privacyYielding) {
            PrivacyDotHost.INDEPENDENT_ISLAND
        } else PrivacyDotHost.KEEP_ISLAND
        PrivacyDotOverlay.setColor(
            color = Color.parseColor(access.color),
            side = side,
            primaryHost = host,
            showOnOtherIslands = privacyYielding ||
                (!takeover.expanded && privacyOptions.dotScope == PrivacyDotScope.ALL_ISLANDS),
            avoiding = privacyYielding,
        )
    }

    private fun cancelPrivacyTakeover(restore: Boolean, fadeDot: Boolean = false) {
        cancelPrivacyPhase()
        val wasExpanded = attachedPrivacyTakeover()?.expanded == true
        privacyTakeover = null
        PrivacyDotOverlay.setColor(null)
        mainHandler.removeCallbacks(removeIndependentPrivacyIsland)
        if (independentIslandExpanded != null) {
            if (fadeDot) {
                mainHandler.postDelayed(removeIndependentPrivacyIsland, PrivacyDotOverlay.ANIMATION_DURATION_MS)
            } else {
                removeIndependentPrivacyIsland.run()
            }
        }
        if (restore && wasExpanded) appContext?.let { updateKeepIslandContent(it, force = true) }
    }

    private fun attachedPrivacyTakeover(): PrivacyTakeover? =
        privacyTakeover.takeIf { privacyOptions.mode == PrivacyIslandMode.ATTACHED }

    private fun createPrivacyIcon(context: Context, categories: List<PrivacyAccess>): Icon {
        val resources = context.resources
        val size = privacyPx(context, PRIVACY_ICON_DP)
        val gap = privacyPx(context, PRIVACY_ICON_GAP_DP)
        val height = privacyPx(context, PRIVACY_ICON_STRIP_HEIGHT_DP)
        val width = size * categories.size + gap * (categories.size - 1)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val top = (height - size) / 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        categories.forEachIndexed { index, category ->
            val left = index * (size + gap)
            val color = Color.parseColor(category.color)
            val id = resources.getIdentifier(category.systemIcon, "drawable", "com.android.systemui")
                .takeIf { it != 0 }
                ?: resources.getIdentifier(category.systemIcon, "drawable", "android")
            val drawable = runCatching { context.getDrawable(id) }.getOrNull()
                ?: runCatching {
                    context.getDrawable(resources.getIdentifier(category.fallbackIcon, "drawable", "android"))
                }.getOrNull()
            if (drawable != null) {
                drawable.mutate().apply {
                    setTint(color)
                    setBounds(left, top, left + size, top + size)
                    draw(canvas)
                }
            } else {
                paint.color = color
                canvas.drawCircle(left + size / 2f, height / 2f, size / 4f, paint)
            }
        }
        return Icon.createWithBitmap(bitmap)
    }

    private fun privacyPx(context: Context, dp: Int): Int =
        (dp * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    private fun applicationLabel(context: Context, packageName: String): String {
        if (packageName.isBlank()) return ""
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= 33) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(info).toString()
        }.getOrElse { packageName.substringAfterLast('.') }
    }

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        cachedModule = module
        privacyInstalled = ConfigManager.getBoolean(PrivacyIslandOptions.ENABLED_KEY, false)
        if (privacyInstalled) PrivacyDotAnchorHook.init(module, param)
        ConfigManager.addChangeListenerMatching(
            { it == PREF_KEY || it.startsWith(PREF_KEY_PREFIX) },
            ::refreshFromSettings,
        )
        val refreshPrivacy = {
            mainHandler.post { if (privacyInstalled) refreshPrivacyOptions(refreshContent = true) }
            Unit
        }
        ConfigManager.addChangeListener(PrivacyIslandOptions.KEY, refreshPrivacy)
        ConfigManager.addChangeListener(PrivacyIslandOptions.ENABLED_KEY, refreshPrivacy)
        log(module) { "onInit pkg=${param.packageName}" }
        registerIslandVisibilityListener()
        hookApplicationOnCreate(module, param)
        hookAppCloseHandoff(module, param.defaultClassLoader)
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) { loader ->
            hookAppCloseHandoff(module, loader)
        }
    }

    private class CloseHandoff(window: Any, val keepKey: String, val returningKeys: Set<String>) {
        val window = WeakReference(window)
    }

    private class RemovedKeepSlot(window: Any, val key: String) {
        val window = WeakReference(window)
    }

    private class AppCloseAccess(loader: ClassLoader) {
        val controller = loader.loadClass(ISLAND_PACKAGE + "window.DynamicIslandWindowViewController")
        private val window = loader.loadClass(ISLAND_PACKAGE + "window.DynamicIslandWindowView")
        private val content = loader.loadClass(ISLAND_PACKAGE + "window.content.DynamicIslandContentView")
        private val appExpanded = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandState\$AppExpanded")
        private val subAppExpanded = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandState\$SubAppExpanded")
        private val state = content.getMethod("getState")
        private val islandData = content.getMethod("getCurrentIslandData")
        val dataKey = islandData.returnType.getMethod("getKey")
        val getWindow = runCatching { controller.getMethod("getView") }.getOrNull()
        val findView = window.getMethod("getViewFromList", String::class.java)
        val sendEvent = controller.getMethod(
            "sendWindowAnimEvent", String::class.java, Boolean::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType, Bundle::class.java,
        )
        val removeIsland = controller.getMethod("removeDynamicIslandView", String::class.java)
        val removeData = window.getMethod(
            "removeDynamicIslandData", islandData.returnType,
            Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
        )
        val exitApp = window.getMethod("appExit", content)
        val enterApp = window.getMethod("appEnter", content)
        val clearAfterDelete = window.getMethod(
            "clearAfterDelete", islandData.returnType, String::class.java, Boolean::class.javaPrimitiveType,
        )
        private val coordinator = window.getMethod("getEventCoordinator")
        private val event = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandEvent")
        val addEvent = loader.loadClass(ISLAND_PACKAGE + "event.DynamicIslandEvent\$AddDynamicIsland")
        val dispatchEvent = coordinator.returnType.getMethod("dispatchEvent", event, content)
        val eventWindow = coordinator.returnType.getMethod("getWindowView")
        val getController = window.getMethod("getWindowViewController")
        private val inRebuild = runCatching {
            coordinator.returnType.getMethod("getInConfigRebuild")
        }.getOrNull()
        private val appIslands = runCatching {
            window.getMethod("getCurrentAppExpandedState", String::class.java)
        }.getOrNull()
        private val big = window.getMethod("getCurrentBigIslandState")
        private val small = window.getMethod("getCurrentSmallIslandState")

        fun key(view: Any?): String? = view?.let { islandData.invoke(it) }
            ?.let { dataKey.invoke(it) as? String }

        fun slots(window: Any) = listOfNotNull(big.invoke(window), small.invoke(window))

        fun isRebuilding(window: Any): Boolean =
            inRebuild != null && coordinator.invoke(window)?.let { inRebuild.invoke(it) == true } == true

        fun isInApp(view: Any): Boolean {
            val current = state.invoke(view)
            return appExpanded.isInstance(current) || subAppExpanded.isInstance(current)
        }

        fun isEmbedded(view: Any): Boolean = when (state.invoke(view)?.javaClass?.simpleName) {
            "AppExpanded", "SubAppExpanded", "MiniWindowExpanded", "SubMiniWindowExpanded" -> true
            else -> false
        }

        fun returningKeys(window: Any, pkg: String): Set<String> {
            val candidates = appIslands?.invoke(window, pkg) as? List<*> ?: return emptySet()
            if (candidates.none { it != null && appExpanded.isInstance(state.invoke(it)) }) {
                return emptySet()
            }
            return candidates.asSequence().mapNotNull(::key)
                .filterNot(::isKeepIslandKey).take(MAX_CLOSE_KEYS).toSet()
        }
    }

    private fun hookAppCloseHandoff(module: XposedModule, loader: ClassLoader) {
        if (!HookUtils.isIslandLoaderReady(loader)) return
        val access = runCatching { AppCloseAccess(loader) }.getOrElse {
            logFailureOnce(module, "close-access") { "app-close handoff unavailable: ${it.message}" }
            return
        }
        synchronized(closeHookClasses) {
            if (closeHookClasses.size >= 32 || !closeHookClasses.add(access.controller)) return
        }
        val handles = mutableListOf<HookHandle>()
        try {
            handles += module.profiledHook("KeepIslandHook", access.removeData).intercept { chain ->
                val immediate = immediateRemovalKey.get()
                val removed = removedKeepSlot?.takeIf { it.window.get() === chain.thisObject }
                if (immediate == null && removed == null) return@intercept chain.proceed()
                val key = runCatching { chain.args[0]?.let { access.dataKey.invoke(it) } as? String }.getOrNull()
                when {
                    key != null && key == immediate -> chain.proceed(arrayOf(chain.args[0], chain.args[1], true))
                    key != null && key == removed?.key -> {
                        // The later dismiss notification may repeat removal. The native cleanup also
                        // releases app-animation lifetimes, so skip it if the old slot is already gone.
                        val absent = runCatching { access.findView.invoke(chain.thisObject, key) == null }
                            .getOrDefault(false)
                        if (absent) null else chain.proceed()
                    }
                    else -> chain.proceed()
                }
            }
            handles += module.profiledHook("KeepIslandHook", access.dispatchEvent).intercept { chain ->
                val incoming = chain.args[1]
                if (incoming != null && access.addEvent.isInstance(chain.args[0]) &&
                    Looper.myLooper() == mainHandler.looper
                ) {
                    runCatching {
                        val window = access.eventWindow.invoke(chain.thisObject) as? View
                        if (window != null) prepareIncomingIsland(access, window, incoming)
                    }.onFailure {
                        logFailureOnce(module, "incoming-island") { "incoming island handoff failed: ${it.message}" }
                    }
                }
                chain.proceed()
            }
            handles += module.profiledHook("KeepIslandHook", access.exitApp).intercept { chain ->
                val result = chain.proceed()
                val handoff = closeHandoff
                if (handoff != null && handoff.window.get() === chain.thisObject) {
                    // Keep notification writes out of the native animation call stack.
                    mainHandler.post { finishCloseHandoff(access, handoff, expired = false) }
                }
                result
            }
            handles += module.profiledHook("KeepIslandHook", access.enterApp).intercept { chain ->
                val result = chain.proceed()
                val view = chain.args[0]
                if (autoHideTrackingEnabled && view != null && handoffTrackedKeys.isNotEmpty()) {
                    runCatching {
                        val key = access.key(view)
                        if (key != null && key in handoffTrackedKeys && access.isInApp(view)) {
                            onRealIslandLeft(key)
                        }
                    }.onFailure {
                        logFailureOnce(module, "close-reentry") { "app-close reentry failed: ${it.message}" }
                    }
                }
                result
            }
            handles += module.profiledHook("KeepIslandHook", access.clearAfterDelete).intercept { chain ->
                val result = chain.proceed()
                val key = chain.args[1] as? String
                val window = chain.thisObject
                if (key != null && window != null) {
                    val handoff = closeHandoff
                    if ((isKeepIslandKey(key) && key == immediateRemovalKey.get()) ||
                        (handoff != null && handoff.keepKey == key && handoff.window.get() === window)
                    ) {
                        removedKeepSlot = RemovedKeepSlot(window, key)
                    }
                    if (key in handoffTrackedKeys) {
                        runCatching {
                            if (!access.isRebuilding(window)) onRealIslandLeft(key)
                        }.onFailure {
                            logFailureOnce(module, "close-delete") { "app-close deletion cleanup failed: ${it.message}" }
                        }
                    }
                }
                result
            }
            handles += module.profiledHook("KeepIslandHook", access.sendEvent).intercept { chain ->
                val event = chain.args[0]
                if (autoHideTrackingEnabled && posted && !SingleIslandDispatchHook.isActive() && chain.args[1] == false &&
                    (event == "request_close_position" || event == "close_app_start")
                ) {
                    val pkg = (chain.args[3] as? Bundle)?.getString("packageName")
                    val controller = chain.thisObject
                    if (!pkg.isNullOrEmpty() && controller != null) {
                        val prepare = {
                            runCatching { prepareCloseHandoff(access, controller, pkg) }
                                .onFailure {
                                    logFailureOnce(module, "close-prepare") { "app-close handoff failed: ${it.message}" }
                                }
                            Unit
                        }
                        if (Looper.myLooper() == mainHandler.looper) {
                            prepare()
                        } else {
                            mainHandler.post { prepare() }
                        }
                    }
                }
                chain.proceed()
            }
        } catch (e: Throwable) {
            handles.asReversed().forEach { runCatching { it.unhook() } }
            synchronized(closeHookClasses) { closeHookClasses.remove(access.controller) }
            logFailureOnce(module, "close-install") { "app-close handoff install failed: ${e.message}" }
        }
    }

    private fun prepareIncomingIsland(access: AppCloseAccess, window: View, incoming: Any) {
        val key = access.key(incoming) ?: return
        if (isKeepIslandKey(key) && removedKeepSlot?.window?.get() === window) removedKeepSlot = null
        if (immediateRemovalKey.get() != null || SingleIslandDispatchHook.isActive() ||
            !window.isAttachedToWindow || access.isRebuilding(window) || access.isEmbedded(incoming)
        ) return
        if (privacyAvoidanceEnabled() && independentIslandExpanded != null && blocksIndependentPrivacyIsland(key)) {
            val privacyKey = DynamicIslandVisibilityHook.currentSlotKeys(window)
                ?.firstOrNull { !blocksIndependentPrivacyIsland(it) }
            if (privacyKey != null) {
                access.getController.invoke(window)?.let { removeIslandWithoutAnimation(access, it, privacyKey) }
            }
            mainHandler.removeCallbacks(restoreIndependentPrivacyIsland)
            setPrivacyYielding(true)
            DynamicIslandVisibilityHook.requestSlotRead()
        }
        if (!autoHideTrackingEnabled || !posted || closeHandoff != null || !hidesKeepIsland(key)) return
        val currentSlots = access.slots(window)
        val keepKey = currentSlots.firstNotNullOfOrNull { access.key(it)?.takeIf(::isKeepIslandKey) }
            ?: return
        val controller = access.getController.invoke(window) ?: return
        val context = appContext ?: return
        // The window dispatches AddDynamicIsland after its foreground/mini-window checks.
        // Slot allocation and animation for this event have yet to run.
        removeIslandWithoutAnimation(access, controller, keepKey)
        markRealIslandVisible(context, key)
        DynamicIslandVisibilityHook.requestSlotRead()
        diag {
            val removed = access.slots(window).none { access.key(it) == keepKey }
            "incoming island handoff key=$key removedBeforeLayout=$removed"
        }
    }

    private fun removeIslandWithoutAnimation(access: AppCloseAccess, controller: Any, key: String) {
        immediateRemovalKey.set(key)
        try {
            access.removeIsland.invoke(controller, key)
        } finally {
            immediateRemovalKey.remove()
        }
    }

    private fun prepareCloseHandoff(access: AppCloseAccess, controller: Any, pkg: String) {
        if (SingleIslandDispatchHook.isActive() || !autoHideTrackingEnabled ||
            !posted || closeHandoff != null || appContext == null
        ) return
        if (!ConfigManager.getBoolean(PREF_KEY_AUTO_HIDE, true) || !profileBoolean(PREF_KEY, false) ||
            !shouldPostKeepNotification()
        ) return
        val window = access.getWindow?.invoke(controller) as? View ?: return
        if (!window.isAttachedToWindow || window.resources.configuration.smallestScreenWidthDp >= 600) return
        if (access.isRebuilding(window)) return
        val keepKey = access.slots(window).firstNotNullOfOrNull { access.key(it)?.takeIf(::isKeepIslandKey) }
            ?: return
        val returningKeys = access.returningKeys(window, pkg)
        if (returningKeys.isEmpty()) return

        val handoff = CloseHandoff(window, keepKey, returningKeys)
        closeHandoff = handoff
        // A position request can be abandoned without a matching appExit callback.
        val timeout = Runnable { finishCloseHandoff(access, handoff, expired = true) }
        closeHandoffTimeout = timeout
        mainHandler.postDelayed(timeout, CLOSE_HANDOFF_TIMEOUT_MS)
        removeIslandWithoutAnimation(access, controller, keepKey)
        diag {
            val removed = access.slots(window).none { access.key(it) == keepKey }
            "app-close handoff prepared pkg=$pkg key=$keepKey removedBeforePrediction=$removed"
        }
    }

    private fun finishCloseHandoff(access: AppCloseAccess, handoff: CloseHandoff, expired: Boolean) {
        if (closeHandoff !== handoff) return
        val shown = runCatching {
            handoff.window.get()?.let(access::slots).orEmpty()
                .mapNotNull(access::key).filter(handoff.returningKeys::contains)
        }.getOrDefault(emptyList())
        if (shown.isEmpty() && !expired) return
        clearCloseHandoff()
        val context = appContext ?: return
        if (shown.isNotEmpty() && autoHideTrackingEnabled) {
            shown.forEach { key ->
                if (handoffTrackedKeys.size < MAX_CLOSE_KEYS) {
                    handoffTrackedKeys.add(key)
                    markRealIslandVisible(context, key)
                }
            }
        } else if (activeRealKeys.isEmpty()) {
            evaluateKeepIsland()
        }
        diag { "app-close handoff finished expired=$expired visible=${shown.size}" }
    }

    private fun clearCloseHandoff() {
        closeHandoffTimeout?.let(mainHandler::removeCallbacks)
        closeHandoffTimeout = null
        closeHandoff = null
    }

    internal fun isKeepIslandKey(key: String): Boolean =
        privacyDotHost(key) == PrivacyDotHost.KEEP_ISLAND

    internal fun privacyDotHost(key: String): PrivacyDotHost =
        privacyDotHost(key.split('|', limit = 4))

    private fun privacyDotHost(parts: List<String>): PrivacyDotHost {
        if (parts.getOrNull(1) != "com.android.systemui") return PrivacyDotHost.OTHER
        return when (parts.getOrNull(2)?.toIntOrNull()) {
            KEEP_ISLAND_NOTIF_ID -> PrivacyDotHost.KEEP_ISLAND
            PRIVACY_ISLAND_NOTIF_ID -> PrivacyDotHost.INDEPENDENT_ISLAND
            else -> PrivacyDotHost.OTHER
        }
    }

    private fun hookApplicationOnCreate(module: XposedModule, param: PackageLoadedParam) {
        try {
            val method = param.defaultClassLoader
                .loadClass("android.app.Application")
                .getDeclaredMethod("onCreate")
            module.profiledHook("KeepIslandHook", method).intercept { chain ->
                val result = chain.proceed()
                val app = chain.thisObject as? Application
                if (app != null) {
                    appContext = app.applicationContext
                    registerConfigurationCallbacks(app.applicationContext)
                    registerDisplayListener(app.applicationContext)
                    registerIslandDataManager(app.applicationContext)
                    registerChargingPanelReceiver(app.applicationContext)
                    registerSceneStateReceiver(app.applicationContext)
                    registerSettingsRefreshReceiver(app.applicationContext)
                    registerStatusBarTintListener()
                    if (privacyInstalled) startPrivacyWatcher(app.applicationContext)
                    mainHandler.post { evaluateKeepIsland() }
                    mainHandler.postDelayed({ evaluateKeepIsland() }, 3000)
                }
                result
            }
            log(module) { "hooked Application.onCreate" }
        } catch (e: Throwable) {
            logError(module, "Application.onCreate hook failed: ${e.message}")
        }
    }

    private fun handleIslandVisibilityEvent(event: DynamicIslandVisibilityHook.Event) {
        val ctx = appContext ?: return
        if (!autoHideTrackingEnabled) return
        if (event.global || !hidesKeepIsland(event.key) || event.sourceChannel == KEEP_ISLAND_CHANNEL) return
        if (DynamicIslandVisibilityHook.hasSlotWindow()) {
            DynamicIslandVisibilityHook.requestSlotRead()
            return
        }
        if (event.visible) {
            markRealIslandVisible(ctx, event.key)
        } else {
            markRealIslandHidden(event.key)
        }
        diag { "accepted island key=${event.key} visible=${event.visible} active=${activeRealKeys.size}" }
    }

    private fun handleIslandSlots(keys: Set<String>) {
        val context = appContext ?: return
        reconcilePrivacyAvoidance(keys)
        if (!autoHideTrackingEnabled) return
        val wasOccupied = activeRealKeys.isNotEmpty()
        replaceRealIslandKeys(keys)
        val occupied = activeRealKeys.isNotEmpty()
        val conflict = occupied && keys.any(::isKeepIslandKey)
        val newConflict = conflict && !keepSlotConflicted
        keepSlotConflicted = conflict
        if (occupied) {
            cancelPendingRestore()
            if ((!wasOccupied || newConflict) && posted) updateKeepIslandContent(context, force = true)
        } else if (wasOccupied) {
            scheduleRestore()
        }
        if (wasOccupied != occupied || newConflict) {
            diag { "island slot occupancy changed active=${activeRealKeys.size}" }
        }
    }

    private fun replaceRealIslandKeys(keys: Set<String>) {
        val blockers = keys.filter(::hidesKeepIsland)
        activeRealKeys.retainAll(blockers)
        activeRealKeys.addAll(blockers)
    }

    private fun hidesKeepIsland(key: String): Boolean =
        !isKeepIslandKey(key) && (!privacyAvoidanceEnabled() || blocksIndependentPrivacyIsland(key))

    private fun registerIslandVisibilityListener() {
        if (islandVisibilityListenerRegistered) return
        islandVisibilityListenerRegistered = true
        DynamicIslandVisibilityHook.addListener(islandVisibilityListener)
        DynamicIslandVisibilityHook.addSlotListener(::handleIslandSlots)
    }

    private inline fun diag(message: () -> String) {
        cachedModule?.let { log(it, message) }
    }

    private fun markRealIslandVisible(ctx: Context, key: String) {
        cancelPendingRestore()
        val added = activeRealKeys.add(key)
        if (added && activeRealKeys.size == 1 && posted) {
            updateKeepIslandContent(ctx, force = true)
        }
    }

    private fun markRealIslandHidden(key: String) {
        handoffTrackedKeys.remove(key)
        if (activeRealKeys.remove(key) && activeRealKeys.isEmpty()) {
            scheduleRestore()
        }
    }

    private fun onRealIslandLeft(key: String) {
        if (Looper.myLooper() == mainHandler.looper) {
            markRealIslandHidden(key)
        } else {
            mainHandler.post { markRealIslandHidden(key) }
        }
    }

    private fun evaluateKeepIsland() {
        val ctx = appContext ?: return
        val islandEnabled = profileBoolean(PREF_KEY, false)
        val autoHide = ConfigManager.getBoolean(PREF_KEY_AUTO_HIDE, true)
        if (!islandEnabled || !autoHide) {
            activeRealKeys.clear()
        }
        autoHideTrackingEnabled = islandEnabled && autoHide && shouldPostKeepNotification()
        if (autoHideTrackingEnabled) {
            DynamicIslandVisibilityHook.currentSlotKeys()?.let { keys ->
                val wasOccupied = activeRealKeys.isNotEmpty()
                replaceRealIslandKeys(keys)
                if (wasOccupied && activeRealKeys.isEmpty()) scheduleRestore()
            }
        } else {
            clearCloseHandoff()
            removedKeepSlot = null
            handoffTrackedKeys.clear()
            keepSlotConflicted = false
            cancelPendingRestore()
        }
        if (shouldPostKeepNotification()) {
            if (!posted) {
                postKeepIsland(ctx, restore = true)
            } else {
                updateKeepIslandContent(ctx, force = true)
            }
        } else {
            cancelPendingRestore()
            activeRealKeys.clear()
            if (posted) cancelKeepIsland(ctx)
        }
    }

    private fun shouldPostKeepNotification(): Boolean =
        ConfigManager.getBoolean(KEEP_ISLAND_MASTER_KEY, true) &&
                (profileBoolean(PREF_KEY, false) ||
                        profileBoolean(PREF_KEY_SHOW_NOTIFICATION, false))

    private fun focusContentActive(): Boolean =
        profileBoolean(PREF_KEY_FOCUS_NOTIFICATION, false) ||
                profileBoolean(PREF_KEY_SHOW_NOTIFICATION, false)

    private fun shouldEnableIsland(context: Context): Boolean {
        if (!profileBoolean(PREF_KEY, false)) return false
        val hideForRealNotification = ConfigManager.getBoolean(PREF_KEY_AUTO_HIDE, true) &&
                (activeRealKeys.isNotEmpty() || restoreRunnable != null || closeHandoff != null)
        if (hideForRealNotification) return false
        val hideForLandscape = ConfigManager.getBoolean(PREF_KEY_HIDE_LANDSCAPE, false) &&
                isLandscape(context)
        return !hideForLandscape
    }

    private fun activeProfileScene(): KeepIslandProfileScene = when {
        keyguardLocked && !ConfigManager.getBoolean(PREF_KEY_LOCKED_FOLLOW_DEFAULT, true) ->
            KeepIslandProfileScene.LOCKED
        powerConnected && !ConfigManager.getBoolean(PREF_KEY_CHARGING_FOLLOW_DEFAULT, true) ->
            KeepIslandProfileScene.CHARGING
        else -> KeepIslandProfileScene.DEFAULT
    }

    private fun profileKey(baseKey: String): String {
        val scene = activeProfileScene()
        if (scene == KeepIslandProfileScene.DEFAULT) return baseKey
        val suffix = if (baseKey == PREF_KEY) "enabled" else baseKey.removePrefix(PREF_KEY_PREFIX)
        return PREF_KEY_PREFIX + scene.keyPrefix + suffix
    }

    private fun profileBoolean(baseKey: String, default: Boolean): Boolean =
        ConfigManager.getBoolean(profileKey(baseKey), default)

    private fun profileString(baseKey: String, default: String = ""): String =
        ConfigManager.getString(profileKey(baseKey), default)

    private fun profileInt(baseKey: String, default: Int): Int =
        ConfigManager.getInt(profileKey(baseKey), default)

    private fun profileContains(baseKey: String): Boolean =
        ConfigManager.contains(profileKey(baseKey))

    private fun postKeepIsland(context: android.content.Context, restore: Boolean) {
        try {
            val takeover = attachedPrivacyTakeover()
            val takeoverExpanded = takeover?.expanded == true
            val configuredHighlight = profileString(PREF_KEY_HIGHLIGHT_COLOR, "")
                .takeIf { it.isNotBlank() }
            val highlightColor = if (takeoverExpanded) takeover.color else configuredHighlight
            val showLeftHighlight = if (takeoverExpanded) takeover.texts.first.isNotBlank()
                else configuredHighlight != null && profileBoolean(PREF_KEY_LEFT_HIGHLIGHT, false)
            val showRightHighlight = if (takeoverExpanded) takeover.texts.second.isNotBlank()
                else configuredHighlight != null && profileBoolean(PREF_KEY_RIGHT_HIGHLIGHT, false)
            val texts = if (takeoverExpanded) takeover.texts else resolveKeepIslandTexts()
            val focusEnabled = profileBoolean(PREF_KEY_FOCUS_NOTIFICATION, false)
            val showNotification = profileBoolean(PREF_KEY_SHOW_NOTIFICATION, false)
            val baseFocusContent = resolveFocusContent(context, focusEnabled || showNotification)
            val focusContent = if (!takeoverExpanded) baseFocusContent else baseFocusContent.copy(
                title = " ",
                content = takeover.focusText,
                signature = baseFocusContent.signature + "\u0000privacy\u0000" +
                        takeover.categories.joinToString(",") + takeover.iconSide.name,
            )
            val islandEnabled = shouldEnableIsland(context)
            val showIslandIcon = if (takeoverExpanded) takeover.leftIconStrip != null
                else profileBoolean(PREF_KEY_SHOW_ISLAND_ICON, false)
            val customIconPath = profileString(PREF_KEY_CUSTOM_ICON_PATH, "")
            val contentIntent = createLaunchAppIntent(context)
            val request = IslandRequest(
                title = texts.first,
                content = texts.second,
                icon = takeover?.icon ?: loadCustomIcon(customIconPath),
                bigIslandLeftImage = takeover?.leftIconStrip,
                bigIslandRightImage = takeover?.rightIconStrip,
                notifId = KEEP_ISLAND_NOTIF_ID,
                timeoutSecs = Int.MAX_VALUE,
                firstFloat = false,
                enableFloat = false,
                showNotification = showNotification,
                preserveStatusBarSmallIcon = false,
                isOngoing = true,
                showIslandIcon = showIslandIcon,
                contentIntent = contentIntent,
                clearBeforePost = true,
                sourcePackage = "io.github.hyperisland",
                sourceChannelId = KEEP_ISLAND_CHANNEL,
                highlightColor = highlightColor,
                showLeftHighlightColor = showLeftHighlight,
                showRightHighlightColor = showRightHighlight,
                islandOnly = !focusEnabled,
                dismissIsland = !islandEnabled,
                islandEnabled = true,
                focusTitle = focusContent.title,
                focusContent = focusContent.content,
                focusRemoteViews = focusContent.remoteViews,
                focusNightRemoteViews = focusContent.nightRemoteViews,
                focusIslandExpandRemoteViews = if (focusEnabled) {
                    focusContent.islandExpandRemoteViews
                } else {
                    null
                },
                focusAodRemoteViews = focusContent.aodRemoteViews,
                focusFullAodRemoteViews = focusContent.aodRemoteViews,
            )
            IslandDispatcher.post(context, request)
            posted = true
            lastContentUpdateSignature = contentSignature(
                texts,
                focusEnabled,
                focusContent.signature,
                showIslandIcon,
                customIconPath,
                highlightColor,
                showLeftHighlight,
                showRightHighlight,
            )
            lastContentUpdateAt = System.currentTimeMillis()
            keepIslandContentCustomized = texts.first != " " || texts.second.isNotEmpty()
            cachedModule?.let { log(it) { "keep island ${if (restore) "restored" else "posted"}" } }
            if (hasConfiguredKeepIslandContent()) schedulePeriodicDataUpdate()
        } catch (e: Exception) {
            cachedModule?.let { logError(it, "keep island post failed: ${e.message}") }
        }
    }

    private fun updateKeepIslandContent(
        context: android.content.Context,
        force: Boolean = false,
    ) {
        if (!posted || !shouldPostKeepNotification()) return
        if (defaultDisplayState(context) == Display.STATE_OFF) return
        val takeover = attachedPrivacyTakeover()
        val takeoverExpanded = takeover?.expanded == true
        val texts = if (takeoverExpanded) takeover.texts else resolveKeepIslandTexts()
        try {
            val configuredHighlight = profileString(PREF_KEY_HIGHLIGHT_COLOR, "")
                .takeIf { it.isNotBlank() }
            val highlightColor = if (takeoverExpanded) takeover.color else configuredHighlight
            val showLeftHighlight = if (takeoverExpanded) takeover.texts.first.isNotBlank()
                else configuredHighlight != null && profileBoolean(PREF_KEY_LEFT_HIGHLIGHT, false)
            val showRightHighlight = if (takeoverExpanded) takeover.texts.second.isNotBlank()
                else configuredHighlight != null && profileBoolean(PREF_KEY_RIGHT_HIGHLIGHT, false)
            val focusEnabled = profileBoolean(PREF_KEY_FOCUS_NOTIFICATION, false)
            val showNotification = profileBoolean(PREF_KEY_SHOW_NOTIFICATION, false)
            val baseFocusContent = resolveFocusContent(context, focusEnabled || showNotification)
            val focusContent = if (!takeoverExpanded) baseFocusContent else baseFocusContent.copy(
                title = " ",
                content = takeover.focusText,
                signature = baseFocusContent.signature + "\u0000privacy\u0000" +
                        takeover.categories.joinToString(",") + takeover.iconSide.name,
            )
            val islandEnabled = shouldEnableIsland(context)
            val showIslandIcon = if (takeoverExpanded) takeover.leftIconStrip != null
                else profileBoolean(PREF_KEY_SHOW_ISLAND_ICON, false)
            val customIconPath = profileString(PREF_KEY_CUSTOM_ICON_PATH, "")
            val contentIntent = createLaunchAppIntent(context)
            val signature = contentSignature(
                texts,
                focusEnabled,
                focusContent.signature,
                showIslandIcon,
                customIconPath,
                highlightColor,
                showLeftHighlight,
                showRightHighlight,
            )
            if (!force && signature == lastContentUpdateSignature) return
            val now = System.currentTimeMillis()
            if (!force && now - lastContentUpdateAt < DATA_UPDATE_INTERVAL_MS) return
            val request = IslandRequest(
                title = texts.first,
                content = texts.second,
                icon = takeover?.icon ?: loadCustomIcon(customIconPath),
                bigIslandLeftImage = takeover?.leftIconStrip,
                bigIslandRightImage = takeover?.rightIconStrip,
                notifId = KEEP_ISLAND_NOTIF_ID,
                timeoutSecs = Int.MAX_VALUE,
                firstFloat = false,
                enableFloat = false,
                showNotification = showNotification,
                preserveStatusBarSmallIcon = false,
                isOngoing = true,
                showIslandIcon = showIslandIcon,
                contentIntent = contentIntent,
                clearBeforePost = false,
                sourcePackage = "io.github.hyperisland",
                sourceChannelId = KEEP_ISLAND_CHANNEL,
                highlightColor = highlightColor,
                showLeftHighlightColor = showLeftHighlight,
                showRightHighlightColor = showRightHighlight,
                islandOnly = !focusEnabled,
                dismissIsland = !islandEnabled,
                islandEnabled = true,
                focusTitle = focusContent.title,
                focusContent = focusContent.content,
                focusRemoteViews = focusContent.remoteViews,
                focusNightRemoteViews = focusContent.nightRemoteViews,
                focusIslandExpandRemoteViews = if (focusEnabled) {
                    focusContent.islandExpandRemoteViews
                } else {
                    null
                },
                focusAodRemoteViews = focusContent.aodRemoteViews,
                focusFullAodRemoteViews = focusContent.aodRemoteViews,
                bypassSceneBehavior = true,
                notificationSilent = true
            )
            IslandDispatcher.post(context, request)
            lastContentUpdateAt = now
            lastContentUpdateSignature = signature
            keepIslandContentCustomized = texts.first != " " || texts.second.isNotEmpty()
            //cachedModule?.let { log(it, "keep island content updated left=${texts.first} right=${texts.second}") }
        } catch (e: Exception) {
            cachedModule?.let { logError(it, "keep island update failed: ${e.message}") }
        }
    }

    private fun resolveKeepIslandTexts(): Pair<String, String> {
        if (!profileBoolean(PREF_KEY, false)) return " " to ""
        val config = contentConfig()
        advanceCarouselIfNeeded(config)
        val leftExpression = config.left.getOrNull((carouselIndex % config.left.size).toInt()).orEmpty()
        val rightExpression = config.right.getOrNull((carouselIndex % config.right.size).toInt()).orEmpty()
        if (leftExpression.isBlank() && rightExpression.isBlank()) {
            return " " to ""
        }

        val left = renderExpressionSafely(leftExpression).ifBlank { " " }
        val right = renderExpressionSafely(rightExpression).let { rendered ->
            if (rendered.isBlank()) " " else rendered
        }
        return left to right
    }

    private fun resolveFocusNotificationTexts(): Pair<String, String> {
        val title = renderExpressionSafely(
            profileString(PREF_KEY_NOTIFICATION_TITLE, ""),
        ).ifBlank { " " }
        val content = renderExpressionSafely(
            profileString(PREF_KEY_NOTIFICATION_CONTENT, ""),
        )
        return title to content
    }

    private fun resolveFocusContent(context: Context, enabled: Boolean): FocusContent {
        if (!enabled) return FocusContent(" ", "", null, null, null, null, "disabled")
        return when (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION)) {
            FOCUS_CONTENT_PERFORMANCE -> resolvePerformanceFocusContent(context)
            FOCUS_CONTENT_DEVICE -> resolveDeviceFocusContent(context)
            FOCUS_CONTENT_CHARGING -> resolveChargingFocusContent(context)
            else -> {
                val texts = resolveFocusNotificationTexts()
                FocusContent(
                    title = texts.first,
                    content = texts.second,
                    remoteViews = null,
                    nightRemoteViews = null,
                    islandExpandRemoteViews = null,
                    aodRemoteViews = null,
                    signature = "notification\u0000${texts.first}\u0000${texts.second}",
                )
            }
        }
    }

    private data class PerformanceChartInput(
        val density: Float,
        val cpu: List<Float>,
        val gpu: List<Float>,
        val memory: List<Float>,
    )

    private data class ChargingChartInput(
        val density: Float,
        val mode: ChargingChartMode,
        val session: Long,
        val samples: List<ChargingSample>,
    )

    private data class ChartBitmaps(val light: Bitmap, val dark: Bitmap, val revision: Long)

    private val panelWorker = Executors.newSingleThreadExecutor()
    private val performanceCharts = ChartCache<PerformanceChartInput>()
    private val chargingCharts = ChartCache<ChargingChartInput>()

    /** Each panel has at most one outstanding render. Inputs are snapshots of main-thread state. */
    private class ChartCache<Input> {
        private var input: Input? = null
        private var bitmaps: ChartBitmaps? = null
        private var rendering = false
        private var revision = 0L

        fun request(next: Input, type: String, draw: (Boolean) -> Bitmap): ChartBitmaps? {
            if (next != input && !rendering) {
                rendering = true
                val nextRevision = ++revision
                panelWorker.execute {
                    val result = runCatching {
                        ChartBitmaps(draw(false), draw(true), nextRevision)
                    }.getOrNull()
                    mainHandler.post {
                        rendering = false
                        if (result == null) return@post
                        input = next
                        bitmaps = result
                        if (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) == type) {
                            scheduleContentUpdateFromDataChange()
                        }
                    }
                }
            }
            return bitmaps
        }

        fun currentInput(): Input? = input
    }

    private fun resolvePerformanceFocusContent(context: Context): FocusContent {
        val snapshot = IslandDataManager.performanceSnapshot()
        samplePerformanceTrend(snapshot)
        val cpuText = formatPercent(snapshot.cpuUsagePercent)
        val gpuText = formatPercent(snapshot.gpuUsagePercent)
        val memoryText = formatPercent(snapshot.memoryUsagePercent)
        val cpuTemperature = snapshot.cpuTemperatureCelsius?.let {
            String.format(Locale.US, "%.0f", it)
        } ?: "--"
        val batteryTemperature = snapshot.batteryTemperatureCelsius?.let {
            String.format(Locale.US, "%.0f", it)
        } ?: "--"
        val batteryPower = snapshot.batteryPowerWatt?.let {
            String.format(Locale.US, "%.1fW", it)
        } ?: "--W"
        val temperatureText =
            "CPU $cpuTemperature°C · BATTERY $batteryTemperature°C · $batteryPower"
        val networkText =
            "↓ ${formatRate(snapshot.downloadBytesPerSecond)}  ↑ ${formatRate(snapshot.uploadBytesPerSecond)}"
        val expandPalette = resolveExpandPalette()
        val chartInput = PerformanceChartInput(
            context.resources.displayMetrics.density.coerceAtMost(2f),
            cpuTrend.toList(), gpuTrend.toList(), memoryTrend.toList(),
        )
        val charts = performanceCharts.request(chartInput, FOCUS_CONTENT_PERFORMANCE) { dark ->
            drawPerformanceChart(chartInput, dark)
        }
        val signature = buildString {
            append("performance\u0000")
            append(cpuText).append('\u0000')
            append(gpuText).append('\u0000')
            append(memoryText).append('\u0000')
            append(temperatureText).append('\u0000')
            append(networkText).append('\u0000')
            append(charts?.revision).append('\u0000')
            append(expandPalette.primary)
        }
        cachedPanelFocusContent?.takeIf { it.signature == signature }?.let { return it }
        val moduleContext = context.moduleContext()
        val lightChart = charts?.light
        val darkChart = charts?.dark
        fun buildRemoteViews(palette: PanelPalette, chart: Bitmap?) = RemoteViews(
            moduleContext.packageName,
            R.layout.focus_notification_performance,
        ).apply {
            setTextViewText(R.id.performance_cpu, cpuText)
            setTextViewText(R.id.performance_gpu, gpuText)
            setTextViewText(R.id.performance_memory, memoryText)
            setTextViewText(R.id.performance_temperature, temperatureText)
            setTextViewText(R.id.performance_network, networkText)
            setTextColor(R.id.performance_cpu_label, palette.secondary)
            setTextColor(R.id.performance_gpu_label, palette.secondary)
            setTextColor(R.id.performance_memory_label, palette.secondary)
            setTextColor(R.id.performance_cpu, palette.cpu)
            setTextColor(R.id.performance_gpu, palette.gpu)
            setTextColor(R.id.performance_memory, palette.memory)
            setTextColor(R.id.performance_temperature, palette.secondary)
            setTextColor(R.id.performance_network, palette.secondary)
            setImageViewBitmap(
                R.id.performance_chart,
                chart,
            )
        }
        val lightRemoteViews = buildRemoteViews(PanelPalette.LIGHT, lightChart)
        val darkRemoteViews = buildRemoteViews(PanelPalette.DARK, darkChart)
        val expandRemoteViews = buildRemoteViews(
            expandPalette,
            if (expandPalette.dark) darkChart else lightChart,
        )
        val aodRemoteViews = buildRemoteViews(PanelPalette.AOD, darkChart)
        return FocusContent(
            title = moduleContext.getString(R.string.keep_panel_performance_title),
            content = "$cpuText · $memoryText",
            remoteViews = lightRemoteViews,
            nightRemoteViews = darkRemoteViews,
            islandExpandRemoteViews = expandRemoteViews,
            aodRemoteViews = aodRemoteViews,
            signature = signature,
        ).also { cachedPanelFocusContent = it }
    }

    private fun resolveDeviceFocusContent(context: Context): FocusContent {
        val snapshot = IslandDataManager.devicePanelSnapshot()
        val cpuPercent = snapshot.cpuUsagePercent?.roundToInt()?.coerceIn(0, 100) ?: 0
        val memoryPercent = snapshot.memoryUsagePercent?.roundToInt()?.coerceIn(0, 100) ?: 0
        val cpuText = snapshot.cpuUsagePercent?.let { "$cpuPercent%" } ?: "--%"
        val memoryText = snapshot.memoryUsagePercent?.let { "$memoryPercent%" } ?: "--%"
        val customIconPath = profileString(PREF_KEY_CUSTOM_ICON_PATH, "")
        val expandPalette = resolveExpandPalette()
        val signature = listOf(
            "device",
            snapshot.manufacturer,
            snapshot.model,
            snapshot.chipset,
            snapshot.uptime,
            cpuText,
            memoryText,
            customIconPath,
            expandPalette.primary,
        ).joinToString("\u0000")
        cachedPanelFocusContent?.takeIf { it.signature == signature }?.let { return it }
        val moduleContext = context.moduleContext()
        val logo = (
            loadCustomIcon(customIconPath)
                ?: Icon.createWithResource(moduleContext, R.drawable.ic_launcher)
            ).toRounded(context)
        fun buildRemoteViews(palette: PanelPalette) = RemoteViews(
            moduleContext.packageName,
            R.layout.focus_notification_device,
        ).apply {
            setImageViewIcon(R.id.device_logo, logo)
            setTextViewText(
                R.id.device_name,
                listOf(snapshot.manufacturer, snapshot.model)
                    .filter { it.isNotBlank() }
                    .joinToString(" "),
            )
            setTextViewText(R.id.device_chipset, snapshot.chipset)
            setTextViewText(R.id.device_uptime, moduleContext.getString(R.string.keep_panel_uptime, snapshot.uptime))
            setTextViewText(R.id.device_cpu_value, cpuText)
            setTextViewText(R.id.device_memory_value, memoryText)
            setProgressBar(R.id.device_cpu_progress, 100, cpuPercent, false)
            setProgressBar(R.id.device_memory_progress, 100, memoryPercent, false)
            setColorStateList(
                R.id.device_cpu_progress,
                "setProgressTintList",
                ColorStateList.valueOf(palette.primary),
            )
            setColorStateList(
                R.id.device_cpu_progress,
                "setProgressBackgroundTintList",
                ColorStateList.valueOf(palette.progressTrack),
            )
            setColorStateList(
                R.id.device_memory_progress,
                "setProgressTintList",
                ColorStateList.valueOf(palette.primary),
            )
            setColorStateList(
                R.id.device_memory_progress,
                "setProgressBackgroundTintList",
                ColorStateList.valueOf(palette.progressTrack),
            )
            setTextColor(R.id.device_name, palette.primary)
            setTextColor(R.id.device_chipset, palette.secondary)
            setTextColor(R.id.device_uptime, palette.tertiary)
            setTextColor(R.id.device_cpu_label, palette.secondary)
            setTextColor(R.id.device_memory_label, palette.secondary)
            setTextColor(R.id.device_cpu_value, palette.primary)
            setTextColor(R.id.device_memory_value, palette.primary)
        }
        val lightRemoteViews = buildRemoteViews(PanelPalette.LIGHT)
        val darkRemoteViews = buildRemoteViews(PanelPalette.DARK)
        val expandRemoteViews = buildRemoteViews(expandPalette)
        val aodRemoteViews = buildRemoteViews(PanelPalette.AOD)
        return FocusContent(
            title = snapshot.manufacturer,
            content = snapshot.model,
            remoteViews = lightRemoteViews,
            nightRemoteViews = darkRemoteViews,
            islandExpandRemoteViews = expandRemoteViews,
            aodRemoteViews = aodRemoteViews,
            signature = signature,
        ).also { cachedPanelFocusContent = it }
    }

    private fun resolveChargingFocusContent(context: Context): FocusContent {
        val snapshot = IslandDataManager.chargingPanelSnapshot()
        updateChargingSession(snapshot)
        val powerText = snapshot.powerWatt?.let { String.format(Locale.US, "%.1fW", it) } ?: "--W"
        val primaryText = if (snapshot.isCharging || snapshot.powerWatt == null) powerText else "-$powerText"
        val currentText = snapshot.currentAmp?.let { String.format(Locale.US, "%.2fA", it) } ?: "--A"
        val voltageText = snapshot.voltageVolt?.let { String.format(Locale.US, "%.2fV", it) } ?: "--V"
        val temperatureText = snapshot.temperatureCelsius?.let {
            String.format(Locale.US, "%.1f°C", it)
        } ?: "--°C"
        val expandPalette = resolveExpandPalette()
        val chartInput = ChargingChartInput(
            context.resources.displayMetrics.density.coerceAtMost(2f),
            chargingChartMode, chargingSessionStartedAt, chargingTrend.toList(),
        )
        val charts = chargingCharts.request(chartInput, FOCUS_CONTENT_CHARGING) { dark ->
            drawChargingChart(chartInput, dark)
        }?.takeIf {
            chargingCharts.currentInput()?.let { input ->
                input.mode == chartInput.mode && input.session == chartInput.session
            } == true
        }
        val signature = buildString {
            append("charging\u0000")
            append(snapshot.isCharging).append('\u0000')
            append(primaryText).append('\u0000')
            append(currentText).append('\u0000')
            append(voltageText).append('\u0000')
            append(temperatureText).append('\u0000')
            append(chargingChartMode.name).append('\u0000')
            append(charts?.revision)
            append('\u0000').append(expandPalette.primary)
        }
        cachedPanelFocusContent?.takeIf { it.signature == signature }?.let { return it }
        val moduleContext = context.moduleContext()
        val switchIntent = PendingIntent.getBroadcast(
            context,
            CHARGING_MODE_REQUEST_CODE,
            Intent(ACTION_SWITCH_CHARGING_CHART).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lightChart = charts?.light
        val darkChart = charts?.dark
        fun buildRemoteViews(
            palette: PanelPalette,
            chart: Bitmap?,
            interactive: Boolean = true,
        ) = RemoteViews(
            moduleContext.packageName,
            R.layout.focus_notification_charging,
        ).apply {
            setTextViewText(R.id.charging_primary, primaryText)
            setTextViewText(
                R.id.charging_mode,
                if (!snapshot.isCharging && chargingChartMode == ChargingChartMode.POWER) {
                    moduleContext.getString(R.string.island_panel_discharging)
                } else {
                    moduleContext.getString(chargingChartMode.labelRes)
                },
            )
            setTextViewText(
                R.id.charging_details,
                "$currentText · $voltageText · $temperatureText",
            )
            setTextColor(R.id.charging_primary, palette.primary)
            setTextColor(R.id.charging_details, palette.secondary)
            setTextColor(R.id.charging_mode, palette.secondary)
            setImageViewBitmap(R.id.charging_chart, chart)
            if (interactive) {
                setOnClickPendingIntent(R.id.charging_mode, switchIntent)
                setOnClickPendingIntent(R.id.charging_chart_container, switchIntent)
            } else {
                setViewVisibility(R.id.charging_mode, View.GONE)
            }
        }
        val lightRemoteViews = buildRemoteViews(PanelPalette.LIGHT, lightChart)
        val darkRemoteViews = buildRemoteViews(PanelPalette.DARK, darkChart)
        val expandRemoteViews = buildRemoteViews(
            expandPalette,
            if (expandPalette.dark) darkChart else lightChart,
        )
        val aodRemoteViews = buildRemoteViews(
            PanelPalette.AOD,
            darkChart,
            interactive = false,
        )
        return FocusContent(
            title = moduleContext.getString(
                if (snapshot.isCharging) R.string.island_panel_charging else R.string.island_panel_discharging,
            ),
            content = primaryText,
            remoteViews = lightRemoteViews,
            nightRemoteViews = darkRemoteViews,
            islandExpandRemoteViews = expandRemoteViews,
            aodRemoteViews = aodRemoteViews,
            signature = signature,
        ).also { cachedPanelFocusContent = it }
    }

    private fun updateChargingSession(snapshot: IslandDataManager.ChargingPanelSnapshot) {
        val now = SystemClock.elapsedRealtime()
        if (chargingSessionStartedAt == 0L || chargingSessionIsCharging != snapshot.isCharging) {
            chargingTrend.clear()
            chargingSessionStartedAt = now
            lastChargingSampleAt = 0L
            chargingSampleIntervalMs = CHARGING_SAMPLE_INTERVAL_MS
            chargingChartMode = ChargingChartMode.POWER
            chargingSessionIsCharging = snapshot.isCharging
        }
        if (lastChargingSampleAt != 0L && now - lastChargingSampleAt < chargingSampleIntervalMs) return
        lastChargingSampleAt = now
        chargingTrend.addLast(
            ChargingSample(
                elapsedMillis = now - chargingSessionStartedAt,
                powerWatt = snapshot.powerWatt,
                levelPercent = snapshot.levelPercent,
                temperatureCelsius = snapshot.temperatureCelsius,
            ),
        )
        if (chargingTrend.size > CHARGING_MAX_SAMPLES) {
            if (snapshot.isCharging) {
                compactChargingTrend()
            } else {
                chargingTrend.removeFirst()
            }
        }
    }

    private fun resetChargingSession() {
        chargingTrend.clear()
        chargingSessionStartedAt = 0L
        lastChargingSampleAt = 0L
        chargingSampleIntervalMs = CHARGING_SAMPLE_INTERVAL_MS
        chargingChartMode = ChargingChartMode.POWER
        chargingSessionIsCharging = null
    }

    private fun compactChargingTrend() {
        if (chargingTrend.size < 3) return
        val values = chargingTrend.toList()
        chargingTrend.clear()
        chargingTrend.addLast(values.first())
        var index = 1
        while (index < values.lastIndex) {
            val first = values[index]
            val second = values.getOrNull(index + 1) ?: first
            chargingTrend.addLast(
                ChargingSample(
                    elapsedMillis = second.elapsedMillis,
                    powerWatt = averageNullable(first.powerWatt, second.powerWatt),
                    levelPercent = averageNullable(first.levelPercent, second.levelPercent),
                    temperatureCelsius = averageNullable(
                        first.temperatureCelsius,
                        second.temperatureCelsius,
                    ),
                ),
            )
            index += 2
        }
        if (chargingTrend.last().elapsedMillis != values.last().elapsedMillis) {
            chargingTrend.addLast(values.last())
        }
        chargingSampleIntervalMs *= 2L
    }

    private fun averageNullable(first: Double?, second: Double?): Double? = when {
        first != null && second != null -> (first + second) / 2.0
        first != null -> first
        else -> second
    }

    private fun drawChargingChart(input: ChargingChartInput, darkMode: Boolean): Bitmap {
        val density = input.density
        val width = 660
        val height = 168
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val left = 78f
        val right = width - 10f
        val bottom = height - 25f
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.argb(145, 255, 255, 255) else Color.argb(160, 0, 0, 0)
            textSize = 18f * density.coerceAtMost(1.4f)
        }
        val axisLabelPaint = Paint(labelPaint).apply {
            textAlign = Paint.Align.RIGHT
        }
        val top = 3f - axisLabelPaint.fontMetrics.ascent
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.argb(25, 255, 255, 255) else Color.argb(30, 0, 0, 0)
            strokeWidth = density
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = input.mode.color(darkMode)
            strokeWidth = 2f * density
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            val lineColor = input.mode.color(darkMode)
            color = Color.argb(
                if (darkMode) 38 else 48,
                Color.red(lineColor),
                Color.green(lineColor),
                Color.blue(lineColor),
            )
            style = Paint.Style.FILL
        }
        val samples = input.samples
        val values = samples.mapNotNull { sample ->
            input.mode.value(sample)?.let { sample.elapsedMillis to it }
        }
        val rawMax = values.maxOfOrNull { it.second } ?: input.mode.defaultMax
        val maxValue = input.mode.axisMax(rawMax)
        for (row in 0..2) {
            val y = top + (bottom - top) * row / 2f
            canvas.drawLine(left, y, right, y, gridPaint)
            val value = maxValue * (2 - row) / 2.0
            val baseline = if (row == 0) top else y - axisLabelPaint.fontMetrics.ascent / 2f -
                    axisLabelPaint.fontMetrics.descent / 2f
            canvas.drawText(
                input.mode.formatAxis(value),
                left - 10f,
                baseline,
                axisLabelPaint,
            )
        }
        val firstElapsed = samples.firstOrNull()?.elapsedMillis ?: 0L
        val maxElapsed = samples.lastOrNull()?.elapsedMillis?.coerceAtLeast(firstElapsed + 1L)
            ?: (firstElapsed + 1L)
        val visibleElapsed = (maxElapsed - firstElapsed).coerceAtLeast(1L)
        canvas.drawText("0", left, height - 4f, labelPaint)
        val middleElapsedLabel = formatChargingElapsed(visibleElapsed / 2L)
        canvas.drawText(
            middleElapsedLabel,
            (left + right) / 2f - labelPaint.measureText(middleElapsedLabel) / 2f,
            height - 4f,
            labelPaint,
        )
        val elapsedLabel = formatChargingElapsed(visibleElapsed)
        canvas.drawText(
            elapsedLabel,
            right - labelPaint.measureText(elapsedLabel),
            height - 4f,
            labelPaint,
        )
        if (values.size >= 2) {
            val linePath = Path()
            var firstX = left
            var lastX = left
            values.forEachIndexed { index, (elapsed, value) ->
                val x = left + (right - left) * (elapsed - firstElapsed) / visibleElapsed.toFloat()
                val y = bottom - (bottom - top) * (value / maxValue).coerceIn(0.0, 1.0).toFloat()
                if (index == 0) {
                    firstX = x
                    linePath.moveTo(x, y)
                } else {
                    linePath.lineTo(x, y)
                }
                lastX = x
            }
            val fillPath = Path(linePath).apply {
                lineTo(lastX, bottom)
                lineTo(firstX, bottom)
                close()
            }
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(linePath, linePaint)
        }
        return bitmap
    }

    private fun formatChargingElapsed(elapsedMillis: Long): String {
        if (elapsedMillis < 60000L) return "${elapsedMillis / 1000L}s"
        val minutes = elapsedMillis / 60000L
        return if (minutes >= 60L) "${minutes / 60L}h${minutes % 60L}m" else "${minutes}m"
    }

    private fun registerChargingPanelReceiver(context: Context) {
        if (chargingReceiverRegistered) return
        chargingReceiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ACTION_SWITCH_CHARGING_CHART) return
                if (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) !=
                    FOCUS_CONTENT_CHARGING
                ) return
                chargingChartMode = chargingChartMode.next()
                appContext?.let { updateKeepIslandContent(it, force = true) }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(
                receiver,
                IntentFilter(ACTION_SWITCH_CHARGING_CHART),
                Context.RECEIVER_NOT_EXPORTED,
            )
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, IntentFilter(ACTION_SWITCH_CHARGING_CHART))
        }
    }

    private fun registerSceneStateReceiver(context: Context) {
        if (sceneStateReceiverRegistered) return
        sceneStateReceiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val oldScene = activeProfileScene()
                when (intent?.action) {
                    Intent.ACTION_POWER_CONNECTED -> powerConnected = true
                    Intent.ACTION_POWER_DISCONNECTED -> powerConnected = false
                    Intent.ACTION_BATTERY_CHANGED -> {
                        powerConnected = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
                    }
                    Intent.ACTION_SCREEN_OFF -> keyguardLocked = true
                    Intent.ACTION_USER_PRESENT -> keyguardLocked = false
                    Intent.ACTION_SCREEN_ON -> keyguardLocked = isKeyguardLocked(context)
                    else -> return
                }
                mainHandler.post {
                    if (oldScene != activeProfileScene()) {
                        invalidateSceneContent()
                        if (posted && shouldPostKeepNotification()) {
                            postKeepIsland(context, restore = true)
                        } else {
                            evaluateKeepIsland()
                        }
                    }
                    if (intent.action == Intent.ACTION_BATTERY_CHANGED &&
                        isDozeDisplayState(context, defaultDisplayState(context))
                    ) {
                        scheduleContentUpdateFromDataChange()
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val stickyIntent = if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        powerConnected = stickyIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        keyguardLocked = isKeyguardLocked(context)
    }

    private fun invalidateSceneContent() {
        cachedContentConfig = null
        cachedPanelFocusContent = null
        carouselIndex = 0L
        lastCarouselAdvanceAt = System.currentTimeMillis()
        lastContentUpdateSignature = null
        resetChargingSession()
    }

    private fun isKeyguardLocked(context: Context): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    private fun registerSettingsRefreshReceiver(context: Context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action == ACTION_REFRESH_KEEP_ISLAND) refreshFromSettings()
            }
        }
        val filter = IntentFilter(ACTION_REFRESH_KEEP_ISLAND)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(
                receiver,
                filter,
                IslandDispatcher.PERM,
                null,
                Context.RECEIVER_EXPORTED,
            )
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter, IslandDispatcher.PERM, null)
        }
    }

    private fun createLaunchAppIntent(context: Context): PendingIntent? {
        val intent = context.packageManager
            .getLaunchIntentForPackage("io.github.hyperisland")
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            ?: return null
        return PendingIntent.getActivity(
            context,
            KEEP_ISLAND_NOTIF_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun samplePerformanceTrend(snapshot: IslandDataManager.PerformanceSnapshot) {
        val now = System.currentTimeMillis()
        if (now - lastPerformanceSampleAt < DATA_UPDATE_INTERVAL_MS) return
        lastPerformanceSampleAt = now
        appendTrend(cpuTrend, snapshot.cpuUsagePercent?.toFloat() ?: 0f)
        appendTrend(gpuTrend, snapshot.gpuUsagePercent?.toFloat() ?: 0f)
        appendTrend(memoryTrend, snapshot.memoryUsagePercent?.toFloat() ?: 0f)
    }

    private fun appendTrend(trend: ArrayDeque<Float>, value: Float) {
        trend.addLast(value.coerceIn(0f, 100f))
        while (trend.size > PERFORMANCE_TREND_POINTS) trend.removeFirst()
    }

    private fun drawPerformanceChart(input: PerformanceChartInput, darkMode: Boolean): Bitmap {
        val density = input.density
        val width = 660
        val height = 128
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val horizontalPadding = 3f * density
        val verticalPadding = 4f * density
        val chartWidth = width - horizontalPadding * 2f
        val chartHeight = height - verticalPadding * 2f
        val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.argb(24, 255, 255, 255) else Color.argb(28, 0, 0, 0)
            strokeWidth = density
        }
        val cpuLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (darkMode) Color.rgb(70, 190, 240) else Color.rgb(0, 118, 158)
            strokeWidth = 2f * density
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val ramLinePaint = Paint(cpuLinePaint).apply {
            color = if (darkMode) Color.rgb(117, 212, 130) else Color.rgb(40, 122, 48)
        }
        val gpuLinePaint = Paint(cpuLinePaint).apply {
            color = if (darkMode) Color.rgb(255, 184, 107) else Color.rgb(168, 82, 0)
        }
        val cpuFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(cpuLinePaint.color, if (darkMode) 42 else 50)
            style = Paint.Style.FILL
        }
        val ramFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(ramLinePaint.color, if (darkMode) 30 else 42)
            style = Paint.Style.FILL
        }
        val gpuFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(gpuLinePaint.color, if (darkMode) 24 else 38)
            style = Paint.Style.FILL
        }
        for (row in 0..4) {
            val y = verticalPadding + chartHeight * row / 4f
            canvas.drawLine(horizontalPadding, y, width - horizontalPadding, y, gridPaint)
        }
        for (column in 0..6) {
            val x = horizontalPadding + chartWidth * column / 6f
            canvas.drawLine(x, verticalPadding, x, height - verticalPadding, gridPaint)
        }
        drawTrend(
            canvas = canvas,
            values = input.memory,
            width = chartWidth,
            height = chartHeight,
            offsetX = horizontalPadding,
            offsetY = verticalPadding,
            linePaint = ramLinePaint,
            fillPaint = ramFillPaint,
        )
        drawTrend(
            canvas = canvas,
            values = input.gpu,
            width = chartWidth,
            height = chartHeight,
            offsetX = horizontalPadding,
            offsetY = verticalPadding,
            linePaint = gpuLinePaint,
            fillPaint = gpuFillPaint,
        )
        drawTrend(
            canvas = canvas,
            values = input.cpu,
            width = chartWidth,
            height = chartHeight,
            offsetX = horizontalPadding,
            offsetY = verticalPadding,
            linePaint = cpuLinePaint,
            fillPaint = cpuFillPaint,
        )
        return bitmap
    }

    private fun isDarkMode(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES

    private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(
        alpha,
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    private fun drawTrend(
        canvas: Canvas,
        values: List<Float>,
        width: Float,
        height: Float,
        offsetX: Float,
        offsetY: Float,
        linePaint: Paint,
        fillPaint: Paint,
    ) {
        if (values.size < 2) return
        val step = width / (PERFORMANCE_TREND_POINTS - 1)
        val start = PERFORMANCE_TREND_POINTS - values.size
        val linePath = Path()
        var firstX = 0f
        var lastX = 0f
        values.forEachIndexed { index, value ->
            val x = offsetX + (start + index) * step
            val y = offsetY + height * (1f - value / 100f)
            if (index == 0) {
                firstX = x
                linePath.moveTo(x, y)
            } else {
                linePath.lineTo(x, y)
            }
            lastX = x
        }
        val fillPath = Path(linePath).apply {
            lineTo(lastX, offsetY + height)
            lineTo(firstX, offsetY + height)
            close()
        }
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)
    }

    private fun formatPercent(value: Double?): String =
        value?.let { "${it.roundToInt().coerceIn(0, 100)}%" } ?: "--%"

    private fun formatRate(bytesPerSecond: Double): String {
        val value = bytesPerSecond.coerceAtLeast(0.0)
        return when {
            value >= 1024.0 * 1024.0 -> String.format(Locale.US, "%.1fM", value / 1024.0 / 1024.0)
            value >= 1024.0 -> String.format(Locale.US, "%.0fK", value / 1024.0)
            else -> "${value.roundToInt()}B"
        }
    }

    private fun contentSignature(
        texts: Pair<String, String>,
        focusEnabled: Boolean,
        focusSignature: String,
        showIslandIcon: Boolean,
        customIconPath: String,
        highlightColor: String?,
        showLeftHighlight: Boolean,
        showRightHighlight: Boolean,
    ): String {
        return "${texts.first}\u0000${texts.second}\u0000$focusEnabled\u0000" +
                "$focusSignature\u0000$showIslandIcon\u0000" +
                "$customIconPath\u0000${highlightColor.orEmpty()}\u0000" +
                "$showLeftHighlight\u0000$showRightHighlight"
    }

    private var requestedIconPath = ""
    private var loadedIconPath = ""
    private var cachedCustomIcon: Icon? = null
    private var iconDecodePending = false

    private fun loadCustomIcon(path: String): Icon? {
        requestedIconPath = path
        if (path.isBlank()) return null
        if (loadedIconPath == path) return cachedCustomIcon
        if (!iconDecodePending) scheduleIconDecode(path)
        return null
    }

    private fun scheduleIconDecode(path: String) {
        iconDecodePending = true
        panelWorker.execute {
            val icon = decodeCustomIcon(path)
            mainHandler.post {
                iconDecodePending = false
                val requested = requestedIconPath
                if (requested != path) {
                    if (requested.isNotBlank() && requested != loadedIconPath) scheduleIconDecode(requested)
                    return@post
                }
                loadedIconPath = path
                cachedCustomIcon = icon
                if (icon != null && profileString(PREF_KEY_CUSTOM_ICON_PATH, "") == path) {
                    cachedPanelFocusContent = null
                    appContext?.let { updateKeepIslandContent(it, force = true) }
                }
            }
        }
    }

    private fun decodeCustomIcon(path: String): Icon? {
        return runCatching {
            val file = File(path)
            if (!file.isFile || !file.canRead()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > 512 || bounds.outHeight / sampleSize > 512) {
                sampleSize *= 2
            }
            val bitmap = BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return null
            Icon.createWithBitmap(bitmap)
        }.getOrNull()
    }

    private fun renderExpressionSafely(expression: String): String {
        if (expression.isBlank()) return ""
        return runCatching { IslandDataManager.renderExpression(expression) }
            .getOrDefault("")
    }

    private fun scheduleContentUpdateFromDataChange() {
        val ctx = appContext ?: return
        if (!posted || !shouldPostKeepNotification() || !hasConfiguredKeepIslandContent()) return
        val displayState = defaultDisplayState(ctx)
        if (displayState == Display.STATE_OFF) return
        val minimumInterval = if (isDozeDisplayState(ctx, displayState)) {
            AOD_DATA_UPDATE_INTERVAL_MS
        } else {
            DATA_UPDATE_INTERVAL_MS
        }
        if (System.currentTimeMillis() - lastContentUpdateAt < minimumInterval) return
        mainHandler.post { updateKeepIslandContent(ctx) }
    }

    private fun schedulePeriodicDataUpdate() {
        if (periodicDataUpdateRunnable != null) return
        cancelPeriodicDataUpdate()
        val initialContext = appContext ?: return
        if (defaultDisplayState(initialContext) != Display.STATE_ON) return
        periodicDataUpdateRunnable = Runnable {
            val ctx = appContext
            if (ctx != null && defaultDisplayState(ctx) == Display.STATE_ON && posted &&
                shouldPostKeepNotification() && hasConfiguredKeepIslandContent()
            ) {
                val alignToSecond = hasSecondTimePlaceholder()
                updateKeepIslandContent(ctx, force = alignToSecond)
                mainHandler.postDelayed(
                    periodicDataUpdateRunnable!!,
                    nextDataUpdateDelay(alignToSecond),
                )
            } else {
                periodicDataUpdateRunnable = null
            }
        }
        mainHandler.postDelayed(
            periodicDataUpdateRunnable!!,
            nextDataUpdateDelay(hasSecondTimePlaceholder()),
        )
    }

    private fun nextDataUpdateDelay(alignToSecond: Boolean): Long {
        if (!alignToSecond) return DATA_UPDATE_INTERVAL_MS
        return 1000L - System.currentTimeMillis() % 1000L
    }

    private fun hasSecondTimePlaceholder(): Boolean {
        if (!profileBoolean(PREF_KEY, false)) return false
        val config = contentConfig()
        return (config.left + config.right).any { expression ->
            SECOND_TIME_PLACEHOLDERS.any(expression::contains)
        }
    }

    private fun defaultDisplayState(context: Context): Int? = runCatching {
        context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.state
    }.getOrNull()

    private fun isDozeDisplayState(context: Context, state: Int?): Boolean {
        if (state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND) return true
        if (state != null && state != Display.STATE_UNKNOWN) return false
        val powerManager = context.getSystemService(PowerManager::class.java)
        return powerManager?.isInteractive == false
    }

    private fun cancelPeriodicDataUpdate() {
        periodicDataUpdateRunnable?.let { mainHandler.removeCallbacks(it) }
        periodicDataUpdateRunnable = null
    }

    private fun hasConfiguredKeepIslandContent(): Boolean {
        val config = contentConfig()
        val hasIslandContent = profileBoolean(PREF_KEY, false) &&
                (config.left.any { it.isNotBlank() } || config.right.any { it.isNotBlank() })
        if (hasIslandContent) return true
        if (!focusContentActive()) return false
        if (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) in
            setOf(FOCUS_CONTENT_PERFORMANCE, FOCUS_CONTENT_DEVICE, FOCUS_CONTENT_CHARGING)
        ) return true
        return profileString(PREF_KEY_NOTIFICATION_TITLE, "").isNotBlank() ||
                profileString(PREF_KEY_NOTIFICATION_CONTENT, "").isNotBlank()
    }

    private fun contentConfig(): ContentConfig {
        cachedContentConfig?.let { return it }
        return ContentConfig(
            left = decodeContentList(
                profileString(PREF_KEY_LEFT_CONTENT, ""),
                DEFAULT_LEFT_CONTENT,
                profileContains(PREF_KEY_LEFT_CONTENT),
            ),
            right = decodeContentList(
                profileString(PREF_KEY_RIGHT_CONTENT, ""),
                DEFAULT_RIGHT_CONTENT,
                profileContains(PREF_KEY_RIGHT_CONTENT),
            ),
            intervalMillis = profileInt(PREF_KEY_CAROUSEL_INTERVAL, 5)
                .coerceIn(1, 6000) * 1000L,
        ).also { cachedContentConfig = it }
    }
    
    private fun decodeContentList(raw: String, defaultContent: String, isConfigured: Boolean): List<String> {
        if (!isConfigured) return listOf(defaultContent)
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index -> array.optString(index) }
                .ifEmpty { listOf("") }
        }.getOrElse { listOf(raw) }
    }

    private fun advanceCarouselIfNeeded(config: ContentConfig) {
        val now = System.currentTimeMillis()
        if (lastCarouselAdvanceAt == 0L) {
            lastCarouselAdvanceAt = now
            return
        }
        val elapsed = now - lastCarouselAdvanceAt
        if (elapsed < config.intervalMillis) return
        carouselIndex += elapsed / config.intervalMillis
        lastCarouselAdvanceAt += elapsed / config.intervalMillis * config.intervalMillis
    }

    private fun cancelKeepIsland(context: android.content.Context) {
        try {
            IslandDispatcher.cancel(context, KEEP_ISLAND_NOTIF_ID)
            posted = false
            autoHideTrackingEnabled = false
            lastContentUpdateSignature = null
            cachedPanelFocusContent = null
            if (privacyInstalled && privacyOptions.mode == PrivacyIslandMode.ATTACHED) {
                if (privacyEnabled && privacyAccess.categories.isNotEmpty()) {
                    renderPrivacyTakeover(context, expanded = false, refreshContent = false)
                } else {
                    cancelPrivacyTakeover(restore = false)
                }
            }
            cancelPeriodicDataUpdate()
            cachedModule?.let { log(it) { "keep island cancelled" } }
        } catch (e: Exception) {
            cachedModule?.let { logError(it, "keep island cancel failed: ${e.message}") }
        }
    }

    private fun scheduleRestore() {
        cancelPendingRestore()
        val runnable = Runnable {
            restoreRunnable = null
            DynamicIslandVisibilityHook.currentSlotKeys()?.let(::replaceRealIslandKeys)
            if (activeRealKeys.isNotEmpty()) return@Runnable
            evaluateKeepIsland()
        }
        restoreRunnable = runnable
        mainHandler.postDelayed(runnable, RESTORE_DELAY_MS)
    }

    private fun cancelPendingRestore() {
        restoreRunnable?.let { mainHandler.removeCallbacks(it) }
        restoreRunnable = null
    }

    private fun registerIslandDataManager(context: Context) {
        try {
            IslandDataManager.register(context)
            if (!dataListenerRegistered) {
                IslandDataManager.addListener(dataChangedListener)
                dataListenerRegistered = true
            }
        } catch (e: Throwable) {
            cachedModule?.let { logWarn(it, "island data manager register failed: ${e.message}") }
        }
    }

    private fun registerConfigurationCallbacks(context: Context) {
        if (configurationCallbacksRegistered) return
        configurationCallbacksRegistered = true
        context.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                mainHandler.post { evaluateKeepIsland() }
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() = Unit
        })
    }

    private fun registerStatusBarTintListener() {
        if (statusBarTintListenerRegistered) return
        statusBarTintListenerRegistered = true
        StatusBarTextColorHook.addReadableTintListener {
            val mode = ConfigManager.getString(
                PREF_KEY_EXPAND_TEXT_COLOR_MODE,
                EXPAND_TEXT_COLOR_WHITE,
            )
            if (mode != EXPAND_TEXT_COLOR_FOLLOW_STATUS_BAR &&
                mode != EXPAND_TEXT_COLOR_INVERT_STATUS_BAR
            ) return@addReadableTintListener
            mainHandler.post {
                val context = appContext ?: return@post
                if (posted && isPanelFocusContent()) {
                    updateKeepIslandContent(context, force = true)
                }
            }
        }
    }

    private fun resolveExpandPalette(): PanelPalette {
        val statusBarTint = StatusBarTextColorHook.getReadableTint()
        val primary = when (profileString(
            PREF_KEY_EXPAND_TEXT_COLOR_MODE,
            EXPAND_TEXT_COLOR_WHITE,
        )) {
            EXPAND_TEXT_COLOR_BLACK -> Color.BLACK
            EXPAND_TEXT_COLOR_FOLLOW_STATUS_BAR -> statusBarTint
            EXPAND_TEXT_COLOR_INVERT_STATUS_BAR ->
                if (isLightColor(statusBarTint)) Color.BLACK else Color.WHITE
            else -> Color.WHITE
        }
        return PanelPalette.fromPrimary(primary)
    }

    private fun isPanelFocusContent(): Boolean =
        profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) in
                setOf(FOCUS_CONTENT_PERFORMANCE, FOCUS_CONTENT_DEVICE, FOCUS_CONTENT_CHARGING)

    private fun isLightColor(color: Int): Boolean =
        Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114 >= 128000

    private fun registerDisplayListener(context: Context) {
        if (displayListenerRegistered) return
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return
        displayListenerRegistered = true
        displayManager.registerDisplayListener(
            object : DisplayManager.DisplayListener {
                override fun onDisplayAdded(displayId: Int) = Unit

                override fun onDisplayRemoved(displayId: Int) = Unit


                override fun onDisplayChanged(displayId: Int) {
                    if (displayId != Display.DEFAULT_DISPLAY) return
                    mainHandler.post {
                        val state = defaultDisplayState(context)
                        cancelPeriodicDataUpdate()
                        if (state == Display.STATE_OFF) return@post
                        evaluateKeepIsland()
                        if (state == Display.STATE_ON && posted && hasConfiguredKeepIslandContent()) {
                            schedulePeriodicDataUpdate()
                        }
                    }
                }
            },
            mainHandler,
        )
    }

    private fun isLandscape(context: Context): Boolean {
        if (context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            return true
        }
        val rotation = runCatching {
            context.getSystemService(DisplayManager::class.java)
                ?.getDisplay(Display.DEFAULT_DISPLAY)
                ?.rotation
        }.getOrNull()
        return rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270
    }

    private data class ContentConfig(
        val left: List<String>,
        val right: List<String>,
        val intervalMillis: Long,
    )

    private data class FocusContent(
        val title: String,
        val content: String,
        val remoteViews: RemoteViews?,
        val nightRemoteViews: RemoteViews?,
        val islandExpandRemoteViews: RemoteViews?,
        val aodRemoteViews: RemoteViews?,
        val signature: String,
    )

    private data class PrivacyTakeover(
        val categories: List<PrivacyAccess>,
        val expanded: Boolean,
        val icon: Icon?,
        val iconStrip: Icon?,
        val iconSide: PrivacyIslandSide,
        val color: String,
        val texts: Pair<String, String>,
    ) {
        val leftIconStrip: Icon?
            get() = iconStrip.takeIf { iconSide == PrivacyIslandSide.LEFT }
        val rightIconStrip: Icon?
            get() = iconStrip.takeIf { iconSide == PrivacyIslandSide.RIGHT }
        val focusText: String
            get() = listOf(texts.first, texts.second).filter { it.isNotBlank() }.joinToString(" · ")

        fun hasContentOn(side: PrivacyIslandSide): Boolean = when (side) {
            PrivacyIslandSide.LEFT -> leftIconStrip != null || texts.first.isNotBlank()
            PrivacyIslandSide.RIGHT -> rightIconStrip != null || texts.second.isNotBlank()
            PrivacyIslandSide.HIDDEN -> true
        }
    }

    private data class PanelPalette(
        val primary: Int,
        val secondary: Int,
        val tertiary: Int,
        val cpu: Int,
        val gpu: Int,
        val memory: Int,
        val dark: Boolean,
    ) {
        val progressTrack: Int
            get() = Color.argb(
                if (dark) 40 else 31,
                Color.red(primary),
                Color.green(primary),
                Color.blue(primary),
            )

        companion object {
            val LIGHT = PanelPalette(
                primary = Color.argb(230, 0, 0, 0),
                secondary = Color.argb(166, 0, 0, 0),
                tertiary = Color.argb(115, 0, 0, 0),
                cpu = Color.rgb(0, 118, 158),
                gpu = Color.rgb(168, 82, 0),
                memory = Color.rgb(40, 122, 48),
                dark = false,
            )
            val DARK = PanelPalette(
                primary = Color.WHITE,
                secondary = Color.argb(191, 255, 255, 255),
                tertiary = Color.argb(143, 255, 255, 255),
                cpu = Color.rgb(114, 214, 255),
                gpu = Color.rgb(255, 184, 107),
                memory = Color.rgb(158, 228, 147),
                dark = true,
            )
            val AOD = DARK

            fun fromPrimary(primary: Int): PanelPalette {
                val useLightForeground = isLightColor(primary)
                return if (useLightForeground) {
                    DARK.copy(
                        primary = primary,
                        secondary = withAlpha(primary, 191),
                        tertiary = withAlpha(primary, 143),
                    )
                } else {
                    LIGHT.copy(
                        primary = primary,
                        secondary = withAlpha(primary, 166),
                        tertiary = withAlpha(primary, 115),
                    )
                }
            }

            private fun withAlpha(color: Int, alpha: Int): Int = Color.argb(
                alpha,
                Color.red(color),
                Color.green(color),
                Color.blue(color),
            )

            private fun isLightColor(color: Int): Boolean =
                Color.red(color) * 299 + Color.green(color) * 587 +
                        Color.blue(color) * 114 >= 128000
        }
    }

    private data class ChargingSample(
        val elapsedMillis: Long,
        val powerWatt: Double?,
        val levelPercent: Double?,
        val temperatureCelsius: Double?,
    )

    private enum class KeepIslandProfileScene(val keyPrefix: String) {
        DEFAULT(""),
        CHARGING("charging_"),
        LOCKED("locked_"),
    }

    private enum class ChargingChartMode(
        val labelRes: Int,
        val darkColor: Int,
        val lightColor: Int,
        val defaultMax: Double,
    ) {
        POWER(R.string.island_panel_power, Color.rgb(93, 220, 145), Color.rgb(20, 125, 68), 20.0),
        LEVEL(R.string.island_panel_battery_level, Color.rgb(100, 190, 255), Color.rgb(0, 103, 170), 100.0),
        TEMPERATURE(R.string.island_panel_temperature, Color.rgb(255, 176, 90), Color.rgb(174, 78, 0), 45.0);

        fun color(darkMode: Boolean): Int = if (darkMode) darkColor else lightColor

        fun next(): ChargingChartMode = entries[(ordinal + 1) % entries.size]

        fun value(sample: ChargingSample): Double? = when (this) {
            POWER -> sample.powerWatt
            LEVEL -> sample.levelPercent
            TEMPERATURE -> sample.temperatureCelsius
        }

        fun axisMax(rawMax: Double): Double = when (this) {
            POWER -> ((rawMax.coerceAtLeast(5.0) / 5.0).toInt() + 1) * 5.0
            LEVEL -> 100.0
            TEMPERATURE -> ((rawMax.coerceAtLeast(30.0) / 5.0).toInt() + 1) * 5.0
        }

        fun formatAxis(value: Double): String = when (this) {
            POWER -> "${value.roundToInt()}W"
            LEVEL -> "${value.roundToInt()}%"
            TEMPERATURE -> "${value.roundToInt()}°"
        }
    }

    private const val DEFAULT_LEFT_CONTENT = "{time.HH:mm}"
    private const val DEFAULT_RIGHT_CONTENT = "{battery.level}"

    private const val FOCUS_CONTENT_NOTIFICATION = "notification"
    private const val FOCUS_CONTENT_PERFORMANCE = "performance"
    private const val FOCUS_CONTENT_DEVICE = "device"
    private const val FOCUS_CONTENT_CHARGING = "charging"

    private const val EXPAND_TEXT_COLOR_WHITE = "white"
    private const val EXPAND_TEXT_COLOR_FOLLOW_STATUS_BAR = "follow_status_bar"
    private const val EXPAND_TEXT_COLOR_INVERT_STATUS_BAR = "invert_status_bar"
    private const val EXPAND_TEXT_COLOR_BLACK = "black"
    private const val PERFORMANCE_TREND_POINTS = 24
    private const val CHARGING_MAX_SAMPLES = 120
    private const val CHARGING_SAMPLE_INTERVAL_MS = 5000L
    private const val AOD_DATA_UPDATE_INTERVAL_MS = 59000L
    private val SECOND_TIME_PLACEHOLDERS = listOf(
        "{time.ss}",
        "{time.HH:mm:ss}",
        "{time.h:mm:ss}",
        "{time.hh:mm:ss}",
    )
    private const val CHARGING_MODE_REQUEST_CODE = 0x434847
    private const val ACTION_SWITCH_CHARGING_CHART =
        "io.github.hyperisland.action.SWITCH_CHARGING_CHART"
}
