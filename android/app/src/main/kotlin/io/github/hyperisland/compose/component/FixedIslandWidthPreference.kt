package io.github.hyperisland.compose.component

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import io.github.hyperisland.R
import io.github.hyperisland.utils.IslandWidthPreferences
import kotlin.math.roundToInt

@Composable
internal fun IslandSettingsVisibility(visible: Boolean, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            animationSpec = tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top,
        ) + slideInVertically(
            animationSpec = tween(LAYER_ENTER_DURATION, easing = FastOutSlowInEasing),
            initialOffsetY = { -it / 4 },
        ) + fadeIn(tween(LAYER_ENTER_DURATION / 2)),
        exit = shrinkVertically(
            animationSpec = tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top,
        ) + slideOutVertically(
            animationSpec = tween(LAYER_EXIT_DURATION, easing = FastOutSlowInEasing),
            targetOffsetY = { -it / 4 },
        ) + fadeOut(tween(LAYER_EXIT_DURATION / 2)),
    ) {
        content()
    }
}

@Composable
internal fun FixedIslandWidthPreference(
    @StringRes title: Int,
    checked: Boolean,
    widthDp: Int,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    onWidthChange: (Int) -> Unit,
) {
    PreferenceSwitch(
        title = stringResource(title),
        summary = null,
        icon = null,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
    )
    val showSlider = enabled && checked
    IslandSettingsVisibility(visible = showSlider) {
        var draftWidth by remember(widthDp) { mutableIntStateOf(widthDp) }
        PreferenceSlider(
            title = stringResource(R.string.keep_island_fixed_width),
            icon = null,
            value = draftWidth.toFloat(),
            valueText = stringResource(R.string.dp_value, draftWidth),
            valueRange = IslandWidthPreferences.MIN_DP.toFloat()..IslandWidthPreferences.MAX_DP.toFloat(),
            steps = IslandWidthPreferences.MAX_DP - IslandWidthPreferences.MIN_DP - 1,
            onValueChange = { draftWidth = it.roundToInt() },
            onValueChangeFinished = {
                if (showSlider) onWidthChange(draftWidth)
            },
        )
    }
}
