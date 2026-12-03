package io.github.hyperisland.pet

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionButton
import io.github.hyperisland.compose.component.LocalWallpaperCardBackdrop
import io.github.hyperisland.compose.component.glassPill
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.compose.theme.LocalCardGlassSettings
import io.github.hyperisland.compose.theme.isGlassEnabled
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val DEN_FLOOR_TOP = 0.69f
internal const val DEN_GROUND_BACK = 0.715f
internal const val DEN_GROUND_FRONT = 0.975f
internal const val DEN_FLOOR = 0.81f

@Composable
internal fun DenScene(
    model: PetModel?,
    sprite: PetAtlas?,
    state: CatState?,
    reaction: PetMotion?,
    previewPaused: Boolean,
    reactionId: Int,
    onPet: (head: Boolean) -> Unit,
    careAnimation: DenCareAnimation?,
    onCareAnimationFinished: (DenCareAnimation) -> Unit,
    onPrevious: (() -> Unit)?,
    onNext: (() -> Unit)?,
    room: DenRoom,
    viewedRoom: DenRoom,
    destinationRoom: DenRoom?,
    onRoomSelected: (DenRoom) -> Unit,
    onRoomReached: (DenRoom) -> Unit,
    encounter: DenEncounter?,
    onEncounterDone: (DenEncounter, Boolean) -> Unit,
) {
    val dark = MiuixTheme.colorScheme.background.luminance() < 0.45f
    val ink = if (dark) Color(0xffffe6dd) else Color(0xff4b312d)
    val glass = isGlassEnabled(LocalCardGlassSettings.current)
    val backdrop = if (glass) rememberLayerBackdrop() else null
    val furnitureOpening = remember(model?.id) { DenFurnitureOpening() }
    val shape = RoundedCornerShape(26.dp)
    val minuteOfDay by produceState(localMinuteOfDay()) {
        while (true) {
            value = localMinuteOfDay()
            delay(60_000L - System.currentTimeMillis().mod(60_000L))
        }
    }
    val selectRoom by rememberUpdatedState(onRoomSelected)
    val arrival = remember { Animatable(0f) }
    var previousRoom by remember { mutableStateOf(viewedRoom) }
    LaunchedEffect(viewedRoom) {
        val from = previousRoom
        previousRoom = viewedRoom
        if (from != viewedRoom) {
            arrival.snapTo(if (viewedRoom.ordinal > from.ordinal) 1f else -1f)
            arrival.animateTo(0f, tween(290))
        }
    }
    val arriving = Modifier.graphicsLayer {
        translationX = size.width * arrival.value
    }
    val canBrowse = careAnimation == null
    val browse = if (canBrowse) Modifier.pointerInput(viewedRoom) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                if (abs(distance) >= 28.dp.toPx()) {
                    val rooms = (abs(distance) / (size.width * 0.32f)).roundToInt().coerceAtLeast(1)
                    val next = viewedRoom.ordinal + if (distance < 0f) rooms else -rooms
                    selectRoom(DenRoom.entries[next.coerceIn(DenRoom.entries.indices)])
                }
            },
        ) { change, delta ->
            distance += delta
            change.consume()
        }
    } else Modifier
    Column {
        Box(Modifier.fillMaxWidth().height(256.dp).clip(shape).then(browse)) {
            AnimatedContent(
                targetState = viewedRoom,
                modifier = Modifier.matchParentSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
                transitionSpec = {
                    val direction = if (targetState.ordinal > initialState.ordinal) 1 else -1
                    slideInHorizontally(tween(290)) { it * direction } togetherWith
                        slideOutHorizontally(tween(290)) { -it * direction }
                },
                label = "den-room",
            ) { shown ->
                Canvas(Modifier.fillMaxWidth().height(256.dp)) {
                    drawDenRoom(dark, minuteOfDay, shown)
                    drawRoomFurniture(
                        shown, dark, furnitureOpening,
                        drawBox = sprite == null || room != viewedRoom || shown != viewedRoom,
                        bowlServed = encounter?.takeIf { it.event == DenEvent.Bowl }?.accent ?: 0f,
                        bowlHidden = careAnimation?.action == CatCare.Feed && room == shown && destinationRoom == null,
                    )
                }
            }
            if (model != null) key(model.id) {
                DenPetStage(
                    sprite, state, reaction, reactionId, previewPaused, onPet,
                    careAnimation = careAnimation,
                    onCareAnimationFinished = onCareAnimationFinished,
                    modifier = Modifier.matchParentSize().then(arriving),
                    room = room,
                    viewedRoom = viewedRoom,
                    furnitureOpening = furnitureOpening,
                    destinationRoom = destinationRoom,
                    onRoomReached = onRoomReached,
                    encounter = encounter,
                    onEncounterDone = onEncounterDone,
                    dark = dark,
                )
            }
            Column(Modifier.align(Alignment.TopStart).padding(start = 20.dp, top = 18.dp, end = 20.dp)) {
                Text(
                    state?.nickname ?: model?.name ?: stringResource(R.string.pet_model_none), color = ink,
                    style = MiuixTheme.textStyles.title3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (model == null) {
                    Text(
                        stringResource(R.string.pet_model_empty_hint),
                        color = ink.copy(alpha = 0.86f),
                        style = MiuixTheme.textStyles.body2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (encounter != null && encounter.event.room == room && room == viewedRoom && encounter.phase in 1..3) {
                    val caption = if (encounter.phase == 3) encounter.event.badge else encounter.event.clue
                    Text(stringResource(caption), color = ink, style = MiuixTheme.textStyles.body2,
                        modifier = Modifier.padding(top = 4.dp).background(
                            (if (dark) Color(0xff382b42) else Color(0xfffff5e8)).copy(alpha = 0.91f),
                            RoundedCornerShape(10.dp),
                        ).padding(horizontal = 8.dp, vertical = 3.dp))
                }
            }
            if (onPrevious != null && onNext != null) {
                DenIconButton(MiuixIcons.Symbol.Back.imageVector, stringResource(R.string.pet_den_previous),
                    ink, backdrop, Modifier.align(Alignment.CenterStart).padding(start = 10.dp), onClick = onPrevious)
                DenIconButton(MiuixIcons.Symbol.Next.imageVector, stringResource(R.string.pet_den_next),
                    ink, backdrop, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp), onClick = onNext)
            }
        }
        DenRoomPicker(viewedRoom, canBrowse, onRoomSelected)
    }
}

@Composable
private fun DenRoomPicker(room: DenRoom, enabled: Boolean, onRoomSelected: (DenRoom) -> Unit) {
    val settings = LocalCardGlassSettings.current
    val glass = isGlassEnabled(settings) && isRuntimeShaderSupported()
    val wallpaper = LocalWallpaperCardBackdrop.current.takeIf { glass }
    val underlay = if (glass && wallpaper == null) rememberLayerBackdrop() else null
    val backdrop = wallpaper ?: underlay
    val scheme = MiuixTheme.colorScheme
    val radius = 12.dp
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (underlay != null) {
            Canvas(Modifier.matchParentSize().clip(RoundedCornerShape(radius)).layerBackdrop(underlay)) {
                drawRect(Brush.horizontalGradient(listOf(
                    scheme.surfaceContainerHigh,
                    lerp(scheme.surfaceContainerHigh, scheme.primary, 0.15f),
                    scheme.surfaceContainerHigh,
                )))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DenRoom.entries.forEach { place ->
                val active = room == place
                val colors = when {
                    backdrop != null -> ButtonDefaults.buttonColors(
                        color = if (active) scheme.primary.copy(alpha = 0.18f) else Color.Transparent,
                        disabledColor = if (active) scheme.primary.copy(alpha = 0.08f) else Color.Transparent,
                        contentColor = if (active) scheme.primary else scheme.onSurface,
                    )
                    active -> ButtonDefaults.buttonColorsPrimary()
                    else -> null
                }
                val material = if (backdrop != null) Modifier.glassPill(backdrop, radius, settings) else Modifier
                AppActionButton(
                    onClick = { onRoomSelected(place) },
                    modifier = Modifier.weight(1f).then(material).semantics { selected = active },
                    enabled = enabled,
                    colors = colors,
                    cornerRadius = radius,
                    minWidth = 0.dp,
                    minHeight = 40.dp,
                    insideMargin = PaddingValues(horizontal = 3.dp),
                    glassEnabled = false,
                ) {
                    Text(stringResource(place.label), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MiuixTheme.textStyles.body2)
                }
            }
        }
    }
}

@Composable
private fun DenIconButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    backdrop: Backdrop?,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val content: @Composable () -> Unit = { Icon(icon, label, modifier = Modifier.size(18.dp), tint = tint) }
    if (backdrop != null) {
        GlassIconButton(
            onClick = onClick,
            modifier = modifier,
            backdrop = backdrop,
            inheritTopBarMaterial = false,
            size = 44.dp,
            content = content,
        )
    } else {
        IconButton(
            onClick = onClick,
            modifier = modifier,
            minWidth = 44.dp,
            minHeight = 44.dp,
            cornerRadius = 22.dp,
            backgroundColor = if (tint.luminance() > 0.5f) Color(0xff422f38).copy(alpha = 0.82f)
            else Color(0xfffff7ef).copy(alpha = 0.86f),
            content = content,
        )
    }
}

private fun localMinuteOfDay(): Int = LocalTime.now().let { it.hour * 60 + it.minute }

private fun DrawScope.drawDenRoom(dark: Boolean, minuteOfDay: Int, room: DenRoom) {
    val wall = if (dark) listOf(Color(0xff2b233a), Color(0xff6d4855))
    else listOf(Color(0xffffefe1), Color(0xffefbca9))
    val floor = if (dark) listOf(Color(0xff563a48), Color(0xff352936))
    else listOf(Color(0xffe4ad92), Color(0xffcf917d))
    val floorTop = size.height * DEN_FLOOR_TOP
    val window = Offset(size.width * 0.60f, size.height * 0.22f)
    val sky = denSkyAt(minuteOfDay)
    drawRect(Brush.verticalGradient(wall, endY = floorTop))
    drawRect(Brush.radialGradient(
        listOf(sky.horizon.copy(alpha = if (dark) 0.25f else 0.44f), Color.Transparent),
        center = window + Offset(size.width * 0.14f, size.height * 0.16f),
        radius = size.width * 0.45f,
    ))
    drawRect(
        Brush.verticalGradient(floor, startY = floorTop, endY = size.height),
        topLeft = Offset(0f, floorTop),
        size = Size(size.width, size.height - floorTop),
    )
    drawRect(
        color = floor.last().copy(alpha = if (dark) 0.66f else 0.36f),
        topLeft = Offset(0f, floorTop - 4.dp.toPx()),
        size = Size(size.width, 4.dp.toPx()),
    )
    drawLine(wall.first().copy(alpha = 0.60f), Offset(0f, floorTop - 4.dp.toPx()),
        Offset(size.width, floorTop - 4.dp.toPx()), 1.dp.toPx())
    for (index in -2..2) {
        drawLine(
            floor.last().copy(alpha = 0.36f),
            Offset(size.width * (0.5f + index * 0.18f), floorTop),
            Offset(size.width * (0.5f + index * 0.30f), size.height),
            1.dp.toPx(),
        )
    }
    if (room == DenRoom.Window) {
        drawDenWindow(window, Size(size.width * 0.28f, size.height * 0.36f), sky, minuteOfDay, dark)
    }

    if (room != DenRoom.Living) return
    val bedTop = size.height * DEN_FLOOR - 7.dp.toPx()
    val rug = Size(size.width * 0.70f, 38.dp.toPx())
    val rugPos = Offset((size.width - rug.width) / 2, bedTop)
    drawOval(floor.last().copy(alpha = 0.48f), rugPos + Offset(0f, 4.dp.toPx()), rug)
    drawOval(if (dark) Color(0xff986572) else Color(0xfff6d0ba), rugPos, rug)
    val inner = 5.dp.toPx()
    drawOval(if (dark) Color(0xffb47c83) else Color(0xffffe6d0),
        rugPos + Offset(inner, inner), Size(rug.width - inner * 2, rug.height - inner * 2))
    drawOval(
        if (dark) Color(0xffc99598) else Color(0xfffff2e3),
        rugPos + Offset(inner * 1.6f, inner * 1.6f),
        Size(rug.width - inner * 3.2f, rug.height - inner * 3.2f),
        style = Stroke(1.dp.toPx()),
    )
}
