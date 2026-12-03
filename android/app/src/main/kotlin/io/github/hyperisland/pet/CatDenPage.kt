package io.github.hyperisland.pet

import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.progressSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionTextButton
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.DetailPage
import io.github.hyperisland.compose.component.PageTopBarIconButton
import io.github.hyperisland.compose.component.PreferenceDropdown
import io.github.hyperisland.compose.component.PreferenceSwitch
import io.github.hyperisland.compose.component.SectionTitle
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

@Composable
internal fun CatDenPage(prefs: FlutterPrefsRepository, onBack: () -> Unit, previewPaused: Boolean, onManageModels: () -> Unit) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val id by rememberStringPreference(prefs, CatDenSettings.MODEL_ID, "")
    val models = remember(context) { PetModelStore(context) }
    val model by produceState<PetModel?>(null, models, id) {
        value = null
        if (isPetModelId(id)) value = withContext(Dispatchers.IO) { models.model(id) }
    }
    val selected = model?.takeIf { it.id == id }
    val scope = rememberCoroutineScope()
    var rosterRevision by remember { mutableIntStateOf(0) }
    val roster by produceState(emptyList<PetModel>(), models, rosterRevision, previewPaused) {
        value = withContext(Dispatchers.IO) { models.adoptedModels() }
    }
    var switching by remember { mutableStateOf(false) }
    var pendingAbandon by remember(id) { mutableStateOf(false) }
    var menuExpanded by remember(id) { mutableStateOf(false) }
    val menuAnchor = rememberGlassPopupAnchor()
    val menuIcon = MiuixIcons.Symbol.More.imageVector
    val menuLabel = stringResource(R.string.pet_den_menu)
    var modelError by remember { mutableIntStateOf(0) }
    val store = remember(context, selected?.id) { selected?.let { CatDenStore(context, it.id) } }
    var cat by remember(store) { mutableStateOf(store?.read()) }
    var reaction by remember(id) { mutableStateOf<PetMotion?>(null) }
    var careMessage by remember(id) { mutableIntStateOf(0) }
    var reactionId by remember(id) { mutableIntStateOf(0) }
    val show = rememberBooleanPreference(prefs, CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.SHOW_ON_ISLAND_DEFAULT)
    val quiet = rememberBooleanPreference(prefs, CatDenSettings.QUIET, CatDenSettings.QUIET_DEFAULT)
    val mode = rememberStringPreference(prefs, CatDenSettings.DISPLAY_MODE, CatDenSettings.KEEP)
    val expandable = rememberBooleanPreference(prefs, CatDenSettings.EXPANDABLE, CatDenSettings.EXPANDABLE_DEFAULT)
    val separate = CatDenSettings.displayMode(mode.value) == CatDenSettings.SEPARATE
    val island = prefs.keepIslandSettings()

    DisposableEffect(store) {
        val stop = store?.observe { cat = store.read() }
        onDispose { stop?.invoke() }
    }
    val adopted = cat != null
    LaunchedEffect(store, adopted) {
        if (store != null && adopted) {
            while (true) {
                delay(if (cat?.cooldowns?.values?.any { it > 0L } == true) 1_000 else 30_000)
                cat = store.read()
            }
        }
    }
    LaunchedEffect(id, reactionId) {
        if (reaction != null) {
            delay(1_650)
            reaction = null
        }
    }

    fun care(action: CatCare) {
        val result = store?.care(action) ?: return
        cat = result.state
        reaction = if (result.feedback == PetCareFeedback.Success || action == CatCare.Pet) action.motion() else PetMotion.Wait
        careMessage = action.message(result.feedback)
        reactionId++
        haptics.performHapticFeedback(if (result.feedback == PetCareFeedback.Success) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
        if (separate && show.value && expandable.value) PetIslandNotification.refresh(context)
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
        if (roster.isEmpty()) return
        val index = roster.indexOfFirst { it.id == id }
        val next = if (index < 0) {
            if (direction > 0) roster.first() else roster.last()
        } else roster[(index + direction + roster.size) % roster.size]
        if (next.id != id) changePet(R.string.pet_model_apply_failed) { models.selectAdopted(next.id, prefs) }
    }

    val current = cat
    val canSwitch = !switching && roster.any { it.id != id }
    DetailPage(
        title = stringResource(R.string.cat_den_title),
        onBack = onBack,
        actions = {
            if (current != null && !switching) {
                PageTopBarIconButton(
                    onClick = { menuExpanded = true },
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
                show = menuExpanded && current != null && !switching,
                onDismissRequest = { menuExpanded = false },
                anchor = menuAnchor,
                anchorContent = { Icon(menuIcon, menuLabel, tint = MiuixTheme.colorScheme.onSurface) },
                entries = listOf(DropdownEntry(items = listOf(DropdownItem(
                    text = stringResource(R.string.pet_abandon),
                    onClick = {
                        menuExpanded = false
                        pendingAbandon = true
                    },
                )))),
                backdrop = uiGlassBackdrop(),
                visuals = uiGlassPopupVisuals(),
                collapseOnSelection = true,
            )
        },
    ) {
        item {
            DenScene(
                model = selected,
                store = models,
                state = current,
                reaction = reaction,
                previewPaused = previewPaused,
                reactionId = reactionId,
                onPet = { if (!switching) care(CatCare.Pet) },
                onPrevious = if (canSwitch) ({ switchPet(-1) }) else null,
                onNext = if (canSwitch) ({ switchPet(1) }) else null,
            )
        }
        if (modelError != 0) item {
            Text(stringResource(modelError), color = MiuixTheme.colorScheme.error)
        }
        if (current == null && store != null) {
            item {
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
                            onClick = {
                                cat = store.adopt()
                                rosterRevision++
                                reaction = PetMotion.Wave
                                careMessage = R.string.pet_care_adopted
                                reactionId++
                                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                                if (separate && show.value && expandable.value) PetIslandNotification.refresh(context)
                            },
                        )
                    }
                }
            }
        }
        if (current != null) {
            item {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        CareLevel(stringResource(R.string.cat_den_fullness), current.fullness, Color(0xffca743f))
                        CareLevel(stringResource(R.string.cat_den_mood), current.mood, Color(0xff67967b))
                        CareLevel(stringResource(R.string.pet_care_energy), current.energy, Color(0xff7465b3))
                        CareLevel(stringResource(R.string.cat_den_affection), current.affection, Color(0xffbd6483))
                        Text(
                            stringResource(R.string.pet_bond_progress, stringResource(current.bondLabel()), current.interactions),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            style = MiuixTheme.textStyles.body2,
                        )
                        for (actions in listOf(listOf(CatCare.Feed, CatCare.Play), listOf(CatCare.Pet, CatCare.Rest))) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                actions.forEach { action ->
                                    AppActionTextButton(
                                        text = stringResource(action.label()),
                                        modifier = Modifier.weight(1f),
                                        onClick = { care(action) },
                                    )
                                }
                            }
                        }
                        if (careMessage != 0) {
                            Text(
                                stringResource(careMessage),
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                style = MiuixTheme.textStyles.body2,
                            )
                        }
                    }
                }
            }
        }
        item {
            SectionTitle(stringResource(R.string.config))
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
        item {
            AppCard(modifier = Modifier.fillMaxWidth()) {
                SettingsActionWithArrow(stringResource(R.string.pet_model_manage), onClick = onManageModels)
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

@Composable
internal fun PetAnimation(store: PetModelStore, id: String, motion: PetMotion, paused: Boolean, modifier: Modifier, reactionId: Int = 0) {
    val atlas by produceState<PetAtlas?>(null, store, id) {
        value = null
        value = withContext(Dispatchers.IO) { store.atlas(id) }
    }
    val sprite = atlas ?: return
    val paint = remember { Paint() }
    val bounds = remember { RectF() }
    var tick by remember(sprite, motion, paused, reactionId) { mutableStateOf(0L) }
    val nextDelay = remember(sprite, motion, paused, reactionId) { longArrayOf(0L) }
    LaunchedEffect(sprite, motion, paused, reactionId) {
        if (!paused && (sprite.isAnimated(motion) || motion != PetMotion.Idle)) {
            val start = SystemClock.uptimeMillis()
            while (true) {
                delay(if (motion != PetMotion.Idle && tick < 440) 32L else nextDelay[0].takeIf { it > 0 } ?: 280L)
                tick = SystemClock.uptimeMillis() - start
            }
        }
    }
    Canvas(modifier) {
        val width = minOf(size.width, size.height * sprite.aspect)
        val height = width / sprite.aspect
        val left = (size.width - width) / 2
        val bounce = if (!paused && motion != PetMotion.Idle && tick < 440L) {
            (kotlin.math.sin(tick / 440.0 * Math.PI) * 10.dp.toPx()).toFloat()
        } else 0f
        bounds.set(left, size.height - height - bounce, left + width, size.height - bounce)
        drawIntoCanvas { nextDelay[0] = sprite.draw(it.nativeCanvas, bounds, motion, tick.takeUnless { paused }, paint) ?: 0L }
    }
}

@Composable
private fun CareLevel(label: String, value: Int, color: Color) {
    val track = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MiuixTheme.textStyles.body1)
            Text(
                stringResource(R.string.cat_den_level, value),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(6.dp).progressSemantics(value / 100f)) {
            val radius = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = radius)
            drawRoundRect(color, size = Size(size.width * value / 100f, size.height), cornerRadius = radius)
        }
    }
}
