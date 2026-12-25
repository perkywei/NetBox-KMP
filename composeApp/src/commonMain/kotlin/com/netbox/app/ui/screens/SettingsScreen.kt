package com.netbox.app.ui.screens

import androidx.compose.foundation.clickable

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netbox.app.backend.MirrorItem
import com.netbox.app.backend.NetworkPrefs
import com.netbox.app.common.platformBridge
import com.netbox.app.data.BackupFileInfo
import com.netbox.app.data.BackendKind
import com.netbox.app.state.AppState
import com.netbox.app.ui.components.HelpDialog
import com.netbox.app.ui.components.HelpIconButton
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun SettingsScreen(
    busy: Boolean,
    backupMessage: String?,
    localBackups: List<BackupFileInfo>,
    onLoadLocalBackups: () -> Unit,
    onExportBackup: () -> Unit,
    onRestoreBackupFile: (name: String, bytes: ByteArray) -> Unit,
    onDeleteBackup: (BackupFileInfo) -> Unit,
    onClearBackupMessage: () -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val bridge = platformBridge()
    val isIos = bridge.platformLabel() == "iOS"
    val scope = rememberCoroutineScope()
    var iosLocalTunnel by remember { mutableStateOf(NetworkPrefs.isIosLocalTunnelEnabled()) }
    var mirrorItems by remember { mutableStateOf(NetworkPrefs.loadMirrorItems()) }
    var showAddMirror by remember { mutableStateOf(false) }
    var newMirrorUrl by remember { mutableStateOf("") }
    var showMirrorHelp by remember { mutableStateOf(false) }
    var appLogLevel by remember { mutableStateOf(NetworkPrefs.getAppLogLevel()) }
    var logMaxKb by remember { mutableIntStateOf(NetworkPrefs.getLogMaxKb()) }
    var showLogLevelDialog by remember { mutableStateOf(false) }
    var showLogSizeDialog by remember { mutableStateOf(false) }
    var remoteController by remember { mutableStateOf(NetworkPrefs.getRemoteController()) }
    var remoteSecret by remember { mutableStateOf(NetworkPrefs.getRemoteSecret()) }
    var showRemoteDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { onLoadLocalBackups() }

    fun persistMirrors(next: List<MirrorItem>) {
        NetworkPrefs.saveMirrorItems(next)
        mirrorItems = NetworkPrefs.loadMirrorItems()
    }

    Scaffold(topBar = { SmallTopAppBar(title = "设置") }) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = 32.dp,
                start = 12.dp,
                end = 12.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SmallTitle(text = "运行模式")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(text = "${bridge.platformLabel()} · ${AppState.backend.kind.label}", fontSize = 15.sp)
                        Text(
                            text = AppState.backend.capabilityNote,
                            fontSize = 12.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        if (isIos) {
                            Spacer(Modifier.height(4.dp))
                            SuperSwitch(
                                checked = iosLocalTunnel,
                                onCheckedChange = { enabled ->
                                    if (!enabled) {
                                        scope.launch {
                                            // Stop local tunnel before switching to remote mode.
                                            AppState.backend.mihomoAction("stop")
                                            NetworkPrefs.setIosLocalTunnelEnabled(false)
                                            iosLocalTunnel = false
                                            onRefresh()
                                        }
                                    } else {
                                        NetworkPrefs.setIosLocalTunnelEnabled(true)
                                        iosLocalTunnel = true
                                        onRefresh()
                                    }
                                },
                                title = "本地 Mihomo 隧道（TUN）",
                                summary = if (iosLocalTunnel) {
                                    "Network Extension 内嵌 Mihomo 内核，接管设备流量"
                                } else {
                                    "远程控制器模式，连接局域网或远端已运行的 Mihomo"
                                },
                                insideMargin = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (AppState.backend.kind == BackendKind.IOS_REMOTE) {
                            Spacer(Modifier.height(4.dp))
                            TextButton(
                                text = if (remoteController.isBlank()) "配置远端 Mihomo 控制器" else "控制器: $remoteController",
                                onClick = { showRemoteDialog = true },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            item {
                SmallTitle(text = "GitHub 镜像源")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "下载订阅/GEO 时按顺序尝试已启用的镜像地址",
                            fontSize = 12.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        mirrorItems.forEachIndexed { idx, item ->
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                                SuperSwitch(
                                    checked = item.enabled,
                                    onCheckedChange = { enabled ->
                                        persistMirrors(mirrorItems.toMutableList().also { it[idx] = item.copy(enabled = enabled) })
                                    },
                                    title = item.url,
                                    insideMargin = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                                    modifier = Modifier.weight(1f),
                                )
                                Icon(
                                    imageVector = MiuixIcons.Delete,
                                    contentDescription = "删除镜像",
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = androidx.compose.ui.Modifier.clickableNoRipple {
                                        persistMirrors(mirrorItems.filterIndexed { i, _ -> i != idx })
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            TextButton(
                                text = "添加镜像",
                                onClick = { showAddMirror = true },
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "恢复默认",
                                onClick = { persistMirrors(NetworkPrefs.DEFAULT_MIRROR_ITEMS) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        TextButton(
                            text = "镜像使用说明",
                            onClick = { showMirrorHelp = true },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            item {
                SmallTitle(text = "备份与恢复")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(text = "目录：${bridge.backupDirLabel()}", fontSize = 12.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            TextButton(
                                text = "导出备份",
                                enabled = !busy,
                                onClick = onExportBackup,
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "选择备份文件",
                                enabled = !busy,
                                onClick = {
                                    bridge.pickBackupFiles { files ->
                                        files.firstOrNull()?.let { onRestoreBackupFile(it.name, it.bytes) }
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        backupMessage?.let {
                            Text(text = it, fontSize = 12.5.sp)
                        }
                        if (localBackups.isNotEmpty()) {
                            SmallTitle(text = "本地备份")
                            localBackups.take(8).forEach { bk ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = bk.name,
                                        fontSize = 12.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(text = "恢复", onClick = {
                                        runCatching {
                                            com.netbox.app.common.AppFile(bk.fullPath).readBytes()
                                        }.onSuccess { onRestoreBackupFile(bk.name, it) }
                                    })
                                    Spacer(Modifier.width(4.dp))
                                    TextButton(text = "删除", onClick = { onDeleteBackup(bk) })
                                }
                            }
                        }
                    }
                }
            }

            item {
                SmallTitle(text = "日志")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        BasicComponent(
                            title = "管理器日志等级",
                            summary = NetworkPrefs.getAppLogLevelLabel(appLogLevel),
                            onClick = { showLogLevelDialog = true },
                        )
                        BasicComponent(
                            title = "共享日志容量上限",
                            summary = NetworkPrefs.getLogMaxKbLabel(logMaxKb),
                            onClick = { showLogSizeDialog = true },
                        )
                    }
                }
            }

            item {
                SmallTitle(text = "关于")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(text = "NetBox ${bridge.appVersion()}", fontSize = 15.sp)
                        Text(
                            text = "Kotlin Multiplatform + Compose Multiplatform · 免 Root / 无热点共享",
                            fontSize = 12.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        TextButton(
                            text = "项目主页",
                            onClick = { bridge.openUrl("https://github.com/Atomseek/NetBox") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    SuperDialog(show = showAddMirror, title = "添加镜像源", onDismissRequest = { showAddMirror = false }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(value = newMirrorUrl, onValueChange = { newMirrorUrl = it }, label = "镜像地址（https://...）", modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(text = "取消", onClick = { showAddMirror = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "确定",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        val u = newMirrorUrl.trim().ifBlank { return@TextButton }
                        persistMirrors(mirrorItems + MirrorItem(if (u.endsWith("/")) u else "$u/", true))
                        newMirrorUrl = ""
                        showAddMirror = false
                    },
                )
            }
        }
    }

    SuperDialog(show = showMirrorHelp, title = "镜像源说明", onDismissRequest = { showMirrorHelp = false }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text = "镜像源用于加速 GitHub 资源下载；启用的镜像会按列表顺序回退，建议将速度最快的放首位。", fontSize = 14.sp)
            TextButton(text = "知道了", onClick = { showMirrorHelp = false }, modifier = Modifier.fillMaxWidth())
        }
    }

    SuperDialog(show = showLogLevelDialog, title = "管理器日志等级", onDismissRequest = { showLogLevelDialog = false }) {
        Column(Modifier.fillMaxWidth()) {
            NetworkPrefs.APP_LOG_LEVELS.forEach { (value, label) ->
                TextButton(
                    text = label,
                    onClick = {
                        NetworkPrefs.setAppLogLevel(value)
                        appLogLevel = value
                        showLogLevelDialog = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    SuperDialog(show = showLogSizeDialog, title = "共享日志容量上限", onDismissRequest = { showLogSizeDialog = false }) {
        Column(Modifier.fillMaxWidth()) {
            NetworkPrefs.LOG_MAX_KB_OPTIONS.forEach { (value, label) ->
                TextButton(
                    text = label,
                    onClick = {
                        NetworkPrefs.setLogMaxKb(value)
                        logMaxKb = value
                        showLogSizeDialog = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    SuperDialog(show = showRemoteDialog, title = "远端 Mihomo 控制器", onDismissRequest = { showRemoteDialog = false }) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(value = remoteController, onValueChange = { remoteController = it }, label = "主机与端口（如 192.168.1.8:9090）", modifier = Modifier.fillMaxWidth())
            TextField(value = remoteSecret, onValueChange = { remoteSecret = it }, label = "Secret（可选）", modifier = Modifier.fillMaxWidth())
            Text(
                text = "iOS 无法内嵌并运行 Linux 二进制内核，可在此连接局域网或远端已运行的 Mihomo 外部控制器。",
                fontSize = 12.5.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TextButton(text = "取消", onClick = { showRemoteDialog = false }, modifier = Modifier.weight(1f))
                TextButton(
                    text = "保存",
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                    onClick = {
                        NetworkPrefs.setRemoteController(remoteController)
                        NetworkPrefs.setRemoteSecret(remoteSecret)
                        showRemoteDialog = false
                    },
                )
            }
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(onClick = onClick)
