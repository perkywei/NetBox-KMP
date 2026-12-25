package com.netbox.app.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun TopBarActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val colors = when {
        !enabled -> ButtonDefaults.textButtonColors(
            disabledColor = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f),
            disabledTextColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.36f),
        )
        primary -> ButtonDefaults.textButtonColorsPrimary()
        else -> ButtonDefaults.textButtonColors()
    }
    TextButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        colors = colors,
        minWidth = 60.dp,
        minHeight = 34.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        modifier = modifier,
    )
}
