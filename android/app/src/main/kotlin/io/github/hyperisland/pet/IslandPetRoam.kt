package io.github.hyperisland.pet

import kotlin.math.abs
import kotlin.random.Random

/** Moves independently of the sprite frames so legacy packs can roam as well. */
internal class IslandPetRoam(private val random: Random = Random.Default) {
    enum class Action { Pause, Look, Walk, Hop, Greet, HideJump, Hidden, PeekOut, PeekHold, PeekBack, HideExit }

    /** Positions use the normal walking lane as 0..1 and can extend past it toward the cutout. */
    data class Shelter(
        val onRight: Boolean,
        val hidden: Float,
        val peek: Float,
        val laneStart: Float = 0f,
        val laneEnd: Float = 1f,
    )

    private var from = 0.5f
    private var to = from
    private var started = -1L
    private var duration = 580L
    private var shelter: Shelter? = null
    private var otherShelter: Shelter? = null
    private var activeSide: Shelter? = null
    val cameraOnRight: Boolean? get() = activeSide?.onRight
    private var peeksLeft = 0
    private var nextHideAt = -1L
    private var lastTap = -1L
    var position = from
        private set
    var action = Action.Pause
        private set
    var facingRight = true
        private set
    var elapsed = 0L
        private set
    var remaining = duration
        private set
    val sheltering: Boolean
        get() = when (action) {
            Action.HideJump, Action.Hidden, Action.PeekOut, Action.PeekHold, Action.PeekBack, Action.HideExit -> true
            else -> false
        }
    val visible: Boolean get() = action != Action.Hidden
    val peeking: Boolean get() = action == Action.PeekOut || action == Action.PeekHold || action == Action.PeekBack
    val moving: Boolean get() = liftingAction || action == Action.Walk || action == Action.PeekOut || action == Action.PeekBack
    private val liftingAction: Boolean
        get() = action == Action.Hop || action == Action.Greet || action == Action.HideJump || action == Action.HideExit
    val lifting: Float
        get() {
            if (!liftingAction) return 0f
            val progress = elapsed.toFloat() / duration
            return 4f * progress * (1f - progress)
        }

    fun reset(now: Long) {
        position = 0.5f
        activeSide = null
        lastTap = -1L
        nextHideAt = now + random.nextLong(6_000, 12_000)
        begin(now, Action.Pause, position, 580L)
    }

    fun advance(now: Long, travelDp: Float, newShelter: Shelter?, newOtherShelter: Shelter? = null) {
        if (nextHideAt < 0L || (activeSide != null && (shelter != newShelter || otherShelter != newOtherShelter))) {
            reset(now)
        }
        shelter = newShelter
        otherShelter = newOtherShelter
        if (started < 0L) started = now
        if (now - started >= duration) {
            position = to
            val den = activeSide ?: shelter
            when (action) {
                Action.HideJump -> begin(now, Action.Hidden, position, random.nextLong(750, 1_150))
                Action.Hidden -> if (peeksLeft > 0 && den != null) {
                    peeksLeft--
                    val side = if (random.nextBoolean()) otherShelter ?: den else shelter ?: den
                    activeSide = side
                    // The pet can turn around behind the camera while fully concealed.
                    position = side.hidden
                    begin(now, Action.PeekOut, side.peek, random.nextLong(550, 850))
                } else {
                    leave(now)
                }
                Action.PeekOut -> begin(now, Action.PeekHold, position, random.nextLong(950, 1_650))
                Action.PeekHold -> begin(now, Action.PeekBack, den?.hidden ?: position, random.nextLong(440, 720))
                Action.PeekBack -> begin(now, Action.Hidden, position, random.nextLong(630, 1_240))
                Action.Walk, Action.Hop, Action.Greet, Action.HideExit -> {
                    val look = random.nextInt(3) == 0
                    begin(now, if (look) Action.Look else Action.Pause, position, random.nextLong(850, 2_900))
                }
                Action.Pause, Action.Look -> if (den != null && now >= nextHideAt) {
                    peeksLeft = random.nextInt(2, 5)
                    activeSide = den
                    begin(now, Action.HideJump, den.hidden, 680)
                } else if (travelDp * ((den?.laneEnd ?: 1f) - (den?.laneStart ?: 0f)) < 4f) {
                    begin(
                        now, if (action == Action.Look) Action.Pause else Action.Look,
                        position, random.nextLong(1_500, 3_800),
                    )
                } else {
                    val start = den?.laneStart ?: 0f
                    val span = (den?.laneEnd ?: 1f) - start
                    val relative = ((position - start) / span).coerceIn(0f, 1f)
                    val movingRight = when {
                        relative < 0.23f -> true
                        relative > 0.77f -> false
                        else -> random.nextBoolean()
                    }
                    val relativeTarget = if (random.nextBoolean()) {
                        if (movingRight) 1f else 0f
                    } else {
                        if (movingRight) random.nextFloat() * (0.85f - relative) + relative + 0.15f
                        else random.nextFloat() * (relative - 0.15f)
                    }
                    val target = start + relativeTarget * span
                    val strideTime = (abs(target - position) * travelDp / random.nextInt(13, 24) * 1_000)
                        .toLong().coerceIn(430, 7_500)
                    val hop = strideTime < 2_000 && random.nextInt(5) == 0
                    begin(now, if (hop) Action.Hop else Action.Walk, target, if (hop) 680L else strideTime)
                }
            }
        }
        elapsed = (now - started).coerceIn(0L, duration)
        remaining = duration - elapsed
        val progress = elapsed.toFloat() / duration
        val eased = progress * progress * (3f - 2f * progress)
        position = from + (to - from) * eased
    }

    fun react(now: Long, tappedLeft: Boolean) {
        if (sheltering) {
            if (action != Action.HideExit) leave(now)
            return
        }
        val quickTap = lastTap >= 0L && now - lastTap < 480L
        lastTap = now
        if (quickTap) {
            val start = activeSide?.laneStart ?: 0f
            val end = activeSide?.laneEnd ?: 1f
            val span = end - start
            val direction = if (tappedLeft) 1f else -1f
            val away = (position + direction * span * 0.28f).coerceIn(start, end)
            val target = if (abs(away - position) > span * 0.05f) away else position - direction * span * 0.22f
            begin(now, Action.Hop, target.coerceIn(start, end), 540)
        } else {
            begin(now, Action.Greet, position, 720)
        }
    }

    private fun leave(now: Long) {
        val den = activeSide ?: shelter ?: return reset(now)
        nextHideAt = now + random.nextLong(17_000, 36_000)
        val destination = den.laneStart + (den.laneEnd - den.laneStart) * if (den.onRight) 0.32f else 0.68f
        begin(now, Action.HideExit, destination, 700)
    }

    private fun begin(now: Long, next: Action, destination: Float, time: Long) {
        from = position
        to = destination
        if (to != from) facingRight = to > from
        duration = time
        started = now
        action = next
        elapsed = 0L
        remaining = time
    }
}
