package io.github.hyperisland.pet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionTextButton
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.AppTextField
import io.github.hyperisland.compose.component.DetailPage
import io.github.hyperisland.compose.component.PageTopBarIconButton
import io.github.hyperisland.compose.component.PageTabRow
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.SettingsActionWithArrow
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.compose.component.uiGlassBackdrop
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.rememberBooleanPreference
import io.github.hyperisland.compose.data.rememberStringPreference
import io.github.hyperisland.compose.theme.uiGlassPopupVisuals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassIconDropdownMenu
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private data class DenSelection(val model: PetModel, val atlas: PetAtlas?)
private enum class DenTab(val label: Int) {
    Home(R.string.pet_den_tab_home),
    Achievements(R.string.pet_den_tab_achievements),
    Settings(R.string.pet_den_tab_settings),
}

@Composable
internal fun CatDenPage(prefs: FlutterPrefsRepository, onBack: () -> Unit, previewPaused: Boolean, onManageModels: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val id by rememberStringPreference(prefs, CatDenSettings.MODEL_ID, "")
    val models = remember(context) { PetModelStore(context) }
    val achievementStore = remember(context) { DenAchievementStore(context) }
    var achievements by remember(achievementStore) { mutableStateOf(achievementStore.read()) }
    val selection by produceState<DenSelection?>(null, models, id) {
        // Commit the next model and its decoded sprite together. Keep the last card while this loads.
        value = if (isPetModelId(id)) withContext(Dispatchers.IO) {
            models.model(id)?.let { DenSelection(it, models.atlas(id)) }
        } else null
    }
    val selected = selection?.model
    val selectionReady = selected == null || selected.id == id
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(DenTab.Home) }
    val homeList = rememberLazyListState()
    val achievementList = rememberLazyListState()
    val settingsList = rememberLazyListState()
    var rosterRevision by remember { mutableIntStateOf(0) }
    val roster by produceState(emptyList<PetModel>(), models, rosterRevision, previewPaused) {
        value = withContext(Dispatchers.IO) {
            models.adoptedModels().also { adoptedModels ->
                adoptedModels.forEach { model ->
                    CatDenStore(context, model.id).read()?.let { achievementStore.record(it, modelName = model.name) }
                }
            }
        }
    }
    var switching by remember { mutableStateOf(false) }
    var pendingAbandon by remember(id) { mutableStateOf(false) }
    var showNameDialog by remember(id) { mutableStateOf(false) }
    var namingForAdoption by remember(id) { mutableStateOf(false) }
    var nameInput by remember(id) { mutableStateOf("") }
    var menuExpanded by remember(id) { mutableStateOf(false) }
    val menuAnchor = rememberGlassPopupAnchor()
    val menuIcon = MiuixIcons.Symbol.More.imageVector
    val menuLabel = stringResource(R.string.pet_den_menu)
    var modelError by remember { mutableIntStateOf(0) }
    val store = remember(context, selected?.id) { selected?.let { CatDenStore(context, it.id) } }
    var cat by remember(store) { mutableStateOf(store?.read()) }
    var careAnimation by remember(id) { mutableStateOf<DenCareAnimation?>(null) }
    var careMessage by remember(id) { mutableIntStateOf(0) }
    var careMessageId by remember(id) { mutableIntStateOf(0) }
    var reaction by remember(id) { mutableStateOf<PetMotion?>(null) }
    var reactionId by remember(id) { mutableIntStateOf(0) }
    val show = rememberBooleanPreference(prefs, CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.SHOW_ON_ISLAND_DEFAULT)
    val quiet = rememberBooleanPreference(prefs, CatDenSettings.QUIET, CatDenSettings.QUIET_DEFAULT)
    val mode = rememberStringPreference(prefs, CatDenSettings.DISPLAY_MODE, CatDenSettings.KEEP)
    val expandable = rememberBooleanPreference(prefs, CatDenSettings.EXPANDABLE, CatDenSettings.EXPANDABLE_DEFAULT)
    val separate = CatDenSettings.displayMode(mode.value) == CatDenSettings.SEPARATE
    val island = prefs.keepIslandSettings()

    DisposableEffect(achievementStore) {
        val stop = achievementStore.observe { achievements = achievementStore.read() }
        achievements = achievementStore.read()
        onDispose { stop() }
    }
    DisposableEffect(store) {
        val visibleId = selected?.id
        val stop = store?.observe {
            if (visibleId == prefs.getString(CatDenSettings.MODEL_ID)) cat = store.read()
        }
        onDispose { stop?.invoke() }
    }
    val adopted = cat != null
    LaunchedEffect(store, adopted) {
        if (store != null && adopted) {
            while (true) {
                delay(if (cat?.cooldowns?.values?.any { it > 0L } == true) 1_000 else 30_000)
                if (selected?.id == prefs.getString(CatDenSettings.MODEL_ID)) cat = store.read()
            }
        }
    }
    LaunchedEffect(id, reactionId) {
        if (reaction != null) {
            delay(1_650)
            reaction = null
        }
    }

    LaunchedEffect(id, careMessageId) {
        if (careMessage != 0) {
            delay(3_500)
            careMessage = 0
        }
    }

    fun care(action: CatCare, motion: PetMotion? = action.motion()) {
        if (switching || !selectionReady || prefs.getString(CatDenSettings.MODEL_ID) != selected?.id) return
        val result = store?.care(action) ?: return
        cat = result.state
        val success = result.feedback == PetCareFeedback.Success
        careMessage = action.message(result.feedback)
        careMessageId++
        if (success && action != CatCare.Pet) {
            careAnimation = DenCareAnimation(action)
            reaction = null
            scope.launch { homeList.animateScrollToItem(0) }
        } else if (careAnimation == null) {
            reaction = if (success || action == CatCare.Pet) motion else PetMotion.Wait
            reactionId++
        }
        haptics.performHapticFeedback(if (success) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
        if (success && separate && show.value && expandable.value) PetIslandNotification.refresh(context)
    }

    LaunchedEffect(careAnimation) {
        val animation = careAnimation ?: return@LaunchedEffect
        // The scene can leave composition if the user scrolls away.
        delay(8_000)
        if (careAnimation === animation) careAnimation = null
    }

    fun changePet(error: Int, operation: () -> Unit) {
        if (switching) return
        switching = true
        modelError = 0
        scope.launch {
            try {
                withContext(Dispatchers.IO) { operation() }
                rosterRevision++
                pendingAbandon = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                modelError = error
                pendingAbandon = false
            } finally {
                switching = false
            }
        }
    }

    fun switchPet(direction: Int) {
        if (!selectionReady || roster.isEmpty()) return
        val index = roster.indexOfFirst { it.id == id }
        val next = if (index < 0) {
            if (direction > 0) roster.first() else roster.last()
        } else roster[(index + direction + roster.size) % roster.size]
        if (next.id != id) changePet(R.string.pet_model_apply_failed) { models.selectAdopted(next.id, prefs) }
    }

    fun askForName(adopt: Boolean) {
        namingForAdoption = adopt
        nameInput = limitPetName(cat?.nickname ?: selected?.name.orEmpty())
        showNameDialog = true
    }

    fun confirmName() {
        val petStore = store ?: return
        if (!selectionReady || nameInput.isBlank() || !showNameDialog) return
        if (namingForAdoption) {
            cat = petStore.adopt(nameInput)
            rosterRevision++
            reaction = PetMotion.Wave
            reactionId++
            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
        } else {
            cat = petStore.rename(nameInput)
        }
        showNameDialog = false
        if (separate && show.value && expandable.value) PetIslandNotification.refresh(context)
    }

    val current = cat
    val canSwitch = roster.any { it.id != selected?.id }
    DetailPage(
        title = stringResource(R.string.cat_den_title),
        onBack = onBack,
        listState = when (tab) {
            DenTab.Home -> homeList
            DenTab.Achievements -> achievementList
            DenTab.Settings -> settingsList
        },
        topBarContent = {
            PageTabRow(
                tabs = DenTab.entries.map { stringResource(it.label) },
                selectedIndex = tab.ordinal,
                onSelect = {
                    menuExpanded = false
                    tab = DenTab.entries[it]
                    if (tab != DenTab.Home) careAnimation = null
                },
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
        },
        actions = {
            if (tab == DenTab.Home && current != null) {
                PageTopBarIconButton(
                    onClick = { if (selectionReady && !switching) menuExpanded = true },
                    modifier = Modifier.glassPopupAnchor(
                        anchor = menuAnchor,
                        cornerRadius = GlassTopAppBarDefaults.ButtonSize / 2,
                    ),
                ) {
                    Icon(
                        menuIcon,
                        menuLabel,
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.glassPopupAnchorContent(menuAnchor),
                    )
                }
            }
        },
        overlay = {
            GlassIconDropdownMenu(
                show = tab == DenTab.Home && menuExpanded && current != null && selectionReady && !switching,
                onDismissRequest = { menuExpanded = false },
                anchor = menuAnchor,
                anchorContent = { Icon(menuIcon, menuLabel, tint = MiuixTheme.colorScheme.onSurface) },
                entries = listOf(
                    DropdownEntry(items = listOf(
                        DropdownItem(
                            text = stringResource(R.string.pet_rename),
                            onClick = { menuExpanded = false; askForName(adopt = false) },
                        ),
                        DropdownItem(
                            text = stringResource(R.string.pet_abandon),
                            onClick = { menuExpanded = false; pendingAbandon = true },
                        ),
                    )),
                ),
                backdrop = uiGlassBackdrop(),
                visuals = uiGlassPopupVisuals(),
                collapseOnSelection = true,
            )
        },
    ) {
        when (tab) {
            DenTab.Home -> {
                item(key = "den-scene") {
                    DenScene(
                        model = selected,
                        sprite = selection?.atlas,
                        state = current,
                        reaction = reaction,
                        previewPaused = previewPaused || !selectionReady,
                        reactionId = reactionId,
                        onPet = { head ->
                            if (careAnimation == null) {
                                care(CatCare.Pet, motion = if (head) PetMotion.Wave else PetMotion.Review)
                            }
                        },
                        careAnimation = careAnimation,
                        onCareAnimationFinished = { if (careAnimation === it) careAnimation = null },
                        onPrevious = if (canSwitch) ({ switchPet(-1) }) else null,
                        onNext = if (canSwitch) ({ switchPet(1) }) else null,
                    )
                }
                if (modelError != 0) item(key = "den-error") {
                    Text(stringResource(modelError), color = MiuixTheme.colorScheme.error)
                }
                if (current == null && store != null) {
                    item(key = "den-adoption") {
                        AppCard(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text(stringResource(R.string.cat_den_welcome), style = MiuixTheme.textStyles.title3)
                                Text(
                                    stringResource(R.string.cat_den_welcome_hint),
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                                AppActionTextButton(
                                    text = stringResource(R.string.cat_den_adopt),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                    onClick = { if (selectionReady) askForName(adopt = true) },
                                )
                            }
                        }
                    }
                }
                if (current != null) {
                    item(key = "den-status") {
                        DenStatusCard(current, careMessage)
                    }
                    item(key = "den-care") {
                        DenCareControls(
                            state = current,
                            enabled = selectionReady && !switching,
                            onCare = { care(it) },
                        )
                    }
                }
                item(key = "den-models") {
                    AppCard(modifier = Modifier.fillMaxWidth()) {
                        SettingsActionWithArrow(stringResource(R.string.pet_model_manage), onClick = onManageModels)
                    }
                }
            }
            DenTab.Achievements -> item(key = "den-achievements") {
                DenAchievementCards(achievements)
            }
            DenTab.Settings -> {
                item(key = "den-settings") {
                    AppCard(modifier = Modifier.fillMaxWidth()) {
                        PreferenceSwitch(
                            title = stringResource(R.string.cat_den_show),
                            summary = stringResource(
                                when {
                                    selected == null -> R.string.pet_model_empty_hint
                                    separate -> R.string.pet_display_separate_hint
                                    island.masterEnabled && island.defaultProfile.islandEnabled -> R.string.cat_den_show_hint
                                    else -> R.string.cat_den_enable_island
                                },
                            ),
                            icon = null,
                            checked = show.value,
                        ) {
                            show.value = it
                            prefs.putBoolean(CatDenSettings.SHOW_ON_ISLAND, it)
                        }
                        PreferenceDropdown(
                            title = stringResource(R.string.pet_display_mode),
                            summary = null,
                            icon = null,
                            items = listOf(stringResource(R.string.pet_display_keep), stringResource(R.string.pet_display_separate)),
                            selectedIndex = if (separate) 1 else 0,
                            enabled = show.value,
                        ) { index ->
                            val value = if (index == 1) CatDenSettings.SEPARATE else CatDenSettings.KEEP
                            mode.value = value
                            prefs.putString(CatDenSettings.DISPLAY_MODE, value)
                        }
                        if (separate) {
                            PreferenceSwitch(
                                title = stringResource(R.string.pet_display_expandable),
                                summary = stringResource(R.string.pet_display_expandable_hint),
                                icon = null,
                                checked = expandable.value,
                                enabled = show.value,
                            ) {
                                expandable.value = it
                                prefs.putBoolean(CatDenSettings.EXPANDABLE, it)
                            }
                        }
                        PreferenceSwitch(
                            title = stringResource(R.string.cat_den_quiet),
                            summary = stringResource(R.string.cat_den_quiet_hint),
                            icon = null,
                            checked = quiet.value,
                            enabled = show.value,
                        ) {
                            quiet.value = it
                            prefs.putBoolean(CatDenSettings.QUIET, it)
                        }
                    }
                }
            }
        }
    }

    WindowDialog(
        show = showNameDialog,
        title = stringResource(if (namingForAdoption) R.string.pet_adopt_name_title else R.string.pet_rename),
        onDismissRequest = { showNameDialog = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AppTextField(
                value = nameInput,
                onValueChange = { nameInput = limitPetName(it) },
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.pet_name),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { confirmName() }),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppActionTextButton(
                    text = stringResource(R.string.cancel),
                    modifier = Modifier.weight(1f),
                    onClick = { showNameDialog = false },
                )
                AppActionTextButton(
                    text = stringResource(if (namingForAdoption) R.string.cat_den_adopt else R.string.save),
                    modifier = Modifier.weight(1f),
                    enabled = nameInput.isNotBlank(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    onClick = ::confirmName,
                )
            }
        }
    }

    WindowDialog(
        show = pendingAbandon,
        title = stringResource(R.string.pet_abandon_title),
        summary = stringResource(R.string.pet_abandon_summary),
        onDismissRequest = { if (!switching) pendingAbandon = false },
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AppActionTextButton(
                text = stringResource(R.string.cancel), modifier = Modifier.weight(1f),
                enabled = !switching, onClick = { pendingAbandon = false },
            )
            AppActionTextButton(
                text = stringResource(R.string.pet_abandon), modifier = Modifier.weight(1f),
                enabled = !switching,
                colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error),
                onClick = { changePet(R.string.pet_abandon_failed) { models.abandon(id, prefs) } },
            )
        }
    }
}
