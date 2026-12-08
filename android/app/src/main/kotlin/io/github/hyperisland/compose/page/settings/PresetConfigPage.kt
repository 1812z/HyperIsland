package io.github.hyperisland.compose.page.settings

import kotlinx.coroutines.NonCancellable
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionButton
import io.github.hyperisland.compose.component.PageSearchField
import io.github.hyperisland.compose.component.PageTabRow
import io.github.hyperisland.compose.component.DetailGridPage
import io.github.hyperisland.compose.component.PageTopBarIconButton
import io.github.hyperisland.compose.component.uiGlassBackdrop
import io.github.hyperisland.compose.theme.uiGlassPopupVisuals
import io.github.hyperisland.compose.data.ConfigPreset
import io.github.hyperisland.compose.data.ConfigSectionGroups
import io.github.hyperisland.compose.data.InstalledAppsRepository
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.PresetSortOrder
import io.github.hyperisland.compose.data.PresetStore
import io.github.hyperisland.compose.data.parseAppConfigLeafId
import io.github.hyperisland.compose.data.sortPresets
import io.github.hyperisland.compose.service.HubClient
import java.util.UUID
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.theme.MiuixTheme


/** 屏幕短边达到该值即按宽屏（平板 / 折叠屏展开 / 桌面模式）处理，手机维持现状。 */
private val PresetWideScreenMinWidth = 600.dp

/** 宽屏基准列数：竖屏 3 列、横屏 4 列（单卡约为手机单卡 180dp 的 1.4~1.7 倍）。 */
private const val PresetWidePortraitColumns = 3
private const val PresetWideLandscapeColumns = 4

/** 宽屏下单卡宽度上限，超过就继续增列（超宽窗口 / 桌面模式不会出现超宽卡片）。 */
private val PresetWideCardMaxWidth = 480.dp

/** 手机端网格列规则：内容宽度自适应，从 128dp 起分列（保持原有显示效果）。 */
private val PresetPhoneColumns = GridCells.Adaptive(minSize = 128.dp)

/**
 * 预设网格列数。
 *
 * 手机沿用 [PresetPhoneColumns]；宽屏（短边 ≥ [PresetWideScreenMinWidth]）竖屏 3 列、横屏 4 列，
 * 单卡宽度比手机略大且不再随屏幕变宽而拉伸；窗口实在太宽时按 [PresetWideCardMaxWidth] 增列。
 */
private fun presetGridColumns(widthDp: Int, heightDp: Int): GridCells {
    if (minOf(widthDp, heightDp).dp < PresetWideScreenMinWidth) return PresetPhoneColumns
    val base = if (widthDp < heightDp) PresetWidePortraitColumns else PresetWideLandscapeColumns
    // DetailGridPage 左右各 16dp 内容内边距，这里用屏幕宽度近似可用宽度
    val needed = ceil((widthDp - 32) / PresetWideCardMaxWidth.value).toInt()
    return GridCells.Fixed(maxOf(base, needed))
}

/**
 * 顶部分段标签：社区列表（按下载量 / 按时间）+ 我的本地预设。
 *
 * 取代了原来的「排序方式」二级菜单——排序意图直接摆到顶栏，一次点击即可切换；
 * [order] 是各自的分段内排序规则，「我的」按时间倒序（本地预设通常就是最近改的那条最有用）。
 */
private enum class PresetTab(@StringRes val labelRes: Int, val order: PresetSortOrder) {
    Hot(R.string.preset_tab_hot, PresetSortOrder.Downloads),
    New(R.string.preset_tab_new, PresetSortOrder.Date),
    Mine(R.string.preset_tab_mine, PresetSortOrder.Date),
}

/** 当前标签下要展示的数据源：社区取云端列表，「我的」取本地预设。 */
private fun PresetTab.sourceOf(
    local: List<ConfigPreset>,
    cloud: List<ConfigPreset>,
): List<ConfigPreset> = if (this == PresetTab.Mine) local else cloud


/**
 * 一键配置预设页面。
 *
 * 顶部分段标签「热门 / 最新 / 我的」切换数据源：前两者是云端（HyperIsland-Hub）社区列表，
 * 分别按下载量、时间排序；「我的」是本地预设。顶栏 More 菜单只保留新建配置 / 导入 / 重置配置。
 * 点击卡片打开应用配置 bottom sheet，云端预设会在打开时下载正文。
 *
 * 布局：手机保持原样（128dp 自适应，通常 2 列）；平板等宽屏竖屏 3 列、横屏 4 列，
 * 卡片高度加高一行正文（见 [presetGridColumns] / [PresetConfigCard]）。
 */
@Composable
internal fun PresetConfigPage(
    prefs: FlutterPrefsRepository,
    onBack: () -> Unit,
    presetImportId: String?,
    onPresetImportOpened: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 宽屏（平板 / 折叠屏展开 / 桌面模式）判定：只影响卡片尺寸与网格列数
    val configuration = LocalConfiguration.current
    val screenWidthDp = configuration.screenWidthDp
    val screenHeightDp = configuration.screenHeightDp
    val wideScreen = minOf(screenWidthDp, screenHeightDp).dp >= PresetWideScreenMinWidth
    val presetColumns = remember(screenWidthDp, screenHeightDp) {
        presetGridColumns(screenWidthDp, screenHeightDp)
    }
    val snackbarState = remember { SnackbarHostState() }
    var configRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(prefs) {
        val removeListener = prefs.addChangeListener { configRevision++ }
        onDispose { removeListener() }
    }
    // 页面进入时后台准备分类和名称，sheet / dialog 共用；显示与收起均不触发重新加载。
    val sectionTree by produceState(ConfigSectionGroups, configRevision) {
        value = withContext(Dispatchers.IO) { PresetStore.appConfigSectionTree(context) }
    }
    val sectionCounts by produceState(emptyMap<String, Int>(), configRevision) {
        value = withContext(Dispatchers.IO) { PresetStore.sectionKeyCounts(context) }
    }
    LaunchedEffect(sectionTree) {
        val repository = InstalledAppsRepository(context.applicationContext)
        sectionTree.flatMap { it.leafIds }
            .mapNotNull { parseAppConfigLeafId(it)?.second }.distinct().forEach { packageName ->
                withContext(Dispatchers.IO) { repository.loadIcon(packageName) }
                delay(16)
            }
    }

    var reload by remember { mutableIntStateOf(0) }
    val pagerState = rememberPagerState(
        initialPage = PresetTab.Hot.ordinal,
        pageCount = { PresetTab.entries.size },
    )
    fun selectTab(target: PresetTab) {
        scope.launch { pagerState.animateScrollToPage(target.ordinal) }
    }
    val localPresets by produceState(emptyList<ConfigPreset>(), context, reload) {
        value = withContext(Dispatchers.IO) { PresetStore.loadLocal(context) }
    }
    var savingLocally by remember { mutableStateOf(false) }

    fun <T> runLocalAction(action: () -> T, onComplete: (T) -> Unit) {
        if (savingLocally) return
        savingLocally = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) { action() }
                onComplete(result)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scope.launch { snackbarState.showSnackbar(context.getString(R.string.preset_update_failed)) }
            } finally {
                savingLocally = false
            }
        }
    }
    val cloudPresets = presetCloudState.presets

    val cloudLoadFailed = stringResource(R.string.preset_cloud_load_failed)

    fun refreshCloud() {
        scope.launch {
            if (presetCloudState.refreshing) return@launch
            if (!presetCloudState.refresh() && presetCloudState.loaded) {
                snackbarState.showSnackbar(cloudLoadFailed)
            }
            if (refreshHubStatuses(context, force = true)) reload++
        }
    }

    // 从剪贴板导入复制的预设 JSON（与「复制」输出的格式一致）到本地预设。
    fun importFromClipboard() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clipboard.primaryClip
            ?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
        if (text.isNullOrBlank()) {
            scope.launch { snackbarState.showSnackbar(context.getString(R.string.preset_import_empty)) }
            return
        }
        runLocalAction(
            action = {
                runCatching { ConfigPreset.fromJson(JSONObject(text)) }.getOrNull()
                    ?.takeIf { it.title.isNotBlank() }
                    ?.let { preset ->
                        // 云端归属只属于原上传设备。
                        preset.copy(
                            id = UUID.randomUUID().toString(),
                            local = true,
                            downloads = 0L,
                            hubId = "",
                            hubStatus = "",
                            hubRejectReason = "",
                        ).also { PresetStore.saveLocal(context, it) }
                    }
            },
            onComplete = { local ->
                if (local == null) {
                    scope.launch { snackbarState.showSnackbar(context.getString(R.string.preset_import_failed)) }
                } else {
                    reload++
                    selectTab(PresetTab.Mine)
                    scope.launch {
                        snackbarState.showSnackbar(context.getString(R.string.preset_import_success, local.title))
                    }
                }
            },
        )
    }
    LaunchedEffect(Unit) {
        presetCloudState.ensureLoaded()
        // 列表到位后再回填本地条目的云端状态（审核中 / 被拒的靠自查接口）。
        if (refreshHubStatuses(context, force = false)) reload++
    }

    var searchQuery by remember { mutableStateOf("") }
    val keyword = searchQuery.trim()

    var showNewSheet by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var applyTarget by remember { mutableStateOf<ConfigPreset?>(null) }
    var applySheetShown by remember { mutableStateOf(false) }
    var browserImport by remember { mutableStateOf(false) }
    LaunchedEffect(presetImportId) {
        val id = presetImportId ?: return@LaunchedEffect
        browserImport = true
        applyTarget = ConfigPreset(
            id = HubClient.cloudKey(id),
            title = "",
            content = "",
            author = "",
            downloads = 0,
            local = false,
            sections = emptyMap(),
        )
        applySheetShown = true
        onPresetImportOpened(id)
    }
    // 「修改配置」的目标（新建配置 sheet 的复用入口）。
    var modifyTarget by remember { mutableStateOf<ConfigPreset?>(null) }
    var modifySheetShown by remember { mutableStateOf(false) }
    // 应用成功后待弹出的提示条数；等 bottom sheet 关闭动画结束再展示。
    var appliedCount by remember { mutableStateOf<Int?>(null) }
    // 上传 / 复制成功后待弹出到页面底部的提示；等 sheet 关闭动画结束再展示。
    var sheetMessage by remember { mutableStateOf<String?>(null) }

    // 云端正文缓存会随「点开某条云端预设」而变化，用它驱动角标重算。
    // 缓存是磁盘上的 JSON，放 IO 线程解析：列表每次重组都可能重算，不能压在组合线程上。
    var hubCacheRevision by remember { mutableIntStateOf(0) }
    val hubCachedVersions by produceState(emptyMap<String, String>(), cloudPresets, hubCacheRevision) {
        value = withContext(Dispatchers.IO) { PresetStore.hubCachedVersions(context) }
    }

    val newConfigLabel = stringResource(R.string.preset_new_config)
    val importLabel = stringResource(R.string.import_from_clipboard)
    val resetLabel = stringResource(R.string.preset_reset_config)
    val menuLabel = stringResource(R.string.list_actions)
    val menuAnchor = rememberGlassPopupAnchor()
    var menuExpanded by remember { mutableStateOf(false) }
    // 排序已改为顶部分段标签，菜单只留「新建 / 导入 / 重置」三个动作。
    val menuEntries = remember(newConfigLabel, importLabel, resetLabel) {
        listOf(
            DropdownEntry(
                items = listOf(
                    DropdownItem(text = newConfigLabel, onClick = { showNewSheet = true }),
                    DropdownItem(text = importLabel, onClick = { importFromClipboard() }),
                    DropdownItem(text = resetLabel, onClick = { showResetDialog = true }),
                ),
            ),
        )
    }

    DetailGridPage(
        title = stringResource(R.string.preset_page_title),
        onBack = onBack,
        pagerState = pagerState,
        columns = presetColumns,
        actions = {
            val hapticFeedback = LocalHapticFeedback.current
            PageTopBarIconButton(
                onClick = {
                    menuExpanded = true
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.ContextClick)
                },
                modifier = Modifier.glassPopupAnchor(
                    anchor = menuAnchor,
                    cornerRadius = GlassTopAppBarDefaults.ButtonSize / 2,
                ),
            ) {
                Icon(
                    MiuixIcons.Symbol.More.imageVector,
                    menuLabel,
                    tint = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.glassPopupAnchorContent(menuAnchor),
                )
            }
        },
        topBarContent = {
            // 分段标签在搜索框之上：切换「热门 / 最新 / 我的」一步到位，不再走 More 菜单的二级排序。
            Column(modifier = Modifier.fillMaxWidth()) {
                PageTabRow(
                    tabs = PresetTab.entries.map { stringResource(it.labelRes) },
                    selectedIndex = pagerState.currentPage,
                    onSelect = { selectTab(PresetTab.entries[it]) },
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
                PageSearchField(
                    label = stringResource(R.string.preset_search),
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarState) },
        isRefreshing = presetCloudState.refreshing,
        onRefresh = { refreshCloud() },
        overlay = {
            GlassIconDropdownMenu(
                show = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                anchor = menuAnchor,
                anchorContent = { Icon(MiuixIcons.Symbol.More.imageVector, menuLabel, tint = MiuixTheme.colorScheme.onSurface) },
                entries = menuEntries,
                backdrop = uiGlassBackdrop(),
                visuals = uiGlassPopupVisuals(),
                collapseOnSelection = true,
            )
        },
    ) { page ->
        val tab = PresetTab.entries[page]
        val source = tab.sourceOf(localPresets, cloudPresets)
        val sortedPresets = remember(tab, source) { sortPresets(source, tab.order) }
        val filteredPresets = remember(sortedPresets, keyword) {
            if (keyword.isBlank()) sortedPresets else sortedPresets.filter { it.matchesQuery(keyword) }
        }
        val showLoadError = tab != PresetTab.Mine && presetCloudState.initialLoadFailed && !presetCloudState.refreshing
        val emptyHintVisible = tab == PresetTab.Mine || presetCloudState.loaded
        val emptyLabel = stringResource(R.string.preset_list_empty)
        val pageItems: LazyGridScope.() -> Unit = {
            items(filteredPresets, key = { it.id }) { preset ->
                PresetConfigCard(
                    preset = preset,
                    showDownloads = !preset.local || preset.hubId.isNotBlank(),
                    wide = wideScreen,
                    badge = preset.presetBadgeSpec(hubCachedVersions[preset.id])
                        ?.let { PresetCardBadge(it.icon, presetBadgeColor(it.tone)) },
                    onClick = {
                        browserImport = false
                        applyTarget = preset
                        applySheetShown = true
                    },
                )
            }
            if (showLoadError) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(cloudLoadFailed, color = MiuixTheme.colorScheme.error)
                        AppActionButton(
                            onClick = ::refreshCloud,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            } else if (filteredPresets.isEmpty() && emptyHintVisible) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 64.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = emptyLabel,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
        pageItems
    }

    NewPresetBottomSheet(
        show = showNewSheet,
        sectionTree = sectionTree,
        sectionCounts = sectionCounts,
        onDismiss = { if (!savingLocally) showNewSheet = false },
        onSave = { title, content, author, selectedLeafIds ->
            runLocalAction(
                action = {
                    val preset = ConfigPreset(
                        id = UUID.randomUUID().toString(),
                        title = title,
                        content = content,
                        author = author,
                        downloads = 0L,
                        local = true,
                        createdAt = System.currentTimeMillis(),
                        sections = PresetStore.snapshot(context, selectedLeafIds),
                    )
                    PresetStore.saveLocal(context, preset)
                },
                onComplete = {
                    reload++
                    selectTab(PresetTab.Mine)
                    showNewSheet = false
                },
            )
        },
    )

    ResetConfigDialog(
        show = showResetDialog,
        sections = sectionTree,
        counts = sectionCounts,
        onDismiss = { if (!savingLocally) showResetDialog = false },
        onApply = { selected ->
            runLocalAction(
                action = { PresetStore.reset(context, selected) },
                onComplete = {
                    showResetDialog = false
                    scope.launch { snackbarState.showSnackbar(context.getString(R.string.preset_reset_success)) }
                },
            )
        },
    )

    applyTarget?.let { preset ->
        ApplyPresetBottomSheet(
            show = applySheetShown,
            preset = preset,
            browserImport = browserImport,
            onDismiss = { if (!savingLocally) applySheetShown = false },
            onDismissFinished = {
                applyTarget = null
                // sheet 里可能刚缓存过云端正文（或反之），角标要跟着重算。
                hubCacheRevision++
                appliedCount?.let { count ->
                    appliedCount = null
                    scope.launch {
                        snackbarState.showSnackbar(context.getString(R.string.preset_applied_count, count))
                    }
                }
                sheetMessage?.let { message ->
                    sheetMessage = null
                    scope.launch { snackbarState.showSnackbar(message) }
                }
            },
            onDeleteConfirmed = {
                runLocalAction(
                    action = { PresetStore.deleteLocal(context, preset.id) },
                    onComplete = {
                        reload++
                        applySheetShown = false
                    },
                )
            },
            onModifyRequest = { target ->
                modifyTarget = target
                modifySheetShown = true
                applySheetShown = false
            },
            onCopy = { target ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(target.title, target.toJson().toString(2)),
                )
                // 复制后收起 sheet，并在页面底部提示。
                sheetMessage = context.getString(R.string.preset_copy_success)
                applySheetShown = false
            },
            onApply = { effective, selectedSectionIds ->
                runLocalAction(
                    action = {
                        PresetStore.apply(context, effective, selectedSectionIds)
                        effective.sections.filterKeys { it in selectedSectionIds }.values.sumOf { it.length() }
                    },
                    onComplete = { count ->
                        appliedCount = count
                        applySheetShown = false
                    },
                )
            },
            onSaveContent = { updated ->
                withContext(Dispatchers.IO) { PresetStore.updateLocalContent(context, updated) }
                reload++
            },
            onUploaded = { updated ->
                withContext(NonCancellable + Dispatchers.IO) { PresetStore.updateLocalAfterUpload(context, updated) }
                reload++
            },
            onHubDetached = { deadHubId ->
                withContext(Dispatchers.IO) { PresetStore.detachLocalHub(context, deadHubId) }
                reload++
            },
            onSheetMessage = { message ->
                sheetMessage = message
                applySheetShown = false
            },
        )
    }

    // 「修改配置」：与新建配置同一套勾选界面，保存时用当前配置的实时值整体覆盖这条预设。
    modifyTarget?.let { target ->
        NewPresetBottomSheet(
            show = modifySheetShown,
            sectionTree = sectionTree,
            sectionCounts = sectionCounts,
            initial = target,
            titleRes = R.string.preset_modify_config,
            onDismiss = { if (!savingLocally) modifySheetShown = false },
            onSave = { title, content, author, selectedLeafIds ->
                runLocalAction(
                    action = {
                        PresetStore.saveLocal(
                            context,
                            target.copy(
                                title = title,
                                content = content,
                                author = author,
                                sections = PresetStore.snapshot(context, selectedLeafIds),
                            ),
                        )
                    },
                    onComplete = {
                        reload++
                        modifySheetShown = false
                        scope.launch {
                            snackbarState.showSnackbar(context.getString(R.string.preset_modify_success, title))
                        }
                    },
                )
            },
        )
    }
}


/** 搜索匹配：标题 / 说明 / 作者任一包含关键字即命中（忽略大小写）。 */
private fun ConfigPreset.matchesQuery(keyword: String): Boolean =
    title.contains(keyword, ignoreCase = true) ||
        content.contains(keyword, ignoreCase = true) ||
        author.contains(keyword, ignoreCase = true)
