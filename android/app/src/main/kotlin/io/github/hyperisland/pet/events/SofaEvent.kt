package io.github.hyperisland.pet.events

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.github.hyperisland.pet.CatState
import io.github.hyperisland.pet.DenEncounter
import io.github.hyperisland.pet.DenPetActor
import io.github.hyperisland.pet.PetMotion
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.Brush
import io.github.hyperisland.pet.DenFurniture
import io.github.hyperisland.pet.DenTreasure
import io.github.hyperisland.pet.drawDenProp
import io.github.hyperisland.pet.DenProp

internal object SofaEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.09f, y = 0.765f)
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(run.x, run.y)
        delay(650)
        run.phase = 2
        return run.awaitInput(12_000)
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        actor.perform(PetMotion.Wave)
        animate(0f, 1f, animationSpec = tween(700)) { t, _ -> run.progress = t }
        actor.lookAtEvent(run.x + 0.15f, 0.85f)
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        if (run.phase == 3 && run.progress > 0f) {
            val t = run.progress
            val point = Offset(size.width * (DenFurniture.Sofa.x + 0.15f * t), size.height * (0.727f + 0.12f * t))
            drawDenTreasure(if (run.variant) DenTreasure.Ball else DenTreasure.Cap, point)
        }
    }

    override fun DrawScope.drawOverlay(run: DenEncounter) {
        if (run.phase == 2) drawDenHint(Offset(size.width * run.x, size.height * run.y), 17.dp.toPx())
    }
}

internal fun DrawScope.drawTreasureCap(point: Offset, radius: Float) {
    val center = point - Offset(0f, radius * 0.20f)
    drawOval(Color(0xff4e3442).copy(alpha = 0.23f),
        point - Offset(radius * 0.46f, 0f), Size(radius * 0.92f, radius * 0.24f))
    drawCircle(Color(0xff9c5a3d), radius * 0.41f, center + Offset(0f, radius * 0.09f))
    drawCircle(Brush.radialGradient(listOf(Color(0xffffe19a), Color(0xffcf793d)), center, radius * 0.43f),
        radius * 0.41f, center)
    drawCircle(DenCream.copy(alpha = 0.83f), radius * 0.18f, center)
    repeat(12) { index ->
        val angle = index * kotlin.math.PI / 6
        val direction = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
        drawLine(Color(0xffa65834), center + direction * (radius * 0.33f),
            center + direction * (radius * 0.40f), radius * 0.035f)
    }
}

internal fun DrawScope.drawDenHint(point: Offset, radius: Float) {
    drawCircle(DenCream, radius * 0.13f, point - Offset(radius * 0.30f, radius * 0.20f))
    drawCircle(DenCream.copy(alpha = 0.5f), radius * 0.07f, point + Offset(radius * 0.25f, -radius * 0.44f))
}

internal fun DrawScope.drawDenTreasure(treasure: DenTreasure, point: Offset) {
    if (treasure == DenTreasure.Ball) {
        drawDenProp(DenProp.Ball, point, 0f, 0, 0L)
    } else drawTreasureCap(point, 20.dp.toPx())
}
