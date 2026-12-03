package io.github.hyperisland.pet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.component.AppCard
import io.github.hyperisland.compose.component.SettingsActionWithArrow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DenDebugEvents(enabled: Boolean, onTrigger: (DenEvent, Boolean, Int?) -> Unit, onClearAchievements: () -> Unit) {
    var branch by rememberSaveable { mutableIntStateOf(0) }
    val branches = listOf(R.string.den_debug_random, R.string.den_debug_first, R.string.den_debug_second)
    AppCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.den_event_debug), style = MiuixTheme.textStyles.title3)
            Text(stringResource(R.string.den_event_debug_hint), color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                style = MiuixTheme.textStyles.body2)
        }
        SettingsActionWithArrow(
            title = stringResource(R.string.den_debug_branch),
            summary = stringResource(branches[branch]),
            enabled = enabled,
            onClick = { branch = (branch + 1) % branches.size },
        )
        DenEvent.entries.forEach { event ->
            SettingsActionWithArrow(
                title = stringResource(event.title),
                summary = stringResource(event.room.label),
                enabled = enabled,
                onClick = {
                    val stat = if (branch != 0 && (event == DenEvent.Bowl || event == DenEvent.Sun)) {
                        if (branch == 1) 20 else 80
                    } else null
                    val variant = when (branch) {
                        1 -> false
                        2 -> true
                        else -> kotlin.random.Random.nextBoolean()
                    }
                    onTrigger(event, variant, stat)
                },
            )
        }
        SettingsActionWithArrow(
            title = stringResource(R.string.den_debug_clear_achievements),
            summary = stringResource(R.string.den_debug_clear_achievements_hint),
            enabled = enabled,
            onClick = onClearAchievements,
        )
    }
}
