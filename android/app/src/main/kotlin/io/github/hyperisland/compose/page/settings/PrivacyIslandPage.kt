package io.github.hyperisland.compose.page.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionButton
import io.github.hyperisland.compose.component.AppActionTextButton
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.AppDialog
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.PreferenceSlider
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.component.SettingsItemMargin
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.rememberBooleanPreference
import io.github.hyperisland.compose.page.settings.extensions.HookExtensionScaffold
import io.github.hyperisland.compose.page.settings.extensions.PKG_SYSTEM_UI
import io.github.hyperisland.compose.page.settings.extensions.RESTART_SCOPE_ISLAND
import io.github.hyperisland.compose.page.settings.extensions.rememberHookScopeActions
import io.github.hyperisland.compose.service.KeepIslandService
import io.github.hyperisland.utils.KEEP_ISLAND_MASTER_KEY
import io.github.hyperisland.utils.PrivacyDotGeometry
import io.github.hyperisland.utils.PrivacyDotScope
import io.github.hyperisland.utils.PrivacyIslandMode
import io.github.hyperisland.utils.PrivacyIslandOptions
import io.github.hyperisland.utils.PrivacyIslandSide
import io.github.hyperisland.utils.PrivacyPermission
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.CheckboxLocation
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PrivacyIslandPage(
    prefs: FlutterPrefsRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val actions = rememberHookScopeActions()
    val scopeFailed = stringResource(R.string.ext_scope_failed)
    val restartRequired = stringResource(R.string.restart_scope_app)
    val enabled = rememberBooleanPreference(prefs, PrivacyIslandOptions.ENABLED_KEY, false)
    val keepIslandEnabled = rememberBooleanPreference(prefs, KEEP_ISLAND_MASTER_KEY, true)
    var options by remember(prefs) { mutableStateOf(prefs.privacyIslandOptions()) }
    var permissionDraft by remember { mutableStateOf<Set<PrivacyPermission>?>(null) }

    fun update(value: PrivacyIslandOptions) {
        if (options == value) return
        val geometryOnly = options.copy(dotGeometry = value.dotGeometry) == value
        options = value
        prefs.setPrivacyIslandOptions(value)
        if (!geometryOnly) KeepIslandService.refresh(context)
    }

    HookExtensionScaffold(
        title = stringResource(R.string.keep_island_privacy_hint),
        onBack = onBack,
        snackbarHost = { SnackbarHost(actions.snackbar) },
        restartPackages = RESTART_SCOPE_ISLAND,
    ) {
        item {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_privacy_hint),
                    summary = null,
                    icon = null,
                    checked = enabled.value,
                ) { value ->
                    if (actions.request(value, listOf(PKG_SYSTEM_UI), scopeFailed)) {
                        enabled.value = value
                        prefs.putBoolean(PrivacyIslandOptions.ENABLED_KEY, value)
                        actions.show(restartRequired)
                    }
                }
            }
        }
        if (!enabled.value) return@HookExtensionScaffold
        item {
            SectionTitle(stringResource(R.string.privacy_island_customization))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceDropdown(
                    title = stringResource(R.string.privacy_island_display_mode),
                    summary = stringResource(options.mode.summaryRes),
                    icon = null,
                    items = PrivacyIslandMode.entries.map { stringResource(it.labelRes) },
                    selectedIndex = options.mode.ordinal,
                ) { index -> update(options.copy(mode = PrivacyIslandMode.entries[index])) }
                if (options.mode == PrivacyIslandMode.INDEPENDENT) {
                    PreferenceSwitch(
                        title = stringResource(R.string.privacy_island_auto_yield),
                        summary = stringResource(R.string.privacy_island_auto_yield_summary),
                        icon = null,
                        checked = options.autoYield,
                    ) { value -> update(options.copy(autoYield = value)) }
                }
                SidePreference(
                    title = stringResource(R.string.privacy_island_icon),
                    choices = listOf(PrivacyIslandSide.HIDDEN, PrivacyIslandSide.LEFT, PrivacyIslandSide.RIGHT),
                    selected = options.iconSide,
                ) { side -> update(options.copy(iconSide = side)) }
                SidePreference(
                    title = stringResource(R.string.privacy_island_permission_name),
                    choices = listOf(PrivacyIslandSide.HIDDEN, PrivacyIslandSide.LEFT, PrivacyIslandSide.RIGHT),
                    selected = options.permissionNameSide,
                ) { side -> update(options.movePermissionName(side)) }
                SidePreference(
                    title = stringResource(R.string.privacy_island_application_name),
                    choices = listOf(PrivacyIslandSide.HIDDEN, PrivacyIslandSide.RIGHT, PrivacyIslandSide.LEFT),
                    selected = options.applicationNameSide,
                ) { side -> update(options.moveApplicationName(side)) }
                ArrowPreference(
                    title = stringResource(R.string.privacy_island_permission_types),
                    insideMargin = SettingsItemMargin,
                    endActions = {
                        Text(
                            text = stringResource(
                                if (options.permissions.size == PrivacyPermission.entries.size) {
                                    R.string.privacy_island_all
                                } else {
                                    R.string.privacy_island_partial
                                },
                            ),
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions,
                        )
                    },
                    onClick = { permissionDraft = options.permissions },
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.privacy_island_dot))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                SidePreference(
                    title = stringResource(R.string.privacy_island_dot_position),
                    choices = listOf(PrivacyIslandSide.LEFT, PrivacyIslandSide.RIGHT),
                    selected = options.dotSide,
                ) { side -> update(options.copy(dotSide = side)) }
                val geometry = options.dotGeometry
                DotGeometrySlider(
                    title = stringResource(R.string.privacy_island_dot_horizontal_offset),
                    value = geometry.offsetXDp,
                    range = PrivacyDotGeometry.HORIZONTAL_OFFSET_RANGE,
                    defaultValue = 0,
                ) { value -> update(options.copy(dotGeometry = options.dotGeometry.copy(offsetXDp = value))) }
                DotGeometrySlider(
                    title = stringResource(R.string.privacy_island_dot_vertical_offset),
                    value = geometry.offsetYDp,
                    range = PrivacyDotGeometry.VERTICAL_OFFSET_RANGE,
                    defaultValue = 0,
                ) { value -> update(options.copy(dotGeometry = options.dotGeometry.copy(offsetYDp = value))) }
                DotGeometrySlider(
                    title = stringResource(R.string.privacy_island_dot_size),
                    value = geometry.sizePercent,
                    range = PrivacyDotGeometry.SIZE_RANGE,
                    defaultValue = PrivacyDotGeometry.DEFAULT_SIZE,
                    percent = true,
                ) { value -> update(options.copy(dotGeometry = options.dotGeometry.copy(sizePercent = value))) }
                PreferenceDropdown(
                    title = stringResource(R.string.privacy_island_dot_scope),
                    summary = if (options.needsKeepIsland(keepIslandEnabled.value)) {
                        stringResource(R.string.privacy_island_keep_required)
                    } else null,
                    icon = null,
                    items = PrivacyDotScope.entries.map { stringResource(it.labelRes(options.mode)) },
                    selectedIndex = options.dotScope.ordinal,
                ) { index -> update(options.copy(dotScope = PrivacyDotScope.entries[index])) }
            }
        }
    }

    val draft = permissionDraft.takeIf { enabled.value }
    AppDialog(
        show = draft != null,
        title = stringResource(R.string.privacy_island_permission_types),
        onDismissRequest = { permissionDraft = null },
    ) {
        if (draft != null) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    PrivacyPermission.entries.forEach { permission ->
                        val checked = permission in draft
                        CheckboxPreference(
                            title = stringResource(permission.labelRes),
                            checked = checked,
                            enabled = !checked || draft.size > 1,
                            checkboxLocation = CheckboxLocation.End,
                            insideMargin = SettingsItemMargin,
                            onCheckedChange = { selected ->
                                val next = if (selected) draft + permission else draft - permission
                                if (next.isNotEmpty()) permissionDraft = next
                            },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppActionTextButton(
                        text = stringResource(R.string.cancel),
                        onClick = { permissionDraft = null },
                        modifier = Modifier.weight(1f),
                    )
                    AppActionButton(
                        onClick = {
                            update(options.copy(permissions = draft))
                            permissionDraft = null
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(stringResource(R.string.confirm)) }
                }
            }
        }
    }
}

@Composable
private fun DotGeometrySlider(
    title: String,
    value: Int,
    range: IntRange,
    defaultValue: Int,
    percent: Boolean = false,
    onCommit: (Int) -> Unit,
) {
    var draft by remember(value) { mutableIntStateOf(value) }
    PreferenceSlider(
        title = title,
        icon = null,
        value = draft.toFloat(),
        valueText = if (percent) "$draft%" else "$draft dp",
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = range.last - range.first - 1,
        resetVisible = draft != defaultValue,
        onReset = {
            draft = defaultValue
            onCommit(draft)
        },
        onValueChange = { draft = it.roundToInt().coerceIn(range) },
        onValueChangeFinished = { onCommit(draft) },
    )
}

@Composable
private fun SidePreference(
    title: String,
    choices: List<PrivacyIslandSide>,
    selected: PrivacyIslandSide,
    onSelect: (PrivacyIslandSide) -> Unit,
) {
    PreferenceDropdown(
        title = title,
        summary = null,
        icon = null,
        items = choices.map { stringResource(it.labelRes) },
        selectedIndex = choices.indexOf(selected),
        onSelectedIndexChange = { onSelect(choices[it]) },
    )
}
