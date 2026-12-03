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
import io.github.hyperisland.pet.DenFurniture
import io.github.hyperisland.pet.DenTreasure

internal object DoorEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.opening.furniture = DenFurniture.Door
        repeat(2) {
            animate(0f, 0.035f, animationSpec = tween(120)) { t, _ -> actor.opening.fraction = t }
            animate(0.035f, 0f, animationSpec = tween(120)) { t, _ -> actor.opening.fraction = t }
            delay(160)
        }
        actor.approachEvent(0.49f, y = 0.75f)
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(0.83f, 0.48f)
        return run.awaitInput(12_000)
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        animate(0f, 1f, animationSpec = tween(720)) { t, _ -> actor.opening.fraction = t }
        delay(260)
        if (run.variant) {
            animate(0.02f, 1f, animationSpec = tween(820)) { t, _ -> run.progress = t }
            actor.jumpTo(0.54f, 0.89f)
        } else {
            actor.lookAround()
            actor.question = true
        }
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        if (run.progress <= 0f) return
        val t = run.progress
        drawDenTreasure(DenTreasure.Ball,
            Offset(size.width * (0.78f - 0.17f * t), size.height * (0.694f + 0.20f * t)))
    }

    override fun DrawScope.drawOverlay(run: DenEncounter) {
        if (run.acceptingInput) drawDenHint(Offset(size.width * 0.815f, size.height * 0.47f), 14.dp.toPx())
    }
}
