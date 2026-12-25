package com.netbox.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val HintTeal = Color(0xFF0F766E)
private val InlineTokenRegex = Regex("""\*\*(.+?)\*\*|`([^`]+)`""")

@Composable
fun InfoBanner(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(HintTeal.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = MiuixIcons.Info,
            contentDescription = null,
            tint = HintTeal,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = HintTeal,
        )
    }
}

@Composable
fun HelpIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.16f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "?",
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
fun HelpDialog(
    title: String?,
    message: String?,
    onDismiss: () -> Unit,
) {
    val lines = message.orEmpty()
        .lines()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val bodyColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val strongColor = MiuixTheme.colorScheme.onSurface

    SuperDialog(
        show = title != null && message != null,
        title = title.orEmpty(),
        summary = null,
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                lines.forEach { rawLine ->
                    val isBullet = rawLine.startsWith("• ") || rawLine.startsWith("- ")
                    val content = if (isBullet) rawLine.drop(2).trimStart() else rawLine
                    val formatted = formatHelpLine(content, strongColor, bodyColor)
                    if (isBullet) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 8.dp, end = 8.dp)
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(HintTeal),
                            )
                            Text(
                                text = formatted,
                                fontSize = 13.5.sp,
                                lineHeight = 20.sp,
                                color = bodyColor,
                                textAlign = TextAlign.Start,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    } else {
                        Text(
                            text = formatted,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = bodyColor,
                            textAlign = TextAlign.Start,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            TextButton(
                text = "知道了",
                onClick = onDismiss,
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun formatHelpLine(
    line: String,
    strongColor: Color,
    bodyColor: Color,
): AnnotatedString = buildAnnotatedString {
    val labelEnd = line.indexOf('：').takeIf { it in 1..32 }
        ?: line.indexOf(':').takeIf { it in 1..32 && (it + 1 >= line.length || line[it + 1] == ' ') }

    fun appendWithInline(text: String, baseWeight: FontWeight = FontWeight.Normal, baseColor: Color = bodyColor) {
        var cursor = 0
        InlineTokenRegex.findAll(text).forEach { m ->
            if (m.range.first > cursor) {
                pushStyle(SpanStyle(color = baseColor, fontWeight = baseWeight))
                append(text.substring(cursor, m.range.first))
                pop()
            }
            val bold = m.groupValues[1]
            val code = m.groupValues[2]
            if (bold.isNotEmpty()) {
                pushStyle(SpanStyle(color = strongColor, fontWeight = FontWeight.SemiBold))
                append(bold)
                pop()
            } else {
                pushStyle(SpanStyle(color = strongColor, fontFamily = FontFamily.Monospace, fontSize = 12.5.sp))
                append(code)
                pop()
            }
            cursor = m.range.last + 1
        }
        if (cursor < text.length) {
            pushStyle(SpanStyle(color = baseColor, fontWeight = baseWeight))
            append(text.substring(cursor))
            pop()
        }
    }

    if (labelEnd != null && !line.substring(0, labelEnd).contains("http")) {
        appendWithInline(line.substring(0, labelEnd + 1), FontWeight.SemiBold, strongColor)
        appendWithInline(line.substring(labelEnd + 1))
    } else {
        appendWithInline(line)
    }
}
