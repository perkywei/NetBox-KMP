package com.netbox.app.ui.screens

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.netbox.app.ui.components.TopBarActionButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Info
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun TextConfigEditorScreen(
    title: String,
    warningText: String? = null,
    editableName: String? = null,
    allowEmpty: Boolean = false,
    readOnly: Boolean = false,
    onLoad: suspend () -> Result<String>,
    onSave: suspend (String) -> Pair<Boolean, String> = { true to "" },
    onSaveWithName: (suspend (newName: String, content: String) -> Pair<Boolean, String>)? = null,
    onSaved: () -> Unit = {},
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()

    var nameDraft by remember(editableName) { mutableStateOf(editableName.orEmpty()) }
    var content by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    BackHandler { if (readOnly || !saving) onBack() }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(title) {
        loading = true
        errorMsg = null
        onLoad().onSuccess { content = it }.onFailure { errorMsg = it.message ?: "读取失败" }
        loading = false
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    val canSave = !loading && !saving && (allowEmpty || content.isNotBlank()) && (editableName == null || nameDraft.isNotBlank())

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = title,
                actions = {
                    if (readOnly) {
                        TopBarActionButton(
                            text = if (copied) "已复制" else "复制",
                            onClick = {
                                com.netbox.app.common.platformBridge().copyToClipboard(content)
                                copied = true
                            },
                            enabled = !loading && content.isNotBlank(),
                            primary = true,
                            modifier = Modifier.padding(end = 10.dp),
                        )
                    } else {
                        TopBarActionButton(
                            text = if (saving) "保存中" else "保存",
                            onClick = {
                                scope.launch {
                                    saving = true
                                    errorMsg = null
                                    val (ok, msg) = if (onSaveWithName != null) {
                                        onSaveWithName(nameDraft.trim(), content)
                                    } else {
                                        onSave(content)
                                    }
                                    saving = false
                                    if (ok) onSaved() else errorMsg = msg
                                }
                            },
                            enabled = canSave,
                            primary = true,
                            modifier = Modifier.padding(end = 10.dp),
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        val imeBottom = 0.dp
        val bottomPadding = max(imeBottom, innerPadding.calculateBottomPadding())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding(), bottom = bottomPadding)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!warningText.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFF59E0B).copy(alpha = 0.16f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(imageVector = MiuixIcons.Info, contentDescription = null, tint = Color(0xFFD97706))
                    Spacer(Modifier.width(8.dp))
                    Text(text = warningText, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Color(0xFFB45309))
                }
            }
            if (!errorMsg.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFDC2626).copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(text = errorMsg.orEmpty(), fontSize = 12.sp, color = Color(0xFFDC2626))
                }
            }
            if (!readOnly && editableName != null) {
                TextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = "配置名称（同步 instance_name）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer)
                    .padding(if (readOnly) 0.dp else 12.dp),
            ) {
                if (loading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正在读取…", fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                } else if (readOnly) {
                    val lines = remember(content) { content.ifBlank { "(空)" }.lines() }
                    val listState = rememberLazyListState()
                    val hScrollState = rememberScrollState()
                    val gutterWidth = remember(lines.size) {
                        (lines.size.toString().length.coerceAtLeast(3) * 7.5f + 14f).dp
                    }
                    val density = LocalDensity.current
                    var trackHeightPx by remember { mutableIntStateOf(1) }
                    var isDraggingBar by remember { mutableStateOf(false) }
                    var dragFraction by remember { mutableFloatStateOf(0f) }

                    val showScrollbar by remember(lines.size) {
                        derivedStateOf {
                            val vis = listState.layoutInfo.visibleItemsInfo.size
                            lines.size > 1 && (vis == 0 || lines.size > vis)
                        }
                    }
                    val firstVisibleIdx by remember { derivedStateOf { listState.firstVisibleItemIndex } }
                    val visibleCount by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(1) } }
                    val maxScrollIdx = (lines.size - visibleCount).coerceAtLeast(1)
                    val progress = if (isDraggingBar) dragFraction else (firstVisibleIdx.toFloat() / maxScrollIdx.toFloat()).coerceIn(0f, 1f)
                    val thumbFraction = (visibleCount.toFloat() / lines.size.coerceAtLeast(1).toFloat()).coerceIn(0.06f, 1f)
                    val minThumbPx = with(density) { 36.dp.toPx() }
                    val thumbHeightPx = (trackHeightPx * thumbFraction).coerceAtLeast(minThumbPx).coerceAtMost(trackHeightPx.toFloat())
                    val maxThumbOffsetPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(0f)
                    val thumbOffsetPx = maxThumbOffsetPx * progress

                    fun scrollToFraction(frac: Float) {
                        val clamped = frac.coerceIn(0f, 1f)
                        dragFraction = clamped
                        val target = (clamped * maxScrollIdx).roundToInt().coerceIn(0, (lines.size - 1).coerceAtLeast(0))
                        scope.launch { listState.scrollToItem(target) }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp, end = 22.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(lines) { idx, line ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Text(
                                        text = "${idx + 1}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        lineHeight = 17.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.65f),
                                        textAlign = TextAlign.End,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .width(gutterWidth)
                                            .padding(start = 6.dp, end = 8.dp),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(0.5.dp)
                                            .height(17.sp.value.dp)
                                            .background(MiuixTheme.colorScheme.dividerLine),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .horizontalScroll(hScrollState, overscrollEffect = null)
                                            .padding(start = 8.dp, end = 8.dp),
                                    ) {
                                        Text(
                                            text = line.ifEmpty { " " },
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp,
                                            lineHeight = 17.sp,
                                            color = MiuixTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }

                        if (showScrollbar) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterEnd)
                                    .fillMaxHeight()
                                    .width(26.dp)
                                    .padding(vertical = 8.dp)
                                    .onSizeChanged { trackHeightPx = it.height.coerceAtLeast(1) }
                                    .pointerInput(lines.size, maxScrollIdx, trackHeightPx, thumbHeightPx) {
                                        detectTapGestures { offset ->
                                            val denom = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                                            scrollToFraction((offset.y - thumbHeightPx / 2f) / denom)
                                        }
                                    }
                                    .pointerInput(lines.size, maxScrollIdx, trackHeightPx, thumbHeightPx) {
                                        detectVerticalDragGestures(
                                            onDragStart = { offset ->
                                                isDraggingBar = true
                                                val denom = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                                                scrollToFraction((offset.y - thumbHeightPx / 2f) / denom)
                                            },
                                            onDragEnd = { isDraggingBar = false },
                                            onDragCancel = { isDraggingBar = false },
                                            onVerticalDrag = { change, _ ->
                                                change.consume()
                                                val denom = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
                                                scrollToFraction((change.position.y - thumbHeightPx / 2f) / denom)
                                            },
                                        )
                                    },
                            ) {
                                // Subtle track
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(end = 5.dp)
                                        .fillMaxHeight()
                                        .width(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.14f)),
                                )
                                // Draggable thumb
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset { IntOffset(0, thumbOffsetPx.roundToInt()) }
                                        .padding(end = 3.dp)
                                        .width(if (isDraggingBar) 8.dp else 6.dp)
                                        .height(with(density) { thumbHeightPx.toDp() })
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            if (isDraggingBar) MiuixTheme.colorScheme.primary
                                            else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.50f),
                                        ),
                                )
                            }

                            if (isDraggingBar) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset {
                                            val badgeY = (thumbOffsetPx + thumbHeightPx / 2f - with(density) { 12.dp.toPx() })
                                                .coerceIn(with(density) { 8.dp.toPx() }, (trackHeightPx - with(density) { 28.dp.toPx() }).coerceAtLeast(with(density) { 8.dp.toPx() }))
                                            IntOffset(-with(density) { 30.dp.toPx() }.roundToInt(), badgeY.roundToInt())
                                        }
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.85f))
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = "L${firstVisibleIdx + 1} / ${lines.size}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        color = MiuixTheme.colorScheme.surface,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        BasicTextField(
                            value = content,
                            onValueChange = { content = it },
                            textStyle = TextStyle(
                                color = MiuixTheme.colorScheme.onSurface,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            ),
                            cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                            minLines = 15,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 96.dp),
                        )
                    }
                }
            }
        }
    }
}
