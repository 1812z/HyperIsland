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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

internal class DenCareAnimation(val action: CatCare)

@Composable
internal fun DenPetStage(
    sprite: PetAtlas?,
    state: CatState?,
    reaction: PetMotion?,
    reactionId: Int,
    paused: Boolean,
    onPet: (head: Boolean) -> Unit,
    careAnimation: DenCareAnimation?,
    onCareAnimationFinished: (DenCareAnimation) -> Unit,
    sidePadding: Dp,
    modifier: Modifier,
) {
    val finishAnimation by rememberUpdatedState(onCareAnimationFinished)
    if (sprite == null) {
        LaunchedEffect(careAnimation, paused) {
            if (careAnimation != null && !paused) finishAnimation(careAnimation)
        }
        return
    }
    val actor = remember(sprite) { DenPetActor() }
    val latestState by rememberUpdatedState(state)
    val pet by rememberUpdatedState(onPet)
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.pet_care_pet)
    val callLabel = stringResource(R.string.pet_den_call)
    val interactive = state != null && !paused

    LaunchedEffect(actor, paused, interactive, reaction, reactionId, actor.held, actor.releaseId, careAnimation, actor.callId) {
        actor.clearProp()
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
        if (careAnimation != null) {
            actor.callTarget = null
            try {
                actor.doCare(careAnimation.action, sprite.hasMotion(PetMotion.Eat), sprite.hasMotion(PetMotion.Sleep))
                finishAnimation(careAnimation)
            } finally {
                actor.clearProp()
            }
            return@LaunchedEffect
        }
        val callId = actor.callId
        actor.callTarget?.let { target ->
            try {
                actor.respondToCall(target)
            } finally {
                if (actor.callId == callId) actor.callTarget = null
                actor.clearProp()
            }
        }
        if (reaction != null) {
            actor.perform(reaction)
            if (reaction == PetMotion.Review) actor.touchPoint?.let { actor.lookAt(it) }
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
                PetMotion.Review -> actor.lookAround()
                PetMotion.Sleep -> actor.rest(sprite.hasMotion(PetMotion.Sleep), Random.nextLong(2_800, 5_400))
                PetMotion.Jump -> {
                    actor.perform(motion)
                    actor.hop()
                    delay(500)
                }
                else -> {
                    actor.perform(motion)
                    delay(Random.nextLong(900, 2_200))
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
    val affection = reaction == PetMotion.Wave
    val hasVisibleEffect = fallbackFailure || affection || actor.prop == DenProp.Rest
    val nextFrame = remember(chosen, actor.motionId) { longArrayOf(0) }
    LaunchedEffect(chosen, actor.motionId, paused, actor.held, hasVisibleEffect) {
        tick = 0
        if (paused || actor.held || (!sprite.isAnimated(chosen) && !hasVisibleEffect)) return@LaunchedEffect
        val start = SystemClock.uptimeMillis()
        while (true) {
            delay(if (hasVisibleEffect) 33L else nextFrame[0].takeIf { it > 0 } ?: 120L)
            tick = SystemClock.uptimeMillis() - start
        }
    }

    val gestures = if (!interactive || careAnimation != null) Modifier else Modifier
        .semantics {
            onClick(label) { pet(true); true }
            customActions = listOf(CustomAccessibilityAction(callLabel) {
                actor.call(Offset(actor.stageX(if (actor.position < 0.5f) 0.85f else 0.15f), actor.stageY(0.5f)))
                true
            })
        }
        .pointerInput(actor) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val contact = actor.bounds.contains(down.position.x, down.position.y)
                if (!contact) {
                    if (down.position.y in actor.floorHitTop..actor.floorHitBottom &&
                        down.position.x in actor.stageX(0f) - actor.bounds.width() / 2..actor.stageX(1f) + actor.bounds.width() / 2
                    ) {
                        waitForUpOrCancellation()?.let { up ->
                            if ((up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                                up.consume()
                                actor.call(up.position)
                            }
                        }
                    }
                    return@awaitEachGesture
                }
                val isHead = down.position.y < actor.bounds.top + actor.bounds.height() * 0.50f
                val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    waitForUpOrCancellation()?.let { up ->
                        up.consume()
                        actor.touchPoint = down.position
                        pet(isHead)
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
        actor.travel = (size.width - margin * 2 - width).coerceAtLeast(0f)
        actor.height = height
        actor.startX = margin + width / 2
        actor.groundBack = size.height * DEN_GROUND_BACK
        actor.groundFront = size.height * DEN_GROUND_FRONT
        actor.floorHitTop = size.height * DEN_FLOOR_TOP
        actor.floorHitBottom = size.height * 0.91f
        val floor = actor.stageY(actor.depth)
        actor.headroom = ((floor - height - 8.dp.toPx()) / height).coerceAtLeast(0f)
        val shake = if (fallbackFailure && tick < 450L) {
            sin(tick * Math.PI / 80).toFloat() * (1f - tick / 450f) * 5.dp.toPx()
        } else 0f
        val left = margin + actor.travel * actor.position + shake
        val bottom = floor - height * actor.lift.coerceIn(0f, actor.headroom)
        actor.bounds.set(left, bottom - height, left + width, bottom)
        drawOval(
            Color(0xff482d35).copy(alpha = 0.19f / (1f + actor.lift)),
            topLeft = Offset(left + width * 0.16f, floor - 4.dp.toPx()),
            size = Size(width * 0.68f, 9.dp.toPx()),
        )
        val groundedProp = actor.prop?.takeUnless { it == DenProp.Rest }
        val propCenter = Offset(actor.stageX(actor.propX), actor.stageY(actor.propDepth))
        val propInFront = actor.propDepth > actor.depth
        if (groundedProp != null && !propInFront) {
            drawDenProp(groundedProp, propCenter, actor.propLift, actor.portions, tick)
        }
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val mirror = when (actor.motion) {
                PetMotion.Left -> chosen == PetMotion.Right || chosen == PetMotion.WalkRight || chosen == PetMotion.Run
                PetMotion.Right -> chosen == PetMotion.Left || chosen == PetMotion.WalkLeft
                else -> false
            }
            canvas.save()
            if (sprite.drawLook(canvas, actor.bounds, actor.lookDirection, paint)) {
                nextFrame[0] = 0L
            } else {
                if (mirror) canvas.scale(-1f, 1f, actor.bounds.centerX(), actor.bounds.centerY())
                nextFrame[0] = sprite.draw(canvas, actor.bounds, chosen, tick.takeUnless { paused || actor.held }, paint) ?: 0L
            }
            canvas.restore()
        }
        if (groundedProp != null && propInFront) {
            drawDenProp(groundedProp, propCenter, actor.propLift, actor.portions, tick)
        }
        if (actor.prop == DenProp.Rest) {
            drawDenProp(DenProp.Rest, Offset(actor.bounds.right, actor.bounds.top), 0f, 0, tick)
        }
        if (affection && tick < 760) {
            drawDenHeart(Offset(actor.bounds.centerX(), actor.bounds.top), tick)
        }
    }
}

private class DenPetActor {
    var position by mutableFloatStateOf(0.5f)
    var depth by mutableFloatStateOf(0.5f)
    var lift by mutableFloatStateOf(0f)
    var held by mutableStateOf(false)
    var motion by mutableStateOf(PetMotion.Idle)
        private set
    var motionId by mutableIntStateOf(0)
        private set
    var releaseId by mutableIntStateOf(0)
        private set
    var failedDrop = false
    var lookDirection by mutableIntStateOf(-1)
        private set
    var callId by mutableIntStateOf(0)
        private set
    var callTarget: Offset? = null
    var touchPoint: Offset? = null
    var prop by mutableStateOf<DenProp?>(null)
    var propX by mutableFloatStateOf(0.5f)
    var propDepth by mutableFloatStateOf(0.5f)
    var propLift by mutableFloatStateOf(0f)
    var portions by mutableIntStateOf(0)

    val bounds = RectF()
    var travel = 0f
    var height = 0f
    var headroom = 0f
    var startX = 0f
    var groundBack = 0f
    var groundFront = 0f
    var floorHitTop = 0f
    var floorHitBottom = 0f

    fun perform(pose: PetMotion) {
        motion = pose
        lookDirection = -1
        motionId++
    }

    fun dragBy(dx: Float, dy: Float) {
        if (travel > 0f) position = (position + dx / travel).coerceIn(0f, 1f)
        if (height > 0f) lift = (lift - dy / height).coerceIn(0f, headroom)
        if (dx * dx + dy * dy > 2f) lookDirection = petLookDirection(dx, dy)
    }

    fun release(completed: Boolean) {
        failedDrop = completed && lift > 0.5f
        held = false
        releaseId++
    }

    fun stageX(position: Float): Float = startX + travel * position

    fun stageY(depth: Float): Float = groundBack + (groundFront - groundBack) * depth

    private fun groundDepth(y: Float): Float {
        val range = groundFront - groundBack
        return if (range > 0f) ((y - groundBack) / range).coerceIn(0f, 1f) else depth
    }

    fun lookAt(point: Offset) {
        val dx = point.x - bounds.centerX()
        val dy = point.y - bounds.centerY()
        lookDirection = if (dx * dx + dy * dy < 16f) -1 else petLookDirection(dx, dy)
    }

    fun call(point: Offset) {
        callTarget = point
        callId++
    }

    fun clearProp() {
        prop = null
        propLift = 0f
    }

    suspend fun respondToCall(target: Offset) {
        val destination = if (travel > 2f) ((target.x - startX) / travel).coerceIn(0f, 1f) else position
        val destinationDepth = groundDepth(target.y)
        prop = DenProp.Call
        propX = destination
        propDepth = destinationDepth
        perform(PetMotion.Wait)
        lookAt(target)
        delay(280)
        moveTo(destination, destinationDepth)
        perform(PetMotion.Wave)
        delay(760)
    }

    suspend fun doCare(action: CatCare, canEat: Boolean, canSleep: Boolean) {
        val farSide = if (position < 0.5f) 0.88f else 0.12f
        when (action) {
            CatCare.Feed -> {
                propX = farSide
                propDepth = 0.69f
                val bowl = Offset(stageX(farSide), stageY(propDepth))
                portions = 4
                prop = DenProp.Bowl
                perform(PetMotion.Wait)
                lookAt(bowl)
                delay(300)
                val gap = if (travel > 2f) (bounds.width() * 0.43f / travel).coerceAtMost(0.27f) else 0f
                moveTo(farSide + if (position < farSide) -gap else gap, propDepth)
                perform(if (canEat) PetMotion.Eat else PetMotion.Idle)
                if (!canEat) lookAt(bowl)
                repeat(4) {
                    delay(290)
                    portions--
                }
            }
            CatCare.Play -> {
                propX = position
                propDepth = depth
                val landingDepth = if (depth < 0.5f) 0.76f else 0.27f
                prop = DenProp.Ball
                perform(PetMotion.Wait)
                animate(position, farSide, animationSpec = tween(470)) { value, _ ->
                    propX = value
                    val phase = (value - position) / (farSide - position)
                    propDepth = depth + (landingDepth - depth) * phase
                    propLift = 4f * phase * (1f - phase)
                    lookAt(Offset(stageX(value), stageY(propDepth) - propLift * height * 0.45f))
                }
                propLift = 0f
                moveTo(farSide, landingDepth, hurry = true)
                perform(PetMotion.Jump)
                hop()
                prop = null
                delay(220)
            }
            CatCare.Rest -> rest(canSleep, 1_400)
            CatCare.Pet -> Unit
        }
    }

    suspend fun rest(canSleep: Boolean, duration: Long) {
        moveTo(0.5f, 0.5f)
        perform(if (canSleep) PetMotion.Sleep else PetMotion.Idle)
        prop = DenProp.Rest
        try {
            delay(duration)
        } finally {
            clearProp()
        }
    }

    suspend fun lookAround() {
        perform(PetMotion.Review)
        val start = Random.nextInt(PET_LOOK_DIRECTIONS)
        for (step in 0..4) {
            lookDirection = (start + step).mod(PET_LOOK_DIRECTIONS)
            delay(210)
        }
    }

    suspend fun walk() {
        val right = when {
            position < 0.24f -> true
            position > 0.76f -> false
            else -> Random.nextBoolean()
        }
        val distance = Random.nextFloat() * 0.37f + 0.27f
        val nextDepth = (depth + (Random.nextFloat() - 0.5f) * 0.64f).coerceIn(0.05f, 0.95f)
        moveTo(position + if (right) distance else -distance, nextDepth, facingRight = right)
    }

    private suspend fun moveTo(
        destination: Float,
        destinationDepth: Float,
        hurry: Boolean = false,
        facingRight: Boolean = destination >= position,
    ) {
        val start = position
        val startDepth = depth
        val target = if (travel < 2f) start else destination.coerceIn(0f, 1f)
        val targetDepth = destinationDepth.coerceIn(0f, 1f)
        val distance = maxOf(abs(target - start), abs(targetDepth - startDepth) * 0.35f)
        if (distance < 0.015f) return
        perform(if (facingRight) PetMotion.Right else PetMotion.Left)
        val duration = if (hurry) 230 + (distance * 730).toInt() else 380 + (distance * 1_400).toInt()
        animate(0f, 1f, animationSpec = tween(duration)) { progress, _ ->
            if (!held) {
                position = start + (target - start) * progress
                depth = startDepth + (targetDepth - startDepth) * progress
            }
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
