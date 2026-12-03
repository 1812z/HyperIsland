package io.github.hyperisland.pet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionButton
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.imageVector
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Battery
import top.yukonga.miuix.kmp.icon.symbol.GameConsole
import top.yukonga.miuix.kmp.icon.symbol.Pet
import top.yukonga.miuix.kmp.icon.symbol.Sleep
import top.yukonga.miuix.kmp.icon.symbol.Smile
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DenStatusCard(state: CatState, careMessage: Int) {
    val (description, glyph) = when {
        state.fullness < 25 -> R.string.pet_mood_hungry to DenGlyph.Food
        state.energy < 25 -> R.string.pet_mood_tired to DenGlyph.Rest
        state.mood < 30 -> R.string.pet_mood_lonely to DenGlyph.Bond
        state.mood >= 80 -> R.string.pet_mood_happy to DenGlyph.Mood
        else -> R.string.cat_den_home to DenGlyph.Paw
    }
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            DenGlyphBadge(glyph)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.pet_den_status_title), style = MiuixTheme.textStyles.body2)
                Text(
                    stringResource(if (careMessage != 0) careMessage else description),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

@Composable
internal fun DenCareControls(state: CatState, enabled: Boolean, onCare: (CatCare) -> Unit) {
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DenMetric(R.string.cat_den_fullness, state.fullness, DenGlyph.Food, Modifier.weight(1f))
                    DenMetric(R.string.cat_den_mood, state.mood, DenGlyph.Mood, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DenMetric(R.string.pet_care_energy, state.energy, DenGlyph.Energy, Modifier.weight(1f))
                    DenMetric(R.string.cat_den_affection, state.affection, DenGlyph.Bond, Modifier.weight(1f))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                CatCare.entries.forEach { action ->
                    val glyph = when (action) {
                        CatCare.Feed -> DenGlyph.Food
                        CatCare.Play -> DenGlyph.Game
                        CatCare.Pet -> DenGlyph.Paw
                        CatCare.Rest -> DenGlyph.Rest
                    }
                    AppActionButton(
                        onClick = { onCare(action) },
                        modifier = Modifier.weight(1f),
                        enabled = enabled,
                        minWidth = 0.dp,
                        minHeight = 68.dp,
                        cornerRadius = 15.dp,
                        insideMargin = PaddingValues(horizontal = 2.dp, vertical = 6.dp),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            DenGlyphBadge(glyph)
                            Text(
                                stringResource(action.label()),
                                style = MiuixTheme.textStyles.body2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DenMetric(label: Int, value: Int, glyph: DenGlyph, modifier: Modifier) {
    val accent = glyph.accent()
    val track = accent.copy(alpha = 0.16f)
    Column(
        modifier.background(accent.copy(alpha = 0.07f), RoundedCornerShape(14.dp)).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            DenGlyphBadge(glyph)
            Column {
                Text(
                    stringResource(label),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.cat_den_level, value),
                    color = accent,
                    style = MiuixTheme.textStyles.body2,
                    maxLines = 1,
                )
            }
        }
        Canvas(Modifier.fillMaxWidth().height(4.dp).progressSemantics(value / 100f)) {
            val radius = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = radius)
            drawRoundRect(accent, size = Size(size.width * value / 100f, size.height), cornerRadius = radius)
        }
    }
}

private enum class DenGlyph(val day: Color, val night: Color) {
    Food(Color(0xffa95022), Color(0xffffaa70)),
    Mood(Color(0xff247858), Color(0xff74dcb0)),
    Energy(Color(0xff5155ab), Color(0xffb5b2ff)),
    Bond(Color(0xffad3f66), Color(0xffff99b8)),
    Game(Color(0xff236f9e), Color(0xff82cef8)),
    Paw(Color(0xffad3f66), Color(0xffff99b8)),
    Rest(Color(0xff704da5), Color(0xffcfafff)),
}

@Composable
private fun DenGlyph.accent(): Color =
    if (MiuixTheme.colorScheme.background.luminance() < 0.45f) night else day

@Composable
private fun DenGlyphBadge(glyph: DenGlyph) {
    val ink = glyph.accent()
    val icon = when (glyph) {
        DenGlyph.Mood -> MiuixIcons.Symbol.Smile.imageVector
        DenGlyph.Energy -> MiuixIcons.Symbol.Battery.imageVector
        DenGlyph.Game -> MiuixIcons.Symbol.GameConsole.imageVector
        DenGlyph.Paw -> MiuixIcons.Symbol.Pet.imageVector
        DenGlyph.Rest -> MiuixIcons.Symbol.Sleep.imageVector
        DenGlyph.Food, DenGlyph.Bond -> null
    }
    Box(
        Modifier.size(30.dp).background(ink.copy(alpha = 0.16f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = ink)
        } else {
            Canvas(Modifier.size(21.dp)) {
                scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
                    val path = Path()
                    if (glyph == DenGlyph.Food) {
                        drawCircle(ink.copy(alpha = 0.73f), 2.4f, Offset(6.5f, 8.5f))
                        drawCircle(ink, 2.4f, Offset(12f, 6.5f))
                        drawCircle(ink.copy(alpha = 0.73f), 2.4f, Offset(17.5f, 8.5f))
                        path.moveTo(2f, 11f)
                        path.lineTo(22f, 11f)
                        path.cubicTo(21.2f, 17f, 18.3f, 21f, 12f, 21f)
                        path.cubicTo(5.7f, 21f, 2.8f, 17f, 2f, 11f)
                    } else {
                        path.moveTo(12f, 21f)
                        path.cubicTo(9f, 18.7f, 2.1f, 13f, 2.1f, 8.6f)
                        path.cubicTo(2.1f, 2.8f, 9.3f, 1.7f, 12f, 6.5f)
                        path.cubicTo(14.7f, 1.7f, 21.9f, 2.8f, 21.9f, 8.6f)
                        path.cubicTo(21.9f, 13f, 15f, 18.7f, 12f, 21f)
                    }
                    path.close()
                    drawPath(path, ink)
                }
            }
        }
    }
}
