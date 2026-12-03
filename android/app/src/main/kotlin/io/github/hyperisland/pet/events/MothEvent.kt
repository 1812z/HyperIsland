package io.github.hyperisland.pet.events

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import io.github.hyperisland.pet.CatState
import io.github.hyperisland.pet.DenEncounter
import io.github.hyperisland.pet.DenEvent
import io.github.hyperisland.pet.DenPetActor
import io.github.hyperisland.pet.PetMotion
import io.github.hyperisland.pet.drawEventMark
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * 飞蛾：点击后蛾子沿一条拱起的曲线飞走（不瞬移），猫先盯着看，
 * 再快速跑过去跳起来抓。
 */
internal object MothEvent : DenEventBehavior {
    private const val LAND_Y = 0.378f
    private const val FLIGHT = 1_250

    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(run.x - 0.05f)
        actor.perform(PetMotion.Review)
        delay(650)
        if (!run.awaitInput(7_000)) return false

        run.phase = 2
        val fromX = run.x
        val fromY = run.mothY
        val toX = if (run.variant) 0.81f else 0.36f
        // 曲线飞行：中段向上拱起，落点比起点高一点，看起来像被惊起的蛾子。
        animate(0f, 1f, animationSpec = tween(FLIGHT, easing = FastOutSlowInEasing)) { progress, _ ->
            run.x = fromX + (toX - fromX) * progress
            run.mothY = fromY + (LAND_Y - fromY) * progress -
                sin(PI.toFloat() * progress) * 0.145f
        }
        // 猫跟着蛾子的落点抬头，审查一下再扑。
        actor.perform(PetMotion.Review)
        delay(520)
        actor.approachEvent(toX, hurry = true)
        if (run.variant) actor.jumpEvent() else actor.perform(PetMotion.Failed)
        return true
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        if (run.variant) actor.perform(PetMotion.Wave)
    }

    override fun DrawScope.drawOverlay(run: DenEncounter) {
        if (run.phase == 3 || run.phase == 4) return
        val point = Offset(size.width * run.x, size.height * run.y)
        drawEventMark(DenEvent.Moth, point, 24.dp.toPx())
    }
}
