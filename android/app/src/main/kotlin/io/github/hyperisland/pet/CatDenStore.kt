package io.github.hyperisland.pet

import android.content.Context
import io.github.hyperisland.R

internal enum class CatCare(val fullness: Int, val mood: Int, val energy: Int, val bond: Int, val cooldown: Long) {
    Feed(24, 3, 0, 2, 3_000),
    Play(-4, 28, -15, 4, 5_000),
    Pet(0, 7, 0, 1, 15_000),
    Rest(0, 2, 32, 1, 8_000),
}

internal data class CatState(
    val fullness: Int = 76,
    val mood: Int = 72,
    val affection: Int = 0,
    val energy: Int = 80,
    val interactions: Int = 0,
    val cooldowns: Map<CatCare, Long> = emptyMap(),
    val nickname: String? = null,
) {
    fun canCare(action: CatCare): Boolean = when (action) {
        CatCare.Feed -> fullness < 100
        CatCare.Play -> mood < 100 && energy >= 15 && fullness >= 5
        CatCare.Pet -> true
        CatCare.Rest -> energy < 100
    }

    fun onCooldown(action: CatCare) = (cooldowns[action] ?: 0L) > 0L
}

internal enum class PetCareFeedback { Success, Full, Happy, Tired, Hungry, Rested, Cooldown }
internal data class PetCareResult(val state: CatState, val feedback: PetCareFeedback)

internal fun CatCare.motion() = when (this) {
    CatCare.Feed -> PetMotion.Eat
    CatCare.Play -> PetMotion.Jump
    CatCare.Pet -> PetMotion.Wave
    CatCare.Rest -> PetMotion.Sleep
}

internal fun CatCare.label() = when (this) {
    CatCare.Feed -> R.string.cat_den_feed
    CatCare.Play -> R.string.cat_den_play
    CatCare.Pet -> R.string.pet_care_pet
    CatCare.Rest -> R.string.pet_care_rest
}

internal fun CatCare.message(feedback: PetCareFeedback) = when (feedback) {
    PetCareFeedback.Success -> when (this) {
        CatCare.Feed -> R.string.cat_den_fed
        CatCare.Play -> R.string.cat_den_played
        CatCare.Pet -> R.string.pet_care_petted
        CatCare.Rest -> R.string.pet_care_rested
    }
    PetCareFeedback.Full -> R.string.pet_care_full
    PetCareFeedback.Happy -> R.string.pet_care_happy
    PetCareFeedback.Tired -> R.string.pet_care_tired
    PetCareFeedback.Hungry -> R.string.pet_care_hungry
    PetCareFeedback.Rested -> R.string.pet_care_full_energy
    PetCareFeedback.Cooldown -> R.string.pet_care_cooldown
}

internal fun limitPetName(value: String): String {
    val singleLine = value.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
    val count = singleLine.codePointCount(0, singleLine.length).coerceAtMost(24)
    return singleLine.substring(0, singleLine.offsetByCodePoints(0, count))
}

/** The den's progress belongs to this installation and is kept out of presets. */
internal class CatDenStore(context: Context, id: String) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(preferencesName(id), Context.MODE_PRIVATE)

    fun read(now: Long = System.currentTimeMillis()): CatState? {
        val lastFed = prefs.getLong("fed_at", 0L)
        if (lastFed == 0L) return null
        return CatState(
            fullness = decayed(prefs.getInt("fullness", 76), now, lastFed, 18),
            mood = decayed(prefs.getInt("mood", 72), now, prefs.getLong("played_at", lastFed), 30),
            affection = prefs.getInt("affection", 0).coerceIn(0, 100),
            energy = decayed(prefs.getInt("energy", 80), now, prefs.getLong("energy_at", lastFed), 40),
            interactions = prefs.getInt("interactions", 0).coerceAtLeast(0),
            nickname = prefs.getString("nickname", null)?.takeIf(String::isNotBlank),
            cooldowns = CatCare.entries.associateWith { action ->
                val last = prefs.getLong("care_${action.name}", 0L)
                if (last == 0L) 0L else (action.cooldown - (now - last).coerceAtLeast(0L)).coerceAtLeast(0L)
            },
        )
    }

    fun observe(onChange: () -> Unit): () -> Unit {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun adopt(name: String): CatState = synchronized(lock) {
        val now = System.currentTimeMillis()
        read(now)?.let { return@synchronized it }
        val nickname = limitPetName(name.trim()).trim()
        require(nickname.isNotEmpty())
        CatState(nickname = nickname).also { cat ->
            prefs.edit()
                .putString("nickname", nickname)
                .putLong("fed_at", now)
                .putLong("played_at", now)
                .putInt("fullness", cat.fullness)
                .putInt("mood", cat.mood)
                .putInt("affection", cat.affection)
                .putLong("energy_at", now)
                .apply()
            DenAchievementStore(app).record(cat, adoptedAt = now)
        }
    }

    fun rename(name: String): CatState? = synchronized(lock) {
        val nickname = limitPetName(name.trim()).trim()
        require(nickname.isNotEmpty())
        val cat = read() ?: return@synchronized null
        prefs.edit().putString("nickname", nickname).apply()
        cat.copy(nickname = nickname)
    }

    fun isAdopted(): Boolean = prefs.getLong("fed_at", 0L) != 0L

    fun abandon() = synchronized(lock) {
        read()?.let { DenAchievementStore(app).record(it) }
        prefs.edit().clear().apply()
    }

    fun care(action: CatCare): PetCareResult? = synchronized(lock) {
        val now = System.currentTimeMillis()
        val cat = read(now) ?: return@synchronized null
        val denied = when {
            !cat.canCare(action) -> when (action) {
                CatCare.Feed -> PetCareFeedback.Full
                CatCare.Play -> if (cat.energy < 15) PetCareFeedback.Tired else if (cat.fullness < 5) PetCareFeedback.Hungry else PetCareFeedback.Happy
                CatCare.Rest -> PetCareFeedback.Rested
                CatCare.Pet -> null
            }
            cat.onCooldown(action) -> PetCareFeedback.Cooldown
            else -> null
        }
        if (denied != null) return@synchronized PetCareResult(cat, denied)
        val updated = cat.copy(
            fullness = (cat.fullness + action.fullness).coerceIn(0, 100),
            mood = (cat.mood + action.mood).coerceIn(0, 100),
            affection = (cat.affection + action.bond).coerceAtMost(100),
            energy = (cat.energy + action.energy).coerceIn(0, 100),
            interactions = cat.interactions.coerceAtMost(Int.MAX_VALUE - 1) + 1,
        )
        val editor = prefs.edit().putInt("affection", updated.affection).putInt("interactions", updated.interactions)
            .putLong("care_${action.name}", now)
        if (action.fullness != 0) editor.putInt("fullness", updated.fullness).putLong("fed_at", now)
        if (action.mood != 0) editor.putInt("mood", updated.mood).putLong("played_at", now)
        if (action.energy != 0 || !prefs.contains("energy_at")) editor.putInt("energy", updated.energy).putLong("energy_at", now)
        editor.apply()
        DenAchievementStore(app).record(updated, bondedAt = now.takeIf { cat.affection < 100 && updated.affection == 100 })
        PetCareResult(read(now) ?: updated, PetCareFeedback.Success)
    }

    private fun decayed(value: Int, now: Long, updated: Long, minutesPerPoint: Int): Int {
        val elapsed = (now - updated).coerceIn(0, MAX_DECAY_MILLIS)
        return (value - (elapsed / (minutesPerPoint * MINUTE)).toInt()).coerceIn(0, 100)
    }

    companion object {
        private val lock = Any()
        fun preferencesName(id: String) = "HyperIslandPet-$id"

        private const val MINUTE = 60_000L
        private const val MAX_DECAY_MILLIS = 100 * 30 * MINUTE
    }
}
