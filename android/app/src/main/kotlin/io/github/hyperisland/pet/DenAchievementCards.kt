package io.github.hyperisland.pet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppActionTextButton
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.AppDialog
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.Date

private data class DenAchievement(val title: Int, val details: Int, val event: DenEvent? = null)

private val adoptionBadge = DenAchievement(R.string.pet_achievement_adopt, R.string.pet_achievement_adopt_details)
private val bondBadge = DenAchievement(R.string.pet_achievement_bond, R.string.pet_achievement_bond_details)
private val denBadges = listOf(adoptionBadge, bondBadge) + DenEvent.entries.map { DenAchievement(it.badge, it.details, it) }

@Composable
internal fun DenAchievementCards(achievements: DenAchievements) {
    var openedIndex by rememberSaveable { mutableStateOf(0) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    fun record(achievement: DenAchievement) = when (achievement) {
        adoptionBadge -> achievements.adoption
        bondBadge -> achievements.bond
        else -> achievements.events[achievement.event]
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        denBadges.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { achievement ->
                    val unlocked = record(achievement) != null
                    AppCard(
                        modifier = Modifier.weight(1f).heightIn(min = 170.dp),
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 16.dp),
                        onClick = {
                            openedIndex = denBadges.indexOf(achievement)
                            showDetails = true
                        },
                    ) {
                        Column(
                            Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            val event = achievement.event
                            if (event != null && unlocked) DenEventBadge(event) else DenAchievementBadge(achievement, unlocked)
                            Text(
                                stringResource(if (unlocked) achievement.title else R.string.pet_achievement_unknown),
                                style = MiuixTheme.textStyles.title3,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                stringResource(if (unlocked) achievement.details else R.string.pet_achievement_hidden),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
    denBadges[openedIndex].let { achievement ->
        val record = record(achievement)
        val context = LocalContext.current
        val missing = stringResource(if (record == null) R.string.pet_achievement_locked else R.string.pet_achievement_unrecorded)
        val date = record?.timeMillis?.let(::Date)
        val earnedAt = date?.let {
            val day = android.text.format.DateFormat.getMediumDateFormat(context).format(it)
            val time = android.text.format.DateFormat.getTimeFormat(context).format(it)
            "$day $time"
        }
        AppDialog(
            show = showDetails,
            title = stringResource(if (record == null) R.string.pet_achievement_unknown else achievement.title),
            summary = stringResource(if (record == null) R.string.pet_achievement_hidden else achievement.details),
            onDismissRequest = { showDetails = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AchievementDetail(R.string.pet_achievement_time, earnedAt ?: missing)
                AchievementDetail(R.string.pet_achievement_pet, record?.petName ?: missing)
                AppActionTextButton(
                    text = stringResource(R.string.close),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showDetails = false },
                )
            }
        }
    }
}

@Composable
private fun AchievementDetail(label: Int, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(stringResource(label), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(value, style = MiuixTheme.textStyles.body1)
    }
}

@Composable
private fun DenAchievementBadge(achievement: DenAchievement, unlocked: Boolean) {
    val (light, rich) = when {
        !unlocked -> Color(0xffe3e6ed) to Color(0xff8793a9)
        achievement == adoptionBadge -> Color(0xffffe8a2) to Color(0xffc77736)
        else -> Color(0xffffe2ed) to Color(0xffbd537b)
    }
    Canvas(Modifier.size(76.dp)) {
        scale(size.width / 80f, size.height / 80f, pivot = Offset.Zero) {
            val ribbon = Path().apply {
                moveTo(23f, 50f)
                lineTo(13f, 73f)
                lineTo(23f, 70f)
                lineTo(30f, 77f)
                lineTo(40f, 59f)
                lineTo(50f, 77f)
                lineTo(57f, 70f)
                lineTo(67f, 73f)
                lineTo(57f, 50f)
                close()
            }
            drawPath(ribbon, Brush.verticalGradient(listOf(light, rich), startY = 44f, endY = 78f))
            val center = Offset(40f, 34f)
            drawCircle(rich.copy(alpha = 0.28f), 30f, center + Offset(0f, 2.5f))
            drawCircle(Brush.verticalGradient(listOf(light, rich), startY = 5f, endY = 64f), 30f, center)
            drawCircle(Brush.verticalGradient(listOf(light, Color.White.copy(alpha = 0.46f)), startY = 60f, endY = 8f), 24f, center)
            drawCircle(Color.White.copy(alpha = 0.66f), 26.5f, center, style = Stroke(1.2f))
            drawCircle(rich.copy(alpha = 0.45f), 22f, center, style = Stroke(0.8f))
            when {
                !unlocked -> drawBadgeQuestion(rich)
                achievement == adoptionBadge -> drawBadgeHome(rich)
                else -> drawBadgeHeart(rich)
            }
        }
    }
}

private fun DrawScope.drawBadgeQuestion(ink: Color) {
    val mark = Path().apply {
        moveTo(33f, 28f)
        cubicTo(34f, 19f, 49f, 20f, 48f, 29f)
        cubicTo(47f, 34f, 40f, 34f, 40f, 39f)
    }
    drawPath(mark, ink, style = Stroke(3.8f, cap = StrokeCap.Round))
    drawCircle(ink, 2f, Offset(40f, 46f))
}

private fun DrawScope.drawBadgeHome(ink: Color) {
    val home = Path().apply {
        moveTo(26f, 34f)
        lineTo(40f, 22f)
        lineTo(54f, 34f)
        lineTo(51f, 34f)
        lineTo(51f, 48f)
        lineTo(29f, 48f)
        lineTo(29f, 34f)
        close()
    }
    drawPath(home, ink)
    drawOval(Color(0xffffecd3), Offset(36.5f, 39f), Size(7f, 5f))
    drawCircle(Color(0xffffecd3), 1.4f, Offset(36f, 37f))
    drawCircle(Color(0xffffecd3), 1.4f, Offset(40f, 35.5f))
    drawCircle(Color(0xffffecd3), 1.4f, Offset(44f, 37f))
}

private fun DrawScope.drawBadgeHeart(ink: Color) {
    val heart = Path().apply {
        moveTo(40f, 49f)
        cubicTo(34f, 45f, 25f, 38f, 25f, 31f)
        cubicTo(25f, 22f, 35f, 22f, 40f, 28f)
        cubicTo(45f, 22f, 55f, 22f, 55f, 31f)
        cubicTo(55f, 38f, 46f, 45f, 40f, 49f)
        close()
    }
    drawPath(heart, Brush.verticalGradient(listOf(Color(0xffee90a8), ink), startY = 23f, endY = 49f))
    drawLine(Color(0xfffff0f3), Offset(33f, 31f), Offset(35f, 29f), 2.8f, StrokeCap.Round)
}
