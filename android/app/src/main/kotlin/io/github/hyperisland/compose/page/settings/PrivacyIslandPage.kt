package io.github.hyperisland.compose.page.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.github.hyperisland.compose.component.DetailPage
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.SettingsItemMargin
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.service.KeepIslandService
import io.github.hyperisland.utils.PrivacyIslandOptions
import io.github.hyperisland.utils.PrivacyIslandSide
import io.github.hyperisland.utils.PrivacyPermission
import top.yukonga.miuix.kmp.basic.ButtonDefaults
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
    var options by remember(prefs) { mutableStateOf(prefs.privacyIslandOptions()) }
    var permissionDraft by remember { mutableStateOf<Set<PrivacyPermission>?>(null) }

    fun update(value: PrivacyIslandOptions) {
        if (options == value) return
        options = value
        prefs.setPrivacyIslandOptions(value)
        KeepIslandService.refresh(context)
    }

    DetailPage(title = stringResource(R.string.privacy_island_customization), onBack = onBack) {
        item {
            AppCard(modifier = Modifier.fillMaxWidth()) {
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
                SidePreference(
                    title = stringResource(R.string.privacy_island_dot),
                    choices = listOf(PrivacyIslandSide.LEFT, PrivacyIslandSide.RIGHT),
                    selected = options.dotSide,
                ) { side -> update(options.copy(dotSide = side)) }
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
    }

    val draft = permissionDraft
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
