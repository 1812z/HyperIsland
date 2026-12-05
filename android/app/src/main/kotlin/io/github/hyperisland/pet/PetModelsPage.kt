package io.github.hyperisland.pet

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionTextButton
import io.github.hyperisland.compose.component.AppBottomSheet
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.AppTextField
import io.github.hyperisland.compose.component.DetailGridPage
import io.github.hyperisland.compose.component.SettingsActionWithArrow
import io.github.hyperisland.compose.component.SectionTitle
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.compose.data.FlutterPrefsRepository
import io.github.hyperisland.compose.data.rememberStringPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.FloatingActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Add
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class PetImportPicker { Zip, Folder }

@Composable
internal fun PetModelsPage(prefs: FlutterPrefsRepository, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { PetModelStore(context) }
    val scope = rememberCoroutineScope()
    val active by rememberStringPreference(prefs, CatDenSettings.MODEL_ID, "")
    var models by remember { mutableStateOf<List<PetModel>?>(null) }
    var selected by remember { mutableStateOf<PetModel?>(null) }
    var showSheet by remember { mutableStateOf(false) }
    var confirmingDelete by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<Int?>(null) }
    var sheetError by remember { mutableStateOf<Int?>(null) }
    var showImport by remember { mutableStateOf(false) }
    var enterId by remember { mutableStateOf(false) }
    var importPicker by remember { mutableStateOf<PetImportPicker?>(null) }
    var catalogInput by remember { mutableStateOf("") }
    LaunchedEffect(store) { models = withContext(Dispatchers.IO) { store.models() } }

    fun runAction(fallbackError: Int, inSheet: Boolean, onSuccess: () -> Unit = {}, action: () -> Unit) {
        if (working) return
        working = true
        if (inSheet) sheetError = null else pageError = null
        scope.launch {
            try {
                models = withContext(Dispatchers.IO) {
                    action()
                    store.models()
                }
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val message = when ((error as? PetImportException)?.reason) {
                    PetImportError.Duplicate -> R.string.pet_model_duplicate
                    PetImportError.Limit -> R.string.pet_model_limit
                    PetImportError.InvalidId -> R.string.pet_model_invalid_id
                    PetImportError.NotFound -> R.string.pet_model_id_not_found
                    PetImportError.Network -> R.string.pet_model_download_failed
                    else -> fallbackError
                }
                if (inSheet) sheetError = message else pageError = message
            } finally {
                working = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runAction(R.string.pet_model_invalid, inSheet = false) { store.import(uri) }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runAction(R.string.pet_model_invalid_folder, inSheet = false) { store.importFolder(uri) }
    }
    DetailGridPage(
        title = stringResource(R.string.pet_model_manage),
        onBack = onBack,
        pagerState = rememberPagerState(pageCount = { 1 }),
        bottomContentPadding = 96.dp,
        floatingActionButton = {
            FloatingActionButton(onClick = {
                if (!working) {
                    enterId = false
                    importPicker = null
                    catalogInput = ""
                    sheetError = null
                    showImport = true
                }
            }) {
                Icon(MiuixIcons.Symbol.Add.imageVector, stringResource(R.string.pet_model_add),
                    Modifier.size(26.dp), tint = MiuixTheme.colorScheme.onPrimary)
            }
        },
    ) {
        {
            if (models?.isEmpty() == true || pageError != null || (working && !showSheet)) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (models?.isEmpty() == true) Text(stringResource(R.string.pet_model_import_hint))
                        if (working && !showSheet) Text(stringResource(R.string.pet_model_importing))
                        pageError?.let { Text(stringResource(it), color = MiuixTheme.colorScheme.error) }
                    }
                }
            }
            items(models.orEmpty(), key = { it.id }) { model ->
                PetModelCard(store, model, model.id == active) {
                    if (!working) {
                        selected = model
                        confirmingDelete = false
                        sheetError = null
                        showSheet = true
                    }
                }
            }
        }
    }

    AppBottomSheet(
        show = showImport,
        title = stringResource(if (enterId) R.string.pet_model_import_id else R.string.pet_model_add),
        onDismissRequest = { if (!working) showImport = false },
        onDismissFinished = {
            val source = importPicker
            importPicker = null
            when (source) {
                PetImportPicker.Zip -> picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                PetImportPicker.Folder -> folderPicker.launch(null)
                null -> Unit
            }
        },
    ) {
        if (enterId) {
            PetModelSheetContent {
                Text(stringResource(R.string.pet_model_id_hint), style = MiuixTheme.textStyles.body2)
                AppTextField(
                    value = catalogInput,
                    onValueChange = {
                        if (!working) {
                            catalogInput = it.take(160)
                            sheetError = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = "roxy-pixel--gravity",
                    useLabelAsPlaceholder = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                    singleLine = true,
                )
                sheetError?.let { Text(stringResource(it), color = MiuixTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppActionTextButton(
                        text = stringResource(R.string.back),
                        modifier = Modifier.weight(1f),
                        enabled = !working,
                        onClick = { enterId = false; sheetError = null },
                    )
                    AppActionTextButton(
                        text = stringResource(if (working) R.string.pet_model_downloading else R.string.pet_model_download_import),
                        modifier = Modifier.weight(1f),
                        enabled = !working && catalogInput.isNotBlank(),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            val input = catalogInput
                            runAction(R.string.pet_model_catalog_invalid, inSheet = true, onSuccess = { showImport = false }) {
                                store.importFromCatalog(input)
                            }
                        },
                    )
                }
            }
        } else {
            PetModelSheetContent {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    SettingsActionWithArrow(stringResource(R.string.pet_model_import_id)) { enterId = true }
                    SettingsActionWithArrow(stringResource(R.string.pet_model_import_file)) {
                        importPicker = PetImportPicker.Zip
                        showImport = false
                    }
                    SettingsActionWithArrow(stringResource(R.string.pet_model_import_folder)) {
                        importPicker = PetImportPicker.Folder
                        showImport = false
                    }
                }
            }
        }
    }

    selected?.let { model ->
        AppBottomSheet(
            show = showSheet,
            title = stringResource(R.string.pet_model_manage),
            onDismissRequest = { if (!working) showSheet = false },
            onDismissFinished = { if (!showSheet) selected = null },
        ) {
            PetModelSheetContent {
                if (!confirmingDelete) {
                    PetModelActionPreview(store, model.id)
                    Text(model.name, style = MiuixTheme.textStyles.title3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (model.description.isNotBlank()) Text(model.description, maxLines = 4, overflow = TextOverflow.Ellipsis)
                } else {
                    Text(stringResource(R.string.pet_model_delete_confirm, model.name))
                }
                sheetError?.let { Text(stringResource(it), color = MiuixTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppActionTextButton(
                        text = stringResource(if (confirmingDelete) R.string.cancel else R.string.delete),
                        modifier = Modifier.weight(1f),
                        enabled = !working,
                        colors = if (confirmingDelete) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColors(
                            textColor = MiuixTheme.colorScheme.error,
                        ),
                        onClick = { confirmingDelete = !confirmingDelete; sheetError = null },
                    )
                    AppActionTextButton(
                        text = stringResource(when {
                            confirmingDelete -> R.string.delete
                            model.id == active -> R.string.pet_model_applied
                            else -> R.string.apply
                        }),
                        modifier = Modifier.weight(1f),
                        enabled = !working && (confirmingDelete || model.id != active),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        onClick = {
                            val dismiss = { showSheet = false }
                            if (confirmingDelete) runAction(R.string.pet_model_delete_failed, true, dismiss) { store.delete(model.id, prefs) }
                            else runAction(R.string.pet_model_apply_failed, true, dismiss) { store.apply(model.id, prefs) }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PetModelActionPreview(store: PetModelStore, id: String) {
    val result by produceState<PetAtlas?>(null, store, id) {
        value = withContext(Dispatchers.IO) { store.atlas(id) }
    }
    val atlas = result ?: return
    val available = remember(atlas) { PetMotion.entries.filter(atlas::hasMotion) }
    var selectedIndex by remember(atlas) { mutableIntStateOf(0) }
    val motion = available.getOrNull(selectedIndex)
    val directionPreview = motion == null
    val options = available.map { stringResource(it.previewLabel()) } +
        if (atlas.hasDirectionalLook) listOf(stringResource(R.string.pet_motion_direction)) else emptyList()

    val paint = remember { Paint() }
    val bounds = remember { RectF() }
    var elapsed by remember(atlas, selectedIndex) { mutableLongStateOf(0L) }
    val nextFrame = remember(atlas, selectedIndex) { longArrayOf(0L) }
    LaunchedEffect(atlas, selectedIndex) {
        if (motion != null && !atlas.isAnimated(motion)) return@LaunchedEffect
        val start = SystemClock.uptimeMillis()
        while (true) {
            delay(if (directionPreview) 210 else nextFrame[0].coerceAtLeast(16))
            elapsed = SystemClock.uptimeMillis() - start
        }
    }
    Canvas(Modifier.fillMaxWidth().height(140.dp)) {
        val width = minOf(size.width, size.height * atlas.aspect)
        val height = width / atlas.aspect
        val left = (size.width - width) / 2
        val top = (size.height - height) / 2
        bounds.set(left, top, left + width, top + height)
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val shown = directionPreview && atlas.drawLook(
                canvas, bounds, (elapsed / 210L % PET_LOOK_DIRECTIONS).toInt(), paint,
            )
            if (!shown) {
                nextFrame[0] = atlas.draw(canvas, bounds, motion ?: PetMotion.Idle, elapsed, paint) ?: 0L
            }
        }
    }
    if (options.size > 1) {
        SectionTitle(stringResource(R.string.pet_model_preview_motion))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEachIndexed { index, label ->
                val active = index == selectedIndex
                AppActionTextButton(
                    text = label,
                    onClick = { selectedIndex = index },
                    modifier = Modifier.semantics { selected = active },
                    colors = if (active) ButtonDefaults.textButtonColorsPrimary() else null,
                )
            }
        }
    }
}

private fun PetMotion.previewLabel() = when (this) {
    PetMotion.Idle -> R.string.pet_motion_idle
    PetMotion.Right -> R.string.pet_motion_run_right
    PetMotion.Left -> R.string.pet_motion_run_left
    PetMotion.Wave -> R.string.pet_motion_wave
    PetMotion.Jump -> R.string.pet_motion_jump
    PetMotion.Failed -> R.string.pet_motion_failed
    PetMotion.Wait -> R.string.pet_motion_wait
    PetMotion.Run -> R.string.pet_motion_activity
    PetMotion.Review -> R.string.pet_motion_review
    PetMotion.WalkRight -> R.string.pet_motion_walk_right
    PetMotion.WalkLeft -> R.string.pet_motion_walk_left
    PetMotion.Sleep -> R.string.pet_motion_sleep
    PetMotion.Eat -> R.string.pet_motion_eat
}

@Composable
private fun PetModelSheetContent(content: @Composable ColumnScope.() -> Unit) {
    // 底部再留出约 0.7 个正文字高，避免最后一行贴着屏幕底边。
    val bottomGap = with(LocalDensity.current) { MiuixTheme.textStyles.body2.fontSize.toDp() * 0.7f }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 600.dp)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(bottom = bottomGap),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

@Composable
private fun PetModelCard(store: PetModelStore, model: PetModel, active: Boolean, onClick: () -> Unit) {
    val bitmap by produceState<Bitmap?>(null, store, model.id) {
        value = withContext(Dispatchers.IO) { store.thumbnail(model.id) }
    }
    val painter = remember(bitmap) { bitmap?.let { BitmapPainter(it.asImageBitmap(), filterQuality = FilterQuality.None) } }
    AppCard(modifier = Modifier.fillMaxWidth(), onClick = onClick, showIndication = true) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().height(100.dp)) {
                painter?.let { Image(it, contentDescription = null, modifier = Modifier.matchParentSize()) }
            }
            Text(model.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MiuixTheme.textStyles.title4)
            Text(
                stringResource(if (active) R.string.pet_model_applied else R.string.pet_model_format),
                color = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2,
            )
        }
    }
}
