package io.github.hyperisland.pet

import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

@Composable
internal fun DenPetStage(
    store: PetModelStore,
    id: String,
    state: CatState?,
    reaction: PetMotion?,
    reactionId: Int,
    paused: Boolean,
    onPet: () -> Unit,
    sidePadding: Dp,
    modifier: Modifier,
) {
    val atlas by produceState<PetAtlas?>(null, store, id) {
        value = withContext(Dispatchers.IO) { store.atlas(id) }
    }
    val sprite = atlas ?: return
    val actor = remember(id) { DenPetActor() }
    val latestState by rememberUpdatedState(state)
    val pet by rememberUpdatedState(onPet)
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.pet_care_pet)
    val interactive = state != null && !paused

    LaunchedEffect(actor, paused, interactive, reaction, reactionId, actor.held, actor.releaseId) {
        if (paused || actor.held) return@LaunchedEffect
        if (actor.failedDrop) actor.perform(PetMotion.Failed)
        if (actor.lift > 0f) {
            if (!actor.failedDrop) actor.perform(PetMotion.Wait)
            animate(actor.lift, 0f, animationSpec = tween(260)) { value, _ ->
                if (!actor.held) actor.lift = value
            }
        }
        if (actor.failedDrop) {
            delay(1_000)
            actor.failedDrop = false
        }
        if (reaction != null) {
            actor.perform(reaction)
            if (reaction == PetMotion.Jump) actor.hop()
            return@LaunchedEffect
        }
        if (!interactive) {
            actor.perform(PetMotion.Idle)
            return@LaunchedEffect
        }

        actor.perform(PetMotion.Idle)
        delay(Random.nextLong(600, 1_100))
        while (true) {
            val current = latestState ?: break
            when (val motion = nextDenMotion(current)) {
                PetMotion.Run -> actor.walk()
                PetMotion.Jump -> {
                    actor.perform(motion)
                    actor.hop()
                    delay(500)
                }
                else -> {
                    actor.perform(motion)
                    delay(if (motion == PetMotion.Sleep) Random.nextLong(2_800, 5_400) else Random.nextLong(900, 2_200))
                }
            }
        }
    }

    var tick by remember { mutableLongStateOf(0L) }
    val paint = remember { Paint() }
    val tracks = remember(sprite) {
        mapOf(
            PetMotion.Right to sprite.available(PetMotion.WalkRight, PetMotion.Right, PetMotion.WalkLeft, PetMotion.Left, PetMotion.Run),
            PetMotion.Left to sprite.available(PetMotion.WalkLeft, PetMotion.Left, PetMotion.WalkRight, PetMotion.Right, PetMotion.Run),
            PetMotion.Review to sprite.available(PetMotion.Review, PetMotion.Wait),
            PetMotion.Wait to sprite.available(PetMotion.Wait),
            PetMotion.Failed to sprite.available(PetMotion.Failed, PetMotion.Wait),
        )
    }
    val chosen = tracks[actor.motion] ?: actor.motion
    val fallbackFailure = actor.motion == PetMotion.Failed && !sprite.hasMotion(PetMotion.Failed)
    val nextFrame = remember(chosen, actor.motionId) { longArrayOf(0) }
    LaunchedEffect(chosen, actor.motionId, paused, actor.held) {
        tick = 0
        if (paused || actor.held || (!sprite.isAnimated(chosen) && !fallbackFailure)) return@LaunchedEffect
        val start = SystemClock.uptimeMillis()
        while (true) {
            delay(if (fallbackFailure && tick < 450L) 26L else nextFrame[0].takeIf { it > 0 } ?: 90L)
            tick = SystemClock.uptimeMillis() - start
        }
    }

    val gestures = if (!interactive) Modifier else Modifier
        .semantics { onClick(label) { pet(); true } }
        .pointerInput(actor) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!actor.bounds.contains(down.position.x, down.position.y)) return@awaitEachGesture
                val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation()?.let { up ->
                        up.consume()
                        pet()
                    }
                    true
                }
                if (released != null) return@awaitEachGesture

                actor.held = true
                actor.perform(PetMotion.Wait)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                var completed = false
                try {
                    completed = drag(down.id) { change ->
                        val delta = change.positionChange()
                        actor.dragBy(delta.x, delta.y)
                        change.consume()
                    }
                } finally {
                    actor.release(completed)
                }
            }
        }

    Canvas(modifier.then(gestures)) {
        val margin = minOf(sidePadding.toPx(), size.width / 4)
        val width = minOf(size.width - margin * 2, 104.dp.toPx() * sprite.aspect)
        val height = width / sprite.aspect
        if (height <= 0f) return@Canvas
        val floor = size.height * DEN_FLOOR
        actor.travel = (size.width - margin * 2 - width).coerceAtLeast(0f)
        actor.height = height
        actor.headroom = ((floor - height - 8.dp.toPx()) / height).coerceAtLeast(0f)
        val shake = if (fallbackFailure && tick < 450L) {
            sin(tick * Math.PI / 80).toFloat() * (1f - tick / 450f) * 5.dp.toPx()
        } else 0f
        val left = margin + actor.travel * actor.position + shake
        val bottom = floor - height * actor.lift.coerceIn(0f, actor.headroom)
        actor.bounds.set(left, bottom - height, left + width, bottom)
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val mirror = when (actor.motion) {
                PetMotion.Left -> chosen == PetMotion.Right || chosen == PetMotion.WalkRight || chosen == PetMotion.Run
                PetMotion.Right -> chosen == PetMotion.Left || chosen == PetMotion.WalkLeft
                else -> false
            }
            canvas.save()
            if (mirror) canvas.scale(-1f, 1f, actor.bounds.centerX(), actor.bounds.centerY())
            nextFrame[0] = sprite.draw(canvas, actor.bounds, chosen, tick.takeUnless { paused || actor.held }, paint) ?: 0L
            canvas.restore()
        }
    }
}

private class DenPetActor {
    var position by mutableFloatStateOf(0.5f)
    var lift by mutableFloatStateOf(0f)
    var held by mutableStateOf(false)
    var motion by mutableStateOf(PetMotion.Idle)
        private set
    var motionId by mutableIntStateOf(0)
        private set
    var releaseId by mutableIntStateOf(0)
        private set
    var failedDrop = false

    val bounds = RectF()
    var travel = 0f
    var height = 0f
    var headroom = 0f

    fun perform(pose: PetMotion) {
        motion = pose
        motionId++
    }

    fun dragBy(dx: Float, dy: Float) {
        if (travel > 0f) position = (position + dx / travel).coerceIn(0f, 1f)
        if (height > 0f) lift = (lift - dy / height).coerceIn(0f, headroom)
    }

    fun release(completed: Boolean) {
        failedDrop = completed && lift > 0.5f
        held = false
        releaseId++
    }

    suspend fun walk() {
        if (travel < 2f) {
            perform(PetMotion.Review)
            delay(1_200)
            return
        }
        val right = when {
            position < 0.24f -> true
            position > 0.76f -> false
            else -> Random.nextBoolean()
        }
        val distance = Random.nextFloat() * 0.37f + 0.27f
        val target = (position + if (right) distance else -distance).coerceIn(0f, 1f)
        perform(if (right) PetMotion.Right else PetMotion.Left)
        val duration = (450 + abs(target - position) * 1_550).toInt()
        animate(position, target, animationSpec = tween(duration)) { value, _ ->
            if (!held) position = value
        }
    }

    suspend fun hop() {
        animate(0f, 1f, animationSpec = tween(600, easing = LinearEasing)) { phase, _ ->
            if (!held) lift = 0.65f * phase * (1 - phase)
        }
    }
}

private fun nextDenMotion(state: CatState, roll: Int = Random.nextInt(100)): PetMotion = when {
    state.energy < 25 -> when {
        roll < 62 -> PetMotion.Sleep
        roll < 88 -> PetMotion.Wait
        else -> PetMotion.Review
    }
    state.fullness < 25 -> when {
        roll < 48 -> PetMotion.Review
        roll < 82 -> PetMotion.Wait
        else -> PetMotion.Run
    }
    state.mood < 30 -> when {
        roll < 46 -> PetMotion.Wait
        roll < 75 -> PetMotion.Review
        else -> PetMotion.Run
    }
    state.mood >= 75 && state.energy >= 45 && state.fullness >= 40 -> when {
        roll < 38 -> PetMotion.Run
        roll < 56 -> PetMotion.Jump
        roll < 72 -> PetMotion.Wave
        roll < 86 -> PetMotion.Review
        else -> PetMotion.Idle
    }
    else -> when {
        roll < 36 -> PetMotion.Run
        roll < 60 -> PetMotion.Review
        roll < 76 -> PetMotion.Idle
        roll < 90 -> PetMotion.Wait
        else -> PetMotion.Wave
    }
}
