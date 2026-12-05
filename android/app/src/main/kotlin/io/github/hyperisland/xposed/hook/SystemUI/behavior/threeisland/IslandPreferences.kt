package io.github.hyperisland.xposed.hook.SystemUI.behavior.threeisland

internal interface IslandSettings {
    val removePlaceholder: Boolean get() = false
    val threeIslands: Boolean
    val landscapeFull: Boolean get() = false
    val landscapeMore: Boolean get() = false
    val statusIconDuo: Boolean get() = false
}

internal object ThreeIslandPreferences : IslandSettings {
    override val threeIslands = true
}
