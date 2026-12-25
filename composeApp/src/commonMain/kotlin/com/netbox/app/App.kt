package com.netbox.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.netbox.app.common.platformBridge
import com.netbox.app.data.BackupFileInfo
import com.netbox.app.data.BackupOptions
import com.netbox.app.data.EasyTierNetworkItem
import com.netbox.app.data.EasyTierSettings
import com.netbox.app.data.EasyTierStatus
import com.netbox.app.data.MihomoSettings
import com.netbox.app.data.MihomoStatus
import com.netbox.app.data.ProfileItem
import com.netbox.app.state.AppState
import com.netbox.app.ui.components.horizontalTabTransitionSpec
import com.netbox.app.ui.components.pageSlideEnter
import com.netbox.app.ui.components.pageSlideExit
import com.netbox.app.ui.screens.AiAssistantScreen
import com.netbox.app.ui.screens.AppsScreen
import com.netbox.app.ui.screens.ConfigScreen
import com.netbox.app.ui.screens.DashboardScreen
import com.netbox.app.ui.screens.LogsScreen
import com.netbox.app.ui.screens.PanelScreen
import com.netbox.app.ui.screens.SettingsScreen
import com.netbox.app.ui.screens.TextConfigEditorScreen
import com.netbox.app.ui.theme.NetBoxTheme
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Folder
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.Tune
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun NetBoxApp() {
    NetBoxTheme {
        val backend = AppState.backend
        val bridge = platformBridge()
        val scope = rememberCoroutineScope()
        val snackbar = remember { SnackbarHostState() }

        var currentTab by remember { mutableIntStateOf(0) }
        var panelTab by remember { mutableIntStateOf(0) }
        var configTab by remember { mutableIntStateOf(0) }
        var panelFullscreen by remember { mutableStateOf(false) }
        var lastBackPressMs by remember { mutableLongStateOf(0L) }
        var showLogs by remember { mutableStateOf(false) }
        var showAppSettings by remember { mutableStateOf(false) }
        var showAiPreview by remember { mutableStateOf(false) }
        var editingProfile by remember { mutableStateOf<ProfileItem?>(null) }
        var editingEtNet by remember { mutableStateOf<EasyTierNetworkItem?>(null) }
        var viewingRuntimeKind by remember { mutableStateOf<String?>(null) }

        var mihomoStatus by remember { mutableStateOf(MihomoStatus()) }
        var mihomoSettings by remember { mutableStateOf(MihomoSettings()) }
        var easyTierStatus by remember { mutableStateOf(EasyTierStatus()) }
        var easyTierSettings by remember { mutableStateOf(EasyTierSettings()) }
        var easyTierNetworks by remember { mutableStateOf<List<EasyTierNetworkItem>>(emptyList()) }
        var profiles by remember { mutableStateOf<List<ProfileItem>>(emptyList()) }
        var selectedPackages by remember { mutableStateOf<Set<String>>(emptySet()) }
        var switchingProfile by remember { mutableStateOf<String?>(null) }
        var importingMessage by remember { mutableStateOf<String?>(null) }
        var backupMessage by remember { mutableStateOf<String?>(null) }
        var localBackups by remember { mutableStateOf<List<BackupFileInfo>>(emptyList()) }
        var busy by remember { mutableStateOf(false) }

        fun showErrorIfFailed(ok: Boolean, err: String) {
            if (!ok) scope.launch { snackbar.showSnackbar("操作失败: ${err.ifBlank { "未知错误" }.take(120)}") }
        }

        suspend fun refreshAll() {
            val snap = backend.refresh()
            mihomoStatus = snap.mihomoStatus
            mihomoSettings = snap.mihomoSettings
            easyTierStatus = snap.easyTierStatus
            easyTierSettings = snap.easyTierSettings
            easyTierNetworks = snap.easyTierNetworks
            profiles = snap.profiles
            selectedPackages = snap.selectedPackages
        }

        suspend fun refreshStatusSilently() {
            mihomoStatus = backend.getMihomoStatus()
            val et = backend.getEasyTierStatus()
            easyTierStatus = et
            // Keep the per-network switch in the Config tab in sync with the tunnel
            // (starting a tunnel is asynchronous, so the immediate post-action refresh
            // still reports "not running").
            easyTierNetworks = backend.listEasyTierNetworks(et.activeNetworks)
        }

        fun mihomoAction(action: String) {
            if (action == "start" || action == "restart") {
                if (!bridge.hasVpnPermission()) {
                    bridge.requestVpnPermission { granted ->
                        if (granted) mihomoAction(action)
                        else scope.launch { snackbar.showSnackbar("未授予 VPN 权限，无法启动本地隧道") }
                    }
                    return
                }
            }
            scope.launch {
                busy = true
                val res = backend.mihomoAction(action)
                mihomoStatus = backend.getMihomoStatus()
                showErrorIfFailed(res.isSuccess, res.out.ifBlank { res.err })
                bridge.refreshQuickSettingsTiles()
                busy = false
            }
        }

        fun easyTierAction(action: String, name: String? = null) {
            if ((action == "start" || action == "restart") && !bridge.hasVpnPermission()) {
                bridge.requestVpnPermission { granted ->
                    if (granted) easyTierAction(action, name)
                    else scope.launch { snackbar.showSnackbar("未授予 VPN 权限，无法启动本地隧道") }
                }
                return
            }
            scope.launch {
                busy = true
                val res = backend.easytierAction(action, name)
                easyTierStatus = backend.getEasyTierStatus()
                easyTierNetworks = backend.listEasyTierNetworks(easyTierStatus.activeNetworks)
                mihomoStatus = backend.getMihomoStatus()
                showErrorIfFailed(res.isSuccess, res.out.ifBlank { res.err })
                bridge.refreshQuickSettingsTiles()
                busy = false
            }
        }

        LaunchedEffect(Unit) { refreshAll() }
        DisposableEffect(Unit) {
            val dispose = bridge.onAppResume {
                scope.launch { refreshStatusSilently() }
            }
            onDispose { dispose() }
        }
        LaunchedEffect(currentTab, panelTab, showLogs, showAppSettings, showAiPreview, editingProfile, editingEtNet, viewingRuntimeKind) {
            val shouldPoll = currentTab == 0 || currentTab == 2 || (currentTab == 1 && panelTab != 0)
            if (shouldPoll && !showLogs && !showAppSettings && !showAiPreview && editingProfile == null && editingEtNet == null && viewingRuntimeKind == null) {
                while (isActive) {
                    delay(3000)
                    if (bridge.isForeground()) refreshStatusSilently()
                }
            }
        }

        val hasOverlay = showLogs || showAppSettings || showAiPreview || editingProfile != null || editingEtNet != null || viewingRuntimeKind != null
        BackHandler(enabled = !hasOverlay) {
            when {
                currentTab == 1 && panelFullscreen -> panelFullscreen = false
                currentTab != 0 -> {
                    panelFullscreen = false
                    currentTab = 0
                }
                else -> {
                    val now = bridge.currentTimeMillis()
                    if (now - lastBackPressMs < 2000L) {
                        bridge.exitApp()
                    } else {
                        lastBackPressMs = now
                        scope.launch { snackbar.showSnackbar("再按一次返回退出 NetBox") }
                    }
                }
            }
        }

        val hideBottomBar = currentTab == 1 && panelFullscreen
        val useNavHaze = !(currentTab == 1 && panelTab == 0)
        val hazeState = rememberHazeState()
        val navSurface = MiuixTheme.colorScheme.surface
        val navHazeStyle = remember(navSurface) {
            HazeStyle(
                backgroundColor = navSurface,
                blurRadius = 25.dp,
                noiseFactor = 0.05f,
                tints = listOf(HazeTint(navSurface.copy(alpha = 0.72f))),
            )
        }

        Box(Modifier.fillMaxSize()) {
            Scaffold(
                snackbarHost = { SnackbarHost(snackbar) },
                bottomBar = {
                    if (!hideBottomBar) {
                        NavigationBar(
                            modifier = if (useNavHaze) Modifier.hazeEffect(state = hazeState, style = navHazeStyle) else Modifier,
                            color = if (useNavHaze) Color.Transparent else navSurface,
                        ) {
                            NavigationBarItem(selected = currentTab == 0, onClick = { panelFullscreen = false; currentTab = 0 }, icon = MiuixIcons.Tune, label = "总览")
                            NavigationBarItem(selected = currentTab == 1, onClick = { currentTab = 1 }, icon = MiuixIcons.GridView, label = "面板")
                            NavigationBarItem(selected = currentTab == 2, onClick = { panelFullscreen = false; currentTab = 2 }, icon = MiuixIcons.Folder, label = "配置")
                            NavigationBarItem(selected = currentTab == 3, onClick = { panelFullscreen = false; currentTab = 3 }, icon = MiuixIcons.ListView, label = "分流")
                        }
                    }
                },
            ) { innerPadding ->
                val bottomBarPadding = if (hideBottomBar) 0.dp else innerPadding.calculateBottomPadding()
                Box(modifier = if (useNavHaze) Modifier.fillMaxSize().hazeSource(state = hazeState) else Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = currentTab,
                        transitionSpec = horizontalTabTransitionSpec(),
                        label = "main_tabs",
                    ) { tab ->
                        when (tab) {
                            0 -> DashboardScreen(
                                bottomBarPadding = bottomBarPadding,
                                mihomoStatus = mihomoStatus,
                                easyTierStatus = easyTierStatus,
                                busy = busy,
                                onOpenLogs = { showLogs = true },
                                onOpenSettings = { backupMessage = null; showAppSettings = true },
                                onMihomoAction = { mihomoAction(it) },
                                onEasyTierAction = { easyTierAction(it) },
                                onViewMihomoRuntimeConfig = { viewingRuntimeKind = "mihomo" },
                                onViewEasyTierRuntimeConfig = { viewingRuntimeKind = "easytier" },
                            )
                            1 -> PanelScreen(
                                bottomBarPadding = bottomBarPadding,
                                selectedTab = panelTab,
                                onSelectTab = { panelTab = it },
                                mihomoStatus = mihomoStatus,
                                easyTierStatus = easyTierStatus,
                                isFullscreen = panelFullscreen,
                                onToggleFullscreen = { panelFullscreen = !panelFullscreen },
                                onNavigateHome = { panelFullscreen = false; currentTab = 0 },
                                onOpenLogs = { showLogs = true },
                                onStartMihomo = { mihomoAction("start") },
                                onStartEasyTier = { easyTierAction("start") },
                            )
                            2 -> ConfigScreen(
                                bottomBarPadding = bottomBarPadding,
                                selectedTab = configTab,
                                onSelectTab = { configTab = it },
                                mihomoInstalled = mihomoStatus.moduleInstalled,
                                mihomoRunning = mihomoStatus.running,
                                mihomoVersion = mihomoStatus.version,
                                mihomoSettings = mihomoSettings,
                                profiles = profiles,
                                easyTierVersion = easyTierStatus.version,
                                easyTierSettings = easyTierSettings,
                                easyTierNetworks = easyTierNetworks,
                                busy = busy,
                                switchingProfile = switchingProfile,
                                importingMessage = importingMessage,
                                onOpenLogs = { showLogs = true },
                                onOpenAiAssistant = { showAiPreview = true },
                                onSaveMihomoSettings = { updated ->
                                    scope.launch {
                                        busy = true
                                        backend.saveMihomoSettings(updated)
                                        mihomoSettings = updated
                                        if (mihomoStatus.running) backend.mihomoAction("reload")
                                        busy = false
                                    }
                                },
                                onUseProfile = { name ->
                                    scope.launch {
                                        busy = true
                                        switchingProfile = name
                                        val res = backend.useProfile(name, mihomoStatus.running)
                                        mihomoStatus = backend.getMihomoStatus()
                                        profiles = backend.listProfiles()
                                        showErrorIfFailed(res.isSuccess, res.out.ifBlank { res.err })
                                        switchingProfile = null
                                        busy = false
                                    }
                                },
                                onImportUrl = { name, url, useProxy ->
                                    scope.launch {
                                        busy = true
                                        importingMessage = "正在下载并校验订阅…"
                                        val res = backend.importProfileFromUrl(name, url, useProxy)
                                        importingMessage = null
                                        if (res.success) profiles = backend.listProfiles()
                                        else snackbar.showSnackbar(res.message)
                                        busy = false
                                    }
                                },
                                onImportLocalContent = { name, content ->
                                    scope.launch {
                                        busy = true
                                        importingMessage = "正在校验并保存配置…"
                                        val res = backend.saveProfileContent(name, content, active = false)
                                        importingMessage = null
                                        if (res.success) profiles = backend.listProfiles()
                                        else snackbar.showSnackbar(res.message)
                                        busy = false
                                    }
                                },
                                onEditProfileMeta = { oldName, newName, url, useProxy ->
                                    scope.launch {
                                        busy = true
                                        val res = backend.updateProfileMeta(oldName, newName, url, useProxy)
                                        profiles = backend.listProfiles()
                                        if (!res.success) snackbar.showSnackbar(res.message)
                                        busy = false
                                    }
                                },
                                onOpenYamlEditor = { editingProfile = it },
                                onUpdateSubscription = { item ->
                                    scope.launch {
                                        busy = true
                                        importingMessage = "正在更新订阅 ${item.name}…"
                                        val res = backend.importProfileFromUrl(
                                            item.name, item.subscriptionUrl, item.useProxy && mihomoStatus.running,
                                            reloadIfActiveAndRunning = true, isActive = item.active, coreRunning = mihomoStatus.running,
                                        )
                                        importingMessage = null
                                        if (res.success) profiles = backend.listProfiles()
                                        else snackbar.showSnackbar(res.message)
                                        busy = false
                                    }
                                },
                                onUpdateAllSubscriptions = {
                                    scope.launch {
                                        val subs = profiles.filter { it.subscriptionUrl.isNotBlank() }
                                        if (subs.isEmpty()) return@launch
                                        busy = true
                                        val fails = mutableListOf<String>()
                                        subs.forEachIndexed { idx, item ->
                                            importingMessage = "正在更新 (${idx + 1}/${subs.size}) ${item.name}…"
                                            val res = backend.importProfileFromUrl(
                                                item.name, item.subscriptionUrl, item.useProxy && mihomoStatus.running,
                                                reloadIfActiveAndRunning = false, isActive = item.active, coreRunning = mihomoStatus.running,
                                            )
                                            if (!res.success) fails.add(item.name)
                                        }
                                        importingMessage = null
                                        profiles = backend.listProfiles()
                                        if (fails.isNotEmpty()) snackbar.showSnackbar("部分更新失败: ${fails.joinToString(", ")}")
                                        busy = false
                                    }
                                },
                                onUpdateGeoData = { useProxy, useMirror, mirrorUrl ->
                                    scope.launch {
                                        busy = true
                                        importingMessage = "正在更新 GEO 数据…"
                                        val res = backend.updateGeoData(useProxy, useMirror, mirrorUrl)
                                        importingMessage = null
                                        res.onSuccess { snackbar.showSnackbar(it) }
                                            .onFailure { snackbar.showSnackbar("GEO 更新失败: ${it.message}") }
                                        busy = false
                                    }
                                },
                                onDeleteProfile = { item ->
                                    scope.launch {
                                        busy = true
                                        val res = backend.deleteProfile(item.name)
                                        profiles = backend.listProfiles()
                                        mihomoStatus = backend.getMihomoStatus()
                                        showErrorIfFailed(res.isSuccess, res.out.ifBlank { res.err })
                                        busy = false
                                    }
                                },
                                onSaveEasyTierSettings = { updated ->
                                    scope.launch {
                                        busy = true
                                        backend.saveEasyTierSettings(updated)
                                        easyTierSettings = updated
                                        easyTierStatus = backend.getEasyTierStatus()
                                        busy = false
                                    }
                                },
                                onCreateEasyTierNetwork = { name, toml ->
                                    scope.launch {
                                        busy = true
                                        val res = backend.saveEasyTierToml(name, enabled = true, content = toml)
                                        easyTierNetworks = backend.listEasyTierNetworks(easyTierStatus.activeNetworks)
                                        showErrorIfFailed(res.isSuccess, res.out.ifBlank { res.err })
                                        busy = false
                                    }
                                },
                                onOpenTomlEditor = { editingEtNet = it },
                                onToggleEasyTierNetwork = { net ->
                                    easyTierAction(if (net.running) "stop" else "start", net.name)
                                },
                                onDeleteEasyTierNetwork = { net ->
                                    scope.launch {
                                        busy = true
                                        if (net.running) backend.easytierAction("stop", net.name)
                                        backend.deleteEasyTierNetwork(net.name)
                                        easyTierStatus = backend.getEasyTierStatus()
                                        easyTierNetworks = backend.listEasyTierNetworks(easyTierStatus.activeNetworks)
                                        bridge.refreshQuickSettingsTiles()
                                        busy = false
                                    }
                                },
                            )
                            3 -> AppsScreen(
                                bottomBarPadding = bottomBarPadding,
                                currentMode = mihomoStatus.proxyMode,
                                initialSelected = selectedPackages,
                                moduleInstalled = mihomoStatus.moduleInstalled,
                                busy = busy,
                                onOpenLogs = { showLogs = true },
                                onSave = { mode, pkgs ->
                                    scope.launch {
                                        busy = true
                                        val res = backend.savePackageConfig(mode, pkgs, mihomoStatus.running)
                                        selectedPackages = pkgs
                                        mihomoStatus = backend.getMihomoStatus()
                                        showErrorIfFailed(res.isSuccess, res.out.ifBlank { res.err })
                                        busy = false
                                    }
                                },
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = showLogs, enter = pageSlideEnter(), exit = pageSlideExit()) {
                LogsScreen(onBack = { showLogs = false })
            }
            AnimatedVisibility(visible = showAppSettings, enter = pageSlideEnter(), exit = pageSlideExit()) {
                SettingsScreen(
                    busy = busy,
                    backupMessage = backupMessage,
                    localBackups = localBackups,
                    onLoadLocalBackups = { localBackups = backend.listLocalBackups() },
                    onRefresh = { scope.launch { busy = true; refreshAll(); busy = false } },
                    onExportBackup = {
                        scope.launch {
                            busy = true
                            backend.exportBackup(BackupOptions()).onSuccess {
                                backupMessage = "已导出: $it"
                                localBackups = backend.listLocalBackups()
                            }.onFailure { backupMessage = "导出失败: ${it.message}" }
                            busy = false
                        }
                    },
                    onRestoreBackupFile = { name, bytes ->
                        scope.launch {
                            busy = true
                            val res = backend.restoreBackup(bytes, name, mihomoStatus.running, easyTierStatus.running)
                            backupMessage = if (res.isSuccess) "已恢复备份配置" else "恢复失败: ${res.out.ifBlank { res.err }.take(120)}"
                            refreshAll()
                            busy = false
                        }
                    },
                    onDeleteBackup = { bk ->
                        scope.launch {
                            busy = true
                            val res = backend.deleteBackup(bk.fullPath)
                            backupMessage = if (res.isSuccess) "已删除: ${bk.name}" else "删除失败"
                            localBackups = backend.listLocalBackups()
                            busy = false
                        }
                    },
                    onClearBackupMessage = { backupMessage = null },
                    onBack = { showAppSettings = false; backupMessage = null },
                )
            }
            AnimatedVisibility(visible = showAiPreview, enter = pageSlideEnter(), exit = pageSlideExit()) {
                AiAssistantScreen(
                    profiles = profiles,
                    easyTierNetworks = easyTierNetworks,
                    mihomoVersion = mihomoStatus.version,
                    easyTierVersion = easyTierStatus.version,
                    mihomoRunning = mihomoStatus.running,
                    easyTierRunning = easyTierStatus.running,
                    mihomoSettings = mihomoSettings,
                    easyTierSettings = easyTierSettings,
                    onConfigApplied = { scope.launch { refreshAll() } },
                    onBack = { showAiPreview = false },
                )
            }
            AnimatedVisibility(visible = editingProfile != null, enter = pageSlideEnter(), exit = pageSlideExit()) {
                val prof = editingProfile
                if (prof != null) {
                    TextConfigEditorScreen(
                        title = prof.name.removeSuffix(".yaml").removeSuffix(".yml"),
                        warningText = if (prof.subscriptionUrl.isNotBlank()) "当前为订阅配置，手动修改会在下次更新订阅后丢失" else null,
                        onLoad = { backend.readProfileContent(prof.name) },
                        onSave = { content ->
                            val res = backend.saveProfileContent(prof.name, content, prof.active, mihomoStatus.running)
                            res.success to res.message
                        },
                        onSaved = { editingProfile = null; scope.launch { refreshAll() } },
                        onBack = { editingProfile = null },
                    )
                }
            }
            AnimatedVisibility(visible = editingEtNet != null, enter = pageSlideEnter(), exit = pageSlideExit()) {
                val net = editingEtNet
                if (net != null) {
                    TextConfigEditorScreen(
                        title = net.name,
                        editableName = net.name,
                        onLoad = { backend.readEasyTierToml(net.name, net.enabled) },
                        onSave = { content ->
                            val res = backend.saveEasyTierToml(net.name, net.enabled, content, oldName = net.name, wasRunning = net.running)
                            res.isSuccess to res.out.ifBlank { res.err }
                        },
                        onSaved = { editingEtNet = null; scope.launch { refreshAll() } },
                        onBack = { editingEtNet = null },
                    )
                }
            }
            AnimatedVisibility(visible = viewingRuntimeKind != null, enter = pageSlideEnter(), exit = pageSlideExit()) {
                val isMihomo = viewingRuntimeKind != "easytier"
                TextConfigEditorScreen(
                    title = if (isMihomo) "Mihomo 运行时配置" else "EasyTier 运行时配置",
                    warningText = "只读快照：以下内容为 NetBox 注入覆写后的实际运行时配置（不改动原始文件）",
                    readOnly = true,
                    onLoad = {
                        val content = if (isMihomo) backend.readMihomoRuntimeConfig() else backend.readEasyTierRuntimeConfig()
                        Result.success(content)
                    },
                    onBack = { viewingRuntimeKind = null },
                )
            }
        }
    }
}
