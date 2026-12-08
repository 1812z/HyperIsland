package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.graphics.drawable.Icon
import android.graphics.Bitmap
import io.github.hyperisland.homeassistant.HaEntity
import io.github.hyperisland.homeassistant.HaSubscription
import io.github.libxposed.api.XposedModule
import java.util.concurrent.ConcurrentHashMap

internal class HomeAssistantPanelImages(
    private val serverUrl: () -> String,
    private val tokenProvider: () -> String,
    private val isSubscriptionShowing: (HaSubscription) -> Boolean,
    private val onImageReady: (String) -> Unit,
    private val moduleProvider: () -> XposedModule?,
    private val reportError: (XposedModule, String) -> Unit,
    private val reportDebug: (XposedModule, () -> String) -> Unit,
) {
    fun hasImage(path: String, version: String): Boolean {
        if (path.isBlank()) return false
        val url = haAbsoluteUrl(path)
        return cachedEntityImage(entityImageKey(url, version), url, allowStale = false) != null
    }

    /**
     * 设备面板左侧图标用的实体图片位图缓存（LRU）。
     *
     * key 是 [entityImageKey]（绝对地址 + 图片版本号）：HA 的 image 实体换图时版本号会变，
     * 换 key 即失效，**图片没换就不会重新下载**，比定时轮询省电得多。
     * 面板图标只有 58dp，采样上限 [ENTITY_IMAGE_MAX_PX] 足够，把每个位图控制在 ~80KB。
     * 所有访问都必须拿 [entityImageCache] 的锁（主线程与下载线程都会碰）。
     */
    private val entityImageCache = object : LinkedHashMap<String, CachedEntityImage>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntityImage>): Boolean =
            size > ENTITY_IMAGE_CACHE_MAX
    }

    /** 在途下载的 key 集合：同一个 key 只允许一次请求。 */
    private val entityImagePending = java.util.Collections.synchronizedSet(HashSet<String>())

    /** key → 上次发起下载的时间；失败时限流重试，成功且未过期时不会再发。 */
    private val entityImageAttempts = ConcurrentHashMap<String, Long>()

    /** 实体图片下载线程（单线程串行，避免同时在拉多张图）。 */
    private val entityImageExecutor = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "HyperIsland-HA-image").apply { isDaemon = true }
    }

    private data class CachedEntityImage(val bitmap: Bitmap, val at: Long, val url: String)

    /**
     * 设备面板左侧图标：实体图片（image / camera 的 `entity_picture`）或本地自定义图片。
     *
     * 实体图片要带 Bearer 令牌拉取，不能在渲染线程同步下载（渲染既可能发生在主线程的轮播里，
     * 也可能发生在 WS 回调线程）。所以这里只读缓存：未命中就丢给后台线程下载并先返回 null，
     * 下载完成后再重投一次（见 [requestEntityImage]）。
     */
    fun panelLogo(subscription: HaSubscription, values: Map<String, HaEntity>): Icon? {
        val entityId = subscription.deviceImageEntityId
        if (entityId.isBlank()) return loadCustomIcon(subscription.deviceIconPath)
        val entity = values[entityId]
        val path = entity?.entityPictureUrl.orEmpty()
        if (path.isBlank()) return null
        val url = haAbsoluteUrl(path)
        val version = entity?.imageVersion.orEmpty()
        val key = entityImageKey(url, version)
        // 换图时新旧位图是两个 key：新图没下完之前先拿同一地址的旧图顶上，避免图标闪一下空白。
        val cached = cachedEntityImage(key, url, allowStale = true)
        // 有版本号（image 实体）：只有版本变化才取图，图片没换一次都不请求；
        // 没版本号（camera 等）：退回 TTL，过期后跟着面板重投顺带刷新。
        val stale = cached == null ||
            (version.isBlank() && System.currentTimeMillis() - cached.at >= ENTITY_IMAGE_TTL_MS)
        // 只有「这条订阅正在显示」时才允许取图：条件已不满足（岛已撤）、订阅被禁用、
        // 或配置刚重载还没重新评估时，一张都不许拉 —— 不然面板都没了图片还在后台下载，纯白耗电。
        if (stale && isSubscriptionShowing(subscription)) requestEntityImage(key, url, entityId)
        return cached?.let { Icon.createWithBitmap(it.bitmap) }
    }

    /**
     * 缓存键：绝对地址 + 图片版本号。
     *
     * 版本号为空（实体不提供换图信号）时退化成纯地址键，由 TTL 兜底。
     */
    private fun entityImageKey(url: String, version: String): String =
        if (version.isBlank()) url else "$url#$version"

    /**
     * 读缓存。[allowStale] 为 true 时，精确 key 未命中会退回**同一地址**的旧版本位图
     * （面板先显示旧图，新图下完再替换）；为 false 时只认精确 key，用于签名里的就绪判定。
     */
    private fun cachedEntityImage(key: String, url: String, allowStale: Boolean): CachedEntityImage? =
        synchronized(entityImageCache) {
            entityImageCache[key] ?: if (allowStale) entityImageCache.values.lastOrNull { it.url == url } else null
        }

    /**
     * 图片接口的绝对地址。
     *
     * ⚠️ `runtimeUrl` 是用户填的 **WebSocket** 地址（`ws://` / `wss://`，也允许 `http(s)://`），
     * 直接拼出来会是 `wss://host:8124/api/image_proxy/…` —— HttpURLConnection 不认识 wss，
     * 连握手都进不去（日志里只会看到一句 download failed）。所以 scheme 必须映射回 http(s)，
     * 并沿用用户地址里的端口与反向代理路径前缀。
     */
    private fun haAbsoluteUrl(path: String): String {
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val base = haBaseUrl()
        val suffix = if (path.startsWith("/")) path else "/$path"
        val origin = haOrigin(base)
        val prefix = if (origin.isEmpty()) "" else base.removePrefix(origin)
        // 服务端给的路径本身已带代理前缀时不要再叠加一次。
        return if (prefix.isNotEmpty() && suffix.startsWith("$prefix/")) origin + suffix else base + suffix
    }

    /** HA 的 HTTP(S) 根地址：用户地址换 scheme 并去掉 `/api/websocket` 尾巴。 */
    private fun haBaseUrl(): String {
        val url = serverUrl().trim().trimEnd('/')
        val schemeEnd = url.indexOf("://")
        val scheme = when {
            schemeEnd <= 0 -> "http://"
            url.startsWith("wss://", true) || url.startsWith("https://", true) -> "https://"
            else -> "http://"
        }
        val body = if (schemeEnd > 0) url.substring(schemeEnd + 3) else url
        return scheme + body.removeSuffix("/api/websocket")
    }

    /** 取 `scheme://host:port`，不含路径。 */
    private fun haOrigin(url: String): String {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return ""
        val body = url.substring(schemeEnd + 3)
        val slash = body.indexOf('/')
        return url.substring(0, schemeEnd + 3) + if (slash < 0) body else body.substring(0, slash)
    }

    /** http ↔ https 互换，用于主地址连接层面失败时的兜底重试。 */
    private fun alternateSchemeUrl(url: String): String? = when {
        url.startsWith("https://") -> "http://" + url.removePrefix("https://")
        url.startsWith("http://") -> "https://" + url.removePrefix("http://")
        else -> null
    }

    /**
     * 后台下载实体图片；成功后清掉相关订阅的内容签名，让下一次评估把图片补上。
     *
     * [key] 是带版本号的缓存键（限流、去重、落缓存都用它），[url] 才是真正要请求的地址。
     */
    private fun requestEntityImage(key: String, url: String, entityId: String) {
        val now = System.currentTimeMillis()
        entityImageAttempts[key]?.let { if (now - it < ENTITY_IMAGE_RETRY_MS) return }
        // key 带版本号，会随每次换图新增；失败记录必须限长，否则这个 map 会一直长。
        if (entityImageAttempts.size > ENTITY_IMAGE_ATTEMPTS_MAX) {
            entityImageAttempts.entries.removeAll { now - it.value >= ENTITY_IMAGE_RETRY_MS }
        }
        synchronized(entityImagePending) { if (!entityImagePending.add(key)) return }
        entityImageAttempts[key] = now
        val token = tokenProvider()
        runCatching {
            entityImageExecutor.execute {
                val outcome = runCatching { downloadEntityImage(url, token) }
                val bitmap = outcome.getOrNull()
                synchronized(entityImagePending) { entityImagePending.remove(key) }
                if (bitmap == null) {
                    val detail = outcome.exceptionOrNull()
                        ?.let { " (${it.javaClass.simpleName} ${it.message.orEmpty()})" }
                        .orEmpty()
                    moduleProvider()?.let { reportError(it, "entity image download failed:$detail $url") }
                    return@execute
                }
                synchronized(entityImageCache) {
                    // 换图后 key 会变，顺手淘汰同一地址的旧版本，别让旧图把 LRU 占满。
                    val iterator = entityImageCache.entries.iterator()
                    while (iterator.hasNext()) {
                        val existing = iterator.next().key
                        if (existing != key && existing.startsWith("$url#")) iterator.remove()
                    }
                    entityImageCache[key] = CachedEntityImage(bitmap, System.currentTimeMillis(), url)
                }
                // 成功了就不用再限流：后续重复请求会被缓存直接挡掉。
                entityImageAttempts.remove(key)
                moduleProvider()?.let { reportDebug(it) { "entity image ready entity=$entityId ${bitmap.width}x${bitmap.height}" } }
                onImageReady(entityId)
            }
        }.onFailure {
            synchronized(entityImagePending) { entityImagePending.remove(key) }
        }
    }

    /**
     * 拉取实体图片。
     *
     * `wss://` → `https://` 只是我们的推断，所以主地址在**连接层面**失败时再换一种协议试一次；
     * HTTP 错误码（401 / 404）说明地址本身是通的，换协议没有意义，直接放弃。
     */
    private fun downloadEntityImage(url: String, token: String): Bitmap? {
        for ((index, candidate) in listOfNotNull(url, alternateSchemeUrl(url)).withIndex()) {
            var networkError = false
            val bytes = try {
                fetchEntityImageBytes(candidate, token)
            } catch (e: Exception) {
                networkError = true
                moduleProvider()?.let {
                    reportError(it, "entity image request error: ${e.javaClass.simpleName} ${e.message.orEmpty()} $candidate")
                }
                null
            }
            if (bytes != null) return decodeSampledImage(bytes)
            if (!networkError) return null
            if (index == 0) moduleProvider()?.let { reportDebug(it) { "entity image retry with alternate scheme" } }
        }
        return null
    }

    /** 单次请求：HTTP 报错返回 null，网络 / TLS 失败直接抛出交给调用方决定是否换协议。 */
    private fun fetchEntityImageBytes(url: String, token: String): ByteArray? {
        val raw = java.net.URL(url).openConnection()
        // 与 WS 客户端保持一致：WS 走裸 SSLSocket，JSSE 默认不做主机名校验。
        // 这里同样只校验证书链、不校验主机名，否则会出现「订阅连得上、图标却握手失败」的割裂。
        (raw as? javax.net.ssl.HttpsURLConnection)?.let { https ->
            https.hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
        }
        val connection = (raw as java.net.HttpURLConnection).apply {
            connectTimeout = ENTITY_IMAGE_TIMEOUT_MS
            readTimeout = ENTITY_IMAGE_TIMEOUT_MS
            setRequestProperty("Accept", "image/*")
            // 官方示例里的 `?time=` 是给浏览器 / 代理用的缓存破除参数。我们故意不写进 URL：
            // URL 同时是本地 LRU 的键和设备面板签名的一部分，带时间戳会让它每帧都变。
            // 改用请求头达到同样效果。
            setRequestProperty("Cache-Control", "no-cache")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        return try {
            val code = connection.responseCode
            if (code !in 200..299) {
                moduleProvider()?.let { reportError(it, "entity image http $code: $url") }
                null
            } else {
                connection.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
            }
        } finally {
            connection.disconnect()
        }
    }

    /** 按 [ENTITY_IMAGE_MAX_PX] 采样解码；面板图标只有 58dp，不需要原图。 */
    private fun decodeSampledImage(bytes: ByteArray): Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sampleSize = 1
        while (bounds.outWidth / sampleSize > ENTITY_IMAGE_MAX_PX || bounds.outHeight / sampleSize > ENTITY_IMAGE_MAX_PX) {
            sampleSize *= 2
        }
        return android.graphics.BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize },
        )
    }

    private companion object {
        private const val ENTITY_IMAGE_CACHE_MAX = 6
        private const val ENTITY_IMAGE_MAX_PX = 144
        private const val ENTITY_IMAGE_TIMEOUT_MS = 4000

        /**
         * 兜底刷新间隔，**只对拿不到版本号的实体生效**（camera 等）。
         *
         * HA 的 image 实体有 `image_last_updated`，换图会随 state_changed 推过来，走的是版本驱动、
         * 零轮询；这类实体完全不吃这个 TTL。只有不会随图片变化而改状态的实体（camera 快照）
         * 才按这个间隔、在面板因其它数据重投时顺带刷新一次。
         */
        private const val ENTITY_IMAGE_TTL_MS = 5 * 60 * 1000L

        /** 同一 key 的最短重试间隔，避免下载失败后每次状态更新都打一次 HA。 */
        private const val ENTITY_IMAGE_RETRY_MS = 60 * 1000L

        /** 失败限流记录的条数上限，超过就顺手清掉已过期的。 */
        private const val ENTITY_IMAGE_ATTEMPTS_MAX = 32
    }
}
