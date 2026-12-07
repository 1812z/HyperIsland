package io.github.hyperisland.compose.page.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.ColorPaletteDialog
import io.github.hyperisland.compose.component.DetailPage
import io.github.hyperisland.compose.component.PageTabRow
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.PreferenceSlider
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.component.SettingsAction
import io.github.hyperisland.compose.component.SettingsItemMargin
import io.github.hyperisland.compose.component.keepisland.KeepIslandContentListDialog
import io.github.hyperisland.compose.component.keepisland.KeepIslandIntervalDialog
import io.github.hyperisland.compose.component.keepisland.KeepIslandTextDialog
import io.github.hyperisland.compose.component.keepisland.PlaceholderGroup
import io.github.hyperisland.compose.component.keepisland.PlaceholderItem
import io.github.hyperisland.compose.component.parseHexColor
import io.github.hyperisland.compose.component.toArgbHex
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.KeepIslandProfile
import io.github.hyperisland.compose.data.KeepIslandScene
import io.github.hyperisland.compose.data.KeepIslandSettings
import io.github.hyperisland.compose.service.KeepIslandService
import io.github.hyperisland.utils.KeepIslandWidth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import io.github.hyperisland.compose.component.LAYER_ENTER_DURATION
import io.github.hyperisland.compose.component.LAYER_EXIT_DURATION
import java.io.File
import kotlin.math.roundToInt

@Composable
private fun KeepIslandSettingsVisibility(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            animationSpec = tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top,
        ) + slideInVertically(
            animationSpec = tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing),
            initialOffsetY = { -it / 4 },
        ) + fadeIn(tween(LAYER_ENTER_DURATION / 2)),
        exit = shrinkVertically(
            animationSpec = tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
        ) + slideOutVertically(
            animationSpec = tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
            targetOffsetY = { -it / 4 },
        ) + fadeOut(tween(LAYER_EXIT_DURATION / 2)),
    ) {
        content()
    }
}

@Composable
internal fun KeepIslandPage(
    prefs: FlutterPrefsRepository,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarState = remember { SnackbarHostState() }
    var settings by remember { mutableStateOf(prefs.keepIslandSettings()) }
    var activeEditor by remember { mutableStateOf<KeepIslandEditor?>(null) }
    var showInterval by remember { mutableStateOf(false) }
    var showColor by remember { mutableStateOf(false) }
    var selectedScene by remember { mutableStateOf(KeepIslandScene.Default) }

    fun update(next: KeepIslandSettings) {
        val previous = settings
        if (previous == next) return
        settings = next
        prefs.setKeepIslandSettings(previous, next)
        KeepIslandService.refresh(context)
    }

    fun updateProfile(transform: (KeepIslandProfile) -> KeepIslandProfile) {
        update(
            when (selectedScene) {
                KeepIslandScene.Default -> settings.copy(
                    defaultProfile = transform(settings.defaultProfile),
                )
                KeepIslandScene.Charging -> settings.copy(
                    chargingProfile = transform(settings.chargingProfile),
                )
                KeepIslandScene.Locked -> settings.copy(
                    lockedProfile = transform(settings.lockedProfile),
                )
            },
        )
    }

    fun iconUsedByAnotherScene(path: String): Boolean {
        if (path.isBlank()) return false
        return listOf(
            Triple(KeepIslandScene.Default, true, settings.defaultProfile.customIconPath),
            Triple(
                KeepIslandScene.Charging,
                !settings.chargingFollowDefault,
                settings.chargingProfile.customIconPath,
            ),
            Triple(
                KeepIslandScene.Locked,
                !settings.lockedFollowDefault,
                settings.lockedProfile.customIconPath,
            ),
        ).any { (scene, active, configuredPath) ->
            scene != selectedScene && active && configuredPath == path
        }
    }

    val profile = when (selectedScene) {
        KeepIslandScene.Default -> settings.defaultProfile
        KeepIslandScene.Charging -> settings.chargingProfile
        KeepIslandScene.Locked -> settings.lockedProfile
    }

    val chooseIcon = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    KeepIslandService.saveIcon(context, uri, "")
                }
                result.onSuccess { path ->
                    val previousPath = profile.customIconPath
                    updateProfile { it.copy(customIconPath = path) }
                    if (!iconUsedByAnotherScene(previousPath)) {
                        withContext(Dispatchers.IO) { KeepIslandService.deleteIcon(previousPath) }
                    }
                }
            }
        }
    }

    val placeholderGroups = placeholderGroups()

    DetailPage(
        title = stringResource(R.string.always_on_island),
        onBack = onBack,
        snackbarHost = { SnackbarHost(snackbarState) },
        topBarContent = {
            PageTabRow(
                tabs = listOf(
                    stringResource(R.string.keep_island_tab_default),
                    stringResource(R.string.keep_island_tab_charging),
                    stringResource(R.string.keep_island_tab_locked),
                ),
                selectedIndex = selectedScene.ordinal,
                onSelect = { selectedScene = KeepIslandScene.entries[it] },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        },
    ) {
        item {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.keep_island_subtitle),
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
                    fontSize = MiuixTheme.textStyles.body2.fontSize,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.keep_island_global_settings))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_master_enable),
                    summary = stringResource(R.string.keep_island_master_enable_summary),
                    icon = null,
                    checked = settings.masterEnabled,
                ) { update(settings.copy(masterEnabled = it)) }
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_auto_hide),
                    summary = stringResource(R.string.keep_island_auto_hide_summary),
                    icon = null,
                    checked = settings.autoHide,
                    enabled = settings.masterEnabled,
                ) { update(settings.copy(autoHide = it)) }
                AnimatedVisibility(
                    visible = settings.autoHide,
                    enter = expandVertically(tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing)) +
                            fadeIn(tween(LAYER_ENTER_DURATION / 2)) +
                            slideInVertically(
                                tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing),
                            ) { it / 4 },
                    exit = shrinkVertically(tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing)) +
                            fadeOut(tween(LAYER_EXIT_DURATION / 2)) +
                            slideOutVertically(
                                tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
                            ) { it / 4 },
                ) {
                    PreferenceSwitch(
                        title = stringResource(R.string.keep_island_hide_landscape),
                        summary = stringResource(R.string.keep_island_hide_landscape_summary),
                        icon = null,
                        checked = settings.hideLandscape,
                        enabled = settings.masterEnabled,
                    ) { update(settings.copy(hideLandscape = it)) }
                }
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_fixed_width_enabled),
                    summary = null,
                    icon = null,
                    checked = settings.fixedWidthEnabled,
                    enabled = settings.masterEnabled,
                ) { update(settings.copy(fixedWidthEnabled = it)) }
                val showFixedWidth = settings.masterEnabled && settings.fixedWidthEnabled
                KeepIslandSettingsVisibility(visible = showFixedWidth) {
                    var draftWidth by remember(settings.fixedWidthDp) { mutableIntStateOf(settings.fixedWidthDp) }
                    PreferenceSlider(
                        title = stringResource(R.string.keep_island_fixed_width),
                        icon = null,
                        value = draftWidth.toFloat(),
                        valueText = stringResource(R.string.dp_value, draftWidth),
                        valueRange = KeepIslandWidth.MIN_DP.toFloat()..KeepIslandWidth.MAX_DP.toFloat(),
                        steps = KeepIslandWidth.MAX_DP - KeepIslandWidth.MIN_DP - 1,
                        onValueChange = { draftWidth = it.roundToInt() },
                        onValueChangeFinished = {
                            if (showFixedWidth) update(settings.copy(fixedWidthDp = draftWidth))
                        },
                    )
                }
            }
        }
        item {
            AnimatedContent(
                targetState = selectedScene,
                transitionSpec = {
                    val forward = targetState.ordinal > initialState.ordinal
                    (
                        slideInHorizontally(
                            tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing),
                        ) { full -> if (forward) full - full / 6 else -(full - full / 6) } +
                            fadeIn(tween(LAYER_ENTER_DURATION / 2))
                        ) togetherWith (
                        slideOutHorizontally(
                            tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
                        ) { full -> if (forward) -full / 6 else full / 6 } +
                            fadeOut(tween(LAYER_EXIT_DURATION / 2))
                        )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { scene ->
                KeepIslandSceneContent(
                    scene = scene,
                    settings = settings,
                    prefs = prefs,
                    update = ::update,
                    onEditLeft = { activeEditor = KeepIslandEditor.Left },
                    onEditRight = { activeEditor = KeepIslandEditor.Right },
                    onEditNotificationTitle = { activeEditor = KeepIslandEditor.NotificationTitle },
                    onEditNotificationContent = { activeEditor = KeepIslandEditor.NotificationContent },
                    onShowInterval = { showInterval = true },
                    onShowColor = { showColor = true },
                    onChooseIcon = { chooseIcon.launch(arrayOf("image/*")) },
                    onIconUsedByAnotherScene = ::iconUsedByAnotherScene,
                    scope = scope,
                    snackbarState = snackbarState,
                )
            }
        }
        item {
            SectionTitle(stringResource(R.string.keep_island_placeholders))
            Text(
                text = stringResource(R.string.keep_island_placeholders_summary),
                modifier = Modifier.padding(horizontal = 18.dp),
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        placeholderGroups.forEach { group ->
            item {
                PlaceholderGroupCard(group) { placeholder ->
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(
                        ClipData.newPlainText(placeholder.label, placeholder.value),
                    )
                    scope.launch {
                        snackbarState.showSnackbar(
                            context.getString(
                                R.string.keep_island_placeholder_copied,
                                placeholder.label,
                            ),
                        )
                    }
                }
            }
        }
    }

    KeepIslandContentListDialog(
        show = activeEditor == KeepIslandEditor.Left,
        title = stringResource(R.string.keep_island_left_content),
        initialValues = profile.leftContents,
        onDismiss = { activeEditor = null },
    ) { values -> updateProfile { it.copy(leftContents = values) }; activeEditor = null }
    KeepIslandContentListDialog(
        show = activeEditor == KeepIslandEditor.Right,
        title = stringResource(R.string.keep_island_right_content),
        initialValues = profile.rightContents,
        onDismiss = { activeEditor = null },
    ) { values -> updateProfile { it.copy(rightContents = values) }; activeEditor = null }
    KeepIslandTextDialog(
        show = activeEditor == KeepIslandEditor.NotificationTitle,
        title = stringResource(R.string.keep_island_notification_title),
        initialValue = profile.notificationTitle,
        onDismiss = { activeEditor = null },
    ) { value -> updateProfile { it.copy(notificationTitle = value) }; activeEditor = null }
    KeepIslandTextDialog(
        show = activeEditor == KeepIslandEditor.NotificationContent,
        title = stringResource(R.string.keep_island_notification_content),
        initialValue = profile.notificationContent,
        onDismiss = { activeEditor = null },
    ) { value -> updateProfile { it.copy(notificationContent = value) }; activeEditor = null }
    KeepIslandIntervalDialog(
        show = showInterval,
        initialValue = profile.carouselInterval,
        onDismiss = { showInterval = false },
    ) { value -> updateProfile { it.copy(carouselInterval = value) }; showInterval = false }
    ColorPaletteDialog(
        show = showColor,
        title = stringResource(R.string.highlight_color),
        initialColor = parseHexColor(profile.highlightColor, Color.Red),
        onDismiss = { showColor = false },
        onDelete = {
            updateProfile { it.copy(highlightColor = "") }
            showColor = false
        },
    ) { color -> updateProfile { it.copy(highlightColor = color.toArgbHex()) }; showColor = false }
}

@Composable
private fun KeepIslandSceneContent(
    scene: KeepIslandScene,
    settings: KeepIslandSettings,
    prefs: FlutterPrefsRepository,
    update: (KeepIslandSettings) -> Unit,
    onEditLeft: () -> Unit,
    onEditRight: () -> Unit,
    onEditNotificationTitle: () -> Unit,
    onEditNotificationContent: () -> Unit,
    onShowInterval: () -> Unit,
    onShowColor: () -> Unit,
    onChooseIcon: () -> Unit,
    onIconUsedByAnotherScene: (String) -> Boolean,
    scope: CoroutineScope,
    snackbarState: SnackbarHostState,
) {
    val followsAnotherScene = when (scene) {
        KeepIslandScene.Default -> false
        KeepIslandScene.Charging -> settings.chargingFollowDefault
        KeepIslandScene.Locked -> settings.lockedFollowDefault
    }
    val profile = when (scene) {
        KeepIslandScene.Default -> settings.defaultProfile
        KeepIslandScene.Charging -> settings.chargingProfile
        KeepIslandScene.Locked -> settings.lockedProfile
    }
    val sceneControlsEnabled = settings.masterEnabled && !followsAnotherScene
    val profileEnabled = sceneControlsEnabled && profile.islandEnabled
    val focusContentEnabled = sceneControlsEnabled &&
            ((profile.focusNotification && profile.islandEnabled) || profile.showNotification)
    val contentTypeValues = remember {
        listOf(CONTENT_NOTIFICATION, CONTENT_PERFORMANCE, CONTENT_DEVICE, CONTENT_CHARGING)
    }
    val textColorValues = remember {
        listOf(TEXT_WHITE, TEXT_FOLLOW_STATUS, TEXT_INVERT_STATUS, TEXT_BLACK)
    }

    fun updateProfile(transform: (KeepIslandProfile) -> KeepIslandProfile) {
        update(
            when (scene) {
                KeepIslandScene.Default -> settings.copy(
                    defaultProfile = transform(settings.defaultProfile),
                )
                KeepIslandScene.Charging -> settings.copy(
                    chargingProfile = transform(settings.chargingProfile),
                )
                KeepIslandScene.Locked -> settings.copy(
                    lockedProfile = transform(settings.lockedProfile),
                )
            },
        )
    }

    var iconPreview by remember(profile.customIconPath) {
        mutableStateOf<ImageBitmap?>(null)
    }
    LaunchedEffect(profile.customIconPath) {
        iconPreview = withContext(Dispatchers.IO) {
            profile.customIconPath.takeIf(String::isNotBlank)?.let { path ->
                runCatching { BitmapFactory.decodeFile(File(path).path)?.asImageBitmap() }.getOrNull()
            }
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        if (scene != KeepIslandScene.Default) {
            AppCard(modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_follow_default),
                    summary = stringResource(R.string.keep_island_follow_default_summary),
                    icon = null,
                    checked = followsAnotherScene,
                    enabled = settings.masterEnabled,
                ) { checked ->
                    val freshSettings = if (checked) settings else prefs.keepIslandSettings()
                    update(
                        if (scene == KeepIslandScene.Charging) {
                            settings.copy(
                                chargingFollowDefault = checked,
                                chargingProfile = freshSettings.chargingProfile,
                            )
                        } else {
                            settings.copy(
                                lockedFollowDefault = checked,
                                lockedProfile = freshSettings.lockedProfile,
                            )
                        },
                    )
                }
            }
        }
        if (!followsAnotherScene) {
            SectionTitle(stringResource(R.string.keep_island_island_config))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.island_enable),
                    summary = null,
                    icon = null,
                    checked = profile.islandEnabled,
                    enabled = sceneControlsEnabled,
                ) { checked -> updateProfile { it.copy(islandEnabled = checked) } }
                KeepIslandSettingsVisibility(visible = profile.islandEnabled) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ContentAction(
                            title = stringResource(R.string.keep_island_left_content),
                            values = profile.leftContents,
                            enabled = profileEnabled,
                            onClick = onEditLeft,
                        )
                        ContentAction(
                            title = stringResource(R.string.keep_island_right_content),
                            values = profile.rightContents,
                            enabled = profileEnabled,
                            onClick = onEditRight,
                        )
                        SettingsAction(
                            title = stringResource(R.string.keep_island_carousel_interval),
                            summary = stringResource(R.string.keep_island_carousel_interval_summary),
                            endIcon = MiuixIcons.Symbol.ChevronForward.imageVector,
                            enabled = profileEnabled,
                            onClick = onShowInterval,
                        )
                        ArrowPreference(
                            title = stringResource(R.string.highlight_color),
                            summary = stringResource(R.string.keep_island_highlight_color_summary),
                            enabled = profileEnabled,
                            insideMargin = SettingsItemMargin,
                            endActions = {
                                ColorPreview(profile.highlightColor, profileEnabled)
                                if (profile.highlightColor.isNotBlank()) {
                                    IconButton(
                                        onClick = { updateProfile { it.copy(highlightColor = "") } },
                                        modifier = Modifier.align(Alignment.CenterVertically),
                                        enabled = profileEnabled,
                                    ) {
                                        Icon(
                                            MiuixIcons.Symbol.Refresh.imageVector,
                                            stringResource(R.string.restore_default),
                                            tint = if (profileEnabled) {
                                                MiuixTheme.colorScheme.onSurfaceVariantActions
                                            } else {
                                                MiuixTheme.colorScheme.disabledOnSecondaryVariant
                                            },
                                        )
                                    }
                                }
                            },
                            onClick = onShowColor,
                        )
                        AnimatedVisibility(visible = profile.highlightColor.isNotBlank()) {
                            PreferenceSwitch(
                                title = stringResource(R.string.keep_island_highlight_left),
                                summary = stringResource(R.string.keep_island_text_highlight),
                                icon = null,
                                checked = profile.leftHighlight,
                                enabled = profileEnabled,
                            ) { checked -> updateProfile { it.copy(leftHighlight = checked) } }
                        }
                        AnimatedVisibility(visible = profile.highlightColor.isNotBlank()) {
                            PreferenceSwitch(
                                title = stringResource(R.string.keep_island_highlight_right),
                                summary = stringResource(R.string.keep_island_text_highlight),
                                icon = null,
                                checked = profile.rightHighlight,
                                enabled = profileEnabled,
                            ) { checked -> updateProfile { it.copy(rightHighlight = checked) } }
                        }
                        PreferenceSwitch(
                            title = stringResource(R.string.keep_island_show_icon),
                            summary = stringResource(R.string.keep_island_show_icon_summary),
                            icon = null,
                            checked = profile.showIslandIcon,
                            enabled = profileEnabled,
                        ) { checked -> updateProfile { it.copy(showIslandIcon = checked) } }
                    }
                }
            }
            SectionTitle(stringResource(R.string.keep_island_custom_icon))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                BasicComponent(
                    title = stringResource(R.string.keep_island_custom_icon),
                    summary = stringResource(
                        if (profile.customIconPath.isBlank()) R.string.click_select_file
                        else R.string.keep_island_custom_icon_selected,
                    ),
                    insideMargin = SettingsItemMargin,
                    endActions = {
                        if (iconPreview != null) {
                            Image(
                                bitmap = iconPreview!!,
                                contentDescription = null,
                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop,
                            )
                        }
                        if (profile.customIconPath.isNotBlank()) {
                            IconButton(onClick = {
                                val oldPath = profile.customIconPath
                                val shared = onIconUsedByAnotherScene(oldPath)
                                updateProfile { it.copy(customIconPath = "") }
                                scope.launch {
                                    if (!shared) {
                                        withContext(Dispatchers.IO) {
                                            KeepIslandService.deleteIcon(oldPath)
                                        }
                                    }
                                }
                            }) {
                                Icon(MiuixIcons.Symbol.Close1.imageVector, stringResource(R.string.delete))
                            }
                        }
                    },
                    onClick = onChooseIcon,
                )
            }
            SectionTitle(stringResource(R.string.keep_island_focus_config))
            AppCard(modifier = Modifier.fillMaxWidth()) {
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_clickable),
                    summary = stringResource(R.string.keep_island_clickable_summary),
                    icon = null,
                    checked = profile.focusNotification,
                    enabled = profileEnabled,
                ) { checked -> updateProfile { it.copy(focusNotification = checked) } }
                PreferenceDropdown(
                    title = stringResource(R.string.keep_island_focus_content_type),
                    summary = null,
                    icon = null,
                    items = listOf(
                        stringResource(R.string.keep_island_focus_notification),
                        stringResource(R.string.keep_island_focus_performance),
                        stringResource(R.string.device_panel),
                        stringResource(R.string.keep_island_focus_charging),
                    ),
                    selectedIndex = contentTypeValues.indexOf(profile.focusContentType).coerceAtLeast(0),
                    enabled = focusContentEnabled,
                ) { index -> updateProfile { it.copy(focusContentType = contentTypeValues[index]) } }
                if (profile.focusContentType == CONTENT_NOTIFICATION) {
                    TextAction(
                        title = stringResource(R.string.keep_island_notification_title),
                        value = profile.notificationTitle,
                        enabled = focusContentEnabled,
                        onClick = onEditNotificationTitle,
                    )
                    TextAction(
                        title = stringResource(R.string.keep_island_notification_content),
                        value = profile.notificationContent,
                        enabled = focusContentEnabled,
                        onClick = onEditNotificationContent,
                    )
                }
                AnimatedVisibility(
                    visible = profile.focusContentType != CONTENT_NOTIFICATION,
                ) {
                    PreferenceDropdown(
                        title = stringResource(R.string.keep_island_expand_text_color),
                        summary = null,
                        icon = null,
                        items = listOf(
                            stringResource(R.string.white),
                            stringResource(R.string.keep_island_text_follow_status_bar),
                            stringResource(R.string.keep_island_text_invert_status_bar),
                            stringResource(R.string.black),
                        ),
                        selectedIndex = textColorValues.indexOf(profile.expandTextColorMode).coerceAtLeast(0),
                        enabled = profileEnabled && profile.focusNotification,
                    ) { index -> updateProfile { it.copy(expandTextColorMode = textColorValues[index]) } }
                }
                PreferenceSwitch(
                    title = stringResource(R.string.keep_island_show_notification),
                    summary = null,
                    icon = null,
                    checked = profile.showNotification,
                    enabled = sceneControlsEnabled,
                ) { enabled ->
                    updateProfile {
                        it.copy(
                            showNotification = enabled,
                            focusNotification = if (enabled && profile.islandEnabled) {
                                true
                            } else {
                                it.focusNotification
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceholderGroupCard(
    group: PlaceholderGroup,
    onCopy: (PlaceholderItem) -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(14.dp),
    ) {
        Text(
            text = group.title,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            fontSize = MiuixTheme.textStyles.subtitle.fontSize,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            group.items.forEach { placeholder ->
                AppCard(
                    cornerRadius = 10.dp,
                    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    colors = CardDefaults.defaultColors(
                        color = MiuixTheme.colorScheme.surface,
                        contentColor = MiuixTheme.colorScheme.onSurface,
                    ),
                    pressFeedbackType = PressFeedbackType.Sink,
                    onClick = { onCopy(placeholder) },
                ) {
                    Text(
                        text = placeholder.label,
                        fontSize = MiuixTheme.textStyles.body2.fontSize,
                    )
                    Text(
                        text = placeholder.value.removeSurrounding("{", "}"),
                        fontSize = MiuixTheme.textStyles.footnote1.fontSize,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContentAction(
    title: String,
    values: List<String>,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val preview = values.filter(String::isNotEmpty).joinToString("  |  ")
    SettingsAction(
        title = title,
        summary = preview.ifBlank { stringResource(R.string.keep_island_default_empty) },
        endIcon = MiuixIcons.Symbol.ChevronForward.imageVector,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun TextAction(
    title: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    SettingsAction(
        title = title,
        summary = value.ifBlank { stringResource(R.string.keep_island_default_empty) },
        endIcon = MiuixIcons.Symbol.ChevronForward.imageVector,
        enabled = enabled,
        onClick = onClick,
    )
}

@Composable
private fun RowScope.ColorPreview(value: String, enabled: Boolean) {
    val shape = RoundedCornerShape(7.dp)
    val fillColor = if (enabled) {
        parseHexColor(value, MiuixTheme.colorScheme.surfaceContainer)
    } else {
        MiuixTheme.colorScheme.disabledOnSecondaryVariant
    }
    val borderColor = if (enabled) {
        MiuixTheme.colorScheme.outline
    } else {
        MiuixTheme.colorScheme.disabledOnSurface
    }
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .size(26.dp)
            .align(Alignment.CenterVertically)
            .background(fillColor, shape)
            .border(1.dp, borderColor, shape),
        contentAlignment = Alignment.Center,
    ) {}
}

@Composable
private fun placeholderGroups(): List<PlaceholderGroup> = listOf(
    PlaceholderGroup(
        stringResource(R.string.battery),
        listOf(
            placeholder(R.string.keep_placeholder_battery_power, "{battery.power}"),
            placeholder(R.string.keep_placeholder_battery_voltage, "{battery.voltage}"),
            placeholder(R.string.keep_placeholder_battery_current, "{battery.current}"),
            placeholder(R.string.keep_placeholder_battery_level, "{battery.level}"),
            placeholder(R.string.keep_placeholder_battery_temperature, "{battery.temperature}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_cpu),
        listOf(
            placeholder(R.string.keep_placeholder_cpu_usage, "{cpu.usage}"),
            placeholder(R.string.keep_placeholder_cpu_temperature, "{cpu.temperature}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_gpu),
        listOf(
            placeholder(R.string.keep_placeholder_gpu_usage, "{gpu.usage}"),
            placeholder(R.string.keep_placeholder_gpu_frequency, "{gpu.frequency}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_memory),
        listOf(
            placeholder(R.string.keep_placeholder_memory_usage, "{memory.usage}"),
            placeholder(R.string.keep_placeholder_memory_used, "{memory.used}"),
            placeholder(R.string.keep_placeholder_memory_total, "{memory.total}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_network),
        listOf(
            placeholder(R.string.keep_placeholder_network_download, "{network.download}"),
            placeholder(R.string.keep_placeholder_network_upload, "{network.upload}"),
            placeholder(R.string.keep_placeholder_network_speed, "{network.speed}"),
            placeholder(R.string.keep_placeholder_network_received, "{network.received}"),
            placeholder(R.string.keep_placeholder_network_sent, "{network.sent}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_time),
        listOf(
            placeholder(R.string.keep_placeholder_time_24_hour, "{time.HH}"),
            placeholder(R.string.keep_placeholder_time_12_hour_padded, "{time.hh}"),
            placeholder(R.string.keep_placeholder_time_12_hour, "{time.h}"),
            placeholder(R.string.keep_placeholder_time_minute, "{time.mm}"),
            placeholder(R.string.seconds, "{time.ss}"),
            placeholder(R.string.keep_placeholder_time_hour_minute, "{time.HH:mm}"),
            placeholder(R.string.keep_placeholder_time_full, "{time.HH:mm:ss}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_weather),
        listOf(
            placeholder(R.string.keep_placeholder_weather_location, "{weather.location}"),
            placeholder(R.string.keep_placeholder_weather_condition, "{weather.condition}"),
            placeholder(R.string.keep_placeholder_weather_temperature, "{weather.temperature}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_display),
        listOf(
            placeholder(R.string.keep_placeholder_display_refresh_rate, "{display.refreshRate}"),
            placeholder(R.string.keep_placeholder_display_actual_refresh_rate, "{display.actualRefreshRate}"),
        ),
    ),
    PlaceholderGroup(
        stringResource(R.string.keep_island_category_device),
        listOf(
            placeholder(R.string.keep_placeholder_device_manufacturer, "{device.manufacturer}"),
            placeholder(R.string.device_model, "{device.model}"),
            placeholder(R.string.keep_placeholder_device_name, "{device.name}"),
            placeholder(R.string.keep_placeholder_device_chipset, "{device.chipset}"),
            placeholder(R.string.keep_placeholder_device_uptime, "{device.uptime}"),
        ),
    ),
)

@Composable
private fun placeholder(labelRes: Int, value: String) = PlaceholderItem(
    label = stringResource(labelRes),
    value = value,
)

private enum class KeepIslandEditor { Left, Right, NotificationTitle, NotificationContent }

private const val CONTENT_NOTIFICATION = "notification"
private const val CONTENT_PERFORMANCE = "performance"
private const val CONTENT_DEVICE = "device"
private const val CONTENT_CHARGING = "charging"
private const val TEXT_WHITE = "white"
private const val TEXT_FOLLOW_STATUS = "follow_status_bar"
private const val TEXT_INVERT_STATUS = "invert_status_bar"
private const val TEXT_BLACK = "black"
