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
import io.github.hyperisland.pet.CatCare

internal object BowlEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.13f, y = run.y)
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(run.x, run.y)
        delay(700)
        return run.awaitInput(12_000)
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        val hungry = (run.debugState ?: state?.fullness ?: 100) < 45
        if (hungry && (run.debugState != null || state?.onCooldown(CatCare.Feed) != true)) {
            actor.approachEvent(run.x - 0.09f, y = run.y)
            run.accent = 1f
            actor.perform(PetMotion.Eat)
            actor.lookAtEvent(run.x, run.y)
            repeat(4) {
                delay(330)
                run.accent -= 0.25f
            }
            run.progress = 1f
        } else {
            actor.perform(PetMotion.Review)
            actor.lookAtEvent(run.x, run.y)
            delay(620)
            actor.approachEvent(0.46f, y = 0.89f)
            actor.perform(PetMotion.Wait)
        }
    }

    override fun DrawScope.drawOverlay(run: DenEncounter) {
        if (run.acceptingInput) drawDenHint(Offset(size.width * run.x, size.height * run.y), 19.dp.toPx())
    }
}
