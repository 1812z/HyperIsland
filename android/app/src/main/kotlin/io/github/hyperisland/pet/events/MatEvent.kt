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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal object MatEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.15f, y = 0.855f)
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(0.86f, run.y)
        actor.opening.furniture = DenFurniture.Mat
        return coroutineScope {
            val corner = launch {
                repeat(3) {
                    animate(0.12f, 0.36f, animationSpec = tween(380)) { t, _ -> actor.opening.fraction = t }
                    animate(0.36f, 0.12f, animationSpec = tween(420)) { t, _ -> actor.opening.fraction = t }
                    delay(780)
                }
            }
            run.awaitInput(12_000).also { corner.cancel() }
        }
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        actor.perform(PetMotion.Wave)
        animate(actor.opening.fraction, 1f, animationSpec = tween(510)) { t, _ -> actor.opening.fraction = t }
        animate(0.02f, 1f, animationSpec = tween(580)) { t, _ -> run.progress = t }
        actor.lookAtEvent(0.78f, 0.92f)
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        if (run.progress <= 0f) return
        val t = run.progress
        drawDenTreasure(run.treasure ?: if (run.variant) DenTreasure.Ball else DenTreasure.Cap,
            Offset(size.width * (0.86f - t * 0.08f), size.height * (0.83f + t * 0.087f)))
    }
}
