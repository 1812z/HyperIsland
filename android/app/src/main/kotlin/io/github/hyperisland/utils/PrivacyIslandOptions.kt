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

internal enum class PrivacyDotScope(val storageValue: String, val labelRes: Int) {
    KEEP_ISLAND("keep", R.string.privacy_island_dot_scope_keep),
    ALL_ISLANDS("all", R.string.privacy_island_dot_scope_all),
}

internal data class PrivacyIslandOptions(
    val permissionNameSide: PrivacyIslandSide = PrivacyIslandSide.HIDDEN,
    val applicationNameSide: PrivacyIslandSide = PrivacyIslandSide.RIGHT,
    val dotSide: PrivacyIslandSide = PrivacyIslandSide.RIGHT,
    val permissions: Set<PrivacyPermission> = PrivacyPermission.entries.toSet(),
    val iconSide: PrivacyIslandSide = PrivacyIslandSide.LEFT,
    val dotScope: PrivacyDotScope = PrivacyDotScope.KEEP_ISLAND,
) {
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
        dotScope == PrivacyDotScope.KEEP_ISLAND && !keepIslandEnabled

    fun encode(): String = listOf(
        permissionNameSide.storageValue,
        applicationNameSide.storageValue,
        dotSide.storageValue,
        PrivacyPermission.entries.filter { it in permissions }.joinToString(",") { it.storageValue },
        iconSide.storageValue,
        dotScope.storageValue,
    ).joinToString("|")

    companion object {
        const val ENABLED_KEY = "pref_keep_island_privacy_hint"
        const val KEY = "pref_keep_island_privacy_options"

        fun decode(raw: String): PrivacyIslandOptions {
            val values = raw.split('|', limit = 6)
            fun side(index: Int, fallback: PrivacyIslandSide): PrivacyIslandSide =
                PrivacyIslandSide.entries.firstOrNull { it.storageValue == values.getOrNull(index) }
                    ?: fallback
            val application = side(1, PrivacyIslandSide.RIGHT)
            val permission = side(0, PrivacyIslandSide.HIDDEN)
            val selected = values.getOrElse(3) { "" }.split(',')
            return PrivacyIslandOptions(
                permissionNameSide = if (permission == application) PrivacyIslandSide.HIDDEN else permission,
                applicationNameSide = application,
                dotSide = side(2, PrivacyIslandSide.RIGHT).takeUnless { it == PrivacyIslandSide.HIDDEN }
                    ?: PrivacyIslandSide.RIGHT,
                permissions = PrivacyPermission.entries.filter { it.storageValue in selected }.toSet()
                    .ifEmpty { PrivacyPermission.entries.toSet() },
                iconSide = side(4, PrivacyIslandSide.LEFT),
                dotScope = PrivacyDotScope.entries.firstOrNull { it.storageValue == values.getOrNull(5) }
                    ?: PrivacyDotScope.KEEP_ISLAND,
            )
        }
    }
}
