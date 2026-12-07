package io.github.hyperisland.utils

import io.github.hyperisland.R

internal const val KEEP_ISLAND_MASTER_KEY = "pref_keep_island_master_enabled"

internal enum class PrivacyIslandSide(val storageValue: String, val labelRes: Int) {
    HIDDEN("hidden", R.string.privacy_island_hidden),
    LEFT("left", R.string.left_side),
    RIGHT("right", R.string.right_side),
}

internal enum class PrivacyPermission(val storageValue: String, val labelRes: Int) {
    LOCATION("location", R.string.privacy_island_location),
    CAMERA("camera", R.string.privacy_island_camera),
    MICROPHONE("microphone", R.string.privacy_island_microphone),
}

internal enum class PrivacyIslandMode(val storageValue: String, val labelRes: Int, val summaryRes: Int) {
    ATTACHED("attached", R.string.privacy_island_mode_attached, R.string.privacy_island_mode_attached_summary),
    INDEPENDENT("independent", R.string.privacy_island_mode_independent, R.string.privacy_island_mode_independent_summary),
}

internal enum class PrivacyDotScope(val storageValue: String) {
    PRIMARY_ISLAND("keep"),
    ALL_ISLANDS("all");

    fun labelRes(mode: PrivacyIslandMode): Int = when {
        this == ALL_ISLANDS -> R.string.privacy_island_dot_scope_all
        mode == PrivacyIslandMode.INDEPENDENT -> R.string.privacy_island_dot_scope_independent
        else -> R.string.privacy_island_dot_scope_keep
    }
}

internal data class PrivacyDotGeometry(
    val offsetXDp: Int = 0,
    val offsetYDp: Int = 0,
    val sizePercent: Int = DEFAULT_SIZE,
) {
    companion object {
        val HORIZONTAL_OFFSET_RANGE = -10..10
        val VERTICAL_OFFSET_RANGE = -6..6
        val SIZE_RANGE = 30..150
        const val DEFAULT_SIZE = 100
        val DEFAULT = PrivacyDotGeometry()
    }
}

internal data class PrivacyIslandOptions(
    val permissionNameSide: PrivacyIslandSide = PrivacyIslandSide.HIDDEN,
    val applicationNameSide: PrivacyIslandSide = PrivacyIslandSide.RIGHT,
    val dotSide: PrivacyIslandSide = PrivacyIslandSide.RIGHT,
    val permissions: Set<PrivacyPermission> = PrivacyPermission.entries.toSet(),
    val iconSide: PrivacyIslandSide = PrivacyIslandSide.LEFT,
    val dotScope: PrivacyDotScope = PrivacyDotScope.PRIMARY_ISLAND,
    val mode: PrivacyIslandMode = PrivacyIslandMode.ATTACHED,
    val autoYield: Boolean = false,
    val dotGeometry: PrivacyDotGeometry = PrivacyDotGeometry.DEFAULT,
) {
    val autoYieldEnabled: Boolean
        get() = mode == PrivacyIslandMode.INDEPENDENT && autoYield

    fun movePermissionName(side: PrivacyIslandSide): PrivacyIslandOptions = copy(
        permissionNameSide = side,
        applicationNameSide = if (side != PrivacyIslandSide.HIDDEN && side == applicationNameSide) {
            permissionNameSide
        } else applicationNameSide,
    )

    fun moveApplicationName(side: PrivacyIslandSide): PrivacyIslandOptions = copy(
        applicationNameSide = side,
        permissionNameSide = if (side != PrivacyIslandSide.HIDDEN && side == permissionNameSide) {
            applicationNameSide
        } else permissionNameSide,
    )

    fun visibleTexts(permission: String, application: String): Pair<String, String> {
        fun textFor(side: PrivacyIslandSide): String = when (side) {
            permissionNameSide -> permission
            applicationNameSide -> application
            else -> ""
        }
        return textFor(PrivacyIslandSide.LEFT) to textFor(PrivacyIslandSide.RIGHT)
    }

    fun hasExpandedContent(texts: Pair<String, String>): Boolean =
        iconSide != PrivacyIslandSide.HIDDEN || texts.first.isNotBlank() || texts.second.isNotBlank()

    fun needsKeepIsland(keepIslandEnabled: Boolean): Boolean =
        mode == PrivacyIslandMode.ATTACHED && dotScope == PrivacyDotScope.PRIMARY_ISLAND && !keepIslandEnabled

    fun encode(): String = buildList {
        add(permissionNameSide.storageValue)
        add(applicationNameSide.storageValue)
        add(dotSide.storageValue)
        add(PrivacyPermission.entries.filter { it in permissions }.joinToString(",") { it.storageValue })
        add(iconSide.storageValue)
        add(dotScope.storageValue)
        add(mode.storageValue)
        if (autoYield || dotGeometry != PrivacyDotGeometry.DEFAULT) add(autoYield.toString())
        if (dotGeometry != PrivacyDotGeometry.DEFAULT) {
            add(listOf(dotGeometry.offsetXDp, dotGeometry.offsetYDp, dotGeometry.sizePercent).joinToString(","))
        }
    }.joinToString("|")

    companion object {
        const val ENABLED_KEY = "pref_keep_island_privacy_hint"
        const val KEY = "pref_keep_island_privacy_options"

        fun decode(raw: String): PrivacyIslandOptions {
            val values = raw.split('|', limit = 9)
            fun side(index: Int, fallback: PrivacyIslandSide): PrivacyIslandSide =
                PrivacyIslandSide.entries.firstOrNull { it.storageValue == values.getOrNull(index) }
                    ?: fallback
            val application = side(1, PrivacyIslandSide.RIGHT)
            val permission = side(0, PrivacyIslandSide.HIDDEN)
            val selected = values.getOrElse(3) { "" }.split(',')
            val geometry = values.getOrNull(8)?.split(',')
            return PrivacyIslandOptions(
                permissionNameSide = if (permission == application) PrivacyIslandSide.HIDDEN else permission,
                applicationNameSide = application,
                dotSide = side(2, PrivacyIslandSide.RIGHT).takeUnless { it == PrivacyIslandSide.HIDDEN }
                    ?: PrivacyIslandSide.RIGHT,
                permissions = PrivacyPermission.entries.filter { it.storageValue in selected }.toSet()
                    .ifEmpty { PrivacyPermission.entries.toSet() },
                iconSide = side(4, PrivacyIslandSide.LEFT),
                dotScope = PrivacyDotScope.entries.firstOrNull { it.storageValue == values.getOrNull(5) }
                    ?: PrivacyDotScope.PRIMARY_ISLAND,
                mode = PrivacyIslandMode.entries.firstOrNull { it.storageValue == values.getOrNull(6) }
                    ?: PrivacyIslandMode.ATTACHED,
                autoYield = values.getOrNull(7) == "true",
                dotGeometry = PrivacyDotGeometry(
                    offsetXDp = geometry?.getOrNull(0)?.toIntOrNull()
                        ?.coerceIn(PrivacyDotGeometry.HORIZONTAL_OFFSET_RANGE) ?: 0,
                    offsetYDp = geometry?.getOrNull(1)?.toIntOrNull()
                        ?.coerceIn(PrivacyDotGeometry.VERTICAL_OFFSET_RANGE) ?: 0,
                    sizePercent = geometry?.getOrNull(2)?.toIntOrNull()?.coerceIn(PrivacyDotGeometry.SIZE_RANGE)
                        ?: PrivacyDotGeometry.DEFAULT_SIZE,
                ),
            )
        }
    }
}
