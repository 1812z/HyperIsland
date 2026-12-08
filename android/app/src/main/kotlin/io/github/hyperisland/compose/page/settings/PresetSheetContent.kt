package io.github.hyperisland.compose.page.settings

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.findViewTreeNavigationEventDispatcherOwner
import io.github.hyperisland.compose.component.AppTextField
import io.github.hyperisland.compose.component.AppBottomSheet
import io.github.hyperisland.compose.data.ConfigPreset
import io.github.hyperisland.compose.data.PresetStore
import io.github.hyperisland.compose.data.findConfigSection
import io.github.hyperisland.compose.data.parseAppConfigLeafId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** bottom sheet 内容底部统一留出导航条（小白条）高度。 */
@Composable
internal fun sheetBottomPadding(extra: Dp = 12.dp): Dp {
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    return extra + navBar
}

/**
 * 以下配色全部用 Miuix 语义 token，禁止硬编码，保证深色模式自动切换。
 *
 * 浅色：sheet = 淡灰（与默认按钮同色），卡片 / 输入框 / 普通按钮 = 白。
 * 深色：把两者互换，让 sheet 更暗、卡片更亮，符合深色层级。
 */
@Composable
internal fun presetSheetColor(): Color =
    if (isSystemInDarkTheme()) MiuixTheme.colorScheme.surfaceContainer
    else MiuixTheme.colorScheme.secondaryVariant

@Composable
internal fun presetSurfaceColor(): Color =
    if (isSystemInDarkTheme()) MiuixTheme.colorScheme.secondaryVariant
    else MiuixTheme.colorScheme.surfaceContainer

@Composable
internal fun presetSurfaceContentColor(): Color =
    if (isSystemInDarkTheme()) MiuixTheme.colorScheme.onSecondaryVariant
    else MiuixTheme.colorScheme.onSurfaceContainer

@Composable
internal fun presetCardColors() = CardDefaults.defaultColors(
    color = presetSurfaceColor(),
    contentColor = presetSurfaceContentColor(),
)

/**
 * sheet 内的普通按钮配色：用卡片同款的白 / 黑色（`surfaceContainer`），随深浅色主题自动切换。
 * 不要硬编码颜色，否则深色模式不会跟随。
 */
@Composable
internal fun presetButtonColors() = ButtonDefaults.buttonColors(
    color = presetSurfaceColor(),
    contentColor = presetSurfaceContentColor(),
)

@Composable
internal fun presetTextFieldColors() = TextFieldDefaults.textFieldColors(
    backgroundColor = presetSurfaceColor(),
    labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
)

/** 草稿 key：sectionId + 配置键。 */
internal fun draftKey(sectionId: String, key: String): String = "$sectionId|$key"

internal fun displayValue(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is String -> value
    else -> value.toString()
}

/** 按原类型把编辑后的文本还原成配置值，避免把布尔 / 数字写成字符串。 */
private fun coerceValue(original: Any?, text: String): Any = when (original) {
    is Boolean -> text.trim().equals("true", ignoreCase = true)
    is Int -> text.trim().toIntOrNull() ?: original
    is Long -> text.trim().toLongOrNull() ?: original
    is Double -> text.trim().toDoubleOrNull() ?: original
    is Float -> text.trim().toFloatOrNull() ?: original
    // 应用级叶子（通知 / Toast）以子对象 JSON 形式存放，编辑后需解析回 JSON。
    is JSONObject -> runCatching { JSONObject(text) }.getOrDefault(original)
    else -> text
}

/** 应用级叶子不显示「xx 条配置」，只显示应用名。 */
internal fun appSectionCount(id: String, values: JSONObject?): Int =
    if (parseAppConfigLeafId(id) != null) 0 else values?.length() ?: 0

/** 分节标题：应用级叶子显示为「通知 / Toast · 应用名」，其余用注册表标题。 */
@Composable
internal fun configSectionTitle(id: String): String {
    val context = LocalContext.current
    parseAppConfigLeafId(id)?.let { (kind, packageName) ->
        val label by produceState(packageName, context, packageName) {
            value = withContext(Dispatchers.IO) { PresetStore.appLabel(context, packageName) }
        }
        return stringResource(kind.titleRes) + " · " + label
    }
    return findConfigSection(id)?.let { stringResource(it.titleRes) } ?: id
}

internal fun buildEdited(
    base: ConfigPreset,
    draft: Map<String, String>,
    deletedKeys: Set<String> = emptySet(),
): ConfigPreset {
    val sections = LinkedHashMap<String, JSONObject>()
    base.sections.forEach { (sectionId, values) ->
        val edited = JSONObject()
        values.keys().forEach { key ->
            val draftRef = draftKey(sectionId, key)
            if (draftRef in deletedKeys) return@forEach
            val original = values.opt(key)
            val text = draft[draftRef] ?: displayValue(original)
            edited.put(key, coerceValue(original, text))
        }
        if (edited.length() > 0) sections[sectionId] = edited
    }
    return base.copy(sections = sections)
}

/** 尽量把值格式化成可读 JSON；不是 JSON 时原样返回。 */
internal fun prettyJson(text: String): String {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return text
    return runCatching {
        when {
            trimmed.startsWith("[") -> JSONArray(trimmed).toString(2)
            trimmed.startsWith("{") -> JSONObject(trimmed).toString(2)
            else -> text
        }
    }.getOrDefault(text)
}

/**
 * 内容视图激活时注册导航事件返回处理器，抢在 [AppBottomSheet] 自身的返回处理之前接管返回。
 *
 * 底部面板的预测性返回会先把 sheet 滑出视口再回调 onDismissRequest，
 * 因此只能在导航事件层面提前拦截，才能实现逐级返回详情。
 */
@Composable
internal fun ContentBackInterceptor(enabled: Boolean, onBack: () -> Unit) {
    val view = LocalView.current
    val currentOnBack by rememberUpdatedState(onBack)
    val dispatcher = remember(view) {
        view.findViewTreeNavigationEventDispatcherOwner()?.navigationEventDispatcher
    }
    // 订阅后只注册一次；用 isBackEnabled 控制是否抢占返回，避免无法从 dispatcher 注销。
    val handler = remember(dispatcher) {
        dispatcher?.let {
            object : NavigationEventHandler<NavigationEventInfo>(
                initialInfo = NavigationEventInfo.None,
                isBackEnabled = enabled,
            ) {
                override fun onBackCompleted() {
                    currentOnBack()
                }
            }
        }
    }
    DisposableEffect(dispatcher, handler) {
        // 用 OVERLAY 优先级抢在 bottom sheet 自身的默认返回处理之前。
        if (dispatcher != null && handler != null) {
            dispatcher.addHandler(handler, NavigationEventDispatcher.PRIORITY_OVERLAY)
        }
        onDispose { handler?.remove() }
    }
    SideEffect {
        handler?.isBackEnabled = enabled
    }
}

@Composable
internal fun ContentEntryRow(
    entryKey: String,
    value: String,
    editable: Boolean,
    onSelect: () -> Unit,
    onValueChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(
            text = entryKey,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        Spacer(Modifier.height(4.dp))
        if (editable) {
            AppTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { if (it.isFocused) onSelect() },
                singleLine = true,
                colors = TextFieldDefaults.textFieldColors(
                    // 与 sheet 背景同色，才能在白色 / 黑色卡片上形成对比（深色模式尤其明显）。
                    backgroundColor = presetSheetColor(),
                    labelColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                ),
            )
        } else {
            Text(
                text = value,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceContainer,
            )
        }
    }
}
