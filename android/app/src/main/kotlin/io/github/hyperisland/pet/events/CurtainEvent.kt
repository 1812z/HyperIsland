package io.github.hyperisland.pet.events

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import io.github.hyperisland.pet.CatState
import io.github.hyperisland.pet.DenEncounter
import io.github.hyperisland.pet.DenEventInput
import io.github.hyperisland.pet.DenFurniture
import io.github.hyperisland.pet.DenPetActor
import io.github.hyperisland.pet.PetMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 窗帘：猫真的走到窗帘后面，再把帘子合拢盖住上半身，靠前景遮挡“藏起来”，
 * 不再用裁剪或整只隐藏来伪装消失。随后左右探头逗玩家，得到抚摸/点击后从帘后走出来。
 */
internal object CurtainEvent : DenEventBehavior {
    private const val CENTER = 0.74f
    // 站在最靠墙的位置（脚底最高），帘子只留一道缝时刚好露出一只爪尖。
    private const val BEHIND = 0f

    override suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean {
        actor.approachEvent(CENTER)
        actor.moveTo(actor.stagePosition(CENTER), BEHIND)
        actor.perform(PetMotion.Review)
        delay(700)
        actor.opening.furniture = DenFurniture.Curtain
        actor.closeCurtain(1f, 900)
        actor.perform(PetMotion.Wait)
        val edge = if (run.variant) 0.60f else 0.88f
        val caught = coroutineScope {
            val peek = launch {
                repeat(3) {
                    actor.moveTo(actor.stagePosition(edge), BEHIND)
                    delay(1_400)
                    actor.moveTo(actor.stagePosition(CENTER), BEHIND)
                    delay(1_000)
                }
            }
            run.awaitInput(14_000) { it == DenEventInput.Pet || it == DenEventInput.Tap }
                .also { peek.cancel() }
        }
        if (caught) {
            actor.moveTo(actor.stagePosition(edge), BEHIND)
        } else {
            // 错过时也要把帘子慢慢拉开，不能让窗帘瞬移回敞开。
            // 拉开期间保持前景层，否则帘子还没开完就掉回宠物后面会闪一下。
            actor.closeCurtain(0f, 700)
            delay(700)
        }
        return caught
    }

    override suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) {
        actor.question = false
        actor.closeCurtain(0f, 900)
        delay(860)
        actor.perform(PetMotion.Wave)
    }
}

private suspend fun DenPetActor.closeCurtain(target: Float, duration: Int) {
    animate(opening.curtainClosed, target, animationSpec = tween(duration)) { value, _ ->
        opening.curtainClosed = value
    }
}
