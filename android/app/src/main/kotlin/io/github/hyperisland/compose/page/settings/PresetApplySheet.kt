package io.github.hyperisland.compose.page.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionButton
import io.github.hyperisland.compose.component.AppModalIconButton
import io.github.hyperisland.compose.component.AppTextField
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.AppBottomSheet
import io.github.hyperisland.compose.component.ConfigSectionTree
import io.github.hyperisland.compose.component.LocalAppModalIsTopmost
import io.github.hyperisland.compose.data.ConfigPreset
import io.github.hyperisland.compose.data.ConfigSection
import io.github.hyperisland.compose.data.HUB_STATUS_PENDING
import io.github.hyperisland.compose.data.HUB_STATUS_PUBLISHED
import io.github.hyperisland.compose.data.HUB_STATUS_REJECTED
import io.github.hyperisland.compose.data.PresetStore
import io.github.hyperisland.compose.data.isRemoteVersionNewer
import io.github.hyperisland.compose.service.HubClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Delete
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 应用配置 bottom sheet 的层级：详情 → 配置内容 → 全屏编辑。 */
private enum class PresetSheetView { Detail, Content, Editor }

@Composable
internal fun ApplyPresetBottomSheet(
    show: Boolean,
    preset: ConfigPreset,
    browserImport: Boolean,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
    onDeleteConfirmed: () -> Unit,
    onModifyRequest: (ConfigPreset) -> Unit,
    onCopy: (ConfigPreset) -> Unit,
    onApply: (ConfigPreset, Set<String>) -> Unit,
    onSaveContent: suspend (ConfigPreset) -> Unit,
    onUploaded: suspend (ConfigPreset) -> Unit,
    /** 云端那条已经不存在时回调，参数是失效的在线 id：由页面摘掉关联并刷新列表。 */
    onHubDetached: suspend (String) -> Unit,
    onSheetMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val needsDownload = HubClient.isHubId(preset.id) && preset.sections.isEmpty()
    var resolved by remember(preset) { mutableStateOf<ConfigPreset?>(null) }
    var downloading by remember(preset) { mutableStateOf(needsDownload) }
    var downloadFailed by remember(preset) { mutableStateOf(false) }
    var downloadAttempt by remember(preset) { mutableIntStateOf(0) }

    // 本机缓存正文的版本号：只有它落后于列表版本时才提供手动「更新配置」入口，
    // 不再打开即自动替换（见 [hasUpdate] / updateContent）。
    var cachedVersion by remember(preset) { mutableStateOf("") }
    var updating by remember(preset) { mutableStateOf(false) }

    var uploading by remember(preset) { mutableStateOf(false) }
    var savingContent by remember(preset) { mutableStateOf(false) }

    // 云端在线 id：初始取本地记录，上传成功后立刻回填，同一次会话里再点上传即走更新。
    var hubId by remember(preset) { mutableStateOf(preset.hubId) }
    // 内容视图里保存过的版本。保存只写本地，不会回传给上层，所以这里自己记一份，
    // 否则「编辑后立刻上传」会上传编辑前的旧内容。
    var editedPreset by remember(preset) { mutableStateOf<ConfigPreset?>(null) }

    var showDeleteConfirm by remember(preset) { mutableStateOf(false) }
    var showUpdateConfirm by remember(preset) { mutableStateOf(false) }

    var view by remember(preset) { mutableStateOf(PresetSheetView.Detail) }
    var savedMessage by remember(preset) { mutableStateOf(false) }
    val draft = remember(preset) { mutableStateMapOf<String, String>() }
    // 选中 / 删除 / 正在全屏编辑的条目（draftRef）。
    var selectedEntry by remember(preset) { mutableStateOf<String?>(null) }
    var deletedKeys by remember(preset) { mutableStateOf(emptySet<String>()) }
    var editingEntry by remember(preset) { mutableStateOf<String?>(null) }
    var editingText by remember(preset) { mutableStateOf("") }

    LaunchedEffect(preset, downloadAttempt) {
        if (!needsDownload) return@LaunchedEffect
        // 命中本地缓存就不再联网，避免每次点进来都下载。缓存序列化放到 IO 线程。
        // 刻意不把列表版本传进去：缓存版本落后时保留旧正文，由用户点「更新配置」手动更新，
        // 而不是一打开 sheet 就被静默换成新版本。
        val cached = if (browserImport) null else withContext(Dispatchers.IO) {
            PresetStore.cachedHubPreset(context, preset.id)
        }
        if (cached != null) {
            cachedVersion = cached.version
            resolved = cached
            downloading = false
            return@LaunchedEffect
        }
        downloading = true
        downloadFailed = false
        runCatching {
            val deviceId = if (browserImport) withContext(Dispatchers.IO) { PresetStore.deviceId(context) } else null
            HubClient.detail(preset, deviceId)
        }
            .onSuccess { detail ->
                withContext(Dispatchers.IO) { PresetStore.cacheHubPreset(context, detail) }
                resolved = detail
            }
            .onFailure { downloadFailed = true }
        downloading = false
    }

    val effective = editedPreset ?: resolved ?: preset
    val displayPreset = if (browserImport) effective else preset
    val shareId = when {
        preset.local -> hubId.takeIf { it.isNotBlank() && preset.hubStatus == HUB_STATUS_PUBLISHED }
        HubClient.isHubId(preset.id) && (!browserImport || resolved != null) -> HubClient.rawCloudId(preset.id)
        else -> null
    }
    // 空 JSON / 空配置的分节直接隐藏，不参与展示与应用。
    val includedIds = remember(effective) {
        effective.sections.filterValues { it.length() > 0 }.keys.toList()
    }
    var selectedIds by remember(effective) { mutableStateOf(includedIds.toSet()) }
    // 应用配置也复用新建配置的可展开树，通知 / Toast 的应用级叶子挂在对应分组下。
    val sectionTree by produceState(emptyList<ConfigSection>(), includedIds) {
        value = withContext(Dispatchers.IO) {
            PresetStore.presetSectionTree(context, includedIds.toSet())
        }
    }
    val sectionCounts = remember(effective) {
        effective.sections.mapValues { (id, values) -> appSectionCount(id, values) }
    }
    // 云端列表 / 详情返回的是 ISO8601 字符串，HubClient 已转为 epoch 毫秒；这里再转本地可读时间。
    val createdLabel = remember(displayPreset.createdAt) { formatPresetTime(displayPreset.createdAt) }
    // 本机缓存正文落后于云端列表版本：只在详情里给一个手动更新入口，
    // 不再自动把缓存换成新版本（用户可能就是想沿用旧配置）。
    val hasUpdate = !preset.local && cachedVersion.isNotBlank() &&
        isRemoteVersionNewer(preset.version, cachedVersion)

    fun openContent() {
        draft.clear()
        effective.sections.forEach { (sectionId, values) ->
            values.keys().forEach { key ->
                draft[draftKey(sectionId, key)] = displayValue(values.opt(key))
            }
        }
        savedMessage = false
        view = PresetSheetView.Content
    }

    /**
     * 手动把云端预设更新到列表里的最新版本：重新下载正文并覆盖本地缓存。
     *
     * 缓存版本落后时不再自动更新（见 [hasUpdate]），必须由用户点「更新配置(旧→新)」触发，
     * 避免只想看一眼旧配置却被静默换成新版本。
     */
    fun updateContent() {
        if (updating) return
        scope.launch {
            updating = true
            runCatching { HubClient.detail(preset) }
                .onSuccess { detail ->
                    withContext(Dispatchers.IO) { PresetStore.cacheHubPreset(context, detail) }
                    resolved = detail
                    cachedVersion = detail.version
                    editedPreset = null
                    downloadFailed = false
                }
                .onFailure { onSheetMessage(context.getString(R.string.preset_update_failed)) }
            updating = false
        }
    }

    /**
     * 提交上传。[hubId] 为空走新建，否则带 `configId` 走更新（服务端会重新打回待审）。
     *
     * 成功后把服务端签发的 id 回填进本地预设，下次点上传就自动变成更新。
     */
    fun submitUpload() {
        if (uploading) return
        scope.launch {
            uploading = true
            try {
                val deviceId = withContext(Dispatchers.IO) { PresetStore.deviceId(context) }
                val target = hubId.takeIf { it.isNotBlank() }
                val message = runCatching {
                    HubClient.upload(effective, deviceId, target)
                }.onFailure { if (it is CancellationException) throw it }.fold(
                    onSuccess = { response ->
                        response.optString("id").takeIf { it.isNotBlank() }?.let { onlineId ->
                            // 保留当前（可能已编辑过的）内容，只补上在线 id、服务端定下的版本号与待审状态：
                            // 无论新建还是更新，服务端都会重新审核，所以卡片随即显示「审核中」水印，
                            // 上一次的拒绝原因也一并清掉（服务端已作废那次审核结论）。
                            // 下载量原样带过去 —— 更新只是让这条配置回到待审，历史累计并没有清零，
                            // 服务端也照旧认它（见 api/my-configs/[id].js）。
                            val updated = effective.copy(
                                hubId = onlineId,
                                version = response.optString("version").ifBlank { effective.version },
                                hubStatus = HUB_STATUS_PENDING,
                                hubRejectReason = "",
                            )
                            hubId = onlineId
                            editedPreset = updated
                            // 作废该 id 的查询节流，让随后的刷新立刻能拿到最新状态。
                            PresetHubStatusState.forget(onlineId)
                            onUploaded(updated)
                        }
                        context.getString(
                            if (target != null) R.string.preset_update_success else R.string.preset_upload_success,
                        )
                    },
                    onFailure = { error ->
                        // 404：云端这条已经不存在了（多半被管理员删掉）。本地记的在线 id 从此是死链——
                        // 留着它，卡片会一直顶着云朵 / 审核中水印，而且每次点上传都会拿它去更新、必然失败。
                        // 于是就地摘掉这层关联，降级回一条全新的本地配置，下次上传即走新建。
                        if (target != null && error.isGoneOnHub()) {
                            val detached = effective.copy(
                                hubId = "",
                                hubStatus = "",
                                hubRejectReason = "",
                                version = "",
                                downloads = 0L,
                            )
                            hubId = ""
                            editedPreset = detached
                            // 该 id 已作废，顺手丢掉它的查询节流记录。
                            PresetHubStatusState.forget(target)
                            onHubDetached(target)
                            context.getString(R.string.preset_update_removed)
                        } else {
                            uploadErrorMessage(context, error)
                        }
                    },
                )
                onSheetMessage(message)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onSheetMessage(context.getString(R.string.preset_update_failed))
            } finally {
                uploading = false
            }
        }
    }

    AppBottomSheet(
        show = show,
        title = displayPreset.title.ifBlank { stringResource(R.string.preset_page_title) },
        backgroundColor = presetSheetColor(),
        insideMargin = DpSize(12.dp, 0.dp),
        startAction = {
            AppModalIconButton(onClick = onDismiss) {
                Icon(MiuixIcons.Symbol.Close1.imageVector, contentDescription = stringResource(R.string.close))
            }
        },
        endAction = {
            if (view == PresetSheetView.Detail) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (preset.local) {
                        AppModalIconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(
                                imageVector = MiuixIcons.Symbol.Delete.imageVector,
                                contentDescription = stringResource(R.string.preset_delete),
                                tint = MiuixTheme.colorScheme.error,
                            )
                        }
                    }
                    if (shareId != null) {
                        AppModalIconButton(onClick = {
                            val language = context.resources.configuration.locales[0].language
                            val route = if (language == "zh") "cloud-presets.html" else "en/cloud-presets.html"
                            val link = Uri.parse("https://hyperisland.1812z.top/$route").buildUpon()
                                .appendQueryParameter("preset", shareId)
                                .build()
                            val send = Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, link.toString())
                            context.startActivity(Intent.createChooser(send, null))
                        }) {
                            Icon(MiuixIcons.Symbol.Share.imageVector, contentDescription = stringResource(R.string.preset_share))
                        }
                    }
                }
            }
        },
        // 非详情视图下返回 / 点击外部逐级返回，而不是直接关闭整个 bottom sheet。
        onDismissRequest = {
            if (view == PresetSheetView.Detail) onDismiss() else view = PresetSheetView.Detail
        },
        onDismissFinished = onDismissFinished,
    ) {
        // 预测性返回手势会先让 sheet 自身滑出，无法通过 onDismissRequest 拦截；
        // 这里在非详情视图时抢先注册返回处理器，使返回逐级回退。
        ContentBackInterceptor(enabled = show && LocalAppModalIsTopmost.current && view != PresetSheetView.Detail) {
            view = if (view == PresetSheetView.Editor) PresetSheetView.Content else PresetSheetView.Detail
        }
        AnimatedContent(
            targetState = view,
            transitionSpec = {
                if (targetState.ordinal > initialState.ordinal) {
                    (slideInHorizontally { it } + fadeIn(tween(300, easing = FastOutSlowInEasing))) togetherWith
                        (slideOutHorizontally { -it / 3 } + fadeOut(tween(200, easing = FastOutSlowInEasing)))
                } else {
                    (slideInHorizontally { -it / 3 } + fadeIn(tween(300, easing = FastOutSlowInEasing))) togetherWith
                        (slideOutHorizontally { it } + fadeOut(tween(200, easing = FastOutSlowInEasing)))
                }
            },
            modifier = Modifier.fillMaxWidth(),
            label = "presetSheetContent",
        ) { targetView ->
            when (targetView) {
                PresetSheetView.Editor -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 600.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = sheetBottomPadding(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        AppTextField(
                            value = editingText,
                            onValueChange = { editingText = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            label = editingEntry?.substringAfter('|').orEmpty(),
                            useLabelAsPlaceholder = true,
                            singleLine = false,
                            minLines = 2,
                            colors = presetTextFieldColors(),
                        )
                    }
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AppActionButton(
                                onClick = {
                                    view = PresetSheetView.Content
                                    editingEntry = null
                                },
                                modifier = Modifier.weight(1f),
                                colors = presetButtonColors(),
                            ) {
                                Text(stringResource(R.string.cancel))
                            }
                            AppActionButton(
                                onClick = {
                                    editingEntry?.let { ref -> draft[ref] = editingText }
                                    view = PresetSheetView.Content
                                    editingEntry = null
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColorsPrimary(),
                            ) {
                                Text(stringResource(R.string.save))
                            }
                        }
                    }
                }
                PresetSheetView.Content -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 600.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = sheetBottomPadding(16.dp)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    effective.sections.filterValues { it.length() > 0 }.forEach { (sectionId, values) ->
                        item(key = "title_$sectionId") {
                            // 与 SmallTitle 同样的字号 / 颜色，仅改为居中。
                            Text(
                                text = configSectionTitle(sectionId),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 28.dp, vertical = 8.dp),
                                style = MiuixTheme.textStyles.subtitle,
                                color = MiuixTheme.colorScheme.onBackgroundVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        item(key = "card_$sectionId") {
                            AppCard(modifier = Modifier.fillMaxWidth(), colors = presetCardColors()) {
                                Column {
                                    values.keys().forEach { key ->
                                        val draftRef = draftKey(sectionId, key)
                                        if (draftRef in deletedKeys) return@forEach
                                        key(draftRef) {
                                            ContentEntryRow(
                                                entryKey = key,
                                                value = draft[draftRef] ?: displayValue(values.opt(key)),
                                                editable = effective.local,
                                                onSelect = { selectedEntry = draftRef },
                                                onValueChange = { draft[draftRef] = it },
                                            )
                                            AnimatedVisibility(
                                                visible = effective.local && selectedEntry == draftRef,
                                                enter = fadeIn() + expandVertically(),
                                                exit = fadeOut() + shrinkVertically(),
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                ) {
                                                    // 浅色沿用 TextButton 默认的 secondaryVariant，深色改用 sheet 背景色，
                                                    // 两种主题下都与卡片形成对比。
                                                    AppActionButton(
                                                        onClick = {
                                                            deletedKeys = deletedKeys + draftRef
                                                            selectedEntry = null
                                                        },
                                                        modifier = Modifier.weight(1f),
                                                        colors = ButtonDefaults.buttonColors(
                                                            color = presetSheetColor(),
                                                            contentColor = MiuixTheme.colorScheme.error,
                                                        ),
                                                    ) {
                                                        Text(stringResource(R.string.preset_delete))
                                                    }
                                                    AppActionButton(
                                                        onClick = {
                                                            editingEntry = draftRef
                                                            editingText = prettyJson(
                                                                draft[draftRef] ?: displayValue(values.opt(key)),
                                                            )
                                                            view = PresetSheetView.Editor
                                                        },
                                                        modifier = Modifier.weight(1f),
                                                        colors = ButtonDefaults.buttonColors(
                                                            color = presetSheetColor(),
                                                            contentColor = MiuixTheme.colorScheme.onBackground,
                                                        ),
                                                    ) {
                                                        Text(stringResource(R.string.preset_edit))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            savedMessage.takeIf { it }?.let {
                                Text(
                                    text = stringResource(R.string.saved),
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AppActionButton(
                                    onClick = { view = PresetSheetView.Detail },
                                    modifier = Modifier.weight(1f),
                                    colors = presetButtonColors(),
                                ) {
                                    Text(stringResource(R.string.back))
                                }
                                if (effective.local) {
                                    AppActionButton(
                                        onClick = {
                                            // 保存只落到本地；同时在 sheet 内留一份，
                                            // 保证紧接着点「上传」传的是编辑后的内容。
                                            val updated = buildEdited(effective, draft, deletedKeys)
                                            if (!savingContent) {
                                                savingContent = true
                                                scope.launch {
                                                    try {
                                                        onSaveContent(updated)
                                                        editedPreset = updated
                                                        savedMessage = true
                                                    } catch (e: CancellationException) {
                                                        throw e
                                                    } catch (_: Exception) {
                                                        onSheetMessage(context.getString(R.string.preset_update_failed))
                                                    } finally {
                                                        savingContent = false
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColorsPrimary(),
                                    ) {
                                        Text(stringResource(R.string.save))
                                    }
                                }
                            }
                        }
                    }
                }
                PresetSheetView.Detail -> {
                    // 详情卡片的条目：左列标签、右列内容、可选的强调色（只有状态 / 原因需要着色）。
                    // 顺序固定为「介绍 → 时间 → 版本 → 状态 → 原因」，缺失的条目直接不进列表。
                    val detailRows = ArrayList<Triple<String, String, Color?>>()
                    if (displayPreset.content.isNotBlank()) {
                        detailRows += Triple(
                            stringResource(R.string.preset_field_description),
                            displayPreset.content,
                            null,
                        )
                    }
                    if (createdLabel.isNotBlank()) {
                        detailRows += Triple(stringResource(R.string.preset_field_time), createdLabel, null)
                    }
                    // 版本独立成一行，紧跟在时间下面；从未上传过的本地预设没有服务端版本，
                    // 按「新建即 1」的约定显示 1。
                    detailRows += Triple(
                        stringResource(R.string.preset_field_version),
                        effective.version.ifBlank { "1" },
                        null,
                    )
                    // 状态只表示审核结论，版本已经单独成行，这里不再重复拼括号。
                    if (preset.local) {
                        val statusText = if (preset.hubId.isBlank()) {
                            stringResource(R.string.preset_status_not_uploaded)
                        } else {
                            when (preset.hubStatus) {
                                HUB_STATUS_PENDING -> stringResource(R.string.preset_status_pending)
                                HUB_STATUS_PUBLISHED -> stringResource(R.string.preset_status_published)
                                HUB_STATUS_REJECTED -> stringResource(R.string.preset_status_rejected)
                                else -> stringResource(R.string.unknown)
                            }
                        }
                        val statusTint = when (preset.hubStatus) {
                            HUB_STATUS_PENDING -> presetWarningTint()
                            HUB_STATUS_REJECTED -> MiuixTheme.colorScheme.error
                            else -> null
                        }
                        detailRows += Triple(
                            stringResource(R.string.preset_field_status),
                            statusText,
                            statusTint,
                        )
                        // 拒绝理由：只有「审核失败」且后台确实填了才显示，没填就整行不出现。
                        if (preset.hubStatus == HUB_STATUS_REJECTED && preset.hubRejectReason.isNotBlank()) {
                            detailRows += Triple(
                                stringResource(R.string.preset_field_reject_reason),
                                preset.hubRejectReason,
                                MiuixTheme.colorScheme.error,
                            )
                        }
                    }

                    // 每行整体排版：左侧标签定宽、右侧内容占剩余宽度。
                    // 不能把两侧拆成两列各自 `Arrangement.spacedBy` —— 右侧内容折成多行时两边行高不同，
                    // 下一行的标签会被顶偏（就是「右侧多行时左右错行」）。
                    // 标签宽度取「最宽标签的实测值」，各行内容因此都从同一列起。
                    val detailLabelStyle = MiuixTheme.textStyles.body1
                    val textMeasurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val detailLabelWidth = remember(
                        detailRows.joinToString("|") { it.first },
                        detailLabelStyle,
                        density,
                    ) {
                        val widest = detailRows.maxOfOrNull { row ->
                            textMeasurer.measure("${row.first}:", detailLabelStyle).size.width
                        } ?: 0
                        // 留 2dp 余量：测量是精确值，浮点取整后不留缝可能让标签被迫折行。
                        with(density) { widest.toDp() } + 2.dp
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 600.dp),
                        contentPadding = PaddingValues(top = 4.dp, bottom = sheetBottomPadding(16.dp)),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item {
                            AppCard(modifier = Modifier.fillMaxWidth(), colors = presetCardColors()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    detailRows.forEach { (label, value, tint) ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            Text(
                                                text = "$label:",
                                                modifier = Modifier.width(detailLabelWidth),
                                                style = detailLabelStyle,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                maxLines = 1,
                                            )
                                            Spacer(Modifier.width(16.dp))
                                            Text(
                                                text = value,
                                                modifier = Modifier.weight(1f),
                                                style = detailLabelStyle,
                                                color = tint ?: MiuixTheme.colorScheme.onSurfaceContainer,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        when {
                        downloading -> item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.preset_downloading),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                        }

                        downloadFailed -> item {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.preset_download_failed),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.error,
                                )
                                AppActionButton(
                                    onClick = { downloadAttempt++ },
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) {
                                    Text(stringResource(R.string.retry))
                                }
                            }
                        }

                        else -> {
                            if (sectionTree.isNotEmpty()) {
                                item {
                                    AppCard(modifier = Modifier.fillMaxWidth(), colors = presetCardColors()) {
                                        ConfigSectionTree(
                                            sections = sectionTree,
                                            selectedLeafIds = selectedIds,
                                            onSelectedLeafIdsChange = { selectedIds = it },
                                            counts = sectionCounts,
                                        )
                                    }
                                }
                            }
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    // 缓存正文落后于云端版本：把「自动更新」改成显式手动更新。
                                    // 大按钮压在下面 4 个操作按钮之上，文案形如「更新配置(1→2)」。
                                    if (hasUpdate) {
                                        AppActionButton(
                                            onClick = ::updateContent,
                                            enabled = !updating,
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = ButtonDefaults.buttonColorsPrimary(),
                                        ) {
                                            if (updating) {
                                                Text(stringResource(R.string.preset_downloading))
                                            } else {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                ) {
                                                    Text(stringResource(R.string.preset_update_config))
                                                    Text("($cachedVersion")
                                                    Icon(
                                                        imageVector = MiuixIcons.Symbol.Next.imageVector,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(width = 12.dp, height = 12.dp),
                                                    )
                                                    Text("${preset.version})")
                                                }
                                            }
                                        }
                                    }
                                    // 「修改配置」：打开新建配置那套勾选界面，用当前配置的实时值
                                    // 整体覆盖这条预设包含的分节。只对本地预设开放。
                                    if (preset.local) {
                                        AppActionButton(
                                            onClick = { onModifyRequest(effective) },
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = presetButtonColors(),
                                        ) {
                                            Text(stringResource(R.string.preset_modify_config))
                                        }
                                    }
                                    // 配置有效时才提供查看 / 编辑与复制（复制便于剪贴板导出）。
                                    if (includedIds.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            AppActionButton(
                                                onClick = ::openContent,
                                                modifier = Modifier.weight(1f),
                                                colors = presetButtonColors(),
                                            ) {
                                                Text(
                                                    stringResource(
                                                        if (preset.local) R.string.preset_edit else R.string.preset_view,
                                                    ),
                                                )
                                            }
                                            AppActionButton(
                                                onClick = { onCopy(effective) },
                                                modifier = Modifier.weight(1f),
                                                colors = presetButtonColors(),
                                            ) {
                                                Text(stringResource(R.string.preset_copy))
                                            }
                                        }
                                    }
                                    if (preset.local) {
                                        // 删除改为右上角图标；上传下移到原删除位置。
                                        // 已上传过的先弹窗确认，再走更新（服务端会重新打回待审）。
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            AppActionButton(
                                                onClick = {
                                                    if (hubId.isBlank()) submitUpload() else showUpdateConfirm = true
                                                },
                                                enabled = !uploading && !savingContent,
                                                modifier = Modifier.weight(1f),
                                                colors = presetButtonColors(),
                                            ) {
                                                Text(
                                                    if (uploading) {
                                                        stringResource(R.string.preset_uploading)
                                                    } else {
                                                        stringResource(R.string.preset_upload)
                                                    },
                                                )
                                            }
                                            AppActionButton(
                                                onClick = { onApply(effective, selectedIds) },
                                                enabled = selectedIds.isNotEmpty(),
                                                modifier = Modifier.weight(1f),
                                                colors = ButtonDefaults.buttonColorsPrimary(),
                                            ) {
                                                Text(stringResource(R.string.apply))
                                            }
                                        }
                                    } else {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            AppActionButton(
                                                onClick = onDismiss,
                                                modifier = Modifier.weight(1f),
                                                colors = presetButtonColors(),
                                            ) {
                                                Text(stringResource(R.string.cancel))
                                            }
                                            AppActionButton(
                                                onClick = { onApply(effective, selectedIds) },
                                                enabled = selectedIds.isNotEmpty(),
                                                modifier = Modifier.weight(1f),
                                                colors = ButtonDefaults.buttonColorsPrimary(),
                                            ) {
                                                Text(stringResource(R.string.apply))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }

    // 确认弹窗由根部弹窗宿主叠在预设面板上方。
    PresetConfirmDialog(
        show = showDeleteConfirm,
        title = stringResource(R.string.preset_confirm_delete_title),
        message = stringResource(R.string.preset_confirm_delete_message),
        onConfirm = {
            showDeleteConfirm = false
            onDeleteConfirmed()
        },
        onDismiss = { showDeleteConfirm = false },
    )

    PresetConfirmDialog(
        show = showUpdateConfirm,
        title = stringResource(R.string.preset_confirm_update_title),
        message = stringResource(R.string.preset_confirm_update_message),
        onConfirm = {
            showUpdateConfirm = false
            submitUpload()
        },
        onDismiss = { showUpdateConfirm = false },
    )
}
