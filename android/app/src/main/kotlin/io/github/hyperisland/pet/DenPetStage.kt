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
import androidx.compose.ui.geometry.Rect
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
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.pet.events.runEvent
import io.github.hyperisland.pet.events.drawDenEncounter
import io.github.hyperisland.pet.events.drawDenEncounterGround
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
    modifier: Modifier,
    room: DenRoom,
    viewedRoom: DenRoom,
    furnitureOpening: DenFurnitureOpening,
    destinationRoom: DenRoom?,
    onRoomReached: (DenRoom) -> Unit,
    encounter: DenEncounter?,
    onEncounterDone: (DenEncounter, Boolean) -> Unit,
    dark: Boolean,
) {
    val finishAnimation by rememberUpdatedState(onCareAnimationFinished)
    if (sprite == null) {
        LaunchedEffect(careAnimation, paused) {
            if (careAnimation != null && !paused) finishAnimation(careAnimation)
        }
        return
    }
    val actor = remember(sprite, furnitureOpening) { DenPetActor(furnitureOpening) }
    val latestState by rememberUpdatedState(state)
    val pet by rememberUpdatedState(onPet)
    val arrive by rememberUpdatedState(onRoomReached)
    val finishEvent by rememberUpdatedState(onEncounterDone)
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.pet_care_pet)
    val callLabel = stringResource(R.string.pet_den_call)
    val interactive = state != null && !paused
    val visible = room == viewedRoom
    SideEffect { encounter?.visible = visible }
    val container = LocalPinnableContainer.current
    if (encounter != null) DisposableEffect(container) {
        val handle = container?.pin()
        onDispose { handle?.release() }
    }

    LaunchedEffect(actor, paused, interactive, reaction, reactionId, actor.held, actor.releaseId, careAnimation,
        actor.callId, actor.inspectId, room, destinationRoom, encounter) {
        actor.clearProp()
        if (paused || actor.held) return@LaunchedEffect
        actor.perch?.let { furniture ->
            actor.reactOnPerch(furniture)
        }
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
        if (destinationRoom != null && destinationRoom != room) {
            val next = DenRoom.entries[room.ordinal + if (destinationRoom.ordinal > room.ordinal) 1 else -1]
            actor.crossRoom(next.ordinal > room.ordinal)
            arrive(next)
            return@LaunchedEffect
        }
        actor.enterRoom()
        if (encounter != null && encounter.event.room == room) {
            val discovered = actor.playEncounter(encounter, latestState)
            finishEvent(encounter, discovered)
            return@LaunchedEffect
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
        actor.inspection?.let { furniture ->
            try {
                actor.inspect(furniture, actor.inspectionPoint)
            } finally {
                actor.inspection = null
                actor.inspectionPoint = null
            }
        }
        actor.takeQueuedCall(room)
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
        var actions = 0
        while (true) {
            val current = latestState ?: break
            if (++actions >= 5 && current.energy >= 30 && Random.nextInt(5) == 0) {
                val next = DenRoom.entries.filter { abs(it.ordinal - room.ordinal) == 1 }.random()
                actor.crossRoom(next.ordinal > room.ordinal)
                arrive(next)
                break
            }
            val objects = DenFurniture.entries.filter { it.room == room && !it.perch && it != DenFurniture.Bowl }
            if (actions % 4 == 0 && objects.isNotEmpty() && Random.nextInt(4) == 0) {
                actor.inspect(objects.random())
                continue
            }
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
    val hasVisibleEffect = fallbackFailure || affection || actor.prop == DenProp.Rest || actor.openFurniture != null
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

    val eventGestures = if (encounter != null && encounter.event.room == room && interactive && visible) {
        Modifier.pointerInput(encounter) {
            awaitEachGesture {
                val down = awaitFirstDown()
                if (encounter.phase !in 1..2) return@awaitEachGesture
                val point = down.position
                // 纸箱、窗帘的互动区就是它们本身。
                val cueHit = when {
                    encounter.event == DenEvent.Box -> actor.boxBounds.contains(point)
                    encounter.event == DenEvent.Curtain -> actor.curtainBounds.contains(point)
                    encounter.event == DenEvent.Moth -> abs(point.x / size.width - encounter.x) < 0.15f &&
                        abs(point.y / size.height - encounter.y) < 0.15f
                    encounter.event == DenEvent.Door -> DenFurniture.Door.contains(point, size.width.toFloat(), size.height.toFloat())
                    encounter.event == DenEvent.Mat -> DenFurniture.Mat.contains(point, size.width.toFloat(), size.height.toFloat())
                    else -> {
                        val delta = point - Offset(size.width * encounter.x, size.height * encounter.y)
                        abs(delta.x) < 44.dp.toPx() && abs(delta.y) < 32.dp.toPx()
                    }
                }
                val petHit = actor.hitsVisiblePet(point)
                val swipe = cueHit && (encounter.event == DenEvent.Spill || encounter.event == DenEvent.Mat || encounter.event == DenEvent.Box)
                if (!cueHit && !petHit) return@awaitEachGesture
                if (encounter.event == DenEvent.Spill) {
                    encounter.previousWipeSection = -1
                }
                var distance = 0f
                var lastPosition = point
                while (true) {
                    val change = awaitPointerEvent(if (swipe) PointerEventPass.Initial else PointerEventPass.Main).changes.singleOrNull()
                        ?.takeIf { it.id == down.id && !it.isConsumed } ?: break
                    distance = maxOf(distance, (change.position - point).getDistance())
                    if (swipe && distance > viewConfiguration.touchSlop) {
                        change.consume()
                        if (encounter.event == DenEvent.Spill && encounter.acceptingInput) {
                            val delta = change.position - Offset(size.width * encounter.x, size.height * encounter.y)
                            if (abs(delta.x) < 52.dp.toPx() && abs(delta.y) < 26.dp.toPx()) {
                                val sectionWidth = 15.dp.toPx()
                                val section = ((delta.x + 46.dp.toPx()) / sectionWidth).toInt().coerceIn(0, 4)
                                val previous = encounter.previousWipeSection.takeIf { it >= 0 } ?: section
                                for (strip in minOf(previous, section)..maxOf(previous, section)) {
                                    encounter.wipedSections = encounter.wipedSections or (1L shl strip)
                                }
                                encounter.previousWipeSection = section
                                encounter.wipeDistance += (change.position - lastPosition).getDistance()
                                if (encounter.wipedSections.countOneBits() == 5 &&
                                    encounter.wipeDistance >= 65.dp.toPx()
                                ) {
                                    encounter.progress = 1f
                                    encounter.input.trySend(DenEventInput.Swipe)
                                }
                            }
                        }
                    }
                    lastPosition = change.position
                    if (!change.pressed) {
                        when {
                            swipe && encounter.event != DenEvent.Spill && distance > 24.dp.toPx() ->
                                encounter.input.trySend(DenEventInput.Swipe)
                            distance <= viewConfiguration.touchSlop -> {
                                change.consume()
                                encounter.input.trySend(if (petHit) DenEventInput.Pet else DenEventInput.Tap)
                            }
                        }
                        break
                    }
                }
            }
        }
    } else Modifier
    val waitingGestures = Modifier.pointerInput(actor, viewedRoom) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (down.position.y >= size.height * DEN_FLOOR_TOP) {
                val up = waitForUpOrCancellation()
                if (up != null && (up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                    up.consume()
                    actor.queueCall(viewedRoom, up.position)
                }
            }
        }
    }
    val gestures = if (encounter != null || !interactive || careAnimation != null) eventGestures
    else if (!visible) waitingGestures else Modifier
        .semantics {
            onClick(label) { pet(true); true }
            customActions = listOf(CustomAccessibilityAction(callLabel) {
                actor.call(Offset(actor.stageX(if (actor.position < 0.5f) 0.85f else 0.15f), actor.stageY(0.5f)))
                true
            })
        }
        .pointerInput(actor, room) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val contact = actor.bounds.contains(down.position.x, down.position.y)
                if (!contact) {
                    val furniture = DenFurniture.entries.firstOrNull {
                        it.room == room && !it.perch && it != DenFurniture.Bowl && (
                            if (it == DenFurniture.Box) actor.boxBounds.contains(down.position)
                            else it.contains(down.position, size.width.toFloat(), size.height.toFloat())
                            )
                    }
                    val onFloor = down.position.y >= size.height * DEN_FLOOR_TOP
                    if (onFloor || furniture != null) {
                        waitForUpOrCancellation()?.let { up ->
                            if ((up.position - down.position).getDistance() <= viewConfiguration.touchSlop) {
                                up.consume()
                                // 家具优先：纸箱、地垫本身就躺在地板上。
                                if (furniture != null) actor.requestInspection(furniture, down.position)
                                else if (onFloor) actor.call(up.position)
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

                actor.beginDrag()
                actor.perform(PetMotion.Wait)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                var completed = false
                var finger = down.position
                try {
                    completed = drag(down.id) { change ->
                        val delta = change.positionChange()
                        finger = change.position
                        actor.dragBy(delta.x, delta.y)
                        change.consume()
                    }
                } finally {
                    val landing = DenFurniture.entries.firstOrNull {
                        completed && it.perch && it.room == room &&
                            it.contains(finger, size.width.toFloat(), size.height.toFloat())
                    }
                    actor.release(completed, landing)
                }
            }
        }

    Canvas(modifier.then(gestures)) {
        val width = minOf(size.width, 104.dp.toPx() * sprite.aspect)
        val height = width / sprite.aspect
        if (height <= 0f) return@Canvas
        actor.travel = (size.width - width).coerceAtLeast(0f)
        actor.height = height
        actor.startX = width / 2
        actor.sceneWidth = size.width
        actor.sceneHeight = size.height
        actor.groundBack = size.height * DEN_GROUND_BACK
        actor.groundFront = size.height * DEN_GROUND_FRONT
        val floor = actor.perch?.let { size.height * it.y } ?: actor.stageY(actor.depth)
        actor.headroom = ((floor - height) / height).coerceAtLeast(0f)
        val shake = if (fallbackFailure && tick < 450L) {
            sin(tick * Math.PI / 80).toFloat() * (1f - tick / 450f) * 5.dp.toPx()
        } else 0f
        val left = (actor.travel * actor.position + shake).coerceIn(0f, actor.travel) + actor.doorOffset * width
        val bottom = if (actor.held) actor.dragBottom else floor - height * actor.lift.coerceIn(0f, actor.headroom)
        actor.bounds.set(left, bottom - height, left + width, bottom)
        if (!visible) {
            actor.boxBounds = Rect.Zero
            actor.curtainBounds = Rect.Zero
            actor.queuedCall?.takeIf { it.first == viewedRoom }?.let { (_, point) ->
                drawDenProp(DenProp.Call, point, 0f, 0, 0L)
            }
            return@Canvas
        }
        val activeEvent = encounter?.takeIf { it.event.room == room && it.phase > 0 }
        if (activeEvent != null) drawDenEncounterGround(activeEvent)
        val boxInFront = room == DenRoom.Living && !actor.held && actor.perch == null &&
            floor < size.height * DenFurniture.Box.y
        if (room == DenRoom.Living) {
            drawDenBox(furnitureOpening.amount(DenFurniture.Box), drawFront = !boxInFront)
        }
        if (!actor.held && actor.doorOffset in -0.25f..0.25f) drawOval(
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
        // 前景遮挡层：家具画在宠物之上，靠形状真实挡住身体，不做任何“消失/裁剪”动画。
        if (room == DenRoom.Living) {
            actor.boxBounds = denBoxBounds()
            if (boxInFront) {
                drawDenBox(furnitureOpening.amount(DenFurniture.Box), frontOnly = true)
            }
        } else {
            actor.boxBounds = Rect.Zero
        }
        // 窗帘只有猫真的躲到帘子后（查窗帘 / 窗帘事件）时才提到前景层；
        // 平时走动、被拖动时帘子仍然在宠物下面。
        if (room == DenRoom.Window && furnitureOpening.furniture == DenFurniture.Curtain) {
            actor.curtainBounds = denCurtainBounds()
            drawDenCurtainPanels(dark, furnitureOpening)
        } else {
            actor.curtainBounds = Rect.Zero
        }
        if (activeEvent?.event == DenEvent.Thunder && activeEvent.phase in 2..3 &&
            actor.bounds.centerX() < size.width * 0.47f) {
            drawDenWindowPlant(dark)
        }
        if (groundedProp != null && propInFront) {
            drawDenProp(groundedProp, propCenter, actor.propLift, actor.portions, tick)
        }
        if (actor.prop == DenProp.Rest) {
            drawDenProp(DenProp.Rest, Offset(actor.bounds.right, actor.bounds.top), 0f, 0, tick)
        }
        // 反馈图标永远在最上层，不会被宠物或家具挡住。
        if (affection && tick < 760) {
            drawDenHeart(Offset(actor.bounds.centerX(), actor.bounds.top), tick)
        }
        if (activeEvent != null) drawDenEncounter(activeEvent)
        if (actor.question) drawDenQuestion(Offset(actor.bounds.centerX(), actor.bounds.top))
    }
}

internal class DenPetActor(internal val opening: DenFurnitureOpening) {
    var sceneWidth = 0f
    var sceneHeight = 0f
    var perch by mutableStateOf<DenFurniture?>(null)
    val openFurniture get() = opening.furniture
    var question by mutableStateOf(false)
    var inspectId by mutableIntStateOf(0)
        private set
    var inspection: DenFurniture? = null
    var inspectionPoint: Offset? = null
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
    var queuedCall by mutableStateOf<Pair<DenRoom, Offset>?>(null)
        private set
    var doorOffset by mutableFloatStateOf(0f)
        private set
    private var enteringFromLeft: Boolean? = null
    var touchPoint: Offset? = null
    var prop by mutableStateOf<DenProp?>(null)
    var propX by mutableFloatStateOf(0.5f)
    var propDepth by mutableFloatStateOf(0.5f)
    var propLift by mutableFloatStateOf(0f)
    var portions by mutableIntStateOf(0)

    val bounds = RectF()
    var boxBounds = Rect.Zero
    var curtainBounds = Rect.Zero
    var travel = 0f
    var height = 0f
    var headroom = 0f
    var startX = 0f
    var groundBack = 0f
    var groundFront = 0f
    var dragBottom by mutableFloatStateOf(0f)
        private set

    fun perform(pose: PetMotion) {
        motion = pose
        lookDirection = -1
        motionId++
    }

    fun beginDrag() {
        dragBottom = bounds.bottom
        held = true
    }

    fun dragBy(dx: Float, dy: Float) {
        if (travel > 0f) position = (position + dx / travel).coerceIn(0f, 1f)
        dragBottom = (dragBottom + dy).coerceIn(height, sceneHeight.coerceAtLeast(height))
        depth = groundDepth(dragBottom)
        if (dx * dx + dy * dy > 2f) lookDirection = petLookDirection(dx, dy)
    }

    fun release(completed: Boolean, landing: DenFurniture?) {
        perch = landing
        if (landing != null) {
            position = stagePosition(landing.x)
            lift = 0f
        } else {
            depth = groundDepth(dragBottom)
            lift = ((stageY(depth) - dragBottom) / height.coerceAtLeast(1f)).coerceAtLeast(0f)
        }
        failedDrop = completed && landing == null && lift > 0.5f
        held = false
        releaseId++
    }

    fun stageX(position: Float): Float = startX + travel * position

    fun stagePosition(x: Float): Float =
        if (travel > 0f) ((sceneWidth * x - startX) / travel).coerceIn(0f, 1f) else 0.5f

    fun stageY(depth: Float): Float = groundBack + (groundFront - groundBack) * depth

    fun groundDepth(y: Float): Float {
        val range = groundFront - groundBack
        return if (range > 0f) ((y - groundBack) / range).coerceIn(0f, 1f) else depth
    }

    fun lookAt(point: Offset) {
        val dx = point.x - bounds.centerX()
        val dy = point.y - bounds.centerY()
        lookDirection = if (dx * dx + dy * dy < 16f) -1 else petLookDirection(dx, dy)
    }

    fun call(point: Offset) {
        queuedCall = null
        callTarget = point
        callId++
    }

    fun queueCall(room: DenRoom, point: Offset) {
        queuedCall = room to point
    }

    fun takeQueuedCall(room: DenRoom) {
        queuedCall?.takeIf { it.first == room }?.let { callTarget = it.second }
        queuedCall = null
    }

    fun clearProp() {
        prop = null
        propLift = 0f
    }

    fun hitsVisiblePet(point: Offset): Boolean = bounds.contains(point.x, point.y)

    fun requestInspection(furniture: DenFurniture, point: Offset? = null) {
        inspection = furniture
        inspectionPoint = point
        inspectId++
    }

    suspend fun inspect(furniture: DenFurniture, point: Offset? = null) {
        // 窗帘分左右两片，猫要躲到被点的那一片后面。
        val target = if (furniture == DenFurniture.Curtain) curtainLeaf(point) else furniture.x
        val curtain = furniture == DenFurniture.Curtain
        val leftLeaf = curtain && point != null && point.x < sceneWidth * 0.74f
        moveTo(stagePosition(target - if (furniture == DenFurniture.Door) 0.12f else 0.08f), 0.28f)
        opening.leftSide = leftLeaf
        opening.furniture = furniture
        try {
            if (curtain) {
                // 走到帘子后（窗帘画在前景层），再把帘子合拢盖住上半身，不做裁剪消失。
                moveTo(stagePosition(target), 0f)
                perform(PetMotion.Review)
                delay(600)
                animate(opening.curtainClosed, 1f, animationSpec = tween(760)) { value, _ ->
                    opening.curtainClosed = value
                }
                question = true
                perform(PetMotion.Wait)
                delay(1_700)
                question = false
                animate(opening.curtainClosed, 0f, animationSpec = tween(700)) { value, _ ->
                    opening.curtainClosed = value
                }
                perform(PetMotion.Review)
                moveTo(stagePosition(target - 0.14f), 0.30f)
            } else {
                val behind = if (furniture == DenFurniture.Door) furniture.x - 0.10f else furniture.x
                // 纸箱已经挪到地板前沿，猫要站到箱子后面，下半身才会被箱体挡住。
                if (furniture == DenFurniture.Box) standBehindBox()
                else moveTo(stagePosition(behind), 0f)
                perform(PetMotion.Review)
                delay(650)
                animate(opening.fraction, 1f, animationSpec = tween(800)) { value, _ -> opening.fraction = value }
                question = true
                perform(PetMotion.Wait)
                delay(1_900)
                question = false
                animate(opening.fraction, 0f, animationSpec = tween(620)) { value, _ -> opening.fraction = value }
            }
        } finally {
            question = false
            opening.fraction = 0f
            opening.furniture = null
            opening.leftSide = false
            opening.curtainClosed = 0f
        }
    }

    private fun curtainLeaf(point: Offset?): Float = when {
        point == null -> DenFurniture.Curtain.x
        point.x < sceneWidth * 0.74f -> 0.617f
        else -> 0.881f
    }

    suspend fun reactOnPerch(furniture: DenFurniture) {
        try {
            if (furniture == DenFurniture.Sofa) {
                perform(PetMotion.Jump)
                hop()
            }
            lookAround()
            delay(1_900)
            perform(PetMotion.Jump)
            landFromPerch()
        } finally {
            perch = null
            if (!held) lift = 0f
        }
    }

    private suspend fun landFromPerch() {
        val seat = perch ?: return
        lift = ((stageY(depth) - sceneHeight * seat.y) / height.coerceAtLeast(1f)).coerceAtLeast(0f)
        perch = null
        animate(lift, 0f, animationSpec = tween(330)) { value, _ -> lift = value }
    }

    suspend fun crossRoom(right: Boolean) {
        enteringFromLeft = null
        doorOffset = 0f
        moveTo(if (right) 1f else 0f, 0.5f)
        perform(if (right) PetMotion.Right else PetMotion.Left)
        val exitOffset = if (right) 1f else -1f
        try {
            animate(0f, exitOffset, animationSpec = tween(330)) { value, _ -> doorOffset = value }
            delay(150)
        } finally {
            doorOffset = 0f
        }
        position = if (right) 0f else 1f
        doorOffset = -exitOffset
        enteringFromLeft = right
    }

    suspend fun enterRoom() {
        val fromLeft = enteringFromLeft ?: return
        perform(if (fromLeft) PetMotion.Right else PetMotion.Left)
        if (doorOffset != 0f) {
            animate(doorOffset, 0f, animationSpec = tween(620)) { value, _ -> doorOffset = value }
        }
        moveTo(if (fromLeft) 0.18f else 0.82f, 0.52f)
        enteringFromLeft = null
    }

    suspend fun playEncounter(run: DenEncounter, state: CatState?): Boolean = try {
        runEvent(run, state)
    } finally {
        question = false
        lift = 0f
        opening.fraction = 0f
        opening.furniture = null
        opening.leftSide = false
        opening.curtainClosed = 0f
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
                propX = stagePosition(DenFurniture.Bowl.x)
                propDepth = groundDepth(sceneHeight * DenFurniture.Bowl.y)
                val bowl = Offset(stageX(propX), stageY(propDepth))
                portions = 4
                prop = DenProp.Bowl
                perform(PetMotion.Wait)
                lookAt(bowl)
                delay(300)
                val gap = if (travel > 2f) (bounds.width() * 0.43f / travel).coerceAtMost(0.27f) else 0f
                moveTo(propX - gap, propDepth)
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
            CatCare.Rest -> rest(canSleep, 1_400, DenFurniture.Sofa)
            CatCare.Pet -> Unit
        }
    }

    suspend fun rest(canSleep: Boolean, duration: Long, furniture: DenFurniture? = null) {
        moveTo(furniture?.let { stagePosition(it.x) } ?: 0.5f, 0.5f)
        if (furniture != null) {
            perform(PetMotion.Jump)
            hop()
            perch = furniture
        }
        perform(if (canSleep) PetMotion.Sleep else PetMotion.Idle)
        prop = DenProp.Rest
        try {
            delay(duration)
            if (furniture != null) landFromPerch()
        } finally {
            perch = null
            clearProp()
        }
    }

    suspend fun lookAround() {
        perform(PetMotion.Review)
        val start = Random.nextInt(PET_LOOK_DIRECTIONS)
        // 0 到 4，多停留一会儿，别一晃就过去。
        for (step in 0..5) {
            lookDirection = (start + step).mod(PET_LOOK_DIRECTIONS)
            delay(320)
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

    internal suspend fun moveTo(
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

    suspend fun standBehindBox() {
        val box = DenFurniture.Box
        moveTo(stagePosition(box.x), groundDepth(sceneHeight * (box.y - 0.012f)))
    }

    suspend fun jumpTo(x: Float, y: Float) {
        val from = position
        val fromDepth = depth
        val target = stagePosition(x)
        val targetDepth = groundDepth(sceneHeight * y)
        perform(PetMotion.Jump)
        animate(0f, 1f, animationSpec = tween(650, easing = LinearEasing)) { t, _ ->
            position = from + (target - from) * t
            depth = fromDepth + (targetDepth - fromDepth) * t
            lift = 1.35f * t * (1f - t)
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
