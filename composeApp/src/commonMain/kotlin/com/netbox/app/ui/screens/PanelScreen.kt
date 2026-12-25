package com.netbox.app.ui.screens

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netbox.app.state.AppState
import com.netbox.app.data.EasyTierPeerInfo
import com.netbox.app.data.EasyTierRouteInfo
import com.netbox.app.data.EasyTierStatus
import com.netbox.app.data.MihomoStatus
import com.netbox.app.ui.components.DashboardWebView
import com.netbox.app.ui.components.NetBoxIcons
import com.netbox.app.ui.components.SegmentedTabBar
import com.netbox.app.ui.components.horizontalTabTransitionSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun PanelScreen(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    mihomoStatus: MihomoStatus,
    easyTierStatus: EasyTierStatus,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onNavigateHome: () -> Unit,
    onOpenLogs: () -> Unit,
    onStartMihomo: () -> Unit,
    onStartEasyTier: () -> Unit,
    bottomBarPadding: Dp = 0.dp,
) {
    val scope = rememberCoroutineScope()
    val dark = isSystemInDarkTheme()
    val tabs = remember { listOf("Mihomo", "EasyTier") }
    var webViewRef by remember { mutableStateOf<com.netbox.app.ui.components.WebViewController?>(null) }
    var lastLoadedUrl by remember { mutableStateOf("") }
    var lastAppliedDark by remember { mutableStateOf(dark) }

    BackHandler(enabled = isFullscreen || (selectedTab == 0 && mihomoStatus.running)) {
        val wv = webViewRef
        if (selectedTab == 0 && mihomoStatus.running && wv != null) {
            val js = """
                (function() {
                  var dlg = document.querySelector('dialog[open]');
                  if (dlg) {
                    if (typeof dlg.close === 'function') { dlg.close(); return 'closed'; }
                    var btn = dlg.querySelector('button[aria-label*="close" i], button.btn-circle, form[method="dialog"] button');
                    if (btn) { btn.click(); return 'closed'; }
                  }
                  var modal = document.querySelector('.modal.modal-open');
                  if (modal) {
                    var mb = modal.querySelector('button[aria-label*="close" i], button.btn-circle');
                    if (mb) { mb.click(); return 'closed'; }
                  }
                  var drawer = document.querySelector('input.drawer-toggle:checked');
                  if (drawer) { drawer.checked = false; drawer.dispatchEvent(new Event('change')); return 'closed'; }
                  return 'none';
                })();
            """.trimIndent()
            wv.evaluateJavascript(js) { result ->
                if (result != "\"closed\"") {
                    if (true) {
                        wv.goBack()
                    } else if (isFullscreen) {
                        onToggleFullscreen()
                    } else {
                        onNavigateHome()
                    }
                }
            }
        } else if (isFullscreen) {
            onToggleFullscreen()
        } else {
            onNavigateHome()
        }
    }

    var peers by remember { mutableStateOf<List<EasyTierPeerInfo>>(emptyList()) }
    var routes by remember { mutableStateOf<List<EasyTierRouteInfo>>(emptyList()) }
    var loadingEt by remember { mutableStateOf(false) }

    fun loadEtDetails(silent: Boolean = false) {
        if (!easyTierStatus.running) {
            peers = emptyList()
            routes = emptyList()
            return
        }
        scope.launch {
            if (!silent) loadingEt = true
            peers = AppState.backend.getEasyTierPeers()
            routes = AppState.backend.getEasyTierRoutes()
            if (!silent) loadingEt = false
        }
    }

    LaunchedEffect(selectedTab, easyTierStatus.running) {
        if (selectedTab == 1) {
            loadEtDetails(silent = false)
            while (isActive && selectedTab == 1 && easyTierStatus.running) {
                delay(3000)
                loadEtDetails(silent = true)
            }
        }
    }

    val panelUrl = remember(mihomoStatus.controller, mihomoStatus.secret) {
        val base = "http://${mihomoStatus.controller}/ui/?hostname=${mihomoStatus.host}&port=${mihomoStatus.port}&http=true"
        if (mihomoStatus.secret.isNotBlank()) "$base&secret=${mihomoStatus.secret}" else base
    }

    Scaffold(
        topBar = {
            if (!isFullscreen) {
                SmallTopAppBar(
                    title = "状态面板",
                    navigationIcon = {
                        IconButton(
                            onClick = onToggleFullscreen,
                            modifier = Modifier.padding(start = 4.dp),
                        ) {
                            Icon(
                                imageVector = NetBoxIcons.Fullscreen,
                                contentDescription = "全屏",
                                tint = MiuixTheme.colorScheme.onSurface,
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
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isFullscreen) {
                        Modifier.statusBarsPadding().navigationBarsPadding()
                    } else {
                        Modifier.padding(top = innerPadding.calculateTopPadding())
                    },
                ),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (!isFullscreen) {
                    SegmentedTabBar(
                        tabs = tabs,
                        selectedIndex = selectedTab,
                        onSelect = onSelectTab,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }

                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = horizontalTabTransitionSpec(),
                    label = "panel_tabs",
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) { tab ->
                when (tab) {
                    0 -> {
                    if (!mihomoStatus.running) {
                        EmptyPanelCard(
                            title = "Mihomo 核心未运行",
                            summary = "启动后自动连接 Zashboard（自动跟随系统深色模式）\nhttp://${mihomoStatus.controller}/ui/",
                            buttonText = if (AppState.backend.localCoreAvailable) "启动 Mihomo" else "本地内核不可用",
                            enabled = AppState.backend.localCoreAvailable,
                            onClick = onStartMihomo,
                        )
                    } else {
                        DashboardWebView(
                            url = panelUrl,
                            dark = dark,
                            modifier = Modifier.fillMaxSize().padding(bottom = bottomBarPadding),
                            onController = { webViewRef = it },
                        )
                        }
                    }
                    1 -> {
                        // Native EasyTier Status Panel
                    if (!easyTierStatus.running) {
                        EmptyPanelCard(
                            title = "EasyTier 未运行",
                            summary = "启动后展示虚拟网络节点、P2P/Relay 路径、实时延迟与防套娃跳过网段",
                            buttonText = if (easyTierStatus.available) "启动 EasyTier" else "EasyTier 内核不可用",
                            enabled = easyTierStatus.available,
                            onClick = onStartEasyTier,
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .overScrollVertical(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottomBarPadding + 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            item {
                                SmallTitle(text = "运行概览")
                                Card(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = if (easyTierStatus.passiveMode) "模式：被动远程管理" else "模式：本地多网络",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        Text(
                                            text = "活跃实例：${easyTierStatus.activeNetworks.joinToString(", ").ifBlank { "-" }}",
                                            fontSize = 12.5.sp,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        )
                                        if (easyTierStatus.skippedRoutes.isNotEmpty()) {
                                            Text(
                                                text = "防套娃已跳过：${easyTierStatus.skippedRoutes.joinToString("、")}",
                                                fontSize = 12.sp,
                                                color = Color(0xFFD97706),
                                            )
                                        } else {
                                            Text(
                                                text = "防套娃状态：当前无重叠本地子网",
                                                fontSize = 12.sp,
                                                color = Color(0xFF16A34A),
                                            )
                                        }
                                    }
                                }
                            }

                            item {
                                SmallTitle(text = "节点列表 (${peers.size})")
                            }
                            if (peers.isEmpty()) {
                                item {
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Text(
                                            text = if (loadingEt) "正在查询节点状态…" else "暂无节点数据（如使用自定义 rpc-portal 端口请在配置中查看）",
                                            fontSize = 13.sp,
                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier.padding(16.dp),
                                        )
                                    }
                                }
                            } else {
                                item {
                                    val sortedPeers = remember(peers) {
                                        peers.sortedBy {
                                            when {
                                                it.cost.equals("Local", ignoreCase = true) -> 0
                                                it.ipv4.isNotBlank() -> 1
                                                else -> 2
                                            }
                                        }
                                    }
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        sortedPeers.forEachIndexed { idx, peer ->
                                            val isLocal = peer.cost.equals("Local", ignoreCase = true)
                                            val isPublicServer = !isLocal && peer.ipv4.isBlank()
                                            val isP2p = peer.cost.equals("p2p", ignoreCase = true)
                                            val isRelay = peer.cost.startsWith("relay", ignoreCase = true)
                                            val protoLower = peer.tunnelProto.lowercase()
                                            val protoColor = when {
                                                protoLower.startsWith("udp") -> Color(0xFF0284C7)
                                                protoLower.startsWith("tcp") -> Color(0xFF7C3AED)
                                                else -> Color(0xFF0891B2)
                                            }
                                            val latVal = peer.latMs.toDoubleOrNull()
                                            val latColor = when {
                                                latVal == null -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                latVal < 50.0 -> Color(0xFF16A34A)
                                                latVal <= 150.0 -> MiuixTheme.colorScheme.primary
                                                else -> Color(0xFFDC2626)
                                            }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                                verticalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = formatEasyTierHost(peer.hostname),
                                                        fontSize = 14.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    if (peer.ipv4.isNotBlank()) {
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(
                                                            text = peer.ipv4,
                                                            fontSize = 12.sp,
                                                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Row(
                                                        modifier = Modifier.weight(1f),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                    ) {
                                                        if (isLocal) {
                                                            StatusPill("本机", Color(0xFF0F766E))
                                                        }
                                                        if (isPublicServer) {
                                                            StatusPill("服务器", Color(0xFF6366F1))
                                                        }
                                                        if (isP2p) {
                                                            StatusPill("P2P", Color(0xFF16A34A))
                                                        } else if (isRelay) {
                                                            StatusPill(peer.cost.replace("relay", "中继", ignoreCase = true), Color(0xFFD97706))
                                                        } else if (!isLocal && peer.cost.isNotBlank()) {
                                                            StatusPill(peer.cost, MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                                        }
                                                        if (peer.tunnelProto.isNotBlank()) {
                                                            StatusPill(peer.tunnelProto.uppercase(), protoColor)
                                                        }
                                                        formatNatShort(peer.natType)?.let { (label, color) ->
                                                            StatusPill(label, color)
                                                        }
                                                        if (peer.lossRate.isNotBlank() && peer.lossRate != "0.0%" && peer.lossRate != "0%") {
                                                            StatusPill("丢包 ${peer.lossRate}", Color(0xFFDC2626))
                                                        }
                                                    }
                                                    if (!isLocal && peer.latMs.isNotBlank()) {
                                                        Spacer(Modifier.width(8.dp))
                                                        Text(
                                                            text = "${peer.latMs} ms",
                                                            fontSize = 12.5.sp,
                                                            color = latColor,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                            if (idx < sortedPeers.lastIndex) {
                                                Box(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp)
                                                        .height(0.5.dp)
                                                        .background(MiuixTheme.colorScheme.dividerLine),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            if (routes.isNotEmpty()) {
                                item { SmallTitle(text = "路由与子网代理 (${routes.size})") }
                                item {
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        routes.forEachIndexed { idx, r ->
                                            val cleanIpv4 = r.ipv4.trim().let { if (it == "-") "" else it }
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    val hostDisplay = formatEasyTierHost(r.hostname)
                                                    Text(
                                                        text = if (cleanIpv4.isNotBlank()) "$hostDisplay  $cleanIpv4" else hostDisplay,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    val hop = r.nextHop.trim()
                                                    when {
                                                        hop.equals("local", ignoreCase = true) -> StatusPill("本机", Color(0xFF0F766E))
                                                        hop.equals("direct", ignoreCase = true) -> StatusPill("直连", Color(0xFF16A34A))
                                                        hop.isNotBlank() && hop != "-" -> StatusPill("中继节点：${formatEasyTierHost(hop)}", Color(0xFFD97706))
                                                    }
                                                }
                                                if (r.proxyCidrs.isNotBlank()) {
                                                    Text(
                                                        text = "代理子网：${r.proxyCidrs.split(',').map { it.trim() }.filter { it.isNotBlank() }.joinToString("、")}",
                                                        fontSize = 12.sp,
                                                        color = MiuixTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                            if (idx < routes.lastIndex) {
                                                Box(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 16.dp)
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
            }

            if (isFullscreen) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 10.dp, end = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.86f))
                        .clickable { onToggleFullscreen() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "退出全屏",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyPanelCard(
    title: String,
    summary: String,
    buttonText: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = summary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(
                    text = buttonText,
                    onClick = onClick,
                    enabled = enabled,
                    colors = if (enabled) {
                        ButtonDefaults.textButtonColorsPrimary()
                    } else {
                        ButtonDefaults.textButtonColors(
                            disabledColor = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f),
                            disabledTextColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.36f),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}



@Composable
private fun StatusPill(text: String, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 1.5.dp),
    ) {
        Text(
            text = text,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
        )
    }
}

private fun formatNatShort(raw: String): Pair<String, Color>? {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return null
    val lower = trimmed.lowercase()
    return when {
        lower == "openinternet" || lower == "nopat" -> "NAT0" to Color(0xFF16A34A)
        lower == "fullcone" -> "NAT1" to Color(0xFF16A34A)
        lower == "restricted" || lower == "addressrestricted" -> "NAT2" to Color(0xFF2563EB)
        lower == "portrestricted" -> "NAT3" to Color(0xFF2563EB)
        lower.startsWith("symmetric") || lower == "symudpfirewall" -> "NAT4" to Color(0xFFD97706)
        lower.contains("blocked") -> "阻塞" to Color(0xFFDC2626)
        else -> trimmed to Color(0xFF2563EB)
    }
}

private val PublicServerPrefixRegex = Regex("^publicserver_", RegexOption.IGNORE_CASE)

private fun formatEasyTierHost(raw: String): String {
    val trimmed = raw.trim()
    return if (PublicServerPrefixRegex.containsMatchIn(trimmed)) {
        trimmed.replaceFirst(PublicServerPrefixRegex, "服务器 ")
    } else {
        trimmed
    }
}

