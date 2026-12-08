package io.github.hyperisland.xposed.hook.SystemUI.extensions

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import io.github.hyperisland.homeassistant.HaEntity
import io.github.hyperisland.homeassistant.HomeAssistantIconResolver
import io.github.hyperisland.homeassistant.HaSession
import io.github.hyperisland.homeassistant.HaStatus
import io.github.hyperisland.homeassistant.HaSubscription
import io.github.hyperisland.homeassistant.HaTemplate
import io.github.hyperisland.homeassistant.HaTemplateType
import io.github.hyperisland.homeassistant.HomeAssistantContract
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.islanddispatch.definition.IslandRequest
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.util.concurrent.ConcurrentHashMap
import android.os.Handler
import android.os.Looper

/**
 * Home Assistant 拓展：把 HA 实体状态实时映射成超级岛通知。
 *
 * 设计约束（与用户约定）：
 * - **不启动任何后台进程/前台服务**，只注入 SystemUI；连接生命周期跟随 SystemUI 进程，
 *   SystemUI 退出即全部释放；
 * - 通知链路完全复用现有 [IslandDispatcher]，不另造一套通知通道；
 * - 只有在「订阅的实体状态变化 + 条件命中 + 渲染结果与上次不同」时才投递，内容没变不更新；
 * - 每条订阅有稳定的 notifId，配合 `updatable` 复用同一个岛事件而不是不断新建。
 *
 * 配置来源与热更新：启动时从 [ConfigManager] 读；设置页改动后发
 * [HomeAssistantContract.ACTION_CONFIG_CHANGED]（值随 extra 带过来），收到即重连，
 * 因此总开关与订阅编辑都不需要重启 SystemUI。
 */
object HomeAssistantIslandHook : BaseHook() {

    private const val TAG = "HyperIsland[HomeAssistant]"

    /**
     * 自定义图标的采样上限（像素）。
     *
     * 图片会随通知 extras 过 Binder，192px 的 ARGB_8888 约 147KB，是这个链路上可以接受的量级；
     * 再大就会和面板图表位图抢 1MB 的事务预算。
     */

    @Volatile private var moduleRef: XposedModule? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var initialized = false

    @Volatile private var runtimeEnabled = false
    @Volatile private var runtimeUrl = ""
    @Volatile private var runtimeToken = ""
    @Volatile private var runtimeSubscriptions: List<HaSubscription> = emptyList()

    /**
     * 息屏省电开关（默认关闭）。
     *
     * 开启后：息屏即丢弃 WS 事件，并在息屏满 [SCREEN_OFF_DISCONNECT_MS] 后断开常驻连接；
     * 亮屏立即恢复。关闭时一切照旧，连接生命周期只跟随 SystemUI 进程与网络状态。
     */
    @Volatile private var runtimeScreenOffPowerSave = false

    /** 当前屏幕是否亮着。初始化时用 PowerManager 取初值，之后由 [screenStateReceiver] 驱动。 */
    @Volatile private var screenInteractive = true

    @Volatile private var session: HaSession? = null

    /** 是否有可用网络。由 [registerNetworkCallback] 的 Android 网络回调驱动，不做任何轮询。 */
    @Volatile private var networkAvailable = false

    /** 当前默认网络，用于分辨「先 onAvailable(新) 后 onLost(旧)」的网络切换。 */
    @Volatile private var activeNetwork: Network? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** 订阅 id → 上次投递的内容签名；用于「内容没变就不更新」。 */
    private val lastSignature = ConcurrentHashMap<String, String>()

    /** 订阅 id → 当前挂在岛上的 notifId；用于条件失效时精确取消。 */
    private val activeNotifIds = ConcurrentHashMap<String, Int>()

    /** 当前实体快照，供显示实体与跨实体占位符读取。 */
    private val entityCache = ConcurrentHashMap<String, HaEntity>()

    /** 仅一次模式的命中状态；离开条件后清零，下一次进入才再次投递。 */
    private val matchedSubscriptions = ConcurrentHashMap<String, Boolean>()
    private val carouselHandler = Handler(Looper.getMainLooper())
    private val carouselRunnables = ConcurrentHashMap<String, Runnable>()
    private val carouselIndices = ConcurrentHashMap<String, Int>()

    /**
     * 断网后多久撤岛（上限）。
     *
     * 实际用时取它与订阅自己的显示时长的**较小值**：用户设置成 10 秒时岛早就自己消失了，
     * 这里跟随它即可；常驻（0）或大于 1 分钟的，统一 1 分钟收尾。
     */
    private const val OFFLINE_CLEANUP_MS = 60_000L

    /**
     * 息屏省电：息屏多久后断开常驻连接。
     *
     * 息屏瞬间只是停收事件（连接还在），留 [SCREEN_OFF_DISCONNECT_MS] 的宽限期，
     * 避免「看一眼锁屏时间又点亮」这种短促息屏把连接来回拆建。
     */
    private const val SCREEN_OFF_DISCONNECT_MS = 60_000L

    private val panelImages = HomeAssistantPanelImages(
        serverUrl = { runtimeUrl },
        tokenProvider = { runtimeToken },
        isSubscriptionShowing = ::isSubscriptionShowing,
        onImageReady = ::onPanelImageReady,
        moduleProvider = { moduleRef },
        reportError = { module, message -> logError(module, message) },
        reportDebug = { module, message -> log(module, message) },
    )
    private val panels = HomeAssistantPanels({ entityCache.toMap() }, panelImages::panelLogo, ::focusIconName)

    private fun onPanelImageReady(entityId: String) {
        runtimeSubscriptions.forEach { subscription ->
            if (subscription.deviceImageEntityId == entityId) lastSignature.remove(subscription.id)
        }
        val entity = entityCache[entityId] ?: return
        Handler(Looper.getMainLooper()).post {
            appContext?.let { context -> handleStateChanged(context, entity) }
        }
    }

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
        }
        moduleRef = module
        runCatching {
            val method = param.defaultClassLoader
                .loadClass("android.app.Application")
                .getDeclaredMethod("onCreate")
            module.profiledHook("HomeAssistantIslandHook", method).intercept { chain ->
                val result = chain.proceed()
                val application = chain.thisObject as? android.app.Application
                if (application != null && appContext == null) initialize(application)
                result
            }
            log(module) { "hooked Application.onCreate" }
        }.onFailure {
            initialized = false
            logError(module, "hook failed: ${it.message}")
        }
    }

    private fun initialize(application: android.app.Application) {
        val context = application.applicationContext ?: application
        appContext = context
        moduleRef?.let { IslandDispatcher.register(context, it) }

        val filter = IntentFilter(HomeAssistantContract.ACTION_CONFIG_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(
                configReceiver,
                filter,
                IslandDispatcher.PERM,
                null,
                Context.RECEIVER_EXPORTED,
            )
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(configReceiver, filter, IslandDispatcher.PERM, null)
        }

        val chargingFilter = IntentFilter(ACTION_SWITCH_CHARGING_CHART)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(chargingModeReceiver, chargingFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(chargingModeReceiver, chargingFilter)
        }

        // 息屏省电依赖屏幕状态：先取一次初值（SystemUI 可能在息屏后才被拉起），再挂广播。
        screenInteractive = context.getSystemService(android.os.PowerManager::class.java)
            ?.isInteractive ?: true
        registerScreenStateReceiver(context)

        readConfigFromPrefs()
        // 先挂上网络回调再起会话：回调里也会尝试建会话，谁先到都不会漏。
        registerNetworkCallback(context)
        applyConfig(reason = "init")
    }

    private val configReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            runtimeEnabled = intent.getBooleanExtra(
                HomeAssistantContract.EXTRA_ENABLED,
                runtimeEnabled,
            )
            intent.getStringExtra(HomeAssistantContract.EXTRA_URL)?.let { runtimeUrl = it }
            intent.getStringExtra(HomeAssistantContract.EXTRA_TOKEN)?.let { runtimeToken = it }
            intent.getStringExtra(HomeAssistantContract.EXTRA_SUBSCRIPTIONS)?.let {
                runtimeSubscriptions = HaSubscription.parseList(it)
            }
            if (intent.hasExtra(HomeAssistantContract.EXTRA_SCREEN_OFF_POWER_SAVE)) {
                runtimeScreenOffPowerSave = intent.getBooleanExtra(
                    HomeAssistantContract.EXTRA_SCREEN_OFF_POWER_SAVE,
                    runtimeScreenOffPowerSave,
                )
            }
            applyConfig(reason = "broadcast")
        }
    }

    /**
     * 息屏 / 亮屏广播。
     *
     * 只在息屏省电开关打开时才做任何事，关闭时完全等价于不存在这个接收器。
     * 广播本身没有额外开销（系统屏幕事件本来就会发），且不注册前台服务、不轮询。
     */
    private val screenStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenOff()
                Intent.ACTION_SCREEN_ON -> onScreenOn()
            }
        }
    }

    private fun registerScreenStateReceiver(context: Context) {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(screenStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(screenStateReceiver, filter)
        }
    }

    /**
     * 息屏：立即停收 WS 事件（[sessionListener.onStateChanged] 里丢弃），并安排到点断开连接。
     *
     * 不在这里直接断连是刻意的：短促息屏（看一眼锁屏又点亮）不该把连接来回拆建。
     */
    private fun onScreenOff() {
        screenInteractive = false
        if (!runtimeScreenOffPowerSave) return
        moduleRef?.let {
            log(it) { "screen off → 暂停 HA 事件，${SCREEN_OFF_DISCONNECT_MS / 1000}s 后断开连接" }
        }
        scheduleScreenOffDisconnect()
    }

    /** 亮屏：撤销待执行的断连并立即恢复连接。 */
    private fun onScreenOn() {
        screenInteractive = true
        cancelScreenOffDisconnect()
        if (!runtimeScreenOffPowerSave) return
        moduleRef?.let { log(it) { "screen on → 恢复 HA 连接" } }
        startSessionIfNeeded(reason = "screen_on")
    }

    /** 息屏省电的断连倒计时任务（至多一个）。 */
    private var screenOffDisconnectTask: Runnable? = null

    private fun scheduleScreenOffDisconnect() {
        cancelScreenOffDisconnect()
        val task = Runnable {
            screenOffDisconnectTask = null
            // 倒计时期间亮屏或用户关掉开关，都不该再断连。
            if (screenInteractive || !runtimeScreenOffPowerSave) return@Runnable
            moduleRef?.let { log(it) { "screen off too long → 断开 HA 常驻连接" } }
            stopSession()
        }
        screenOffDisconnectTask = task
        mainHandler.postDelayed(task, SCREEN_OFF_DISCONNECT_MS)
    }

    private fun cancelScreenOffDisconnect() {
        screenOffDisconnectTask?.let(mainHandler::removeCallbacks)
        screenOffDisconnectTask = null
    }

    private val chargingModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val id = intent.getStringExtra(EXTRA_SUBSCRIPTION_ID) ?: return
            panels.nextChargingMode(id)
            val subscription = runtimeSubscriptions.firstOrNull { it.id == id } ?: return
            val values = entityCache.toMap()
            if (matchedSubscriptions[id] == true) {
                val island = HaTemplate.islandTexts(subscription, values)
                val focus = HaTemplate.focusTexts(subscription, values)
                postIsland(context, subscription, island, focus.first, focus.second)
            }
        }
    }

    private fun readConfigFromPrefs() {
        runtimeEnabled = ConfigManager.getBoolean(HomeAssistantContract.PREF_ENABLED, false)
        runtimeUrl = ConfigManager.getString(HomeAssistantContract.PREF_URL, "").trim()
        runtimeToken = ConfigManager.getString(HomeAssistantContract.PREF_TOKEN, "").trim()
        runtimeSubscriptions = HaSubscription.parseList(
            ConfigManager.getString(HomeAssistantContract.PREF_SUBSCRIPTIONS, ""),
        )
        runtimeScreenOffPowerSave = ConfigManager.getBoolean(
            HomeAssistantContract.PREF_SCREEN_OFF_POWER_SAVE,
            false,
        )
    }

    /** 配置变更：先拆掉旧会话与岛，再按新配置重建。 */
    private fun applyConfig(reason: String) {
        stopSession()
        cancelAllIslands()
        // 配置变化时息屏倒计时一并作废：下面会按最新开关重新决定是否连接。
        cancelScreenOffDisconnect()
        startSessionIfNeeded(reason)
    }

    /**
     * 按当前配置建会话；已经有会话、配置不完整、或**当前没网**时什么都不做。
     *
     * 没网时直接返回是有意的：此时不该有任何连接尝试，等 Android 的网络回调通知我们恢复。
     */
    private fun startSessionIfNeeded(reason: String) {
        if (session != null) return

        // 息屏省电：息屏期间不建立任何连接，等亮屏广播再恢复。
        if (runtimeScreenOffPowerSave && !screenInteractive) {
            moduleRef?.let { log(it) { "screen off & power save on, skip session ($reason)" } }
            return
        }

        val enabled = runtimeEnabled
        val url = runtimeUrl
        val token = runtimeToken
        val subscriptions = runtimeSubscriptions.filter { it.enabled && it.isValid }
        if (!enabled || url.isBlank() || token.isBlank() || subscriptions.isEmpty()) {
            moduleRef?.let {
                log(it) {
                    "idle ($reason): enabled=$enabled url=${url.isNotBlank()} " +
                        "token=${token.isNotBlank()} subscriptions=${subscriptions.size}"
                }
            }
            return
        }
        if (!networkAvailable) {
            // 没网时不该有任何连接尝试：等 Android 的网络回调通知恢复。
            moduleRef?.let { log(it) { "offline, skip session ($reason)" } }
            return
        }

        moduleRef?.let {
            log(it) { "starting session ($reason): ${subscriptions.size} subscription(s) → $url" }
        }
        val watchedEntityIds = subscriptions.flatMap { it.dataEntityIds }.toSet()
        val created = HaSession(url, token, sessionListener, watchedEntityIds)
        session = created
        created.start()
    }

    private fun stopSession() {
        session?.stop()
        session = null
    }

    /**
     * 把「联网 / 断网」完全交给 Android 判定，而不是自己定时重试。
     *
     * 用 [ConnectivityManager.registerDefaultNetworkCallback] 订阅默认网络：
     * - **有网** → 立刻建会话（回调是事件驱动的，不在任何轮询里）；
     * - **断网 / 飞行模式 / 切换网络** → 直接把会话拆掉，[HaSession] 的退避重连随之停止，
     *   不会出现「关着网还在每 20 秒重试一次」。
     *
     * [activeNetwork] 用来在「WiFi → 蜂窝」切换时分辨先后：新网络先 [onAvailable]、旧网络后
     * [onLost] 时不能把新连接一起拆掉。
     *
     * 注册失败（权限/框架异常）时退化为「假设在线」，交由 [HaSession] 自己的退避重连接管。
     */
    private fun registerNetworkCallback(context: Context) {
        if (networkCallback != null) return
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: run {
            networkAvailable = true
            return
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val switched = activeNetwork != null && activeNetwork != network
                activeNetwork = network
                networkAvailable = true
                // 网络回来了就别再撤岛（可能在断网清理的倒计时里）。
                cancelAllOfflineCleanups()
                if (switched) {
                    // WiFi ↔ 蜂窝 这类换网：旧 TCP 必然已残废，直接重建，不必等心跳超时。
                    moduleRef?.let { log(it) { "network switched → restart session" } }
                    stopSession()
                } else {
                    moduleRef?.let { log(it) { "network available → start session" } }
                }
                // 只保证「会话存在」，不撤岛：网络抖动不该把岛上已有的内容清掉。
                startSessionIfNeeded(reason = "network")
            }

            override fun onLost(network: Network) {
                if (activeNetwork != network) return
                activeNetwork = null
                networkAvailable = false
                moduleRef?.let { log(it) { "network lost → 暂停连接（停止重试，等系统回调）" } }
                stopSession()
                // 断网不当场撤岛（可能只是切了个 WiFi），但也不能一直挂着过期内容。
                scheduleOfflineCleanup()
            }
        }
        networkCallback = callback
        runCatching { manager.registerDefaultNetworkCallback(callback, mainHandler) }
            .onFailure {
                networkCallback = null
                networkAvailable = true
                moduleRef?.let { module -> logError(module, "network callback unavailable: ${it.message}") }
            }
    }

    /** 网络回调、轮播与各种重建都往主线程投，避免在这些路径上再开线程。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 断网后待执行的撤岛任务：订阅 id → Runnable。 */
    private val offlineCleanupTasks = ConcurrentHashMap<String, Runnable>()

    /**
     * 断网倒计时撤岛。
     *
     * 断网瞬间不撤（可能只是切个 WiFi / 路由重启，岛上的内容还是有效的），
     * 但太久没网就没有意义了：**到点按「订阅自己的显示时长」与 [OFFLINE_CLEANUP_MS] 取小者**撤岛。
     * 用户设置的自动消失更短时跟随它 —— 那种情况下岛本来就已经自己消失了，这里只是把账清干净。
     *
     * 网络恢复（[ConnectivityManager.NetworkCallback.onAvailable]）或配置变更时任务会被取消。
     */
    private fun scheduleOfflineCleanup() {
        val context = appContext ?: return
        activeNotifIds.keys.toList().forEach { id ->
            val subscription = runtimeSubscriptions.firstOrNull { it.id == id } ?: return@forEach
            val delay = minOf(OFFLINE_CLEANUP_MS, islandTimeoutSecs(subscription) * 1_000L)
            cancelOfflineCleanup(id)
            val task = Runnable {
                offlineCleanupTasks.remove(id)
                // 倒计时期间网络回来了就不撤，交给正常链路。
                if (networkAvailable) return@Runnable
                val current = runtimeSubscriptions.firstOrNull { it.id == id } ?: return@Runnable
                moduleRef?.let { log(it) { "offline too long → cancel island id=${current.triggerEntityId}" } }
                cancelIsland(context, current)
            }
            offlineCleanupTasks[id] = task
            mainHandler.postDelayed(task, delay)
        }
    }

    private fun cancelOfflineCleanup(id: String) {
        offlineCleanupTasks.remove(id)?.let(mainHandler::removeCallbacks)
    }

    private fun cancelAllOfflineCleanups() {
        offlineCleanupTasks.values.forEach(mainHandler::removeCallbacks)
        offlineCleanupTasks.clear()
    }

    private val sessionListener = object : HaSession.Listener {
        override fun onEntities(entities: List<HaEntity>) {
            val watched = runtimeSubscriptions.flatMap { it.dataEntityIds }.toSet()
            val relevant = if (watched.isEmpty()) emptyList() else entities.filter { it.entityId in watched }
            entityCache.clear()
            relevant.forEach { entityCache[it.entityId] = it }
            moduleRef?.let { module ->
                log(module) { "connected, ${relevant.size}/${entities.size} subscribed entities" }
                relevant.filter { it.icon.isNotBlank() }.forEach { entity ->
                    log(module) { "ha-icon snapshot entity=${entity.entityId} icon=${entity.icon} attrs=${entity.attributes.keys.sorted()}" }
                }
            }
            // get_states 只是基线、不走 onStateChanged；断线期间错过的变化（image 换图、令牌轮换）
            // 只能靠这次全量态补上 —— 对仍在匹配中的订阅重跑评估，签名不同就会补投一次。
            val context = appContext
            if (context != null && matchedSubscriptions.isNotEmpty()) {
                matchedSubscriptions.keys.toList().forEach { id ->
                    runtimeSubscriptions.firstOrNull { it.id == id }?.let { subscription ->
                        evaluateSubscription(context, subscription)
                    }
                }
            }
        }

        override fun onStateChanged(entity: HaEntity) {
            entityCache[entity.entityId] = entity
            val watched = runtimeSubscriptions.any { it.dataEntityIds.contains(entity.entityId) }
            moduleRef?.let { module ->
                if (watched && entity.icon.isNotBlank()) log(module) {
                    "ha-icon event entity=${entity.entityId} icon=${entity.icon} state=${entity.state}"
                }
            }
            // 息屏省电：息屏期间丢弃所有 WS 事件（连接可能还活着，但不做任何渲染与投递）。
            if (runtimeScreenOffPowerSave && !screenInteractive) return
            appContext?.let { handleStateChanged(it, entity) }
        }

        override fun onStatus(status: HaStatus, message: String?) {
            moduleRef?.let { module ->
                when (status) {
                    HaStatus.AuthFailed -> logError(module, "auth failed: ${message.orEmpty()}")
                    HaStatus.Failed -> logError(module, "connection lost: ${message.orEmpty()}")
                    else -> log(module) { "status=$status ${message.orEmpty()}" }
                }
            }
        }

        override fun onError(message: String) {
            // HA 拒绝命令时不会断开连接，只回一条 error；不记下来就会表现为「连上了但没数据」。
            moduleRef?.let { logError(it, "server error: $message") }
        }

        override fun onServerMessage(summary: String) {
            moduleRef?.let { log(it) { "server: $summary" } }
        }
    }

    private fun handleStateChanged(context: Context, entity: HaEntity) {
        runtimeSubscriptions.forEach { subscription ->
            if (!subscription.enabled) return@forEach
            val isTriggerEvent = subscription.triggerEntityId == entity.entityId
            val isDataEvent = subscription.dataEntityIds.contains(entity.entityId)
            if (!isTriggerEvent && !isDataEvent) return@forEach
            evaluateSubscription(context, subscription)
        }
    }

    /**
     * 按**当前缓存态**评估一条订阅：条件不成立就撤岛，成立则按内容签名决定要不要重投。
     *
     * 签名由当前值算出（只和上一次投递比较），所以除了状态事件，重连后拿全量态重跑一遍也能
     * 精准补投 —— 断线期间错过的变化（image 换图、令牌轮换）不会一直停在旧内容上。
     */
    private fun evaluateSubscription(context: Context, subscription: HaSubscription) {
        val triggerEntity = entityCache[subscription.triggerEntityId] ?: return
        val current = triggerEntity.valueOf(subscription.triggerAttribute)
        if (!subscription.conditionType.matches(current, subscription.value)) {
            matchedSubscriptions.remove(subscription.id)
            cancelIsland(context, subscription)
            return
        }
        matchedSubscriptions[subscription.id] = true
        val values = entityCache.toMap()
        val (title, content) = HaTemplate.focusTexts(subscription, values)
        val islandTexts = HaTemplate.islandTexts(subscription, values, carouselIndices[subscription.id] ?: 0)
        val signature = run {
            val base = HaTemplate.signature(title + islandTexts.first, content + islandTexts.second)
            // 设备面板的 3 行文本与两条进度不在 title/content 里，必须单独参与比较，否则进度变了岛不会刷新。
            if (subscription.templateType == HaTemplateType.DEVICE) {
                base + "\u0000" + deviceSignature(subscription, values)
            } else {
                base
            }
        }
        if (lastSignature[subscription.id] == signature) return
        lastSignature[subscription.id] = signature
        if (subscription.islandEnabled || subscription.focusEnabled) {
            postIsland(context, subscription, islandTexts, title, content)
        }
        if (subscription.islandEnabled && subscription.islandCarouselInterval > 0) scheduleCarousel(context, subscription)
    }

    private fun postIsland(
        context: Context,
        subscription: HaSubscription,
        islandTexts: Pair<String, String>,
        focusTitle: String,
        focusContent: String,
    ) {
        val panelViews = panels.panelRemoteViews(context, subscription)
        val values = entityCache.toMap()
        val request = IslandRequest(
            title = islandTexts.first,
            content = islandTexts.second,
            focusTitle = focusTitle,
            focusContent = focusContent,
            icon = islandIcon(subscription, values),
            focusIcon = resolveEntityIcon(subscription, values, focusIconSources(subscription)),
            notifId = subscription.notifId,
            timeoutSecs = islandTimeoutSecs(subscription),
            firstFloat = subscription.islandFirstFloat && !activeNotifIds.containsKey(subscription.id),
            enableFloat = false,
            showNotification = subscription.focusEnabled,
            preserveStatusBarSmallIcon = false,
            isOngoing = true,
            islandOnly = !subscription.focusEnabled,
            islandEnabled = subscription.islandEnabled,
            showIslandIcon = subscription.showIslandIcon,
            updatable = true,
            focusRemoteViews = panelViews?.light,
            focusNightRemoteViews = panelViews?.night,
            focusIslandExpandRemoteViews = panelViews?.expand,
            focusAodRemoteViews = panelViews?.aod,
            focusFullAodRemoteViews = panelViews?.aod,
            clearBeforePost = false,
            sourcePackage = "io.github.hyperisland",
            sourceChannelId = HomeAssistantContract.SOURCE_CHANNEL_ID,
        )
        val posted = IslandDispatcher.post(context, request)
        if (posted) {
            activeNotifIds[subscription.id] = subscription.notifId
        }
        moduleRef?.let {
            log(it) { "post island id=${subscription.triggerEntityId} content=${islandTexts.second} posted=$posted" }
        }
    }


    /**
     * 这条订阅当前是否处于显示状态。
     *
     * [matchedSubscriptions] 的写入时机很关键：[evaluateSubscription] 是**先**标记匹配、
     * **再**算签名、**最后**才投递，所以投递路径上这个判断永远为真，不会误伤首帧取图。
     * 反过来，条件不再满足（[cancelIsland] 移除标记）或整块配置重载（[cancelAllIslands] 清表）
     * 之后，所有取图请求都会被挡掉。
     */
    private fun isSubscriptionShowing(subscription: HaSubscription): Boolean =
        subscription.enabled && matchedSubscriptions.containsKey(subscription.id)


    /** 设备面板的内容签名：3 行文本 + 进度（按组件数量）+ 图标来源状态。 */
    private fun deviceSignature(s: HaSubscription, values: Map<String, HaEntity>): String {
        val metricCount = s.deviceMetricCount.coerceIn(1, 2)
        val left = percentText(values[s.deviceLeftEntityId]?.let(HaTemplate::percentOf))
        val right = if (metricCount >= 2) {
            percentText(values[s.deviceRightEntityId]?.let(HaTemplate::percentOf))
        } else {
            "-"
        }
        val imageEntityId = s.deviceImageEntityId
        val logo = if (imageEntityId.isBlank()) {
            s.deviceIconPath
        } else {
            val entity = values[imageEntityId]
            val path = entity?.entityPictureUrl.orEmpty()
            val version = entity?.imageVersion.orEmpty()
            // 精确 key（不吃过渡旧图）：换图 → 版本变 → 签名变 → 面板重投并把新图取回来。
            val ready = panelImages.hasImage(path, version)
            // 版本必须进签名：图片变了但地址没变时，只有它能触发重投。
            path + "|" + version + "|" + (if (ready) "ready" else "pending")
        }
        return HaTemplate.deviceLines(s, values).joinToString("|") +
            "|" + left + "|" + right + "|" + metricCount + "|" + logo
    }


    /** 超级岛图标：默认跟随实体（读 `mdi:*`），自定义模式用用户选的图片；图片读不到时回退实体图标。 */
    private fun islandIcon(subscription: HaSubscription, values: Map<String, HaEntity>): Icon? =
        if (subscription.islandIconFollow || subscription.islandIconPath.isBlank()) {
            resolveEntityIcon(subscription, values, islandIconSources(subscription))
        } else {
            loadCustomIcon(subscription.islandIconPath)
                ?: resolveEntityIcon(subscription, values, islandIconSources(subscription))
        }



    /**
     * 岛 / 通知的显示时长。
     *
     * - 默认「常驻」→ [Int.MAX_VALUE]：条件满足就一直显示，条件不再满足由 [cancelIsland] 撤掉；
     * - 用户选了自定义秒数 → 投递后到点自动消失（计时在系统侧，我们不维护定时器）。
     *
     * ⚠️ 状态轮播会周期性重投，等于不断续期：开了轮播 + 自定义时长，实际表现仍是常驻
     * （轮播本身的语义就是「一直显示」）。
     */
    private fun islandTimeoutSecs(subscription: HaSubscription): Int =
        subscription.displaySeconds.takeIf { it > 0 } ?: Int.MAX_VALUE

    private fun cancelIsland(context: Context, subscription: HaSubscription) {
        cancelOfflineCleanup(subscription.id)
        val notifId = activeNotifIds.remove(subscription.id) ?: return
        lastSignature.remove(subscription.id)
        IslandDispatcher.cancel(context, notifId)
        carouselRunnables.remove(subscription.id)?.let(carouselHandler::removeCallbacks)
        carouselIndices.remove(subscription.id)
        moduleRef?.let { log(it) { "cancel island id=${subscription.triggerEntityId}" } }
    }

    private fun cancelAllIslands() {
        val context = appContext ?: return
        activeNotifIds.forEach { (_, notifId) -> IslandDispatcher.cancel(context, notifId) }
        activeNotifIds.clear()
        lastSignature.clear()
        // 岛都撤了，断网倒计时也就没有意义了；不清的话它会在之后把「重建起来的岛」误撤掉。
        cancelAllOfflineCleanups()
        // 清掉匹配标记 = 所有取图请求立刻被 isSubscriptionShowing() 挡掉（见 panelLogo）。
        matchedSubscriptions.clear()
        entityCache.clear()
        // entityImageCache 故意不清：配置每次改动都会走到这里（applyConfig），
        // 清了反而让下一次显示重新下载一遍，更费电；它是 LRU 6 项、每张 ~80KB，留着更划算。
        carouselRunnables.values.forEach(carouselHandler::removeCallbacks)
        carouselRunnables.clear()
        carouselIndices.clear()
    }

    private fun scheduleCarousel(context: Context, subscription: HaSubscription) {
        if (carouselRunnables.containsKey(subscription.id)) return
        val runnable = object : Runnable {
            override fun run() {
                val current = runtimeSubscriptions.firstOrNull { it.id == subscription.id } ?: return
                if (!current.enabled || !current.islandEnabled || !matchedSubscriptions.containsKey(current.id)) {
                    carouselRunnables.remove(current.id)
                    return
                }
                carouselIndices[current.id] = (carouselIndices[current.id] ?: 0) + 1
                val values = entityCache.toMap()
                val island = HaTemplate.islandTexts(current, values, carouselIndices[current.id] ?: 0)
                val focus = HaTemplate.focusTexts(current, values)
                val icon = islandIcon(current, values)
                val focusIcon = resolveEntityIcon(current, values, focusIconSources(current))
                val panelViews = panels.panelRemoteViews(context, current)
                IslandDispatcher.post(context, IslandRequest(title = island.first, content = island.second, focusTitle = focus.first, focusContent = focus.second, icon = icon, focusIcon = focusIcon, notifId = current.notifId, timeoutSecs = islandTimeoutSecs(current), firstFloat = false, enableFloat = false, showNotification = current.focusEnabled, preserveStatusBarSmallIcon = false, islandOnly = !current.focusEnabled, islandEnabled = current.islandEnabled, showIslandIcon = current.showIslandIcon, updatable = true, isOngoing = true, focusRemoteViews = panelViews?.light, focusNightRemoteViews = panelViews?.night, focusIslandExpandRemoteViews = panelViews?.expand, focusAodRemoteViews = panelViews?.aod, focusFullAodRemoteViews = panelViews?.aod, sourcePackage = "io.github.hyperisland", sourceChannelId = HomeAssistantContract.SOURCE_CHANNEL_ID))
                carouselHandler.postDelayed(this, current.islandCarouselInterval.coerceAtLeast(1) * 1000L)
            }
        }
        carouselRunnables[subscription.id] = runnable
        carouselHandler.postDelayed(runnable, subscription.islandCarouselInterval.coerceAtLeast(1) * 1000L)
    }

    /**
     * 按数据源顺序解析实体自带的 MDI 图标（`attributes.icon`，形如 `mdi:flash`）。
     *
     * 按 [targets] 顺序取第一个带 `mdi:*` 图标的实体并渲染该字形；找不到时返回 null，
     * 交给下发方回退到默认图标。具体顺序见 [islandIconSources] / [focusIconSources]。
     */
    private fun resolveEntityIcon(
        subscription: HaSubscription,
        values: Map<String, HaEntity>,
        targets: List<String>,
    ): Icon? {
        val context = appContext ?: return null
        val candidates = targets.distinct().filter(String::isNotBlank).mapNotNull { values[it] }
        for (entity in candidates) {
            if (entity.icon.isBlank()) continue
            val result = HomeAssistantIconResolver.resolveWithDiagnostics(entity.icon, context)
//            moduleRef?.let { module ->
//                log(module) {
//                    "ha-icon resolve subscription=${subscription.id} entity=${entity.entityId} " +
//                        "input=${result.input} normalized=${result.normalized} enum=${result.matchedEnum} " +
//                        "pixels=${result.renderedPixels} reason=${result.reason}"
//                }
//            }
            if (result.icon != null) return result.icon
        }
        moduleRef?.let { module -> log(module) { "ha-icon resolve subscription=${subscription.id} result=no-icon-candidate" } }
        return null
    }

    /** 超级岛图标的数据源顺序：触发实体 → 岛左/岛右模板里引用的实体（`{实体.属性}`）。 */
    private fun islandIconSources(s: HaSubscription): List<String> =
        listOf(s.triggerEntityId) + HaTemplate.referencedEntityIds(s.islandLeftTemplate, s.islandRightTemplate)

    /** 焦点通知图标的数据源顺序：标题/内容模板引用的实体 → 回退触发实体（充电模板为功率 → 电流 → 电压 → 触发实体）。 */
    private fun focusIconSources(s: HaSubscription): List<String> =
        if (s.templateType == io.github.hyperisland.homeassistant.HaTemplateType.CHARGING) {
            listOf(
                s.chargingPowerEntityId,
                s.chargingCurrentEntityId,
                s.chargingVoltageEntityId,
                s.triggerEntityId,
            )
        } else {
            HaTemplate.referencedEntityIds(s.focusTitleTemplate, s.focusContentTemplate) + s.triggerEntityId
        }

    /** 焦点通知数据源实体自带的 `mdi:*` 图标名；都没有图标时返回 null（面板隐藏图标位）。 */
    private fun focusIconName(s: HaSubscription, values: Map<String, HaEntity>): String? =
        focusIconSources(s).distinct().mapNotNull { values[it] }.firstOrNull { it.icon.isNotBlank() }?.icon

}
