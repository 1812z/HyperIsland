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

internal object SunEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        animate(0f, 1f, animationSpec = tween(740)) { t, _ -> run.accent = t }
        actor.approachEvent(run.x - 0.12f, y = run.y)
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(run.x, run.y)
        if (!run.awaitInput(12_000)) return false
        val target = if (run.variant) 0.81f else 0.52f
        run.phase = 2
        animate(run.x, target, animationSpec = tween(1050)) { x, _ ->
            run.x = x
            actor.lookAtEvent(x, run.y)
        }
        if ((run.debugState ?: state?.energy ?: 0) < 45) {
            actor.approachEvent(run.x, y = run.y)
            actor.perform(PetMotion.Sleep)
        } else actor.jumpTo(run.x, run.y)
        return true
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        if (run.phase == 4) return
        val center = Offset(size.width * run.x, size.height * run.y)
        val w = 46.dp.toPx()
        val h = 20.dp.toPx()
        val light = Path().apply {
            moveTo(center.x - w * 0.54f, center.y - h)
            lineTo(center.x + w * 0.67f, center.y - h)
            lineTo(center.x + w, center.y + h)
            lineTo(center.x - w, center.y + h)
            close()
        }
        drawPath(light, Brush.verticalGradient(listOf(Color(0xffffdf89), Color(0xfffff1ba)),
            startY = center.y - h, endY = center.y + h), alpha = 0.70f * run.accent)
        drawLine(Color(0xffb17a60).copy(alpha = 0.21f * run.accent),
            center + Offset(w * 0.06f, -h), center + Offset(-w * 0.08f, h), 3.dp.toPx())
        drawLine(Color(0xffb17a60).copy(alpha = 0.17f * run.accent),
            center + Offset(-w * 0.77f, 0f), center + Offset(w * 0.82f, 0f), 2.dp.toPx())
    }
}
