package io.github.hyperisland.compose.data

import io.github.hyperisland.data.ConfigStorageSchema
import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import io.github.hyperisland.R
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一条配置预设。
 *
 * @param id 唯一标识。
 * @param title 标题，长度上限 [PRESET_TITLE_MAX]。
 * @param content 内容描述，长度上限 [PRESET_CONTENT_MAX]。
 * @param author 作者，长度上限 [PRESET_AUTHOR_MAX]。
 * @param downloads 下载量。
 * @param local 是否为本地预设。本地预设可删除、可上传云端；云端预设只能应用。
 * @param createdAt 创建时间，UTC epoch 毫秒（`System.currentTimeMillis()`），不写入本地格式化时间，
 *   保证跨时区 / 跨国家排序一致。
 * @param version 版本号（云端列表 / 详情返回）。本地预设为空，用于判断缓存是否需要重新下载。
 * @param hubId 云端（HyperIsland-Hub）签发的配置 id，空串表示从未上传过。
 *   本地预设上传成功后回填，之后再次上传即走「更新」而非新建。
 * @param hubStatus 该配置在云端的状态，取 [HUB_STATUS_PENDING] / [HUB_STATUS_PUBLISHED] /
 *   [HUB_STATUS_REJECTED]；空串表示没查过（或从未上传）。由上传结果与自查接口回填，
 *   决定卡片背景水印图标与详情里的状态栏。注意 pending / rejected 在公开列表里看不到，
 *   只能靠自查接口得知。
 * @param hubRejectReason 审核失败的原因（仅 [HUB_STATUS_REJECTED] 有值），直接展示给用户；
 *   其余状态为空串。重新提交后由上传结果清空。
 * @param sections 分节快照：叶子分类 id -> 该分类覆盖的键值 JSON。
 */
internal data class ConfigPreset(
    val id: String,
    val title: String,
    val content: String,
    val author: String,
    val downloads: Long,
    val local: Boolean,
    val createdAt: Long = 0L,
    val version: String = "",
    val hubId: String = "",
    val hubStatus: String = "",
    val hubRejectReason: String = "",
    val sections: Map<String, JSONObject>,
) {
    fun toJson(): JSONObject {
        val sectionsJson = JSONObject()
        sections.forEach { (id, value) -> sectionsJson.put(id, value) }
        return JSONObject()
            .put("id", id)
            .put("title", title)
            .put("content", content)
            .put("author", author)
            .put("downloads", downloads)
            .put("local", local)
            .put("createdAt", createdAt)
            .put("version", version)
            .put("hubId", hubId)
            .put("hubStatus", hubStatus)
            .put("hubRejectReason", hubRejectReason)
            .put("sections", sectionsJson)
    }

    companion object {
        fun fromJson(json: JSONObject): ConfigPreset {
            val sectionsJson = json.optJSONObject("sections") ?: JSONObject()
            val sections = LinkedHashMap<String, JSONObject>()
            sectionsJson.keys().forEach { id ->
                sectionsJson.optJSONObject(id)?.let { sections[id] = it }
            }
            return ConfigPreset(
                id = json.optString("id"),
                title = json.optString("title"),
                content = json.optString("content"),
                author = json.optString("author"),
                downloads = json.optLong("downloads", 0L),
                local = json.optBoolean("local", true),
                createdAt = json.optLong("createdAt", 0L),
                version = json.optString("version"),
                hubId = json.optString("hubId"),
                hubStatus = json.optString("hubStatus"),
                hubRejectReason = json.optString("hubRejectReason"),
                sections = sections,
            )
        }
    }
}

/** 预设排序方式。 */
internal enum class PresetSortOrder(@StringRes val labelRes: Int) {
    Name(R.string.preset_sort_name),
    Downloads(R.string.preset_sort_downloads),
    Date(R.string.preset_sort_date),
}

internal fun sortPresets(presets: List<ConfigPreset>, order: PresetSortOrder): List<ConfigPreset> =
    when (order) {
        PresetSortOrder.Name -> presets.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title })
        PresetSortOrder.Downloads -> presets.sortedByDescending { it.downloads }
        PresetSortOrder.Date -> presets.sortedByDescending { it.createdAt }
    }

/**
 * 判断远端版本是否比本地缓存版本更新。
 *
 * 版本号现在由服务端维护成一个正整数（新建 `1`，更新内容时 +1，上限 1000），
 * 但这里仍按 `.` 分段做数值比较 —— 早期记录用的是 `1.0.0` 这类语义化写法，
 * 分段比较让新旧两种形态天然可比（`2` > `1.0.0`，`1` == `1`），
 * 不必为老数据留一条永远不会再触发的兼容分支。
 * 非数字段取前导数字（如 `1.0.0-beta` 取 0），缺失段按 0；
 * 远端为空视为不更新，本地为空视为需要更新。
 */
internal fun isRemoteVersionNewer(remote: String, local: String): Boolean {
    if (remote.isBlank()) return false
    if (local.isBlank()) return true
    val remoteParts = remote.split('.')
    val localParts = local.split('.')
    for (index in 0 until maxOf(remoteParts.size, localParts.size)) {
        val remoteValue = remoteParts.getOrNull(index)?.leadingNumber() ?: 0
        val localValue = localParts.getOrNull(index)?.leadingNumber() ?: 0
        if (remoteValue != localValue) return remoteValue > localValue
    }
    return false
}

private fun String.leadingNumber(): Int = takeWhile { it.isDigit() }.toIntOrNull() ?: 0

internal const val PRESET_TITLE_MAX = 10
internal const val PRESET_CONTENT_MAX = 100
internal const val PRESET_AUTHOR_MAX = 20

/** 云端审核状态。与 HyperIsland-Hub 的 `status` 字段取值一致，空串表示尚未查询过。 */
internal const val HUB_STATUS_PENDING = "pending"
internal const val HUB_STATUS_PUBLISHED = "published"
internal const val HUB_STATUS_REJECTED = "rejected"

/**
 * 本地预设存储与快照 / 还原。
 *
 * 预设数据单独存放在 `HyperIslandPresets`，不写入 `FlutterSharedPreferences`，
 * 避免被同步到 Hook 进程，也避免混入配置备份。快照 / 还原直接读写
 * `FlutterSharedPreferences`，与 [ConfigBackupService] 保持一致的类型处理。
 */
internal object PresetStore {
    private const val PRESETS_PREFS = "HyperIslandPresets"
    private const val KEY_LOCAL = "local_presets"
    private const val KEY_HUB_CACHE = "hub_cache"
    private const val KEY_DEVICE_ID = "device_id"
    private const val HUB_CACHE_MAX = 100
    private const val FLUTTER_PREFS = "FlutterSharedPreferences"
    private const val FLUTTER_PREFIX = "flutter."
    private val appLabels = LinkedHashMap<String, String>(512, 0.75f, true)

    /**
     * 本机设备标识：首次调用生成一个 UUID 并长期保存。
     *
     * 只用于让云端区分「谁上传的配置」，从而允许上传者更新自己的配置与自查审核进度。
     * 它随上传请求的 `X-Device-Id` 头发送（不放进配置正文，也不会出现在任何响应里）。
     */
    @Synchronized
    fun deviceId(context: Context): String {
        val prefs = presetsPrefs(context)
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    /**
     * 已缓存正文的云端预设版本：`hub:<id>` -> 缓存时的版本号。
     *
     * 供卡片角标判断「云端有新版本」用。这里刻意走只读路径，不触发 LRU 写回，
     * 避免列表每组合一次就写一遍 SharedPreferences。
     */
    fun hubCachedVersions(context: Context): Map<String, String> =
        loadHubCache(context).associate { it.preset.id to it.preset.version }

    fun loadLocal(context: Context): List<ConfigPreset> {
        val raw = presetsPrefs(context).getString(KEY_LOCAL, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index ->
                ConfigPreset.fromJson(array.optJSONObject(index) ?: JSONObject())
            }.filter { it.id.isNotEmpty() }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun saveLocal(context: Context, preset: ConfigPreset) {
        val updated = loadLocal(context).toMutableList()
        updated.removeAll { it.id == preset.id }
        updated.add(0, preset.copy(local = true))
        persist(context, updated)
    }

    @Synchronized
    fun updateLocalContent(context: Context, edited: ConfigPreset) {
        val current = loadLocal(context)
        val updated = current.map { preset ->
            if (preset.id == edited.id) preset.copy(sections = edited.sections) else preset
        }
        if (updated != current) persist(context, updated)
    }

    @Synchronized
    fun updateLocalAfterUpload(context: Context, uploaded: ConfigPreset) {
        val current = loadLocal(context)
        val updated = current.map { preset ->
            if (preset.id == uploaded.id) {
                preset.copy(
                    hubId = uploaded.hubId,
                    hubStatus = uploaded.hubStatus,
                    hubRejectReason = uploaded.hubRejectReason,
                    version = uploaded.version,
                )
            } else preset
        }
        if (updated != current) persist(context, updated)
    }

    @Synchronized
    fun deleteLocal(context: Context, id: String) {
        persist(context, loadLocal(context).filterNot { it.id == id })
    }

    /**
     * 按云端 id 回填本地预设的审核状态、下载量与拒绝原因，**保持它在列表中的位置不变**。
     *
     * 不能用 [saveLocal] 代替：那是新建语义，会把条目挪到列表最前，
     * 刷新一次状态列表顺序就变一次。没有实际变化时不写盘。
     */
    @Synchronized
    fun updateLocalHub(
        context: Context,
        hubId: String,
        status: String,
        downloads: Long,
        rejectReason: String = "",
        // 空串表示「这次没拿到版本号」（接口没返回 / 退回列表快照时该条目缺失），保持原值不动
        version: String = "",
    ) {
        if (hubId.isBlank()) return
        val list = loadLocal(context)
        val updated = list.map { preset ->
            if (preset.hubId == hubId) {
                preset.copy(
                    hubStatus = status,
                    downloads = downloads,
                    hubRejectReason = rejectReason,
                    version = version.ifBlank { preset.version },
                )
            } else {
                preset
            }
        }
        if (updated != list) persist(context, updated)
    }

    /**
     * 摘掉本地预设与云端的关联（云端那条已经不存在了），**保持它在列表中的位置不变**。
     *
     * 在线 id 一旦清空，这条就等同于一条全新的本地配置：卡片不再显示任何云端状态水印，
     * 下次点上传走的是新建而不是更新。版本号也一并清掉——它记的是「上传到云端的那一版」，
     * 云端已经没有这条了，留着只会让详情里出现一个没有归属的版本号。
     */
    @Synchronized
    fun detachLocalHub(context: Context, hubId: String) {
        if (hubId.isBlank()) return
        val list = loadLocal(context)
        val updated = list.map { preset ->
            if (preset.hubId == hubId) {
                preset.copy(hubId = "", hubStatus = "", hubRejectReason = "", version = "", downloads = 0L)
            } else {
                preset
            }
        }
        if (updated != list) persist(context, updated)
    }

    /** 按选中的叶子分类抓取当前配置值。 */
    fun snapshot(context: Context, leafIds: Set<String>): Map<String, JSONObject> {
        val prefs = flutterPrefs(context)
        val entries = logicalEntries(prefs)
        val roots = appConfigRoots(prefs)
        val result = LinkedHashMap<String, JSONObject>()
        leafIds.forEach { id ->
            // 应用级叶子：只抓取该应用对应子对象（通知 / Toast），实现两者区分。
            parseAppConfigLeafId(id)?.let { (kind, packageName) ->
                val root = roots[packageName] ?: return@forEach
                val partial = JSONObject()
                kind.subKeys.forEach { sub ->
                    root.optJSONObject(sub)?.let { partial.put(sub, it) }
                }
                if (partial.length() > 0) {
                    result[id] = JSONObject().put(APP_CONFIG_PREFIX + packageName, partial)
                }
                return@forEach
            }
            val section = findConfigSection(id) ?: return@forEach
            val values = JSONObject()
            entries.forEach { (key, value) ->
                if (section.matches(key)) values.put(key, exportValue(value))
            }
            result[id] = values
        }
        return result
    }

    /**
     * 把预设中选中的分节写回配置。
     *
     * 普通配置按叶子分类整体替换：先移除该分类登记的全部键，再写入预设中实际保存的键，
     * 未保存的键回落到各自的读取默认值，避免「预设只保存了一个字段，但其他字段继续沿用旧值」。
     * 应用级配置则只替换当前 APP、当前类型对应的 JSON 子对象，保留同 APP 的其他类型和其他 APP。
     */
    fun apply(context: Context, preset: ConfigPreset, selectedSectionIds: Set<String>) {
        if (selectedSectionIds.isEmpty()) return
        val prefs = flutterPrefs(context)
        val editor = prefs.edit()
        val appRoots = appConfigRoots(prefs).toMutableMap()
        preset.sections.forEach { (id, values) ->
            if (id !in selectedSectionIds) return@forEach
            // 应用级叶子：只替换该应用的对应子对象。
            parseAppConfigLeafId(id)?.let { (kind, packageName) ->
                val prefKey = APP_CONFIG_PREFIX + packageName
                val partial = values.optJSONObject(prefKey) ?: return@forEach
                val existing = appRoots.getOrPut(packageName) { JSONObject() }
                // 先清理当前类型的全部子对象，再写回预设内容。
                // 例如通知类型会同时清理 notification / channels，但不会影响 toast。
                kind.subKeys.forEach { sub -> existing.remove(sub) }
                kind.subKeys.forEach { sub -> partial.optJSONObject(sub)?.let { existing.put(sub, it) } }
                if (existing.length() == 0) editor.remove(storageKey(prefKey))
                else editor.putString(storageKey(prefKey), existing.toString())
                return@forEach
            }

            // 普通叶子：按分类范围整体替换。缺失的预设键保持删除状态，读取时使用默认值。
            findConfigSection(id)?.let { section ->
                (section.allExactKeys + logicalEntries(prefs).keys.filter(section::matches)).distinct()
                    .forEach { key -> editor.remove(storageKey(key)) }
            }
            values.keys().forEach { key ->
                when (val value = values.opt(key)) {
                    is Boolean -> editor.putBoolean(storageKey(key), value)
                    is Number -> if (ConfigStorageSchema.isDouble(key, value)) {
                        editor.putString(storageKey(key), ConfigStorageSchema.encodeDouble(value))
                    } else {
                        editor.putLong(storageKey(key), value.toLong())
                    }
                    is String -> editor.putString(storageKey(key), value)
                }
            }
        }
        editor.apply()
    }

    /** 清空选中的分类；应用级叶子只移除对应类型，保留其他 APP 和同 APP 的其他类型。 */
    fun reset(context: Context, selectedSectionIds: Set<String>) {
        val prefs = flutterPrefs(context)
        val entries = logicalEntries(prefs)
        val roots = appConfigRoots(prefs)
        val editor = prefs.edit()
        selectedSectionIds.forEach { id ->
            val appLeaf = parseAppConfigLeafId(id)
            if (appLeaf != null) {
                val (kind, packageName) = appLeaf
                val root = roots[packageName] ?: return@forEach
                kind.subKeys.forEach(root::remove)
                val key = storageKey(APP_CONFIG_PREFIX + packageName)
                if (root.length() == 0) editor.remove(key)
                else editor.putString(key, root.toString())
            } else {
                val section = findConfigSection(id) ?: return@forEach
                (section.allExactKeys + entries.keys.filter(section::matches)).distinct()
                    .forEach { editor.remove(storageKey(it)) }
            }
        }
        editor.apply()
    }

    /**
     * 构建带应用级子节点的配置分类树：通知 / Toast 展开为「按应用」的叶子（仅显示应用名）。
     */
    fun appConfigSectionTree(context: Context): List<ConfigSection> {
        val roots = appConfigRoots(flutterPrefs(context))
        val notificationApps = ArrayList<ConfigSection>()
        val toastApps = ArrayList<ConfigSection>()
        roots.forEach { (packageName, root) ->
            val label = appLabel(context, packageName)
            if (root.has("notification") || root.has("channels")) {
                notificationApps += appLeafSection(AppConfigKind.Notification, packageName, label)
            }
            if (root.has("toast")) {
                toastApps += appLeafSection(AppConfigKind.Toast, packageName, label)
            }
        }
        notificationApps.sortBy { it.title?.lowercase() }
        toastApps.sortBy { it.title?.lowercase() }
        return ConfigSectionGroups.map { section ->
            when (section.id) {
                "notification" -> section.copy(children = notificationApps)
                "toast" -> section.copy(children = toastApps)
                else -> section
            }
        }
    }

    /** 读取应用显示名，失败时回退包名。 */
    fun appLabel(context: Context, packageName: String): String {
        synchronized(appLabels) { appLabels[packageName]?.let { return it } }
        val label = runCatching {
            val packageManager = context.packageManager
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
        }.getOrDefault(packageName)
        synchronized(appLabels) {
            appLabels[packageName] = label
            while (appLabels.size > 512) appLabels.remove(appLabels.keys.first())
        }
        return label
    }

    private fun appLeafSection(kind: AppConfigKind, packageName: String, label: String): ConfigSection =
        ConfigSection(
            id = appConfigLeafId(kind, packageName),
            titleRes = kind.titleRes,
            title = label,
        )

    /**
     * 由预设包含的叶子 id 构建「应用配置」的层级树：
     * - 通知 / Toast 分组下挂对应的应用级叶子（标题为应用名）；
     * - 其他分组按注册表递归过滤，只保留被包含的叶子；无匹配叶子的分组整体隐藏。
     */
    fun presetSectionTree(context: Context, leafIds: Set<String>): List<ConfigSection> {
        fun filter(node: ConfigSection): ConfigSection? {
            if (node.children.isEmpty()) return node.takeIf { it.id in leafIds }
            val children = node.children.mapNotNull { filter(it) }
            return node.takeIf { children.isNotEmpty() }?.copy(children = children)
        }
        val appLeaves = leafIds.mapNotNull { id ->
            parseAppConfigLeafId(id)?.let { it.first to it.second }
        }
        return ConfigSectionGroups.mapNotNull { group ->
            when (group.id) {
                "notification" -> appChildren(context, group, appLeaves, AppConfigKind.Notification)
                "toast" -> appChildren(context, group, appLeaves, AppConfigKind.Toast)
                else -> filter(group)
            }
        } + leafIds
            // 跨版本预设可能带当前注册表没有的分节 id，回退为单独节点展示。
            .filter { parseAppConfigLeafId(it) == null && findConfigSection(it) == null }
            .map { ConfigSection(id = it, titleRes = 0, title = it) }
    }

    private fun appChildren(
        context: Context,
        group: ConfigSection,
        appLeaves: List<Pair<AppConfigKind, String>>,
        kind: AppConfigKind,
    ): ConfigSection? {
        val children = appLeaves
            .filter { it.first == kind }
            .map { (_, packageName) -> appLeafSection(kind, packageName, appLabel(context, packageName)) }
            .sortedBy { it.title?.lowercase() }
        return group.takeIf { children.isNotEmpty() }?.copy(children = children)
    }

    private fun appConfigRoots(prefs: SharedPreferences): Map<String, JSONObject> {
        val result = LinkedHashMap<String, JSONObject>()
        logicalEntries(prefs).forEach { (key, value) ->
            if (!key.startsWith(APP_CONFIG_PREFIX) || value !is String) return@forEach
            runCatching { JSONObject(value) }.getOrNull()?.let {
                result[key.removePrefix(APP_CONFIG_PREFIX)] = it
            }
        }
        return result
    }

    /** 统计每个叶子分类当前匹配的配置键数量，用于界面展示「xx 条配置」。 */
    fun sectionKeyCounts(context: Context): Map<String, Int> {
        val keys = logicalEntries(flutterPrefs(context)).keys
        val result = LinkedHashMap<String, Int>()
        ConfigSectionGroups.forEach { top ->
            top.leafIds.forEach { leafId ->
                val section = findConfigSection(leafId) ?: return@forEach
                result[leafId] = keys.count(section::matches)
            }
        }
        return result
    }

    /**
     * 读取已缓存的云端预设正文。命中即刷新访问时间（LRU），避免每次点进去都重新下载。
     *
     * 刻意不按云端版本号淘汰缓存：缓存落后时保留旧正文，由用户在详情里手动点
     * 「更新配置」升级（见 PresetConfigPage 的 `hasUpdate`），而不是点开就被静默替换成新版本。
     */
    @Synchronized
    fun cachedHubPreset(context: Context, id: String): ConfigPreset? {
        val entries = loadHubCache(context).toMutableList()
        val index = entries.indexOfFirst { it.preset.id == id }
        if (index < 0) return null
        val touched = entries[index].copy(cachedAt = System.currentTimeMillis())
        entries[index] = touched
        persistHubCache(context, entries)
        return touched.preset
    }

    /** 缓存云端预设正文，最多保留 [HUB_CACHE_MAX] 份，超出按访问时间淘汰最旧的。 */
    @Synchronized
    fun cacheHubPreset(context: Context, preset: ConfigPreset) {
        val entries = loadHubCache(context).toMutableList()
        entries.removeAll { it.preset.id == preset.id }
        entries.add(0, HubCacheEntry(System.currentTimeMillis(), preset))
        while (entries.size > HUB_CACHE_MAX) entries.removeAt(entries.size - 1)
        persistHubCache(context, entries)
    }

    private fun loadHubCache(context: Context): List<HubCacheEntry> {
        val raw = presetsPrefs(context).getString(KEY_HUB_CACHE, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val entry = array.optJSONObject(index) ?: continue
                    val presetJson = entry.optJSONObject("preset") ?: continue
                    add(HubCacheEntry(entry.optLong("cachedAt", 0L), ConfigPreset.fromJson(presetJson)))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistHubCache(context: Context, entries: List<HubCacheEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("cachedAt", entry.cachedAt)
                    .put("preset", entry.preset.toJson()),
            )
        }
        presetsPrefs(context).edit().putString(KEY_HUB_CACHE, array.toString()).apply()
    }

    private fun persist(context: Context, presets: List<ConfigPreset>) {
        val array = JSONArray()
        presets.forEach { array.put(it.toJson()) }
        presetsPrefs(context).edit().putString(KEY_LOCAL, array.toString()).apply()
    }

    private fun presetsPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PRESETS_PREFS, Context.MODE_PRIVATE)

    private fun flutterPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FLUTTER_PREFS, Context.MODE_PRIVATE)

    private fun logicalEntries(prefs: SharedPreferences): Map<String, Any?> = prefs.all
        .filterKeys { it.startsWith(FLUTTER_PREFIX) }
        .mapKeys { it.key.removePrefix(FLUTTER_PREFIX) }

    private fun exportValue(value: Any?): Any = if (value is String && value.startsWith(ConfigStorageSchema.DOUBLE_PREFIX)) {
        ConfigStorageSchema.decodeDouble(value) ?: value
    } else {
        value ?: JSONObject.NULL
    }

    private fun storageKey(key: String): String =
        if (key.startsWith(FLUTTER_PREFIX)) key else FLUTTER_PREFIX + key

    private data class HubCacheEntry(val cachedAt: Long, val preset: ConfigPreset)
}
