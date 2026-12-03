package io.github.hyperisland.pet

import kotlin.math.abs
import kotlin.random.Random

/** Moves independently of the sprite frames so legacy packs can roam as well. */
internal class IslandPetRoam(private val random: Random = Random.Default) {
    enum class Action { Pause, Look, Walk, Hop, Greet }

    private var from = 0.5f
    private var to = from
    private var started = -1L
    private var duration = 580L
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
    val lifting: Float
        get() {
            if (action != Action.Hop && action != Action.Greet) return 0f
            val progress = elapsed.toFloat() / duration
            return 4f * progress * (1f - progress)
        }

    fun advance(now: Long, travelDp: Float) {
        if (started < 0L) started = now
        if (now - started >= duration) {
            position = to
            when {
                action == Action.Walk || action == Action.Hop || action == Action.Greet -> {
                    val look = random.nextInt(3) == 0
                    begin(now, if (look) Action.Look else Action.Pause, position, random.nextLong(850, 2_900))
                }
                travelDp < 4f -> {
                    begin(now, if (action == Action.Look) Action.Pause else Action.Look, position,
                        random.nextLong(1_500, 3_800))
                }
                else -> {
                    val movingRight = when {
                        position < 0.23f -> true
                        position > 0.77f -> false
                        else -> random.nextBoolean()
                    }
                    val target = if (random.nextBoolean()) {
                        if (movingRight) 1f else 0f
                    } else {
                        if (movingRight) random.nextFloat() * (0.85f - position) + position + 0.15f
                        else random.nextFloat() * (position - 0.15f)
                    }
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

    fun greet(now: Long) {
        begin(now, Action.Greet, position, 720L)
    }

    private fun begin(now: Long, next: Action, destination: Float, time: Long) {
        from = position
        to = destination
        if (to != from) facingRight = to > from
        duration = time
        started = now
        action = next
    }
}
