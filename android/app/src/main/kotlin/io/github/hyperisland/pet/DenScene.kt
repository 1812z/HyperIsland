package io.github.hyperisland.pet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.imageVector
import io.github.hyperisland.compose.theme.LocalCardGlassSettings
import io.github.hyperisland.compose.theme.isGlassEnabled
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Back
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.LocalTime

internal const val DEN_FLOOR_TOP = 0.69f
internal const val DEN_GROUND_BACK = 0.755f
internal const val DEN_GROUND_FRONT = 0.865f
internal const val DEN_FLOOR = (DEN_GROUND_BACK + DEN_GROUND_FRONT) / 2f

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
) {
    val dark = MiuixTheme.colorScheme.background.luminance() < 0.45f
    val ink = if (dark) Color(0xffffe6dd) else Color(0xff4b312d)
    val glass = isGlassEnabled(LocalCardGlassSettings.current)
    val backdrop = if (glass) rememberLayerBackdrop() else null
    val shape = RoundedCornerShape(26.dp)
    val hasSwitchers = onPrevious != null && onNext != null
    val minuteOfDay by produceState(localMinuteOfDay()) {
        while (true) {
            value = localMinuteOfDay()
            delay(60_000L - System.currentTimeMillis().mod(60_000L))
        }
    }
    Box(Modifier.fillMaxWidth().height(256.dp).clip(shape)) {
        Canvas(Modifier.matchParentSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
            drawDenRoom(dark, minuteOfDay)
        }
        if (model != null) key(model.id) {
            DenPetStage(
                sprite, state, reaction, reactionId, previewPaused, onPet,
                careAnimation = careAnimation,
                onCareAnimationFinished = onCareAnimationFinished,
                sidePadding = if (hasSwitchers) 55.dp else 20.dp,
                modifier = Modifier.matchParentSize(),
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
            }
        }
        if (onPrevious != null && onNext != null) {
            DenIconButton(MiuixIcons.Symbol.Back.imageVector, stringResource(R.string.pet_den_previous),
                ink, backdrop, Modifier.align(Alignment.CenterStart).padding(start = 10.dp), onClick = onPrevious)
            DenIconButton(MiuixIcons.Symbol.Next.imageVector, stringResource(R.string.pet_den_next),
                ink, backdrop, Modifier.align(Alignment.CenterEnd).padding(end = 10.dp), onClick = onNext)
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

private fun DrawScope.drawDenRoom(dark: Boolean, minuteOfDay: Int) {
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
    drawDenWindow(window, Size(size.width * 0.28f, size.height * 0.36f), sky, minuteOfDay, dark)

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
