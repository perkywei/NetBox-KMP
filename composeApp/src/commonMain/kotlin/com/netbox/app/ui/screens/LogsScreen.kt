package com.netbox.app.ui.screens

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.netbox.app.state.AppState
import com.netbox.app.ui.components.NetBoxIcons
import com.netbox.app.ui.components.SegmentedTabBar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

private val SpeedRegex = Regex("(?i)(generate_204|cp\\.cloudflare\\.com|connectivitycheck|url-test|health-?check|speedtest|test\\.delay)")
private val DateRegex = Regex("\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?(?:[+-]\\d{2}:\\d{2}|Z)?|\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")
private val ErrRegex = Regex("(?i)(\\[Error\\]|level=error|\\bERROR\\b|\\bFATAL\\b|failed|失败|错误)")
private val WarnRegex = Regex("(?i)(\\[Warn(?:ing)?\\]|level=warning|\\bWARN(?:ING)?\\b|警告)")
private val InfoRegex = Regex("(?i)(\\[Info\\]|level=info|\\bINFO\\b|已启动|成功|通过)")
private val ProtoRegex = Regex("(\\[TCP\\]|\\[UDP\\]|\\[DNS\\]|\\b(?:DIRECT|REJECT|MATCH)\\b|\\b\\d{1,3}(?:\\.\\d{1,3}){3}(?::\\d+)?\\b)")
private val LeadingTimeRegex = Regex("""^\s*(?:time="([^"]+)"|\[?(\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:[+-]\d{2}:?\d{2}|Z)?)\]?|\[?(\d{2}-\d{2} \d{2}:\d{2}:\d{2})\]?)\s*""")
private val IsoFullTimestampRegex = Regex(
    """^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})(?:\.(\d+))?(?:([+-])(\d{2}):?(\d{2})|Z)?$""",
)
private val NaiveDateTimeRegex = Regex("""^\d{4}-(\d{2}-\d{2})[T ](\d{2}:\d{2}:\d{2})""")
private val OffsetNoColonRegex = Regex("""([+-]\d{2})(\d{2})$""")
private val MihomoKvRegex = Regex("""^level=(\w+)\s+msg="(.*)"\s*$""")
private val MihomoKvPlainRegex = Regex("""^level=(\w+)\s+msg=(.*)$""")

@Composable
fun LogsScreen(
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val prefs = com.netbox.app.common.LocalPrefs
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val listState = rememberLazyListState()

    val tabs = remember {
        listOf("Mihomo" to "mihomo", "EasyTier" to "easytier", "管理器" to "service")
    }
    var selectedTab by remember { mutableIntStateOf(0) }
    var showMenu by remember { mutableStateOf(false) }
    val menuTransition = remember { MutableTransitionState(false) }
    LaunchedEffect(showMenu) { menuTransition.targetState = showMenu }
    var autoRefresh by remember { mutableStateOf(true) }
    var ignoreSpeed by remember { mutableStateOf(true) }
    var wordWrap by remember { mutableStateOf(true) }
    var showTimestamp by remember { mutableStateOf(prefs.getBoolean("logs_show_timestamp", true)) }
    var showLatest by remember { mutableStateOf(prefs.getBoolean("logs_show_latest", true)) }
    var autoFollowBottom by remember { mutableStateOf(showLatest) }
    val isAtBottom by remember { derivedStateOf { !listState.canScrollForward } }
    var rawLog by remember { mutableStateOf("加载中…") }
    var copyFeedback by remember { mutableStateOf(false) }
    var exportFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedTab) {
        autoFollowBottom = showLatest
        rawLog = "加载中…"
        rawLog = AppState.backend.getLogs(tabs[selectedTab].second, 250)
    }
    LaunchedEffect(listState.isScrollInProgress, isAtBottom) {
        if (listState.isScrollInProgress && !isAtBottom) {
            autoFollowBottom = false
        } else if (isAtBottom) {
            autoFollowBottom = true
        }
    }
    LaunchedEffect(autoRefresh, selectedTab) {
        while (autoRefresh) {
            delay(2500)
            rawLog = AppState.backend.getLogs(tabs[selectedTab].second, 250)
        }
    }
    LaunchedEffect(copyFeedback) { if (copyFeedback) { delay(1800); copyFeedback = false } }
    LaunchedEffect(exportFeedback) { if (exportFeedback != null) { delay(2800); exportFeedback = null } }

    val filteredLines = remember(rawLog, ignoreSpeed) {
        val all = rawLog.lines()
        if (!ignoreSpeed) all else all.filter { !SpeedRegex.containsMatchIn(it) }.ifEmpty { listOf("(已过滤全部测速日志)") }
    }
    val filteredText = remember(filteredLines) { filteredLines.joinToString("\n") }

    val offsetY = with(LocalDensity.current) { 48.dp.roundToPx() }
    val offsetX = with(LocalDensity.current) { 8.dp.roundToPx() }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "运行日志",
                navigationIcon = {
                    Box {
                        IconButton(onClick = { showMenu = !showMenu }, modifier = Modifier.padding(start = 4.dp)) {
                            Icon(imageVector = MiuixIcons.Settings, contentDescription = "选项", tint = MiuixTheme.colorScheme.onSurface)
                        }
                        if (menuTransition.currentState || menuTransition.targetState) {
                            Popup(
                                alignment = Alignment.TopStart,
                                offset = IntOffset(offsetX, offsetY),
                                onDismissRequest = { showMenu = false },
                                properties = PopupProperties(focusable = true),
                            ) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visibleState = menuTransition,
                                    enter = fadeIn(tween(180)) + scaleIn(
                                        initialScale = 0.88f,
                                        transformOrigin = TransformOrigin(0f, 0f),
                                        animationSpec = tween(180),
                                    ),
                                    exit = fadeOut(tween(130)) + scaleOut(
                                        targetScale = 0.88f,
                                        transformOrigin = TransformOrigin(0f, 0f),
                                        animationSpec = tween(130),
                                    ),
                                ) {
                                    Card(modifier = Modifier.width(230.dp).shadow(12.dp, RoundedCornerShape(16.dp)), cornerRadius = 16.dp) {
                                        SuperSwitch(checked = autoRefresh, onCheckedChange = { autoRefresh = it }, title = "自动刷新", insideMargin = PaddingValues(14.dp, 10.dp))
                                        SuperSwitch(checked = ignoreSpeed, onCheckedChange = { ignoreSpeed = it }, title = "忽略测速日志", insideMargin = PaddingValues(14.dp, 10.dp))
                                        SuperSwitch(checked = wordWrap, onCheckedChange = { wordWrap = it }, title = "自动换行", insideMargin = PaddingValues(14.dp, 10.dp))
                                        SuperSwitch(
                                            checked = showTimestamp,
                                            onCheckedChange = {
                                                showTimestamp = it
                                                prefs.edit().putBoolean("logs_show_timestamp", it).apply()
                                            },
                                            title = "显示时间",
                                            insideMargin = PaddingValues(14.dp, 10.dp),
                                        )
                                        SuperSwitch(
                                            checked = showLatest,
                                            onCheckedChange = {
                                                showLatest = it
                                                if (it) autoFollowBottom = true
                                                prefs.edit().putBoolean("logs_show_latest", it).apply()
                                            },
                                            title = "显示最新日志",
                                            insideMargin = PaddingValues(14.dp, 10.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface).navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (exportFeedback != null) Text(exportFeedback.orEmpty(), fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.align(Alignment.CenterHorizontally))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(
                        text = "清空",
                        onClick = {
                            scope.launch {
                                val res = AppState.backend.clearLogs(tabs[selectedTab].second)
                                rawLog = AppState.backend.getLogs(tabs[selectedTab].second, 250)
                                exportFeedback = if (res.isSuccess) "已清空当前日志" else "清空失败: ${res.err}"
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(color = Color(0xFFDC2626), textColor = Color.White),
                        minHeight = 46.dp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = if (copyFeedback) "已复制" else "复制",
                        onClick = {
                            com.netbox.app.common.platformBridge().copyToClipboard(filteredText)
                            copyFeedback = true
                        },
                        minHeight = 46.dp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "导出",
                        onClick = {
                            scope.launch {
                                val res = AppState.backend.exportLog(tabs[selectedTab].second, filteredText)
                                exportFeedback = res.fold(onSuccess = { "已导出至 $it" }, onFailure = { "导出失败: ${it.message}" })
                            }
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        minHeight = 46.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 12.dp)) {
            SegmentedTabBar(
                tabs = remember(tabs) { tabs.map { it.first } },
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                modifier = Modifier.padding(vertical = 6.dp),
            )
            Spacer(Modifier.height(6.dp))
            val displayLines = remember(filteredLines, showTimestamp) {
                filteredLines.map { formatLogForDisplay(it, showTimestamp) }
            }
            LaunchedEffect(displayLines, autoFollowBottom, selectedTab) {
                if (autoFollowBottom && displayLines.isNotEmpty()) {
                    listState.scrollToItem(displayLines.lastIndex, Int.MAX_VALUE / 2)
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(MiuixTheme.colorScheme.surfaceContainer).padding(12.dp)) {
                val mod = if (wordWrap) Modifier.fillMaxSize().overScrollVertical() else Modifier.fillMaxSize().overScrollVertical().horizontalScroll(rememberScrollState())
                LazyColumn(state = listState, modifier = mod, contentPadding = PaddingValues(bottom = 12.dp)) {
                    itemsIndexed(displayLines) { _, line ->
                        Text(
                            text = highlight(line, dark),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 17.sp,
                            softWrap = wordWrap,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = displayLines.isNotEmpty() && !isAtBottom,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 4.dp, bottom = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MiuixTheme.colorScheme.surface)
                            .border(1.dp, MiuixTheme.colorScheme.dividerLine, CircleShape)
                            .clickable {
                                autoFollowBottom = true
                                scope.launch {
                                    if (displayLines.isNotEmpty()) {
                                        listState.scrollToItem(displayLines.lastIndex, Int.MAX_VALUE / 2)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = NetBoxIcons.ArrowDown,
                            contentDescription = "回到底部",
                            tint = if (autoRefresh) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun extractUnifiedTimestamp(rawTs: String): String? {
    val clean = rawTs.trim()
    if (clean.isEmpty()) return null
    IsoFullTimestampRegex.matchEntire(clean)?.let { m ->
        val year = m.groupValues[1].toLongOrNull() ?: return@let
        val month = m.groupValues[2].toLongOrNull() ?: return@let
        val day = m.groupValues[3].toLongOrNull() ?: return@let
        val hour = m.groupValues[4].toLongOrNull() ?: return@let
        val minute = m.groupValues[5].toLongOrNull() ?: return@let
        val second = m.groupValues[6].toLongOrNull() ?: return@let
        val frac = m.groupValues[7]
        val millis = (frac.padEnd(3, '0').take(3)).toLongOrNull() ?: 0L
        val hasZone = clean.endsWith("Z", ignoreCase = true) || m.groupValues[8].isNotEmpty()
        if (hasZone) {
            val offsetMinutes = when {
                clean.endsWith("Z", ignoreCase = true) -> 0
                else -> {
                    val sign = if (m.groupValues[8] == "-") -1 else 1
                    sign * ((m.groupValues[9].toIntOrNull() ?: 0) * 60 + (m.groupValues[10].toIntOrNull() ?: 0))
                }
            }
            val epoch = com.netbox.app.common.TimeFormat.epochMillis(
                year, month, day, hour, minute, second, millis,
            )
            val localMillis = epoch - offsetMinutes * 60_000L +
                com.netbox.app.common.platformBridge().timezoneOffsetMinutes() * 60_000L
            return com.netbox.app.common.TimeFormat.format("MM-dd HH:mm:ss", localMillis)
        }
        return "${m.groupValues[2]}-${m.groupValues[3]} ${m.groupValues[4]}:${m.groupValues[5]}"
    }
    NaiveDateTimeRegex.find(clean)?.let { m ->
        return "${m.groupValues[1]} ${m.groupValues[2]}"
    }
    if (Regex("""^\d{2}-\d{2} \d{2}:\d{2}:\d{2}$""").matches(clean)) {
        return clean
    }
    return null
}

private fun formatLogForDisplay(line: String, showTimestamp: Boolean): String {
    val match = LeadingTimeRegex.find(line)
    val rawTs = match?.let {
        it.groupValues[1].ifBlank { it.groupValues[2].ifBlank { it.groupValues[3] } }
    }.orEmpty()
    val ts = if (showTimestamp) extractUnifiedTimestamp(rawTs) else null
    val stripped = if (match != null) {
        val hadUnclosedBracket = match.value.trimStart().startsWith("[") && !match.value.trimEnd().endsWith("]")
        val rest = line.removeRange(match.range).trimStart()
        if (hadUnclosedBracket && rest.isNotEmpty() && !rest.startsWith("[")) "[$rest" else rest
    } else {
        line.trimStart()
    }
    val m = MihomoKvRegex.matchEntire(stripped) ?: MihomoKvPlainRegex.matchEntire(stripped)
    val body = if (m != null) {
        val lvl = when (m.groupValues[1].lowercase()) {
            "warning", "warn" -> "Warn"
            "error" -> "Error"
            "fatal" -> "Fatal"
            "info" -> "Info"
            "debug" -> "Debug"
            else -> m.groupValues[1].replaceFirstChar { it.uppercase() }
        }
        "$lvl: ${m.groupValues[2]}"
    } else {
        stripped.ifBlank { if (match != null) "" else line }
    }
    return when {
        ts != null && body.isNotBlank() -> "$ts $body"
        ts != null -> ts
        else -> body.ifBlank { line }
    }
}

private fun highlight(line: String, dark: Boolean): AnnotatedString = buildAnnotatedString {
    append(line)
    val cDate = if (dark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val cErr = if (dark) Color(0xFFF87171) else Color(0xFFDC2626)
    val cWarn = if (dark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val cInfo = if (dark) Color(0xFF4ADE80) else Color(0xFF16A34A)
    val cProto = if (dark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
    DateRegex.findAll(line).forEach { addStyle(SpanStyle(color = cDate), it.range.first, it.range.last + 1) }
    ProtoRegex.findAll(line).forEach { addStyle(SpanStyle(color = cProto), it.range.first, it.range.last + 1) }
    InfoRegex.findAll(line).forEach { addStyle(SpanStyle(color = cInfo, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1) }
    WarnRegex.findAll(line).forEach { addStyle(SpanStyle(color = cWarn, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1) }
    ErrRegex.findAll(line).forEach { addStyle(SpanStyle(color = cErr, fontWeight = FontWeight.SemiBold), it.range.first, it.range.last + 1) }
}
