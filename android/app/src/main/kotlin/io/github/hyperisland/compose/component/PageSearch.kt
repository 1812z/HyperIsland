package io.github.hyperisland.compose.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.hyperisland.R
import io.github.hyperisland.compose.theme.LocalTopBarGlassEnabled
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchBar
import top.yukonga.miuix.kmp.basic.SearchBarDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PageSearchField(
    label: String,
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val backdrop = if (LocalTopBarGlassEnabled.current) uiGlassBackdrop() else null
    val keyboardController = LocalSoftwareKeyboardController.current
    var expanded by remember { mutableStateOf(false) }

    SearchBar(
        modifier = modifier.fillMaxWidth(),
        // 水平留白由页面统一设置，搜索框和取消按钮共用卡片边界。
        insideMargin = DpSize.Zero,
        expanded = expanded,
        onExpandedChange = { expanded = it },
        inputField = {
            InputField(
                query = query,
                onQueryChange = onQueryChange,
                onSearch = { keyboardController?.hide() },
                expanded = expanded,
                onExpandedChange = { expanded = it },
                label = label,
                color = Color.Transparent,
                modifier = Modifier.glassPill(
                    backdrop = backdrop,
                    cornerRadius = SearchBarDefaults.InputFieldMinHeight / 2,
                ),
            )
        },
        outsideEndAction = {
            Box(
                modifier = Modifier
                    .padding(start = 4.dp, end = 8.dp)
                    .sizeIn(minWidth = 48.dp, minHeight = SearchBarDefaults.InputFieldMinHeight)
                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                        expanded = false
                    },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(stringResource(R.string.cancel), color = MiuixTheme.colorScheme.primary)
            }
        },
    ) {}
}
