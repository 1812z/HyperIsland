package io.github.hyperisland.compose.page.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.DetailPage
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.rememberBooleanPreference
import io.github.hyperisland.xposed.hook.PREF_ALLOW_LOCKSCREEN_AUTO_EXPAND
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Lock
import top.yukonga.miuix.kmp.icon.symbol.Pin
import top.yukonga.miuix.kmp.icon.symbol.ScreenMirroring
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun HideBehaviorPage(prefs: FlutterPrefsRepository, onBack: () -> Unit) {
    val masterState = rememberBooleanPreference(prefs, KEY_MASTER, false)
    val screenPinningState = rememberBooleanPreference(prefs, KEY_SCREEN_PINNING, true)
    val bouncerState = rememberBooleanPreference(prefs, KEY_BOUNCER, true)
    val fullscreenState = rememberBooleanPreference(prefs, KEY_FULLSCREEN, true)
    val landscapeState = rememberBooleanPreference(prefs, KEY_FULLSCREEN_LANDSCAPE_DISABLE, false)
    val screenLockedState = rememberBooleanPreference(prefs, KEY_SCREEN_LOCKED, true)
    val notificationCenterState = rememberBooleanPreference(prefs, KEY_NOTIFICATION_CENTER, true)
    val foregroundAppState = rememberBooleanPreference(prefs, KEY_FOREGROUND_APP, true)
    val lockscreenAutoExpand = rememberBooleanPreference(prefs, PREF_ALLOW_LOCKSCREEN_AUTO_EXPAND, false)
    val master by masterState
    val snackbarState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val restartMessage = stringResource(R.string.restart_scope_app)

    DetailPage(
        title = stringResource(R.string.hide_behavior),
        onBack = onBack,
        snackbarHost = { SnackbarHost(snackbarState) },
    ) {
        item {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.hide_behavior_description),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.hide_behavior))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.hide_behavior_master),
                    summary = stringResource(R.string.hide_behavior_master_summary),
                    icon = MiuixIcons.Symbol.Settings.imageVector,
                    checked = master,
                ) {
                    masterState.value = it
                    prefs.putBoolean(KEY_MASTER, it)
                    scope.launch { snackbarState.showSnackbar(restartMessage) }
                }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_screen_pinning),
                    stringResource(R.string.hide_behavior_screen_pinning_summary),
                    MiuixIcons.Symbol.Pin.imageVector,
                    screenPinningState.value,
                    master,
                ) { screenPinningState.value = it; prefs.putBoolean(KEY_SCREEN_PINNING, it) }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_bouncer),
                    stringResource(R.string.hide_behavior_bouncer_summary),
                    MiuixIcons.Symbol.Lock.imageVector,
                    bouncerState.value,
                    master,
                ) { bouncerState.value = it; prefs.putBoolean(KEY_BOUNCER, it) }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_fullscreen),
                    stringResource(R.string.hide_behavior_fullscreen_summary),
                    MiuixIcons.Symbol.ScreenMirroring.imageVector,
                    fullscreenState.value,
                    master,
                ) { fullscreenState.value = it; prefs.putBoolean(KEY_FULLSCREEN, it) }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_landscape_disable),
                    stringResource(R.string.hide_behavior_landscape_disable_summary),
                    MiuixIcons.Symbol.ScreenMirroring.imageVector,
                    landscapeState.value,
                    master && !fullscreenState.value,
                ) { landscapeState.value = it; prefs.putBoolean(KEY_FULLSCREEN_LANDSCAPE_DISABLE, it) }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_screen_locked),
                    stringResource(R.string.hide_behavior_screen_locked_summary),
                    MiuixIcons.Symbol.Lock.imageVector,
                    screenLockedState.value,
                    master,
                ) { screenLockedState.value = it; prefs.putBoolean(KEY_SCREEN_LOCKED, it) }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_notification_center),
                    stringResource(R.string.hide_behavior_notification_center_summary),
                    MiuixIcons.Symbol.Hide.imageVector,
                    notificationCenterState.value,
                    master,
                ) { notificationCenterState.value = it; prefs.putBoolean(KEY_NOTIFICATION_CENTER, it) }
                PreferenceSwitch(
                    stringResource(R.string.hide_behavior_foreground_app),
                    stringResource(R.string.hide_behavior_foreground_app_summary),
                    MiuixIcons.Symbol.Show.imageVector,
                    foregroundAppState.value,
                    master,
                ) { foregroundAppState.value = it; prefs.putBoolean(KEY_FOREGROUND_APP, it) }
            }
        }
        item {
            SectionTitle(stringResource(R.string.hide_behavior_lockscreen_expand_section))
            AppCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.secondaryContainer),
            ) {
                PreferenceSwitch(
                    title = stringResource(R.string.hide_behavior_lockscreen_auto_expand),
                    summary = stringResource(R.string.hide_behavior_lockscreen_auto_expand_summary),
                    icon = MiuixIcons.Symbol.Lock.imageVector,
                    checked = lockscreenAutoExpand.value,
                ) {
                    lockscreenAutoExpand.value = it
                    prefs.putBoolean(PREF_ALLOW_LOCKSCREEN_AUTO_EXPAND, it)
                    if (!master && it) scope.launch { snackbarState.showSnackbar(restartMessage) }
                }
            }
        }
    }
}

private const val KEY_MASTER = "pref_temp_hide_behavior_enabled"
private const val KEY_SCREEN_PINNING = "pref_temp_hide_screen_pinning"
private const val KEY_BOUNCER = "pref_temp_hide_bouncer_showing"
private const val KEY_FULLSCREEN = "pref_temp_hide_fullscreen"
private const val KEY_FULLSCREEN_LANDSCAPE_DISABLE = "pref_temp_hide_fullscreen_landscape_disable"
private const val KEY_SCREEN_LOCKED = "pref_temp_hide_screen_locked"
private const val KEY_NOTIFICATION_CENTER = "pref_temp_hide_notification_center"
private const val KEY_FOREGROUND_APP = "pref_temp_hide_foreground_app"
