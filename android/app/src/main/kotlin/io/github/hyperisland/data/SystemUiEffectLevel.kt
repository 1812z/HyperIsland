package io.github.hyperisland.data

internal object SystemUiEffectLevel {
    const val KEY = "pref_system_ui_effect_level"
    const val SYSTEM = 0
    val levels = 1..6

    fun fromStoredValue(value: Long): Int =
        if (value in levels.first.toLong()..levels.last.toLong()) value.toInt() else SYSTEM
}
