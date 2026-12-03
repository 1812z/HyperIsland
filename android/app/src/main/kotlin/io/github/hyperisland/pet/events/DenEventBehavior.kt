package io.github.hyperisland.pet.events

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.snapshotFlow
import io.github.hyperisland.pet.CatState
import io.github.hyperisland.pet.DenEncounter
import io.github.hyperisland.pet.DenEvent
import io.github.hyperisland.pet.DenEventInput
import io.github.hyperisland.pet.DenPetActor
import io.github.hyperisland.pet.PetMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first

internal val DenCream = Color(0xfffff2d2)

/** 每个特殊事件一份实现：自己的走位、交互和叠加层。 */
internal interface DenEventBehavior {
    suspend fun play(actor: DenPetActor, run: DenEncounter, state: CatState?): Boolean

    suspend fun celebrate(actor: DenPetActor, run: DenEncounter, state: CatState?) = Unit

    fun DrawScope.drawGround(run: DenEncounter) = Unit

    fun DrawScope.drawOverlay(run: DenEncounter) = Unit
}

internal val DenEvent.behavior: DenEventBehavior
    get() = when (this) {
        DenEvent.Curtain -> CurtainEvent
        DenEvent.Moth -> MothEvent
        DenEvent.Thunder -> ThunderEvent
        DenEvent.Sofa -> SofaEvent
        DenEvent.Box -> BoxEvent
        DenEvent.Sun -> SunEvent
        DenEvent.Bowl -> BowlEvent
        DenEvent.Spill -> SpillEvent
        DenEvent.Door -> DoorEvent
        DenEvent.Mat -> MatEvent
    }

internal suspend fun DenPetActor.approachEvent(x: Float, hurry: Boolean = false, y: Float = 0.855f) {
    moveTo(stagePosition(x), groundDepth(sceneHeight * y), hurry)
}

internal fun DenPetActor.lookAtEvent(x: Float, y: Float) =
    lookAt(Offset(sceneWidth * x, sceneHeight * y))

internal suspend fun DenPetActor.jumpEvent() {
    perform(PetMotion.Jump)
    hop()
}

internal suspend fun DenEncounter.awaitInput(
    time: Long,
    accepts: (DenEventInput) -> Boolean = { true },
): Boolean {
    acceptingInput = true
    try {
        var remaining = time
        // 只计算玩家看得到线索的时间。
        while (remaining > 0L) {
            snapshotFlow { visible }.first { it }
            val interval = minOf(remaining, 100L)
            if (withTimeoutOrNull(interval) {
                    var action = input.receive()
                    while (!accepts(action)) action = input.receive()
                    action
                } != null
            ) return true
            remaining -= interval
        }
        return false
    } finally {
        acceptingInput = false
    }
}

/** 事件统一的收尾：发现后的反应、停留、复位。 */
internal suspend fun DenPetActor.runEvent(run: DenEncounter, state: CatState?): Boolean {
    run.resetVisuals()
    run.phase = 1
    val found = run.event.behavior.play(this, run, state)
    if (found) snapshotFlow { run.visible }.first { it }
    run.phase = if (found) 3 else 4
    if (found) run.event.behavior.celebrate(this, run, state)
    delay(if (found) 1_900 else 500)
    if (opening.furniture != null) {
        question = false
        animate(opening.fraction, 0f, animationSpec = tween(620)) { value, _ -> opening.fraction = value }
    }
    return found
}

internal fun DrawScope.drawDenEncounterGround(run: DenEncounter) {
    with(run.event.behavior) { drawGround(run) }
}

/** 只画需要出现在家具或宠物前面的提示。 */
internal fun DrawScope.drawDenEncounter(run: DenEncounter) {
    with(run.event.behavior) { drawOverlay(run) }
}
