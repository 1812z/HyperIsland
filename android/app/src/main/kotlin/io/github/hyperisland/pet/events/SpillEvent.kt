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
import androidx.compose.ui.graphics.drawscope.clipRect
import io.github.hyperisland.pet.DenEventInput

internal object SpillEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.04f, y = run.y)
        run.footprintCount = if (run.variant) 3 else 2
        actor.perform(PetMotion.Failed)
        delay(330)
        repeat(run.footprintCount) { i ->
            actor.approachEvent(run.x - 0.07f - i * 0.052f, hurry = true, y = run.y + i * 0.019f)
            run.accent = (i + 1).toFloat()
        }
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(run.x, run.y)
        return run.awaitInput(16_000) { it == DenEventInput.Swipe }
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        actor.perform(PetMotion.Wave)
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        val point = Offset(size.width * run.x, size.height * run.y)
        val u = 1.dp.toPx()
        val cup = point + Offset(36 * u, -12 * u)
        drawOval(Color(0xff513f58).copy(alpha = 0.19f), cup + Offset(-9 * u, 4 * u), Size(25 * u, 7 * u))
        drawRoundRect(Color(0xff7395aa), cup - Offset(8 * u, 5 * u), Size(24 * u, 12 * u),
            androidx.compose.ui.geometry.CornerRadius(4 * u))
        drawOval(Color(0xffd4e8ea), cup - Offset(10 * u, 5 * u), Size(8 * u, 12 * u))
        drawOval(Color(0xff557887), cup - Offset(9 * u, 3 * u), Size(5 * u, 8 * u))
        if (run.progress < 1f && run.phase in 1..2) {
            val puddle = Path().apply {
                moveTo(point.x - 42 * u, point.y + 3 * u)
                cubicTo(point.x - 46 * u, point.y - 5 * u, point.x - 15 * u, point.y - 11 * u, point.x + 5 * u, point.y - 6 * u)
                cubicTo(point.x + 15 * u, point.y - 4 * u, point.x + 28 * u, point.y - 9 * u, cup.x - 8 * u, cup.y + 6 * u)
                cubicTo(point.x + 23 * u, point.y + 15 * u, point.x - 21 * u, point.y + 9 * u, point.x - 42 * u, point.y + 3 * u)
                close()
            }
            val water = Brush.verticalGradient(listOf(Color(0xffbadbe9), Color(0xff6b9cb8)),
                startY = point.y - 11 * u, endY = point.y + 13 * u)
            repeat(5) { strip ->
                val left = (point.x + (-46 + strip * 15) * u).coerceIn(0f, size.width)
                val right = (point.x + (if (strip == 4) 31 else -31 + strip * 15) * u)
                    .coerceIn(left, size.width)
                if (run.wipedSections and (1L shl strip) == 0L) {
                    clipRect(left = left, right = right) { drawPath(puddle, water, alpha = 0.85f) }
                }
            }
        }
        repeat(run.accent.toInt()) { step ->
            val footprint = Offset(size.width * (run.x - 0.07f - step * 0.052f),
                size.height * (run.y + step * 0.019f))
            val blue = Color(0xff538aa8).copy(alpha = 0.39f)
            drawCircle(blue, 3 * u, footprint)
            repeat(3) { toe -> drawCircle(blue, u, footprint + Offset((toe - 1) * 2.7f * u, -4.2f * u)) }
        }
    }
}
