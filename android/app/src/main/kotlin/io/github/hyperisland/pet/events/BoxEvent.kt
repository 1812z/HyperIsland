package io.github.hyperisland.pet.events

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.github.hyperisland.pet.DenTreasure
import io.github.hyperisland.pet.CatState
import io.github.hyperisland.pet.DenEncounter
import io.github.hyperisland.pet.DenFurniture
import io.github.hyperisland.pet.DenPetActor
import io.github.hyperisland.pet.PetMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 纸箱：猫站在箱子后面，箱体挡住它下半身。盖子小幅抖动诱玩家点箱子，
 * 抓到后只开一次盖——空箱子冒问号，有货直接跳出来。
 */
internal object BoxEvent : DenEventBehavior {
    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.13f)
        actor.standBehindBox()
        actor.perform(PetMotion.Review)
        delay(650)
        actor.opening.furniture = DenFurniture.Box
        val empty = !run.variant
        val caught = coroutineScope {
            val lid = launch {
                repeat(3) {
                    actor.animateBoxLid(0.30f, 280)
                    delay(520)
                    actor.animateBoxLid(0f, 240)
                    delay(760)
                }
            }
            run.awaitInput(14_000).also { lid.cancel() }
        }
        if (caught) {
            actor.animateBoxLid(1f, 700)
            actor.question = empty
            delay(1_600)
            actor.question = false
            if (!empty) {
                actor.jumpTo(run.x + 0.20f, 0.95f)
                animate(0.02f, 1f, animationSpec = tween(530)) { t, _ -> run.progress = t }
            }
            actor.animateBoxLid(0f, 560)
        } else {
            actor.animateBoxLid(0f, 240)
        }
        return caught
    }

    override fun DrawScope.drawGround(run: DenEncounter) {
        if (run.progress <= 0f) return
        val t = run.progress
        drawDenTreasure(DenTreasure.Ball,
            Offset(size.width * (run.x + 0.19f * t), size.height * (0.89f + 0.052f * t)))
    }
}

private suspend fun DenPetActor.animateBoxLid(target: Float, duration: Int) {
    animate(opening.fraction, target, animationSpec = tween(duration)) { value, _ ->
        opening.fraction = value
    }
}
