package io.github.hyperisland.xposed.hook

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import io.github.hyperisland.utils.KEEP_ISLAND_MASTER_KEY
import io.github.hyperisland.utils.PrivacyIslandOptions
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.SystemUI.DynamicIslandVisibilityHook
import io.github.hyperisland.xposed.hook.SystemUI.data.IslandDataManager
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.islanddispatch.definition.IslandRequest
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray

object KeepIslandHook : BaseHook() {

    private const val TAG = "HyperIsland[KeepIsland]"
    private const val PREF_KEY = "pref_keep_island"

    private const val PREF_KEY_PREFIX = "pref_keep_island_"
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

    private const val KEEP_ISLAND_CHANNEL = "keep_island"

    const val ACTION_REFRESH_KEEP_ISLAND =
        "io.github.hyperisland.action.REFRESH_KEEP_ISLAND"

    private const val RESTORE_DELAY_MS = 500L

    private const val DATA_UPDATE_INTERVAL_MS = 1000L


    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: android.content.Context? = null
    @Volatile
    private var posted = false

    private var cachedModule: XposedModule? = null

    private val activeRealKeys = ConcurrentHashMap.newKeySet<String>()
    private var keepSlotConflicted = false

    @Volatile
    private var autoHideTrackingEnabled = false

    @Volatile
    private var privacyInstalled = false

    private var restoreRunnable: Runnable? = null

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


    private var chargingReceiverRegistered = false

    private var configurationCallbacksRegistered = false

    private var statusBarTintListenerRegistered = false

    private val display = KeepIslandDisplay(mainHandler)

    private val profiles = KeepIslandProfiles(
        mainHandler = mainHandler,
        enabledKey = PREF_KEY,
        prefix = PREF_KEY_PREFIX,
        onSceneChanged = { context ->
            invalidateSceneContent()
            if (posted && shouldPostKeepNotification()) postKeepIsland(context, restore = true)
            else evaluateKeepIsland()
        },
        onBatteryChanged = { context ->
            if (isDozeDisplayState(context, defaultDisplayState(context))) scheduleContentUpdateFromDataChange()
        },
    )

    private val panels = KeepIslandPanels(
        mainHandler = mainHandler,
        sampleIntervalMillis = DATA_UPDATE_INTERVAL_MS,
        focusType = { profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) },
        iconPath = { profileString(PREF_KEY_CUSTOM_ICON_PATH, "") },
        expandTextColor = ::resolveExpandTextColor,
        onChartReady = ::scheduleContentUpdateFromDataChange,
        onIconReady = { appContext?.let { updateKeepIslandContent(it, force = true) } },
    )

    private val privacy = KeepIslandPrivacy(
        mainHandler = mainHandler,
        contextProvider = { appContext },
        canTakeOverKeepIsland = ::canTakeOverKeepIsland,
        refreshKeepContent = { updateKeepIslandContent(it, force = true) },
        reportError = { message -> cachedModule?.let { logError(it, message) } },
        diag = { message -> diag(message) },
    )

    private val handoff = KeepIslandHandoff(
        mainHandler = mainHandler,
        privacy = privacy,
        contextProvider = { appContext },
        trackingEnabled = { autoHideTrackingEnabled },
        isPosted = { posted },
        canPrepareClose = {
            ConfigManager.getBoolean(PREF_KEY_AUTO_HIDE, true) && profileBoolean(PREF_KEY, false) &&
                shouldPostKeepNotification()
        },
        hasActiveRealIslands = { activeRealKeys.isNotEmpty() },
        hidesKeepIsland = ::hidesKeepIsland,
        markRealIslandVisible = ::markRealIslandVisible,
        onRealIslandLeft = ::onRealIslandLeft,
        refreshKeepIsland = ::evaluateKeepIsland,
        reportFailure = { module, key, message -> logFailureOnce(module, key, message) },
        diag = { message -> diag(message) },
    )

    override fun getTag() = TAG

    private fun refreshFromSettings() {
        mainHandler.removeCallbacks(settingsRefresh)
        mainHandler.postDelayed(settingsRefresh, 300L)
    }

    private val settingsRefresh = Runnable {
        if (appContext != null) {
            cachedContentConfig = null
            panels.clearContent()
            carouselIndex = 0L
            lastCarouselAdvanceAt = System.currentTimeMillis()
            if (privacyInstalled) privacy.refreshPrivacyOptions(refreshContent = false)
            if (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) !=
                FOCUS_CONTENT_CHARGING
            ) {
                panels.resetChargingSession()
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

    /** 只有常驻岛真的在显示时才接管：被真实通知挤掉、横屏隐藏、息屏都直接跳过。 */
    private fun canTakeOverKeepIsland(context: Context): Boolean {
        if (!posted || !shouldPostKeepNotification()) return false
        if (defaultDisplayState(context) == Display.STATE_OFF) return false
        return shouldEnableIsland(context)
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
            mainHandler.post { if (privacyInstalled) privacy.refreshPrivacyOptions(refreshContent = true) }
            Unit
        }
        ConfigManager.addChangeListener(PrivacyIslandOptions.KEY, refreshPrivacy)
        ConfigManager.addChangeListener(PrivacyIslandOptions.ENABLED_KEY, refreshPrivacy)
        log(module) { "onInit pkg=${param.packageName}" }
        registerIslandVisibilityListener()
        hookApplicationOnCreate(module, param)
        handoff.install(module, param.defaultClassLoader)
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) { loader ->
            handoff.install(module, loader)
        }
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
                    display.register(app.applicationContext) { state ->
                        cancelPeriodicDataUpdate()
                        if (state != Display.STATE_OFF) {
                            evaluateKeepIsland()
                            if (state == Display.STATE_ON && posted && hasConfiguredKeepIslandContent()) {
                                schedulePeriodicDataUpdate()
                            }
                        }
                    }
                    registerIslandDataManager(app.applicationContext)
                    registerChargingPanelReceiver(app.applicationContext)
                    profiles.register(app.applicationContext)
                    registerSettingsRefreshReceiver(app.applicationContext)
                    registerStatusBarTintListener()
                    if (privacyInstalled) privacy.startPrivacyWatcher(app.applicationContext)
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
        privacy.reconcilePrivacyAvoidance(keys)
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
        !isKeepIslandKey(key) && privacy.allowsKeepHide(key)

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
        handoff.forgetTrackedKey(key)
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
            handoff.reset()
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
                (activeRealKeys.isNotEmpty() || restoreRunnable != null || handoff.inProgress)
        if (hideForRealNotification) return false
        val hideForLandscape = ConfigManager.getBoolean(PREF_KEY_HIDE_LANDSCAPE, false) &&
                isLandscape(context)
        return !hideForLandscape
    }

    private fun profileBoolean(baseKey: String, default: Boolean): Boolean =
        ConfigManager.getBoolean(profiles.profileKey(baseKey), default)

    private fun profileString(baseKey: String, default: String = ""): String =
        ConfigManager.getString(profiles.profileKey(baseKey), default)

    private fun profileInt(baseKey: String, default: Int): Int =
        ConfigManager.getInt(profiles.profileKey(baseKey), default)

    private fun profileContains(baseKey: String): Boolean =
        ConfigManager.contains(profiles.profileKey(baseKey))

    private fun postKeepIsland(context: android.content.Context, restore: Boolean) {
        try {
            val takeover = privacy.attachedPrivacyTakeover()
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
                icon = takeover?.icon ?: panels.loadCustomIcon(customIconPath),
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
        val takeover = privacy.attachedPrivacyTakeover()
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
                icon = takeover?.icon ?: panels.loadCustomIcon(customIconPath),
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
            FOCUS_CONTENT_PERFORMANCE -> panels.resolvePerformanceFocusContent(context)
            FOCUS_CONTENT_DEVICE -> panels.resolveDeviceFocusContent(context)
            FOCUS_CONTENT_CHARGING -> panels.resolveChargingFocusContent(context)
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

    private fun registerChargingPanelReceiver(context: Context) {
        if (chargingReceiverRegistered) return
        chargingReceiverRegistered = true
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != ACTION_SWITCH_CHARGING_CHART) return
                if (profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) !=
                    FOCUS_CONTENT_CHARGING
                ) return
                panels.nextChargingMode()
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

    private fun invalidateSceneContent() {
        cachedContentConfig = null
        panels.clearContent()
        carouselIndex = 0L
        lastCarouselAdvanceAt = System.currentTimeMillis()
        lastContentUpdateSignature = null
        panels.resetChargingSession()
    }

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

    private fun isDarkMode(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES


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
            panels.clearContent()
            if (privacyInstalled) privacy.restoreAttachedAfterKeepStops(context)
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

    private fun resolveExpandTextColor(): Int {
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
        return primary
    }

    private fun isPanelFocusContent(): Boolean =
        profileString(PREF_KEY_FOCUS_CONTENT_TYPE, FOCUS_CONTENT_NOTIFICATION) in
                setOf(FOCUS_CONTENT_PERFORMANCE, FOCUS_CONTENT_DEVICE, FOCUS_CONTENT_CHARGING)

    private fun isLightColor(color: Int): Boolean =
        Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114 >= 128000

    private data class ContentConfig(
        val left: List<String>,
        val right: List<String>,
        val intervalMillis: Long,
    )


    private const val DEFAULT_LEFT_CONTENT = "{time.HH:mm}"
    private const val DEFAULT_RIGHT_CONTENT = "{battery.level}"


    private const val EXPAND_TEXT_COLOR_WHITE = "white"
    private const val EXPAND_TEXT_COLOR_FOLLOW_STATUS_BAR = "follow_status_bar"
    private const val EXPAND_TEXT_COLOR_INVERT_STATUS_BAR = "invert_status_bar"
    private const val EXPAND_TEXT_COLOR_BLACK = "black"
    private const val AOD_DATA_UPDATE_INTERVAL_MS = 59000L
    private val SECOND_TIME_PLACEHOLDERS = listOf(
        "{time.ss}",
        "{time.HH:mm:ss}",
        "{time.h:mm:ss}",
        "{time.hh:mm:ss}",
    )
}
