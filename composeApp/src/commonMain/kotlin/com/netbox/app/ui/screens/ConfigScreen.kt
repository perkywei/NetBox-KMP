package com.netbox.app.ui.screens

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.netbox.app.data.DEFAULT_LAN_ALLOWED_IPS
import com.netbox.app.backend.NetworkPrefs
import com.netbox.app.data.EasyTierNetworkItem
import com.netbox.app.data.EasyTierSettings
import com.netbox.app.data.MihomoSettings
import com.netbox.app.data.ProfileItem
import com.netbox.app.ui.components.HelpDialog
import com.netbox.app.ui.components.HelpIconButton
import com.netbox.app.ui.components.NetBoxIcons
import com.netbox.app.ui.components.SegmentedTabBar
import com.netbox.app.ui.components.horizontalTabTransitionSpec
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Delete
import top.yukonga.miuix.kmp.icon.extended.Notes
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import com.netbox.app.common.json.JSONArray

private val CfgDangerRed = Color(0xFFDC2626)
private val CfgSubBlue = Color(0xFF2563EB)
private val CfgTeal = Color(0xFF0F766E)
private val CfgGreen = Color(0xFF16A34A)

@Composable
fun ConfigScreen(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    mihomoInstalled: Boolean,
    mihomoRunning: Boolean,
    mihomoVersion: String,
    mihomoSettings: MihomoSettings,
    profiles: List<ProfileItem>,
    easyTierVersion: String,
    easyTierSettings: EasyTierSettings,
    easyTierNetworks: List<EasyTierNetworkItem>,
    busy: Boolean,
    switchingProfile: String?,
    importingMessage: String?,
    onOpenLogs: () -> Unit,
    onOpenAiAssistant: () -> Unit,
    onSaveMihomoSettings: (MihomoSettings) -> Unit,
    onUseProfile: (String) -> Unit,
    onImportUrl: (name: String, url: String, useProxy: Boolean) -> Unit,
    onImportLocalContent: (name: String, content: String) -> Unit,
    onEditProfileMeta: (oldName: String, newName: String, url: String, useProxy: Boolean) -> Unit,
    onOpenYamlEditor: (ProfileItem) -> Unit,
    onUpdateSubscription: (ProfileItem) -> Unit,
    onUpdateAllSubscriptions: () -> Unit,
    onUpdateGeoData: (useProxy: Boolean, useMirror: Boolean, mirrorUrl: String) -> Unit = { _, _, _ -> },
    onDeleteProfile: (ProfileItem) -> Unit,
    onSaveEasyTierSettings: (EasyTierSettings) -> Unit,
    onCreateEasyTierNetwork: (name: String, toml: String) -> Unit,
    onOpenTomlEditor: (EasyTierNetworkItem) -> Unit,
    onToggleEasyTierNetwork: (EasyTierNetworkItem) -> Unit,
    onDeleteEasyTierNetwork: (EasyTierNetworkItem) -> Unit,
    bottomBarPadding: Dp = 0.dp,
) {
    val tabs = remember { listOf("Mihomo", "EasyTier") }
    var showAddProfile by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<ProfileItem?>(null) }
    var showAddEtNet by remember { mutableStateOf(false) }
    var showLanAllowedDialog by remember { mutableStateOf(false) }
    var showLogLevelDialog by remember { mutableStateOf(false) }
    var pendingDeleteProfile by remember { mutableStateOf<ProfileItem?>(null) }
    var pendingDeleteEtNet by remember { mutableStateOf<EasyTierNetworkItem?>(null) }
    var showGeoDialog by remember { mutableStateOf(false) }
    var helpInfo by remember { mutableStateOf<Pair<String, String>?>(null) }

    val disabledColors = ButtonDefaults.textButtonColors(
        disabledColor = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f),
        disabledTextColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.36f),
    )

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "配置",
                navigationIcon = {
                    IconButton(
                        onClick = onOpenAiAssistant,
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Icon(
                            imageVector = NetBoxIcons.AiSparkle,
                            contentDescription = "AI 配置助手",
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {
            SegmentedTabBar(
                tabs = tabs,
                selectedIndex = selectedTab,
                onSelect = onSelectTab,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )

            if (!importingMessage.isNullOrBlank()) {
                Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        InfiniteProgressIndicator()
                        Text(text = importingMessage, fontSize = 12.5.sp)
                    }
                }
            }

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = horizontalTabTransitionSpec(),
                label = "config_tabs",
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) { tab ->
            when (tab) {
                0 -> MihomoConfigTab(
                    mihomoInstalled = mihomoInstalled,
                    mihomoRunning = mihomoRunning,
                    version = mihomoVersion,
                    settings = mihomoSettings,
                    profiles = profiles,
                    busy = busy,
                    switchingProfile = switchingProfile,
                    disabledColors = disabledColors,
                    onSaveSettings = onSaveMihomoSettings,
                    onAddProfile = { showAddProfile = true },
                    onUpdateAllSubs = onUpdateAllSubscriptions,
                    onOpenGeoUpdate = { showGeoDialog = true },
                    onUseProfile = onUseProfile,
                    onClickProfile = { editingProfile = it },
                    onDeleteProfile = { pendingDeleteProfile = it },
                    onEditLanAllowed = { showLanAllowedDialog = true },
                    onEditLogLevel = { showLogLevelDialog = true },
                    onShowHelp = { t, m -> helpInfo = t to m },
                    bottomBarPadding = bottomBarPadding,
                )

                1 -> EasyTierConfigTab(
                    version = easyTierVersion,
                    settings = easyTierSettings,
                    networks = easyTierNetworks,
                    busy = busy,
                    disabledColors = disabledColors,
                    onSaveSettings = onSaveEasyTierSettings,
                    onAddNetwork = { showAddEtNet = true },
                    onOpenTomlEditor = onOpenTomlEditor,
                    onToggleNetwork = onToggleEasyTierNetwork,
                    onDeleteNetwork = { pendingDeleteEtNet = it },
                    onShowHelp = { t, m -> helpInfo = t to m },
                    bottomBarPadding = bottomBarPadding,
                )

            }
            }
        }
    }

    AddProfileDialog(
        show = showAddProfile,
        coreRunning = mihomoRunning,
        busy = busy,
        onDismiss = { showAddProfile = false },
        onImportUrl = { name, url, proxy ->
            showAddProfile = false
            onImportUrl(name, url, proxy)
        },
        onImportLocal = { name, content ->
            showAddProfile = false
            onImportLocalContent(name, content)
        },
    )

    EditProfileDialog(
        item = editingProfile,
        coreRunning = mihomoRunning,
        busy = busy,
        onDismiss = { editingProfile = null },
        onSaveMeta = { oldName, newName, url, proxy ->
            editingProfile = null
            onEditProfileMeta(oldName, newName, url, proxy)
        },
        onOpenYaml = { target ->
            editingProfile = null
            onOpenYamlEditor(target)
        },
        onUpdateSub = { target ->
            editingProfile = null
            onUpdateSubscription(target)
        },
    )

    AddEasyTierNetworkDialog(
        show = showAddEtNet,
        onDismiss = { showAddEtNet = false },
        onCreate = { name, toml ->
            showAddEtNet = false
            onCreateEasyTierNetwork(name, toml)
        },
    )

    HelpDialog(
        title = helpInfo?.first,
        message = helpInfo?.second,
        onDismiss = { helpInfo = null },
    )

    LanAllowedIpsDialog(
        show = showLanAllowedDialog,
        currentIps = mihomoSettings.lanAllowedIps,
        onDismiss = { showLanAllowedDialog = false },
        onSave = { newIps ->
            showLanAllowedDialog = false
            onSaveMihomoSettings(mihomoSettings.copy(lanAllowedIps = newIps))
        },
    )

    LogLevelDialog(
        show = showLogLevelDialog,
        currentLevel = mihomoSettings.logLevel,
        onDismiss = { showLogLevelDialog = false },
        onSelect = { newLevel ->
            showLogLevelDialog = false
            onSaveMihomoSettings(mihomoSettings.copy(logLevel = newLevel))
        },
    )


    GeoUpdateDialog(
        show = showGeoDialog,
        busy = busy,
        onDismiss = { showGeoDialog = false },
        onStartUpdate = { useProxy, useMirror, mirrorUrl ->
            showGeoDialog = false
            onUpdateGeoData(useProxy, useMirror, mirrorUrl)
        },
    )

    SuperDialog(
        show = pendingDeleteProfile != null,
        title = "确认删除配置？",
        summary = pendingDeleteProfile?.let {
            "将删除 Mihomo 配置「${it.name.removeSuffix(".yaml").removeSuffix(".yml")}」，此操作不可撤销。"
        },
        onDismissRequest = { pendingDeleteProfile = null },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(text = "取消", onClick = { pendingDeleteProfile = null }, modifier = Modifier.weight(1f))
            TextButton(
                text = "确认删除",
                onClick = {
                    val target = pendingDeleteProfile
                    pendingDeleteProfile = null
                    if (target != null) onDeleteProfile(target)
                },
                colors = ButtonDefaults.textButtonColors(color = CfgDangerRed, textColor = Color.White),
                modifier = Modifier.weight(1f),
            )
        }
    }

    SuperDialog(
        show = pendingDeleteEtNet != null,
        title = "确认删除网络？",
        summary = pendingDeleteEtNet?.let { "将停止（如正在运行）并删除 EasyTier 网络配置「${it.name}」，此操作不可撤销。" },
        onDismissRequest = { pendingDeleteEtNet = null },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(text = "取消", onClick = { pendingDeleteEtNet = null }, modifier = Modifier.weight(1f))
            TextButton(
                text = "确认删除",
                onClick = {
                    val target = pendingDeleteEtNet
                    pendingDeleteEtNet = null
                    if (target != null) onDeleteEasyTierNetwork(target)
                },
                colors = ButtonDefaults.textButtonColors(color = CfgDangerRed, textColor = Color.White),
                modifier = Modifier.weight(1f),
            )
        }
    }
}



@Composable
private fun MihomoConfigTab(
    mihomoInstalled: Boolean,
    mihomoRunning: Boolean,
    version: String,
    settings: MihomoSettings,
    profiles: List<ProfileItem>,
    busy: Boolean,
    switchingProfile: String?,
    disabledColors: top.yukonga.miuix.kmp.basic.TextButtonColors,
    onSaveSettings: (MihomoSettings) -> Unit,
    onAddProfile: () -> Unit,
    onUpdateAllSubs: () -> Unit,
    onOpenGeoUpdate: () -> Unit,
    onUseProfile: (String) -> Unit,
    onClickProfile: (ProfileItem) -> Unit,
    onDeleteProfile: (ProfileItem) -> Unit,
    onEditLanAllowed: () -> Unit,
    onEditLogLevel: () -> Unit,
    onShowHelp: (String, String) -> Unit,
    bottomBarPadding: Dp = 0.dp,
) {
    val hasAnySub = remember(profiles) { profiles.any { it.subscriptionUrl.isNotBlank() } }

    LazyColumn(
        modifier = Modifier.fillMaxSize().overScrollVertical(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottomBarPadding + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {

        }

        item {
            SmallTitle(text = "覆写与基础设置")
            Card(modifier = Modifier.fillMaxWidth()) {
                SuperSwitch(
                    checked = settings.bootAutoStart,
                    onCheckedChange = { onSaveSettings(settings.copy(bootAutoStart = it)) },
                    title = "开机自启 Mihomo",
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
                BasicComponent(
                    title = "允许局域网连接（allow-lan）",
                    summary = if (settings.lanAllowedIps.isBlank()) {
                        "允许列表：空（仅允许 127.0.0.1，点击编辑）"
                    } else {
                        val cnt = settings.lanAllowedIps.split(',').count { it.isNotBlank() }
                        "允许列表：$cnt 条（点击编辑）"
                    },
                    onClick = onEditLanAllowed,
                    endActions = {
                        Switch(
                            checked = settings.allowLan,
                            onCheckedChange = { onSaveSettings(settings.copy(allowLan = it)) },
                        )
                    },
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
                BasicComponent(
                    title = "日志等级覆写",
                    summary = "当前：${formatLogLevelLabel(settings.logLevel)}（点击切换，仅运行时生效）",
                    onClick = onEditLogLevel,
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
                SuperSwitch(
                    checked = settings.magicDnsLink,
                    onCheckedChange = { onSaveSettings(settings.copy(magicDnsLink = it)) },
                    title = "支持 EasyTier 内网域名",
                    summary = "允许用 设备名.${settings.magicDnsSuffix} 访问内网设备，避免被代理拦截",
                    endActions = {
                        HelpIconButton(
                            onClick = {
                                onShowHelp(
                                    "支持 EasyTier 内网域名",
                                    "让你不用背 IP 数字，直接输入名字（例如 http://nas.${settings.magicDnsSuffix}:5000）就能连上家里设备。\n\n如果不开启，Mihomo 会把 *.${settings.magicDnsSuffix} 当成普通网站分配假 IP 并丢进代理，导致打不开。\n\n只用 IP 访问时关闭也没影响。",
                                )
                            },
                            modifier = Modifier.padding(end = 10.dp),
                        )
                    },
                    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }

        item {
            SmallTitle(text = "操作")
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(
                        text = "更新 GEO",
                        onClick = onOpenGeoUpdate,
                        enabled = !busy && mihomoInstalled,
                        colors = if (!busy && mihomoInstalled) ButtonDefaults.textButtonColors() else disabledColors,
                        minHeight = 38.dp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "更新订阅",
                        onClick = onUpdateAllSubs,
                        enabled = !busy && hasAnySub,
                        colors = if (!busy && hasAnySub) ButtonDefaults.textButtonColors() else disabledColors,
                        minHeight = 38.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
                PrimaryPlusButton(
                    text = "添加配置",
                    enabled = !busy && mihomoInstalled,
                    onClick = onAddProfile,
                )
            }
        }

        item { SmallTitle(text = "配置列表 (${profiles.size})") }

        if (profiles.isEmpty()) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (mihomoInstalled) "暂无配置，点击上方「添加配置」导入完整 YAML" else "请先在总览底部安装 NetBox 模块",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(profiles, key = { it.name }) { item ->
                val isSub = item.subscriptionUrl.isNotBlank()
                val displayName = item.name.removeSuffix(".yaml").removeSuffix(".yml")
                val isSwitching = switchingProfile == item.name
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onClickProfile(item) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(text = displayName, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background((if (isSub) CfgSubBlue else CfgTeal).copy(alpha = 0.14f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = if (isSub) "订阅" else "本地",
                                        fontSize = 10.sp,
                                        color = if (isSub) CfgSubBlue else CfgTeal,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                                if (isSwitching) {
                                    Text("切换中", fontSize = 11.sp, color = CfgSubBlue, fontWeight = FontWeight.Medium)
                                } else if (item.active) {
                                    Text("使用中", fontSize = 11.sp, color = CfgGreen, fontWeight = FontWeight.Medium)
                                }
                            }
                            val updatedText = formatProfileTime(item.mtimeSec)
                            Text(
                                text = buildString {
                                    append(com.netbox.app.common.TimeFormat.oneDecimal(item.sizeBytes / 1024.0) + " KB")
                                    if (updatedText.isNotEmpty()) append(" · 更新 $updatedText")
                                    if (item.active && !mihomoRunning) append(" · 已选中（核心未运行）")
                                },
                                fontSize = 11.5.sp,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        val canDelete = !busy && !(item.active && mihomoRunning)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .padding(end = 10.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = canDelete) { onDeleteProfile(item) }
                                    .padding(4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = MiuixIcons.Delete,
                                    contentDescription = "删除",
                                    tint = if (canDelete) CfgDangerRed else CfgDangerRed.copy(alpha = 0.36f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Switch(
                                checked = item.active,
                                onCheckedChange = { checked ->
                                    if (checked && !busy && !item.active) onUseProfile(item.name)
                                },
                                enabled = !busy,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EasyTierConfigTab(
    version: String,
    settings: EasyTierSettings,
    networks: List<EasyTierNetworkItem>,
    busy: Boolean,
    disabledColors: top.yukonga.miuix.kmp.basic.TextButtonColors,
    onSaveSettings: (EasyTierSettings) -> Unit,
    onAddNetwork: () -> Unit,
    onOpenTomlEditor: (EasyTierNetworkItem) -> Unit,
    onToggleNetwork: (EasyTierNetworkItem) -> Unit,
    onDeleteNetwork: (EasyTierNetworkItem) -> Unit,
    onShowHelp: (String, String) -> Unit,
    bottomBarPadding: Dp = 0.dp,
) {
    var serverDraft by remember(settings.configServer) { mutableStateOf(settings.configServer) }
    val isIos = com.netbox.app.common.platformBridge().platformLabel() == "iOS"

    LazyColumn(
        modifier = Modifier.fillMaxSize().overScrollVertical(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = bottomBarPadding + 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {

        }

        if (!isIos) {
            item {
                SmallTitle(text = "模式开关")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperSwitch(
                        checked = settings.passiveMode,
                        onCheckedChange = { onSaveSettings(settings.copy(passiveMode = it)) },
                        title = "被动模式（远程管理）",
                        summary = "开启后仅保留远程管理连接地址输入框",
                        endActions = {
                            HelpIconButton(
                                onClick = {
                                    onShowHelp(
                                        "EasyTier 被动模式",
                                        "如果你使用官方或自建的 EasyTier 网页控制台集中管理所有设备，开启此项后只需填入 config_server 地址，无需在手机上手动写 TOML。",
                                    )
                                },
                                modifier = Modifier.padding(end = 10.dp),
                            )
                        },
                        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }

        if (settings.passiveMode && !isIos) {
            // Passive mode: strictly show ONLY the remote management URL input (+ save action)
            item {
                SmallTitle(text = "远程管理连接")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextField(
                            value = serverDraft,
                            onValueChange = { serverDraft = it },
                            label = "例如 udp://config.easytier.cn:22020/你的用户名",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        TextButton(
                            text = "保存连接地址",
                            onClick = { onSaveSettings(settings.copy(configServer = serverDraft.trim())) },
                            enabled = !busy && serverDraft.isNotBlank(),
                            colors = if (!busy && serverDraft.isNotBlank()) ButtonDefaults.textButtonColorsPrimary() else disabledColors,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        } else {
            item {
                SmallTitle(text = "EasyTier 设置")
                Card(modifier = Modifier.fillMaxWidth()) {
                    if (!isIos) {
                        SuperSwitch(
                            checked = settings.autoStart,
                            onCheckedChange = { onSaveSettings(settings.copy(autoStart = it)) },
                            title = "开机自启 EasyTier",
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        )
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
                    }
                    if (false) {
                        SuperSwitch(
                            checked = settings.antiNesting,
                            onCheckedChange = { onSaveSettings(settings.copy(antiNesting = it)) },
                            title = "同 Wi-Fi 自动防套娃",
                            summary = "跳过与物理网卡重叠的远端代理子网",
                            endActions = {
                                HelpIconButton(
                                    onClick = {
                                        onShowHelp(
                                            "同 Wi-Fi 自动防套娃",
                                            "假设家里路由器开了 EasyTier 并转发整个 192.168.1.0/24 网段，当手机连上家里 Wi-Fi 时，访问局域网设备会绕进隧道导致变慢甚至死循环断网。\n\n开启后会自动跳过与当前 Wi-Fi 重叠的远端子网，走出家门切到 5G 或外网 Wi-Fi 后会自动恢复。",
                                        )
                                    },
                                    modifier = Modifier.padding(end = 10.dp),
                                )
                            },
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        )
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
                    }
                    SuperSwitch(
                        checked = settings.lowPower,
                        onCheckedChange = { onSaveSettings(settings.copy(lowPower = it)) },
                        title = "节能模式（低功耗运行）",
                        summary = "单线程低优先级、关闭延迟优先并启用延迟 P2P",
                        endActions = {
                            HelpIconButton(
                                onClick = {
                                    onShowHelp(
                                        "EasyTier 节能模式",
                                        "• 以单线程（TOKIO_WORKER_THREADS=1）与低调度优先级（nice -n 10）运行 easytier-core；\n• 运行时覆写 multi_thread = false 与 latency_first = false（不改动原 TOML 文件）；\n• 若当前内核支持 --lazy-p2p，会自动启用延迟 P2P（lazy_p2p = true / ET_LAZY_P2P=true）：空闲时不主动盲目打洞，产生流量时先中继再按需直连（旧版内核自动跳过）；\n• 大幅减少 CPU 唤醒、射频探测与空闲打洞耗电，同时保留 P2P 直连能力。",
                                    )
                                },
                                modifier = Modifier.padding(end = 10.dp),
                            )
                        },
                        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                    if (false) {
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(MiuixTheme.colorScheme.dividerLine))
                        SuperSwitch(
                            checked = settings.screenOffSleep,
                            onCheckedChange = { onSaveSettings(settings.copy(screenOffSleep = it)) },
                            title = "息屏自动休眠（深度省电）",
                            summary = "息屏约 60 秒后冻结进程，亮屏毫秒级恢复",
                            endActions = {
                                HelpIconButton(
                                    onClick = {
                                        onShowHelp(
                                            "息屏自动休眠（深度省电）",
                                            "通过后台监听屏幕唤醒状态，在息屏约 60 秒后对 EasyTier 进程发送 SIGSTOP 冻结，减少息屏心跳与射频唤醒耗电；亮屏后发送 SIGCONT 毫秒级恢复并同步路由。\n\n注意：若需要在息屏期间被其他设备访问或维持长连接，请关闭此开关。",
                                        )
                                    },
                                    modifier = Modifier.padding(end = 10.dp),
                                )
                            },
                            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            }

            item {
                SmallTitle(text = "操作")
                PrimaryPlusButton(
                    text = "添加网络",
                    enabled = !busy,
                    onClick = onAddNetwork,
                )
            }

            item { SmallTitle(text = "本地多网络 (${networks.size})") }

            if (networks.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "暂无网络配置，点击「添加网络」创建 TOML 配置",
                            fontSize = 13.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            } else {
                items(networks, key = { it.name }) { net ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenTomlEditor(net) },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(text = net.name, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    if (net.running) {
                                        Text("运行中", fontSize = 11.sp, color = CfgGreen, fontWeight = FontWeight.Medium)
                                    }
                                }
                                Text(
                                    text = "${if (net.enabled) "已启用" else "已禁用"} · ${net.sizeBytes} B（点击编辑 TOML）",
                                    fontSize = 11.5.sp,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .padding(end = 10.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = !busy) { onDeleteNetwork(net) }
                                        .padding(4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = MiuixIcons.Delete,
                                        contentDescription = "删除",
                                        tint = if (!busy) CfgDangerRed else CfgDangerRed.copy(alpha = 0.36f),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Switch(
                                    checked = net.running,
                                    onCheckedChange = { if (!busy) onToggleNetwork(net) },
                                    enabled = !busy,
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
private fun AddProfileDialog(
    show: Boolean,
    coreRunning: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onImportUrl: (name: String, url: String, useProxy: Boolean) -> Unit,
    onImportLocal: (name: String, content: String) -> Unit,
) {
    var mode by remember(show) { mutableIntStateOf(0) }
    var name by remember(show) { mutableStateOf("") }
    var url by remember(show) { mutableStateOf("") }
    var useProxy by remember(show) { mutableStateOf(false) }
    var pickedContent by remember(show) { mutableStateOf("") }
    var pickedName by remember(show) { mutableStateOf("") }
    var plainText by remember(show) { mutableStateOf("") }

    fun pickYaml() {
        com.netbox.app.common.platformBridge().pickTextFile { fileName, content ->
            val n = fileName
            pickedName = n
            pickedContent = content
            if (name.isBlank() && n.isNotBlank()) name = n.removeSuffix(".yaml").removeSuffix(".yml")
        }
    }

    SuperDialog(show = show, title = "添加 Mihomo 配置", onDismissRequest = onDismiss) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SegmentedTabBar(
                tabs = listOf("订阅", "本地", "纯文本"),
                selectedIndex = mode,
                onSelect = { mode = it },
            )
            TextField(value = name, onValueChange = { name = it }, label = "名称（可省略）", modifier = Modifier.fillMaxWidth())
            when (mode) {
                0 -> {
                    TextField(value = url, onValueChange = { url = it }, label = "订阅链接（http/https）", modifier = Modifier.fillMaxWidth())
                    SuperSwitch(
                        checked = useProxy,
                        onCheckedChange = { useProxy = it },
                        title = "通过代理下载",
                        enabled = coreRunning,
                        insideMargin = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
                1 -> TextButton(
                    text = if (pickedName.isNotBlank()) "已选: $pickedName" else "选择 YAML 文件",
                    onClick = { pickYaml() },
                    modifier = Modifier.fillMaxWidth(),
                )
                2 -> Box(
                    modifier = Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(10.dp)).background(MiuixTheme.colorScheme.surface).padding(8.dp),
                ) {
                    BasicTextField(
                        value = plainText,
                        onValueChange = { plainText = it },
                        textStyle = TextStyle(color = MiuixTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp),
                        cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "导入",
                    onClick = {
                        when (mode) {
                            0 -> onImportUrl(name, url, useProxy && coreRunning)
                            1 -> onImportLocal(name, pickedContent)
                            else -> onImportLocal(name, plainText)
                        }
                    },
                    enabled = !busy && when (mode) { 0 -> url.isNotBlank(); 1 -> pickedContent.isNotBlank(); else -> plainText.isNotBlank() },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun EditProfileDialog(
    item: ProfileItem?,
    coreRunning: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSaveMeta: (oldName: String, newName: String, url: String, useProxy: Boolean) -> Unit,
    onOpenYaml: (ProfileItem) -> Unit,
    onUpdateSub: (ProfileItem) -> Unit,
) {
    var name by remember(item) { mutableStateOf(item?.name?.removeSuffix(".yaml")?.removeSuffix(".yml").orEmpty()) }
    var url by remember(item) { mutableStateOf(item?.subscriptionUrl.orEmpty()) }
    var useProxy by remember(item) { mutableStateOf(item?.useProxy == true) }

    SuperDialog(show = item != null, title = "编辑配置", onDismissRequest = onDismiss) {
        if (item != null) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextField(value = name, onValueChange = { name = it }, label = "配置名称", modifier = Modifier.fillMaxWidth())
                TextField(value = url, onValueChange = { url = it }, label = "订阅链接（留空为本地配置）", modifier = Modifier.fillMaxWidth())
                if (url.isNotBlank()) {
                    SuperSwitch(
                        checked = useProxy,
                        onCheckedChange = { useProxy = it },
                        title = "通过代理更新订阅",
                        enabled = coreRunning,
                        insideMargin = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    )
                }
                TextButton(text = "编辑 YAML 内容", onClick = { onOpenYaml(item) }, modifier = Modifier.fillMaxWidth())
                if (item.subscriptionUrl.isNotBlank()) {
                    TextButton(text = "立即更新订阅", onClick = { onUpdateSub(item) }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        text = "取消",
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "保存",
                        onClick = { onSaveMeta(item.name, name, url, useProxy) },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun AddEasyTierNetworkDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onCreate: (name: String, toml: String) -> Unit,
) {
    var netName by remember(show) { mutableStateOf("home") }
    var secret by remember(show) { mutableStateOf("") }
    var hostname by remember(show) { mutableStateOf("") }
    var ipv4 by remember(show) { mutableStateOf("") }
    var peer by remember(show) { mutableStateOf("tcp://public.easytier.top:11010") }
    var proxyCidrs by remember(show) { mutableStateOf("") }

    SuperDialog(show = show, title = "添加 EasyTier 网络", onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextField(value = netName, onValueChange = { netName = it }, label = "网络名称", modifier = Modifier.fillMaxWidth())
            TextField(value = secret, onValueChange = { secret = it }, label = "网络密钥（network_secret）", modifier = Modifier.fillMaxWidth())
            TextField(value = hostname, onValueChange = { hostname = it }, label = "本机设备名称（可选，如 my-phone）", modifier = Modifier.fillMaxWidth())
            TextField(value = ipv4, onValueChange = { ipv4 = it }, label = "虚拟 IP（留空则 DHCP）", modifier = Modifier.fillMaxWidth())
            TextField(
                value = peer,
                onValueChange = { peer = it },
                label = "初始节点 URI（每行一个）",
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(value = proxyCidrs, onValueChange = { proxyCidrs = it }, label = "暴露子网（可选，如 192.168.1.0/24）", modifier = Modifier.fillMaxWidth())
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "创建",
                    onClick = {
                        val safe = netName.trim().ifBlank { "net_${com.netbox.app.common.platformBridge().currentTimeMillis()}" }
                        val peerList = peer.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
                        val toml = buildString {
                            appendLine("instance_name = \"$safe\"")
                            if (hostname.isNotBlank()) appendLine("hostname = \"${hostname.trim().replace("\"", "")}\"")
                            appendLine("dhcp = ${ipv4.isBlank()}")
                            if (ipv4.isNotBlank()) appendLine("ipv4 = \"${ipv4.trim()}\"")
                            appendLine("rpc_portal = \"127.0.0.1:15888\"")
                            appendLine("listeners = [\"tcp://0.0.0.0:11010\", \"udp://0.0.0.0:11010\"]")
                            appendLine()
                            appendLine("[network_identity]")
                            appendLine("network_name = \"$safe\"")
                            appendLine("network_secret = \"${secret.trim()}\"")
                            if (peerList.isNotEmpty()) {
                                appendLine()
                                peerList.forEach { uri ->
                                    appendLine("[[peer]]")
                                    appendLine("uri = \"$uri\"")
                                }
                            }
                            if (proxyCidrs.isNotBlank()) {
                                appendLine()
                                proxyCidrs.split(",").map { it.trim() }.filter { it.isNotBlank() }.forEach { cidr ->
                                    appendLine("[[proxy_network]]")
                                    appendLine("cidr = \"$cidr\"")
                                }
                            }
                            appendLine()
                            appendLine("[flags]")
                            appendLine("dev_name = \"et0\"")
                            appendLine("accept_dns = true")
                        }
                        onCreate(safe, toml)
                    },
                    enabled = netName.isNotBlank(),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private fun formatProfileTime(mtimeSec: Long): String {
    if (mtimeSec <= 0L) return ""
    return com.netbox.app.common.TimeFormat.format("yyyy-MM-dd HH:mm", mtimeSec * 1000L)
}

private fun formatLogLevelLabel(level: String): String = when (level.lowercase()) {
    "info" -> "Info"
    "warning" -> "Warning"
    "error" -> "Error"
    "debug" -> "Debug"
    "silent" -> "Silent"
    else -> "跟随配置"
}

@Composable
private fun LanAllowedIpsDialog(
    show: Boolean,
    currentIps: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(show, currentIps) {
        mutableStateOf(
            currentIps.split(',').map { it.trim() }.filter { it.isNotBlank() }.joinToString("\n"),
        )
    }

    SuperDialog(
        show = show,
        title = "局域网允许列表",
        summary = "每行一个 IP 或 CIDR（默认已填入常见内网段；留空则仅允许 127.0.0.1 本机访问）",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = draft,
                onValueChange = { draft = it },
                label = "例如 192.168.0.0/16",
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    text = "恢复默认内网",
                    onClick = {
                        draft = DEFAULT_LAN_ALLOWED_IPS.split(',').joinToString("\n")
                    },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "清空",
                    onClick = { draft = "" },
                    modifier = Modifier.weight(0.6f),
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "保存",
                    onClick = {
                        val cleaned = draft.lineSequence()
                            .map { it.trim().replace("\"", "").replace("'", "") }
                            .filter { it.isNotBlank() }
                            .joinToString(",")
                        onSave(cleaned)
                    },
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun LogLevelDialog(
    show: Boolean,
    currentLevel: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val options = remember {
        listOf(
            "" to "跟随配置",
            "info" to "Info",
            "warning" to "Warning",
            "error" to "Error",
            "debug" to "Debug",
            "silent" to "Silent",
        )
    }

    SuperDialog(
        show = show,
        title = "日志等级覆写",
        summary = "选择后仅在运行时覆盖 Mihomo 配置的 log-level",
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (value, label) ->
                val selected = currentLevel.equals(value, ignoreCase = true)
                TextButton(
                    text = label,
                    onClick = { onSelect(value) },
                    colors = if (selected) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors(),
                    minHeight = 38.dp,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(2.dp))
            TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}



private val GEO_DEFAULT_MIRRORS = listOf(
    "https://gh-proxy.com/",
    "https://ghfast.top/",
    "https://mirror.ghproxy.com/",
    "https://ghproxy.net/",
)

@Composable
private fun PrimaryPlusButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bg = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)
    val fg = if (enabled) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.36f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = NetBoxIcons.Plus,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
        )
    }
}

@Composable
private fun GeoUpdateDialog(
    show: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onStartUpdate: (useProxy: Boolean, useMirror: Boolean, mirrorUrl: String) -> Unit,
) {
    var useProxy by remember(show) { mutableStateOf(NetworkPrefs.isUseProxy()) }
    var useMirror by remember(show) { mutableStateOf(NetworkPrefs.isUseMirror()) }
    val enabledMirrors = remember(show) { NetworkPrefs.getEnabledMirrors() }

    SuperDialog(
        show = show,
        title = "更新 GEO 数据",
        summary = "从 MetaCubeX/meta-rules-dat 更新 geoip.metadb、geosite.dat、geoip.dat 与 country.mmdb（镜像源请在设置中管理）。",
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SuperSwitch(
                checked = useProxy,
                onCheckedChange = {
                    useProxy = it
                    NetworkPrefs.setUseProxy(it)
                },
                title = "通过代理更新",
                summary = "通过本地代理下载",
                insideMargin = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
            )
            SuperSwitch(
                checked = useMirror,
                onCheckedChange = {
                    useMirror = it
                    NetworkPrefs.setUseMirror(it)
                },
                title = "通过镜像源更新",
                summary = if (enabledMirrors.isNotEmpty()) {
                    "已启用 ${enabledMirrors.size} 个镜像，按顺序尝试（可在设置中管理）"
                } else {
                    "未启用任何镜像源，请在设置中开启"
                },
                insideMargin = PaddingValues(horizontal = 4.dp, vertical = 6.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(
                    text = "立即更新",
                    onClick = { onStartUpdate(useProxy, useMirror, enabledMirrors.firstOrNull().orEmpty()) },
                    enabled = !busy,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
