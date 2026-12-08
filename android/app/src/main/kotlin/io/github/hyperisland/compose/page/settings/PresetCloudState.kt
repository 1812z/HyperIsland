package io.github.hyperisland.compose.page.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.hyperisland.R
import io.github.hyperisland.compose.data.ConfigPreset
import io.github.hyperisland.compose.data.HUB_STATUS_PUBLISHED
import io.github.hyperisland.compose.data.PresetStore
import io.github.hyperisland.compose.service.HubClient
import io.github.hyperisland.compose.service.HubException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 云端列表的进程级状态：跨越页面返回 / 再次进入保持，避免每次进入都重新拉取。
 * 首次成功后复用列表，手动下拉才强制重新拉取。
 */
internal class PresetCloudState(private val loadPresets: suspend () -> List<ConfigPreset>) {
    var presets by mutableStateOf<List<ConfigPreset>>(emptyList())
        private set
    var loaded by mutableStateOf(false)
        private set
    var refreshing by mutableStateOf(false)
        private set
    var initialLoadFailed by mutableStateOf(false)
        private set

    suspend fun ensureLoaded() {
        if (!loaded) refresh()
    }

    suspend fun refresh(): Boolean {
        if (refreshing) return true
        refreshing = true
        return try {
            presets = loadPresets()
            loaded = true
            initialLoadFailed = false
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            initialLoadFailed = !loaded
            false
        } finally {
            refreshing = false
        }
    }
}

internal val presetCloudState = PresetCloudState(HubClient::listAll)

/**
 * 一条本地预设的云端状态快照（自查接口 / 公开列表快照二选一得来）。
 *
 * 四个字段要一起比对才能判断「有没有需要写盘的变化」，所以打包成一个类型，
 * 而不是继续往 `Triple` 上叠 —— 四个元素的元组在调用点全靠 `.first/.second`
 * 定位，加一个字段就得全文改一遍。
 */
private data class HubStatusSnapshot(
    val status: String,
    val downloads: Long,
    val rejectReason: String,
    val version: String,
)

/**
 * 本地预设的云端状态查询节流。
 *
 * 条目状态（审核中 / 已发布 / 被拒）与下载量都靠自查接口拿，为不让每次进入页面都为它们
 * 重复请求，同一 id 在 [MIN_INTERVAL_MS] 内只查一次；用户主动下拉刷新时忽略节流。
 * 只活在进程内存里——重启 App 后重新查一遍是期望行为（那时状态很可能真的变了）。
 */
internal object PresetHubStatusState {
    private const val MIN_INTERVAL_MS = 10 * 60_000L
    private val checkedAt = mutableMapOf<String, Long>()

    fun shouldCheck(hubId: String, now: Long): Boolean {
        val last = checkedAt[hubId] ?: return true
        return now - last >= MIN_INTERVAL_MS
    }

    fun markChecked(hubId: String, now: Long) {
        checkedAt[hubId] = now
    }

    /** 刚上传过的条目作废节流，让随后的刷新能立刻反映最新状态。 */
    fun forget(hubId: String) {
        checkedAt.remove(hubId)
    }
}

/**
 * 更新 / 自查时服务端答「这条配置不存在」（`404 not_found`）——通常是被管理员在云端删掉了。
 *
 * 只认服务端下发的 `error` 码而不看 HTTP 状态：平台自己也会对未知路径回 404，但正文不是
 * 我们这套 JSON 信封（`error` 为空），那种情况绝不能当成「配置被移除」去摘本地关联。
 * 与 403 `not_owner`（配置还在，只是归属别的设备）区分开：只有前者能降级成新的本地配置。
 */
internal fun Throwable.isGoneOnHub(): Boolean =
    this is HubException && error == "not_found"

internal fun uploadErrorMessage(context: Context, error: Throwable): String = when {
    error is HubException && error.code == 429 -> {
        val detail = error.detail as? JSONObject
        context.getString(
            R.string.preset_upload_quota,
            detail?.optInt("used") ?: 0,
            detail?.optInt("limit") ?: 0,
        )
    }
    error is HubException && error.code == 422 && error.detail is String -> error.detail
    // 409：同一来源已经有内容完全相同的配置，服务端会给出可直接展示的中文说明。
    error is HubException && error.code == 409 -> {
        val message = (error.detail as? JSONObject)?.optString("message").orEmpty()
        message.ifBlank { context.getString(R.string.preset_upload_duplicate) }
    }
    // 403：配置还在，但不属于这台设备（本地记的归属已经对不上了）。
    error is HubException && error.error == "not_owner" ->
        context.getString(R.string.preset_update_not_owner)
    // 404：云端这条已经不存在了。提交路径上已就地摘掉关联，这里是兜底文案。
    error is HubException && error.isGoneOnHub() ->
        context.getString(R.string.preset_update_removed)
    else -> context.getString(R.string.preset_upload_failed)
}

/**
 * 回填本地预设的云端状态（审核中 / 已发布 / 被拒）与下载量。
 *
 * 有 `hubId` 的条目逐条走 [HubClient.myConfig] 自查——它同时给出状态与**实时**下载量，
 * 而且不累加计数；查询按 [PresetHubStatusState] 节流，同一 id 十分钟内最多一次，
 * 下拉刷新（[force]）忽略节流。
 *
 * 没查（未到节流时间）或查失败时才退回公开列表的快照值，但那条只在已发布时成立；
 * 列表里本来就没有的条目（审核中 / 被拒）保持原状，等下一次能查的时候再更新。
 */
internal suspend fun refreshHubStatuses(context: Context, force: Boolean): Boolean {
    val targets = withContext(Dispatchers.IO) { PresetStore.loadLocal(context) }
        .filter { it.hubId.isNotBlank() }
    if (targets.isEmpty()) return false
    val now = System.currentTimeMillis()
    // 设备 id 首次使用时要生成并落盘，放 IO 线程；一条循环里只取一次。
    val deviceId = withContext(Dispatchers.IO) { PresetStore.deviceId(context) }
    // 刻意读对象属性而非组合期的快照：下拉刷新刚更新过列表，必须用最新那份。
    val listedById = presetCloudState.presets.associateBy { it.id }
    var changed = false
    for (preset in targets) {
        val listed = listedById[HubClient.cloudKey(preset.hubId)]
        // 优先用自查接口：列表里的下载量是快照（靠 sync / 定时归并刷新，可能落后一天），
        // 而本地卡片要显示的是「我上传的那条现在被下了多少」。按节流查询，查不到再退回快照。
        val queried = if (force || PresetHubStatusState.shouldCheck(preset.hubId, now)) {
            runCatching { HubClient.myConfig(preset.hubId, deviceId) }.fold(
                onSuccess = { body ->
                    body.takeIf { it.optString("status").isNotBlank() }
                        ?.also { PresetHubStatusState.markChecked(preset.hubId, now) }
                },
                onFailure = { error ->
                    // 404：云端这条已经不存在了（被管理员删掉）。就地摘掉在线 id 降级成新的本地
                    // 配置——留着它，卡片会一直顶着「审核中」水印，而且再也更新不出去。
                    if (error.isGoneOnHub()) {
                        withContext(Dispatchers.IO) { PresetStore.detachLocalHub(context, preset.hubId) }
                        PresetHubStatusState.forget(preset.hubId)
                        changed = true
                    }
                    null
                },
            )
        } else {
            null
        }
        val resolved = when {
            queried != null -> HubStatusSnapshot(
                queried.optString("status"),
                queried.optLong("downloads", 0L),
                // 未过审时服务端下发的是 JSON null，而 org.json 的 optString 会把 JSON null
                // 变成字符串 "null" —— 那不是理由，必须当空串处理，否则会显示「原因: null」。
                if (queried.isNull("rejectReason")) "" else queried.optString("rejectReason"),
                queried.optString("version"),
            )
            // 退回列表快照时拿不到拒绝原因，沿用本地已有的那份，不凭空清空。
            listed != null -> HubStatusSnapshot(
                HUB_STATUS_PUBLISHED,
                listed.downloads,
                preset.hubRejectReason,
                listed.version,
            )
            else -> null
        } ?: continue
        if (
            preset.hubStatus == resolved.status &&
            preset.downloads == resolved.downloads &&
            preset.hubRejectReason == resolved.rejectReason &&
            preset.version == resolved.version
        ) {
            continue
        }
        withContext(Dispatchers.IO) {
            PresetStore.updateLocalHub(
                context,
                preset.hubId,
                resolved.status,
                resolved.downloads,
                resolved.rejectReason,
                resolved.version,
            )
        }
        changed = true
    }
    return changed
}
