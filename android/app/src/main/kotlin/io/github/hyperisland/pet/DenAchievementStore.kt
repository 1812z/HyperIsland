package io.github.hyperisland.pet

import android.content.Context
import android.content.SharedPreferences

internal data class DenAchievementRecord(val timeMillis: Long?, val petName: String?)
internal data class DenAchievements(
    val adoption: DenAchievementRecord?,
    val bond: DenAchievementRecord?,
    val events: Map<DenEvent, DenAchievementRecord>,
)

internal class DenAchievementStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("HyperIslandPetAchievements", Context.MODE_PRIVATE)

    fun read() = DenAchievements(read(ADOPTION), read(BOND), DenEvent.entries.mapNotNull { event ->
        read("event_${event.name}")?.let { event to it }
    }.toMap())

    fun recordEvent(event: DenEvent, name: String) = synchronized(lock) {
        val key = "event_${event.name}"
        if (!prefs.getBoolean(key, false)) {
            prefs.edit().apply { unlock(key, System.currentTimeMillis(), name) }.apply()
        }
    }

    fun record(
        state: CatState,
        adoptedAt: Long? = null,
        bondedAt: Long? = null,
        modelName: String? = null,
    ) = synchronized(lock) {
        val adoption = !prefs.getBoolean(ADOPTION, false)
        val bond = state.affection >= 100 && !prefs.getBoolean(BOND, false)
        if (adoption || bond) {
            val name = state.nickname ?: modelName
            prefs.edit().apply {
                if (adoption) unlock(ADOPTION, adoptedAt, name.takeIf { adoptedAt != null })
                if (bond) unlock(BOND, bondedAt, name)
            }.apply()
        }
    }

    private fun read(key: String): DenAchievementRecord? {
        if (!prefs.getBoolean(key, false)) return null
        return DenAchievementRecord(prefs.getLong("${key}_time", 0L).takeIf { it > 0 }, prefs.getString("${key}_pet", null))
    }

    private fun SharedPreferences.Editor.unlock(key: String, time: Long?, name: String?) {
        putBoolean(key, true)
        if (time != null) putLong("${key}_time", time)
        if (name != null) putString("${key}_pet", name)
    }

    fun clear() = synchronized(lock) {
        prefs.edit().clear().apply()
    }

    fun observe(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private companion object {
        const val ADOPTION = "adoption"
        const val BOND = "bond"
        val lock = Any()
    }
}
