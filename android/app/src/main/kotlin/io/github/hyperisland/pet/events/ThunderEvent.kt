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
import androidx.compose.ui.graphics.drawscope.clipRect
import io.github.hyperisland.pet.DenEventInput
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal object ThunderEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.06f, y = 0.75f)
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(0.76f, 0.32f)
        delay(550)
        coroutineScope {
            launch {
                run.accent = 1f
                animate(1f, 0f, animationSpec = tween(280)) { t, _ -> run.accent = t }
                delay(140)
                animate(0.48f, 0f, animationSpec = tween(180)) { t, _ -> run.accent = t }
            }
            actor.perform(PetMotion.Failed)
            delay(440)
        }
        run.x = if (run.knowsThunder) 0.47f else 0.38f
        run.phase = 2
        actor.approachEvent(run.x, hurry = true, y = 0.72f)
        actor.perform(PetMotion.Wait)
        delay(if (run.knowsThunder) 360 else 900)
        return run.awaitInput(14_000) { it == DenEventInput.Pet || it == DenEventInput.Tap }
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        actor.perform(PetMotion.Review)
        actor.lookAtEvent(0.51f, 0.79f)
        delay(580)
        actor.approachEvent(0.53f, y = 0.81f)
        actor.perform(PetMotion.Wave)
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        if (run.accent <= 0f) return
        clipRect(size.width * 0.61f, size.height * 0.217f, size.width * 0.89f, size.height * 0.54f) {
            drawRect(Color(0xffe4e9ff).copy(alpha = 0.68f * run.accent))
            drawPath(Path().apply {
                moveTo(size.width * 0.78f, size.height * 0.22f)
                lineTo(size.width * 0.73f, size.height * 0.36f)
                lineTo(size.width * 0.78f, size.height * 0.34f)
                lineTo(size.width * 0.75f, size.height * 0.47f)
                lineTo(size.width * 0.81f, size.height * 0.32f)
                lineTo(size.width * 0.77f, size.height * 0.33f)
                lineTo(size.width * 0.80f, size.height * 0.22f)
                close()
            }, Color(0xfffff2ce).copy(alpha = run.accent))
        }
    }

    override fun DrawScope.drawOverlay(run: DenEncounter) {
        if (run.acceptingInput) drawDenHint(Offset(size.width * run.x, size.height * 0.694f), 14.dp.toPx())
    }
}
