package com.netbox.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netbox.app.state.AppState
import com.netbox.app.data.ProxyMode
import com.netbox.app.ui.components.InfoBanner
import com.netbox.app.ui.components.NetBoxIcons
import com.netbox.app.ui.components.SegmentedTabBar
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun AppsScreen(
    currentMode: ProxyMode,
    initialSelected: Set<String>,
    moduleInstalled: Boolean,
    busy: Boolean,
    onOpenLogs: () -> Unit,
    onSave: (ProxyMode, Set<String>) -> Unit,
    bottomBarPadding: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val prefs = com.netbox.app.common.LocalPrefs
    val modeLabels = remember { ProxyMode.entries.map { it.label } }

    var apps by remember { mutableStateOf(com.netbox.app.common.platformBridge().installedApps()) }
    var loadingApps by remember { mutableStateOf(apps.isEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var mode by remember(currentMode) { mutableStateOf(currentMode) }
    var selected by remember(initialSelected) { mutableStateOf(initialSelected) }
    var query by remember { mutableStateOf("") }
    var showSystem by remember { mutableStateOf(prefs.getBoolean("show_system_apps", false)) }

    LaunchedEffect(Unit) {
        if (apps.isEmpty()) {
            loadingApps = true
            apps = com.netbox.app.common.platformBridge().installedApps(false)
            loadingApps = false
        }
    }

    val filtered = remember(apps, query, showSystem, initialSelected) {
        val q = query.trim().lowercase()
        apps.filter { app ->
            (showSystem || !app.isSystem) &&
                (q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q))
        }.sortedByDescending { it.packageName in initialSelected }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "应用分流",
                navigationIcon = {
                    val canSave = !busy && moduleInstalled
                    IconButton(
                        onClick = { onSave(mode, selected) },
                        enabled = canSave,
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Icon(
                            imageVector = NetBoxIcons.Save,
                            contentDescription = "保存",
                            tint = if (canSave) {
                                MiuixTheme.colorScheme.onSurface
                            } else {
                                MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.36f)
                            },
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenLogs,
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Notes,
                            contentDescription = "日志",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            SegmentedTabBar(
                tabs = modeLabels,
                selectedIndex = ProxyMode.entries.indexOf(mode).coerceAtLeast(0),
                onSelect = { mode = ProxyMode.entries[it] },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InfoBanner(text = "应用分流仅对 Mihomo 生效，EasyTier 不参与分流")

                TextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "搜索应用名称或包名",
                    leadingIcon = { Icon(imageVector = MiuixIcons.Search, contentDescription = null, modifier = Modifier.padding(start = 10.dp)) },
                    modifier = Modifier.fillMaxWidth(),
                )

                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperSwitch(
                        checked = showSystem,
                        onCheckedChange = {
                            showSystem = it
                            prefs.edit().putBoolean("show_system_apps", it).apply()
                        },
                        title = "显示系统应用",
                        summary = "已勾选 ${selected.size} 个应用",
                        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    )
                }

                if (loadingApps) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("正在读取应用列表…", fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                } else {
                    PullToRefresh(
                        isRefreshing = refreshing,
                        onRefresh = {
                            if (!refreshing) {
                                scope.launch {
                                    refreshing = true
                                    apps = com.netbox.app.common.platformBridge().installedApps(true)
                                    refreshing = false
                                }
                            }
                        },
                        refreshTexts = listOf("下拉刷新应用列表", "松开刷新", "正在刷新…", "刷新完成"),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    ) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize().overScrollVertical(),
                            contentPadding = PaddingValues(bottom = bottomBarPadding + 16.dp),
                        ) {
                            itemsIndexed(filtered, key = { _, app -> app.packageName }) { idx, app ->
                                val isChecked = app.packageName in selected
                                val topR = if (idx == 0) 16.dp else 0.dp
                                val botR = if (idx == filtered.lastIndex) 16.dp else 0.dp
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(topStart = topR, topEnd = topR, bottomStart = botR, bottomEnd = botR))
                                        .background(MiuixTheme.colorScheme.surfaceContainer),
                                ) {
                                    BasicComponent(
                                        title = app.label,
                                        summary = app.packageName,
                                        onClick = {
                                            selected = if (isChecked) selected - app.packageName else selected + app.packageName
                                        },
                                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                        startAction = {
                                            Box(
                                                modifier = Modifier
                                                    .padding(end = 10.dp)
                                                    .size(26.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(MiuixTheme.colorScheme.secondaryContainer),
                                            )
                                        },
                                        endActions = {
                                            Checkbox(
                                                state = if (isChecked) ToggleableState.On else ToggleableState.Off,
                                                onClick = {
                                                    selected = if (isChecked) selected - app.packageName else selected + app.packageName
                                                },
                                            )
                                        },
                                    )
                                    if (idx < filtered.lastIndex) {
                                        Box(
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp)
                                                .height(0.5.dp)
                                                .background(MiuixTheme.colorScheme.dividerLine),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
