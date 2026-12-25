package com.netbox.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netbox.app.data.EasyTierStatus
import com.netbox.app.data.MihomoStatus
import com.netbox.app.ui.components.HelpDialog
import com.netbox.app.ui.components.HelpIconButton
import com.netbox.app.ui.components.NetBoxIcons
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

private val DangerRed = Color(0xFFDC2626)
private val WarnAmber = Color(0xFFD97706)
private val OkGreen = Color(0xFF16A34A)
private val TealAccent = Color(0xFF0F766E)

@Composable
fun DashboardScreen(
    mihomoStatus: MihomoStatus,
    easyTierStatus: EasyTierStatus,
    busy: Boolean,
    onOpenLogs: () -> Unit,
    onOpenSettings: () -> Unit,
    onMihomoAction: (String) -> Unit,
    onEasyTierAction: (String) -> Unit,
    onViewMihomoRuntimeConfig: () -> Unit,
    onViewEasyTierRuntimeConfig: () -> Unit,
    bottomBarPadding: Dp = 0.dp,
) {
    var helpInfo by remember { mutableStateOf<Pair<String, String>?>(null) }

    val disabledColors = ButtonDefaults.textButtonColors(
        disabledColor = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f),
        disabledTextColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.36f),
    )

    val primaryColors = @Composable { enabled: Boolean ->
        if (enabled) ButtonDefaults.textButtonColorsPrimary() else disabledColors
    }

    val dangerColors = @Composable { enabled: Boolean ->
        if (enabled) ButtonDefaults.textButtonColors(color = DangerRed, textColor = Color.White) else disabledColors
    }

    val warnColors = @Composable { enabled: Boolean ->
        if (enabled) ButtonDefaults.textButtonColors(color = WarnAmber, textColor = Color.White) else disabledColors
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "NetBox",
                navigationIcon = {
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Settings,
                            contentDescription = "设置",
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
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical(),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = bottomBarPadding + 24.dp,
                start = 12.dp,
                end = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Card 1: Mihomo
            item {
                val canMihomo = !busy && mihomoStatus.moduleInstalled
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CardHeroIcon(
                                icon = NetBoxIcons.MihomoGlobe,
                                tint = Color(0xFF2563EB),
                                active = mihomoStatus.running,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Mihomo",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (mihomoStatus.version.isNotBlank()) {
                                        mihomoStatus.version.substringAfter("Mihomo ").take(28)
                                    } else {
                                        if (mihomoStatus.running) "运行中" else "已停止"
                                    },
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                )
                            }
                            RuntimeConfigIconButton(
                                enabled = canMihomo,
                                onClick = onViewMihomoRuntimeConfig,
                            )
                            StatusDot(active = mihomoStatus.running)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MetricTile(
                                "连接数",
                                if (mihomoStatus.running) mihomoStatus.connectionsCount?.toString() ?: "-" else "-",
                                Modifier.weight(1f),
                            )
                            MetricTile("内存", formatMemory(mihomoStatus.rssKb), Modifier.weight(1f))
                            MetricTile("时长", formatUptime(mihomoStatus.uptimeSec), Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "${mihomoStatus.activeProfile.removeSuffix(".yaml").removeSuffix(".yml").ifBlank { "default" }}  ·  ${mihomoStatus.proxyMode.label}  ·  ${mihomoStatus.tunDevice}",
                            fontSize = 12.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.height(14.dp))
                        if (!mihomoStatus.running) {
                            TextButton(
                                text = "启动 Mihomo",
                                onClick = { onMihomoAction("start") },
                                enabled = canMihomo,
                                colors = primaryColors(canMihomo),
                                minHeight = 48.dp,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    text = "重启",
                                    onClick = { onMihomoAction("restart") },
                                    enabled = canMihomo,
                                    colors = warnColors(canMihomo),
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "重载",
                                    onClick = { onMihomoAction("reload") },
                                    enabled = canMihomo,
                                    colors = primaryColors(canMihomo),
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "关闭",
                                    onClick = { onMihomoAction("stop") },
                                    enabled = canMihomo,
                                    colors = dangerColors(canMihomo),
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

            // Card 2: EasyTier
            item {
                val canEt = !busy && easyTierStatus.available
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CardHeroIcon(
                                icon = NetBoxIcons.EasyTierMesh,
                                tint = TealAccent,
                                active = easyTierStatus.running,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "EasyTier",
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    HelpIconButton(
                                        onClick = {
                                            helpInfo = "EasyTier 是什么？" to "用于把手机和家里电脑、NAS、路由器等设备连成同一个加密虚拟局域网，在外也能像在家一样直接访问内网设备。\n\n• Android / iOS 开启后，访问虚拟局域网设备与远端共享的内网网段都会自动走加密通道，不影响普通上网；\n• 支持 EasyTier 独立组网（仅接管 EasyTier 网段，其余流量不进隧道）；\n• iOS 端需在「本地隧道」模式下使用，暂不支持被动模式（config-server）。\n\n「同步路由」按钮的作用：\n• 远端设备刚上线或路由器新开启子网转发时，点击即可立即拉取最新内网网段并生效，无需重启 EasyTier 或断开现有连接。"
                                        },
                                    )
                                }
                                Text(
                                    text = if (easyTierStatus.version.isNotBlank()) {
                                        easyTierStatus.version
                                    } else {
                                        if (easyTierStatus.running) "运行中" else "已停止"
                                    },
                                    fontSize = 12.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            RuntimeConfigIconButton(
                                enabled = canEt,
                                onClick = onViewEasyTierRuntimeConfig,
                            )
                            StatusDot(active = easyTierStatus.running)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MetricTile(
                                "组网设备",
                                if (easyTierStatus.running) easyTierStatus.peerCount?.toString() ?: "-" else "-",
                                Modifier.weight(1f),
                            )
                            MetricTile("内存", formatMemory(easyTierStatus.rssKb), Modifier.weight(1f))
                            MetricTile("活跃网络", easyTierStatus.activeCount.toString(), Modifier.weight(1f))
                        }
                        Spacer(Modifier.height(14.dp))
                        if (!easyTierStatus.running) {
                            TextButton(
                                text = "启动 EasyTier",
                                onClick = { onEasyTierAction("start") },
                                enabled = canEt,
                                colors = primaryColors(canEt),
                                minHeight = 48.dp,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                TextButton(
                                    text = "重启",
                                    onClick = { onEasyTierAction("restart") },
                                    enabled = canEt,
                                    colors = warnColors(canEt),
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "同步路由",
                                    onClick = { onEasyTierAction("sync-routes") },
                                    enabled = canEt,
                                    colors = primaryColors(canEt),
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    text = "关闭",
                                    onClick = { onEasyTierAction("stop") },
                                    enabled = canEt,
                                    colors = dangerColors(canEt),
                                    minHeight = 46.dp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }

        }
    }

}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MiuixTheme.colorScheme.surface)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(text = label, fontSize = 11.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CardHeroIcon(
    icon: ImageVector,
    tint: Color,
    active: Boolean,
) {
    val effColor = if (active) tint else MiuixTheme.colorScheme.onSurfaceVariantSummary
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(effColor.copy(alpha = if (active) 0.14f else 0.09f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = effColor,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun RuntimeConfigIconButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = NetBoxIcons.RuntimeConfig,
            contentDescription = "查看运行时配置",
            tint = if (enabled) {
                MiuixTheme.colorScheme.onSurfaceVariantSummary
            } else {
                MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.32f)
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun StatusDot(active: Boolean) {
    val dotColor = if (active) OkGreen else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(dotColor))
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (active) "在线" else "离线",
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = dotColor,
        )
    }
}

private fun formatMemory(kb: Long): String = when {
    kb <= 0 -> "-"
    kb < 1024 -> "${kb} KB"
    else -> com.netbox.app.common.TimeFormat.oneDecimal(kb / 1024.0) + " MB"
}

private fun formatUptime(sec: Long): String = when {
    sec <= 0 -> "-"
    sec < 60 -> "${sec}s"
    sec < 3600 -> "${sec / 60}m"
    else -> "${sec / 3600}h ${(sec % 3600) / 60}m"
}
