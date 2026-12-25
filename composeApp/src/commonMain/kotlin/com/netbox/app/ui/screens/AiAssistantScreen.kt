package com.netbox.app.ui.screens

import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import com.netbox.app.ai.AiApiConfig
import com.netbox.app.ai.AiChatBackgroundController
import com.netbox.app.ai.AiChatMessage
import com.netbox.app.ai.AiChatSession
import com.netbox.app.ai.AiConfigAgent
import com.netbox.app.ai.AiProtocol
import com.netbox.app.ai.AiRuntimeContext
import com.netbox.app.state.AppState
import com.netbox.app.data.EasyTierNetworkItem
import com.netbox.app.data.EasyTierSettings
import com.netbox.app.data.MihomoSettings
import com.netbox.app.data.ProfileItem
import com.netbox.app.ui.components.InfoBanner
import com.netbox.app.ui.components.NetBoxIcons
import com.netbox.app.ui.components.SegmentedTabBar
import com.netbox.app.ui.components.pageSlideEnter
import com.netbox.app.ui.components.pageSlideExit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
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
import top.yukonga.miuix.kmp.icon.extended.Edit
import top.yukonga.miuix.kmp.icon.extended.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun AiAssistantScreen(
    profiles: List<ProfileItem>,
    easyTierNetworks: List<EasyTierNetworkItem>,
    mihomoVersion: String,
    easyTierVersion: String,
    mihomoRunning: Boolean,
    easyTierRunning: Boolean,
    mihomoSettings: MihomoSettings,
    easyTierSettings: EasyTierSettings,
    onConfigApplied: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val prefs = com.netbox.app.common.LocalPrefs

    LaunchedEffect(Unit) {
        AiChatBackgroundController.ensureLoaded()
    }

    val sessions by AiChatBackgroundController.sessions.collectAsState()
    val activeSessionId by AiChatBackgroundController.activeSessionId.collectAsState()
    val messages by AiChatBackgroundController.messages.collectAsState()
    val sending by AiChatBackgroundController.sending.collectAsState()
    val streamingMsgId by AiChatBackgroundController.streamingMsgId.collectAsState()
    val streamingToolStatus by AiChatBackgroundController.streamingToolStatus.collectAsState()
    var editingUserMsgId by remember { mutableStateOf<Long?>(null) }

    fun stopGeneration() {
        AiChatBackgroundController.stopGeneration()
    }

    var apiConfig by remember { mutableStateOf(AiConfigAgent.loadConfig()) }
    var showSettings by remember { mutableStateOf(false) }
    var showSessionsDialog by remember { mutableStateOf(false) }
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    var applyingId by remember { mutableStateOf<Long?>(null) }

    fun updateMessages(next: List<AiChatMessage>) {
        AiChatBackgroundController.updateMessages( next)
    }

    fun startNewSession() {
        editingUserMsgId = null
        AiChatBackgroundController.startNewSession()
        inputText = ""
    }

    fun switchToSession(s: AiChatSession) {
        editingUserMsgId = null
        AiChatBackgroundController.switchToSession(s)
        inputText = ""
    }

    fun deleteSession(s: AiChatSession) {
        AiChatBackgroundController.deleteSession( s)
    }

    fun clearAllHistory() {
        editingUserMsgId = null
        AiChatBackgroundController.clearAllHistory()
        inputText = ""
    }

    var copiedMsgId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(copiedMsgId) {
        if (copiedMsgId != null) {
            delay(1500L)
            copiedMsgId = null
        }
    }

    fun copyMessage(msg: AiChatMessage) {
        com.netbox.app.common.platformBridge().copyToClipboard(msg.text)
        copiedMsgId = msg.id
    }

    val listState = rememberLazyListState()
    var autoFollowBottom by remember { mutableStateOf(true) }
    val isAtBottom by remember { derivedStateOf { !listState.canScrollForward } }

    LaunchedEffect(listState.isScrollInProgress, isAtBottom) {
        if (listState.isScrollInProgress && !isAtBottom) {
            autoFollowBottom = false
        } else if (isAtBottom) {
            autoFollowBottom = true
        }
    }
    LaunchedEffect(messages.size, autoFollowBottom) {
        if (autoFollowBottom && messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex, Int.MAX_VALUE / 2)
        }
    }
    LaunchedEffect(messages.lastOrNull()?.text?.length, sending, streamingToolStatus, autoFollowBottom) {
        if (autoFollowBottom && messages.isNotEmpty()) {
            listState.scrollToItem(messages.lastIndex, Int.MAX_VALUE / 2)
        }
    }

    fun send(textOverride: String? = null) {
        val prompt = (textOverride ?: inputText).trim()
        if (prompt.isEmpty() || sending) return
        if (textOverride == null) inputText = ""
        autoFollowBottom = true

        val editTargetId = editingUserMsgId
        val baseMessages = if (editTargetId != null) {
            editingUserMsgId = null
            messages.takeWhile { it.id != editTargetId }
        } else {
            messages
        }

        val activeProf = profiles.firstOrNull { it.active } ?: profiles.firstOrNull()
        val appVer = runCatching {
            com.netbox.app.common.platformBridge().appVersion()
        }.getOrDefault("")
        val runtimeCtx = AiRuntimeContext(
            appVersion = appVer,
            mihomoVersion = mihomoVersion,
            easyTierVersion = easyTierVersion,
            mihomoSettings = mihomoSettings,
            easyTierSettings = easyTierSettings,
        )
        val networksSnapshot = easyTierNetworks.toList()
        AiChatBackgroundController.send(
            apiConfig = apiConfig,
            runtimeContext = runtimeCtx,
            activeMihomoName = activeProf?.name,
            activeMihomoContentProvider = {
                activeProf?.let {
                    AppState.backend.readProfileContent(it.name).getOrNull()
                }.orEmpty()
            },
            easyTierConfigsProvider = {
                buildMap {
                    networksSnapshot.forEach { net ->
                        val text = 
                            AppState.backend.readEasyTierToml(net.name, net.enabled).getOrNull()
                        
                        text?.let { put(net.name, it) }
                    }
                }
            },
            baseMessages = baseMessages,
            userPrompt = prompt,
        )
    }

    fun applyProposal(msg: AiChatMessage) {
        val proposal = msg.proposal ?: return
        scope.launch {
            applyingId = msg.id
            if (proposal.lang == "yaml") {
                val existing = profiles.firstOrNull { it.name == proposal.targetName }
                val prev = existing?.let {
                    AppState.backend.readProfileContent(it.name).getOrNull()
                }
                val res = 
                    AppState.backend.saveProfileContent(name = proposal.targetName, content = proposal.code, active = existing?.active == true, reload = mihomoRunning)
                
                updateMessages(
                    messages.map {
                        if (it.id == msg.id) {
                            it.copy(
                                appliedState = if (res.success) "已校验并写入 ${proposal.targetName}" else "校验未通过: ${res.message.take(160)}",
                                previousConfigBackup = if (res.success) prev else it.previousConfigBackup,
                            )
                        } else it
                    },
                )
                if (res.success) onConfigApplied()
            } else {
                val existing = easyTierNetworks.firstOrNull { it.name == proposal.targetName }
                val enabled = existing?.enabled ?: true
                val prev = existing?.let {
                    AppState.backend.readEasyTierToml( it.name, it.enabled).getOrNull()
                }
                val res = 
                    AppState.backend.saveEasyTierToml( proposal.targetName, enabled, proposal.code)
                
                updateMessages(
                    messages.map {
                        if (it.id == msg.id) {
                            it.copy(
                                appliedState = if (res.isSuccess) "已写入 EasyTier 网络 ${proposal.targetName}" else "写入失败: ${res.err.ifBlank { res.out }.take(120)}",
                                previousConfigBackup = if (res.isSuccess) prev else it.previousConfigBackup,
                            )
                        } else it
                    },
                )
                if (res.isSuccess) onConfigApplied()
            }
            applyingId = null
        }
    }

    fun undoProposal(msg: AiChatMessage) {
        val proposal = msg.proposal ?: return
        val backup = msg.previousConfigBackup ?: return
        scope.launch {
            applyingId = msg.id
            if (proposal.lang == "yaml") {
                val existing = profiles.firstOrNull { it.name == proposal.targetName }
                val res = 
                    AppState.backend.saveProfileContent(name = proposal.targetName, content = backup, active = existing?.active == true, reload = mihomoRunning)
                
                updateMessages(
                    messages.map {
                        if (it.id == msg.id) it.copy(appliedState = if (res.success) "已撤销并恢复原配置" else "撤销失败: ${res.message}") else it
                    },
                )
                if (res.success) onConfigApplied()
            } else {
                val enabled = easyTierNetworks.firstOrNull { it.name == proposal.targetName }?.enabled ?: true
                val res = 
                    AppState.backend.saveEasyTierToml( proposal.targetName, enabled, backup)
                
                updateMessages(
                    messages.map {
                        if (it.id == msg.id) it.copy(appliedState = if (res.isSuccess) "已撤销并恢复原 TOML" else "撤销失败") else it
                    },
                )
                if (res.isSuccess) onConfigApplied()
            }
            applyingId = null
        }
    }

    fun applySettingsProposal(msg: AiChatMessage) {
        val sp = msg.settingsProposal ?: return
        scope.launch {
            applyingId = msg.id
            val prevSnapshot = AiConfigAgent.serializeSettingsSnapshot(mihomoSettings, easyTierSettings)
            val appliedParts = mutableListOf<String>()
            val runRes = runCatching {
                val (newM, newE) = AiConfigAgent.parseSettingsPatch(
                    sp.rawJson,
                    mihomoSettings,
                    easyTierSettings,
                        )
                if (newM != null) {
                    
                        AppState.backend.saveMihomoSettings( newM)
                        if (mihomoRunning) AppState.backend.mihomoAction( "reload")
                    
                    appliedParts.add("Mihomo")
                }
                if (newE != null) {
                    
                        AppState.backend.saveEasyTierSettings( newE)
                        if (easyTierRunning) AppState.backend.easytierAction( "restart")
                    
                    appliedParts.add("EasyTier")
                }
            }
            updateMessages(
                messages.map {
                    if (it.id == msg.id) {
                        if (runRes.isSuccess) {
                            it.copy(
                                settingsAppliedState = "已应用覆写设置（${appliedParts.joinToString(" / ")}）",
                                previousSettingsJson = prevSnapshot,
                            )
                        } else {
                            it.copy(settingsAppliedState = "应用失败：${runRes.exceptionOrNull()?.message ?: "未知错误"}")
                        }
                    } else it
                },
            )
            if (runRes.isSuccess) onConfigApplied()
            applyingId = null
        }
    }

    fun undoSettingsProposal(msg: AiChatMessage) {
        val prevJson = msg.previousSettingsJson ?: return
        scope.launch {
            applyingId = msg.id
            val runRes = runCatching {
                val (oldM, oldE) = AiConfigAgent.parseSettingsPatch(
                    prevJson,
                    mihomoSettings,
                    easyTierSettings,
                        )
                if (oldM != null) {
                    
                        AppState.backend.saveMihomoSettings( oldM)
                        if (mihomoRunning) AppState.backend.mihomoAction( "reload")
                    
                }
                if (oldE != null) {
                    
                        AppState.backend.saveEasyTierSettings( oldE)
                        if (easyTierRunning) AppState.backend.easytierAction( "restart")
                    
                }
            }
            updateMessages(
                messages.map {
                    if (it.id == msg.id) {
                        it.copy(settingsAppliedState = if (runRes.isSuccess) "已撤销并恢复原覆写设置" else "撤销失败")
                    } else it
                },
            )
            if (runRes.isSuccess) onConfigApplied()
            applyingId = null
        }
    }

    BackHandler(enabled = !showSettings) {
        onBack()
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "AI 配置助手",
                navigationIcon = {
                    IconButton(
                        onClick = { showSettings = true },
                        modifier = Modifier.padding(start = 4.dp),
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Settings,
                            contentDescription = "API 设置",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showSessionsDialog = true }) {
                        Icon(
                            imageVector = NetBoxIcons.ChatHistory,
                            contentDescription = "历史会话",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(
                        onClick = { startNewSession() },
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Icon(
                            imageVector = NetBoxIcons.NewChat,
                            contentDescription = "新建对话",
                            tint = MiuixTheme.colorScheme.onSurface,
                        )
                    }
                },
            )
        },
        bottomBar = {
            val imeBottom = 0.dp
            val navBottom = 0.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MiuixTheme.colorScheme.surface)
                    .padding(bottom = max(imeBottom, navBottom)),
            ) {
                if (editingUserMsgId != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.10f))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "正在编辑消息（发送后将从此条重新生成）",
                            fontSize = 11.5.sp,
                            color = MiuixTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "取消",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    editingUserMsgId = null
                                    inputText = ""
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        label = "直接告诉 AI 你想改什么…",
                        modifier = Modifier.weight(1f),
                    )
                    if (sending) {
                        TextButton(
                            text = "停止",
                            onClick = { stopGeneration() },
                            colors = ButtonDefaults.textButtonColors(color = Color(0xFFDC2626), textColor = Color.White),
                            minWidth = 64.dp,
                            minHeight = 44.dp,
                        )
                    } else {
                        TextButton(
                            text = "发送",
                            onClick = { send() },
                            enabled = inputText.isNotBlank(),
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            minWidth = 64.dp,
                            minHeight = 44.dp,
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (messages.isEmpty()) {
                val quickPrompts = listOf(
                    "帮我检查当前配置有没有错误",
                    "给 Mihomo 加一条局域网和国内直连规则",
                    "帮我生成一个回家用的 EasyTier 配置",
                    "帮我加一条 5000 端口转发到家里 NAS",
                )
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InfoBanner(
                        text = if (apiConfig.apiKey.isBlank()) {
                            "已内置 Mihomo / EasyTier 知识库，点击左上角设置填入 API Key 后即可开始"
                        } else {
                            "已自动读取当前 Mihomo 与 EasyTier 配置（模型: ${apiConfig.model}，应用前自动校验并支持撤销）"
                        },
                    )
                    quickPrompts.forEach { q ->
                        Card(modifier = Modifier.fillMaxWidth().clickable { send(q) }) {
                            Text(text = q, fontSize = 13.5.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp))
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().overScrollVertical(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(messages, key = { it.id }) { msg ->
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = if (msg.isUser) Alignment.End else Alignment.Start,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(if (msg.isUser) 0.84f else 0.96f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(
                                            if (msg.isUser) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainer,
                                        )
                                        .padding(12.dp),
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        val displayText = if (msg.proposal != null || msg.settingsProposal != null) stripCodeBlocks(msg.text) else msg.text
                                        if (msg.isUser) {
                                            Text(
                                                text = displayText,
                                                fontSize = 13.5.sp,
                                                lineHeight = 20.sp,
                                                color = MiuixTheme.colorScheme.onPrimary,
                                            )
                                        } else if (msg.isError) {
                                            Text(
                                                text = displayText,
                                                fontSize = 13.sp,
                                                lineHeight = 19.sp,
                                                color = Color(0xFFDC2626),
                                            )
                                        } else if (msg.id == streamingMsgId && msg.text.isBlank()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                InfiniteProgressIndicator()
                                                Text(
                                                    streamingToolStatus ?: "AI 思考中…",
                                                    fontSize = 12.5.sp,
                                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                )
                                            }
                                        } else {
                                            MarkdownMessageContent(
                                                text = displayText,
                                                textColor = MiuixTheme.colorScheme.onSurface,
                                                codeBg = MiuixTheme.colorScheme.surface,
                                            )
                                            if (msg.id == streamingMsgId && !streamingToolStatus.isNullOrBlank()) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    modifier = Modifier.padding(top = 4.dp),
                                                ) {
                                                    InfiniteProgressIndicator()
                                                    Text(
                                                        streamingToolStatus.orEmpty(),
                                                        fontSize = 11.5.sp,
                                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                    )
                                                }
                                            }
                                        }
                                        val prop = msg.proposal
                                        val setProp = msg.settingsProposal
                                        if (!msg.isUser && msg.memoryUpdated) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .background(Color(0xFF0F766E).copy(alpha = 0.14f))
                                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                            ) {
                                                Text(
                                                    text = "已更新 memory.md",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = Color(0xFF0F766E),
                                                )
                                            }
                                        }
                                        if (!msg.isUser && setProp != null) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(MiuixTheme.colorScheme.surface)
                                                    .padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = "建议修改 NetBox 覆写设置",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MiuixTheme.colorScheme.primary,
                                                )
                                                setProp.summaryLines.forEach { line ->
                                                    Text(
                                                        text = "• $line",
                                                        fontSize = 11.5.sp,
                                                        fontFamily = FontFamily.Monospace,
                                                        color = MiuixTheme.colorScheme.onSurface,
                                                    )
                                                }
                                                if (!msg.settingsAppliedState.isNullOrBlank()) {
                                                    Text(
                                                        text = msg.settingsAppliedState,
                                                        fontSize = 11.5.sp,
                                                        color = if (msg.settingsAppliedState.startsWith("已")) Color(0xFF16A34A) else Color(0xFFDC2626),
                                                    )
                                                }
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    TextButton(
                                                        text = if (applyingId == msg.id) "应用中…" else "应用覆写设置",
                                                        onClick = { applySettingsProposal(msg) },
                                                        enabled = applyingId == null,
                                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                                        minWidth = 110.dp,
                                                        minHeight = 32.dp,
                                                    )
                                                    if (msg.previousSettingsJson != null) {
                                                        TextButton(
                                                            text = "撤销",
                                                            onClick = { undoSettingsProposal(msg) },
                                                            enabled = applyingId == null,
                                                            minWidth = 60.dp,
                                                            minHeight = 32.dp,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        if (!msg.isUser && prop != null) {
                                            val previewText = remember(prop) {
                                                prop.preview ?: if (prop.code.length > 4000) {
                                                    prop.code.take(4000) + "\n…（完整内容共 ${prop.code.lines().size} 行）"
                                                } else {
                                                    prop.code
                                                }
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 180.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(MiuixTheme.colorScheme.surface)
                                                    .padding(8.dp)
                                                    .verticalScroll(rememberScrollState()),
                                            ) {
                                                Text(
                                                    text = previewText,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.5.sp,
                                                    lineHeight = 15.sp,
                                                )
                                            }
                                            if (prop.warnings.isNotEmpty()) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color(0xFFD97706).copy(alpha = 0.14f))
                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                                ) {
                                                    Text(
                                                        text = "安全提醒（请确认后再应用）",
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = Color(0xFFB45309),
                                                    )
                                                    prop.warnings.forEach { warn ->
                                                        Text(
                                                            text = "• $warn",
                                                            fontSize = 11.sp,
                                                            color = Color(0xFF92400E),
                                                        )
                                                    }
                                                }
                                            }
                                            if (!msg.appliedState.isNullOrBlank()) {
                                                Text(
                                                    text = msg.appliedState,
                                                    fontSize = 12.sp,
                                                    color = if (msg.appliedState.startsWith("已")) Color(0xFF16A34A) else Color(0xFFDC2626),
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                val displayTarget = prop.targetName.removeSuffix(".yaml").removeSuffix(".yml")
                                                TextButton(
                                                    text = if (applyingId == msg.id) "校验中…" else "校验并应用 ($displayTarget)",
                                                    onClick = { applyProposal(msg) },
                                                    enabled = applyingId == null,
                                                    colors = ButtonDefaults.textButtonColorsPrimary(),
                                                    minWidth = 120.dp,
                                                    minHeight = 34.dp,
                                                )
                                                if (msg.previousConfigBackup != null) {
                                                    TextButton(
                                                        text = "撤销",
                                                        onClick = { undoProposal(msg) },
                                                        enabled = applyingId == null,
                                                        minWidth = 64.dp,
                                                        minHeight = 34.dp,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                if (msg.isUser) {
                                    Row(
                                        modifier = Modifier.padding(top = 4.dp, end = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { copyMessage(msg) }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(
                                                imageVector = NetBoxIcons.Copy,
                                                contentDescription = "复制",
                                                tint = if (copiedMsgId == msg.id) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Text(
                                                text = if (copiedMsgId == msg.id) "已复制" else "复制",
                                                fontSize = 11.sp,
                                                color = if (copiedMsgId == msg.id) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            )
                                        }
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable {
                                                    stopGeneration()
                                                    editingUserMsgId = msg.id
                                                    inputText = msg.text
                                                }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            Icon(
                                                imageVector = MiuixIcons.Edit,
                                                contentDescription = "编辑",
                                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Text(
                                                text = "编辑",
                                                fontSize = 11.sp,
                                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            )
                                        }
                                    }
                                } else if (msg.text.isNotBlank() && !(msg.id == streamingMsgId && msg.text.isBlank())) {
                                    Row(
                                        modifier = Modifier
                                            .padding(top = 4.dp, start = 4.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .clickable { copyMessage(msg) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Icon(
                                            imageVector = NetBoxIcons.Copy,
                                            contentDescription = "复制",
                                            tint = if (copiedMsgId == msg.id) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = if (copiedMsgId == msg.id) "已复制" else "复制",
                                            fontSize = 11.sp,
                                            color = if (copiedMsgId == msg.id) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = messages.isNotEmpty() && !isAtBottom,
                        enter = fadeIn(),
                        exit = fadeOut(),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 6.dp, bottom = 10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(MiuixTheme.colorScheme.surfaceContainer)
                                .border(1.dp, MiuixTheme.colorScheme.dividerLine, CircleShape)
                                .clickable {
                                    autoFollowBottom = true
                                    scope.launch {
                                        if (messages.isNotEmpty()) {
                                            listState.scrollToItem(messages.lastIndex, Int.MAX_VALUE / 2)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = NetBoxIcons.ArrowDown,
                                contentDescription = "回到底部",
                                tint = if (sending) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }

        SuperDialog(
            show = showSessionsDialog,
            title = "历史会话",
            summary = null,
            onDismissRequest = { showSessionsDialog = false },
        ) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        text = "新建对话",
                        onClick = {
                            startNewSession()
                            showSessionsDialog = false
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        minHeight = 36.dp,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        text = "清空全部",
                        onClick = { showClearAllConfirm = true },
                        enabled = sessions.isNotEmpty(),
                        colors = if (sessions.isNotEmpty()) {
                            ButtonDefaults.textButtonColors(color = Color(0xFFDC2626), textColor = Color.White)
                        } else {
                            ButtonDefaults.textButtonColors()
                        },
                        minHeight = 36.dp,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (sessions.isEmpty()) {
                    Text(
                        text = "暂无历史会话",
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        sessions.forEach { s ->
                            val isCurrent = s.id == activeSessionId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isCurrent) MiuixTheme.colorScheme.primary.copy(alpha = 0.14f) else MiuixTheme.colorScheme.surface,
                                    )
                                    .clickable {
                                        switchToSession(s)
                                        showSessionsDialog = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = s.title,
                                        fontSize = 13.sp,
                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isCurrent) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${s.messages.size} 条消息 · ${formatSessionTime(s.updatedAtMs)}",
                                        fontSize = 11.sp,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { deleteSession(s) }
                                        .padding(4.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = MiuixIcons.Delete,
                                        contentDescription = "删除会话",
                                        tint = Color(0xFFDC2626),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                TextButton(
                    text = "关闭",
                    onClick = { showSessionsDialog = false },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SuperDialog(
            show = showClearAllConfirm,
            title = "清空所有对话？",
            summary = "将永久删除全部 ${sessions.size} 条历史会话记录，此操作不可撤销。",
            onDismissRequest = { showClearAllConfirm = false },
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    text = "取消",
                    onClick = { showClearAllConfirm = false },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    text = "确认清空",
                    onClick = {
                        showClearAllConfirm = false
                        showSessionsDialog = false
                        clearAllHistory()
                    },
                    colors = ButtonDefaults.textButtonColors(color = Color(0xFFDC2626), textColor = Color.White),
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    AnimatedVisibility(
        visible = showSettings,
        enter = pageSlideEnter(),
        exit = pageSlideExit(),
    ) {
        AiSettingsScreen(
            initial = apiConfig,
            onBack = { showSettings = false },
            onSave = { updated ->
                AiConfigAgent.saveConfig(updated)
                apiConfig = AiConfigAgent.loadConfig()
                if (messages.any { it.isError }) {
                    val cleaned = mutableListOf<AiChatMessage>()
                    messages.forEach { m ->
                        if (m.isError) {
                            if (cleaned.lastOrNull()?.isUser == true) cleaned.removeAt(cleaned.lastIndex)
                        } else {
                            cleaned.add(m)
                        }
                    }
                    updateMessages(cleaned)
                }
                showSettings = false
            },
        )
    }
    }
}

private fun formatSessionTime(ms: Long): String {
    if (ms <= 0L) return ""
    return com.netbox.app.common.TimeFormat.format("MM-dd HH:mm", ms)
}

@Composable
private fun AiSettingsScreen(
    initial: AiApiConfig,
    onBack: () -> Unit,
    onSave: (AiApiConfig) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var protocol by remember { mutableStateOf(initial.protocol) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(initial.model) }
    var useProxy by remember { mutableStateOf(initial.useProxy) }
    var memoryEnabled by remember { mutableStateOf(initial.memoryEnabled) }
    var showMemoryEditor by remember { mutableStateOf(false) }
    var memoryLen by remember { mutableIntStateOf(AiConfigAgent.loadMemory().length) }
    var showKbEditor by remember { mutableStateOf(false) }
    var kbIsCustom by remember { mutableStateOf(AiConfigAgent.hasCustomKnowledge()) }
    var kbLen by remember { mutableIntStateOf(AiConfigAgent.loadKnowledgeBase().length) }
    var kbStatus by remember { mutableStateOf<String?>(null) }
    var kbError by remember { mutableStateOf(false) }

    var working by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var modelQuery by remember { mutableStateOf("") }

    val filteredModels = remember(fetchedModels, modelQuery) {
        val q = modelQuery.trim().lowercase()
        if (q.isEmpty()) fetchedModels else fetchedModels.filter { it.lowercase().contains(q) }
    }

    fun currentDraft() = AiApiConfig(protocol, baseUrl.trim(), apiKey.trim(), model.trim(), useProxy, memoryEnabled)

    BackHandler(enabled = !showMemoryEditor && !showKbEditor, onBack = onBack)

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "AI 接口设置",
                actions = {
                    IconButton(
                        onClick = { onSave(currentDraft()) },
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Icon(
                            imageVector = NetBoxIcons.Save,
                            contentDescription = "保存",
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
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .overScrollVertical(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SmallTitle(text = "服务商预设")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val namedUrls = remember {
                        AiConfigAgent.PROVIDER_PRESETS.filter { it.baseUrl.isNotBlank() }.map { it.baseUrl.trimEnd('/') }.toSet()
                    }
                    AiConfigAgent.PROVIDER_PRESETS.forEach { preset ->
                        val active = if (preset.baseUrl.isBlank()) {
                            baseUrl.trim().trimEnd('/') !in namedUrls
                        } else {
                            baseUrl.trim().trimEnd('/') == preset.baseUrl.trimEnd('/')
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.surfaceContainer,
                                )
                                .clickable {
                                    if (preset.baseUrl.isNotBlank()) {
                                        protocol = preset.protocol
                                        baseUrl = preset.baseUrl
                                        model = preset.defaultModel
                                        fetchedModels = emptyList()
                                        statusText = null
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = preset.name,
                                fontSize = 13.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            item {
                SmallTitle(text = "接口与认证")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SegmentedTabBar(
                            tabs = remember { AiProtocol.entries.map { it.label } },
                            selectedIndex = AiProtocol.entries.indexOf(protocol).coerceAtLeast(0),
                            onSelect = {
                                protocol = AiProtocol.entries[it]
                                fetchedModels = emptyList()
                                statusText = null
                            },
                        )
                        TextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = if (protocol == AiProtocol.ANTHROPIC) "Base URL（如 https://api.anthropic.com/v1）" else "Base URL（如 https://xxx/v1）",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextField(
                                value = apiKey,
                                onValueChange = { apiKey = it },
                                label = "API Key（仅存本机）",
                                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = if (showKey) "隐藏" else "显示",
                                onClick = { showKey = !showKey },
                                minWidth = 56.dp,
                                minHeight = 40.dp,
                            )
                        }
                        Box(Modifier.fillMaxWidth().height(0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
                        SuperSwitch(
                            checked = useProxy,
                            onCheckedChange = { useProxy = it },
                            title = "通过代理请求",
                            insideMargin = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            item {
                SmallTitle(text = "模型与连通性")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        TextField(
                            value = model,
                            onValueChange = { model = it },
                            label = "当前模型名称（可手动输入或自动拉取）",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = if (working) "请求中…" else "获取模型列表",
                                onClick = {
                                    scope.launch {
                                        working = true
                                        statusText = null
                                        AiConfigAgent.fetchModels(currentDraft())
                                            .onSuccess { list ->
                                                fetchedModels = list
                                                if (model.isBlank() || model !in list) {
                                                    model = list.first()
                                                }
                                                statusError = false
                                                statusText = "已获取 ${list.size} 个可用模型，点击下方列表即可切换"
                                            }
                                            .onFailure { err ->
                                                statusError = true
                                                statusText = "获取失败: ${err.message}"
                                            }
                                        working = false
                                    }
                                },
                                enabled = !working,
                                colors = ButtonDefaults.textButtonColorsPrimary(),
                                minHeight = 38.dp,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "测试连接",
                                onClick = {
                                    scope.launch {
                                        working = true
                                        statusText = null
                                        AiConfigAgent.testConnection(currentDraft())
                                            .onSuccess { ms ->
                                                statusError = false
                                                statusText = "连接成功（延迟 ${ms} ms）"
                                            }
                                            .onFailure { err ->
                                                statusError = true
                                                statusText = "连接失败: ${err.message}"
                                            }
                                        working = false
                                    }
                                },
                                enabled = !working,
                                minHeight = 38.dp,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (!statusText.isNullOrBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        (if (statusError) Color(0xFFDC2626) else Color(0xFF16A34A)).copy(alpha = 0.12f),
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = statusText.orEmpty(),
                                    fontSize = 12.sp,
                                    color = if (statusError) Color(0xFFDC2626) else Color(0xFF16A34A),
                                )
                            }
                        }

                        if (fetchedModels.isNotEmpty()) {
                            TextField(
                                value = modelQuery,
                                onValueChange = { modelQuery = it },
                                label = "筛选模型（共 ${filteredModels.size} 个）",
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 260.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MiuixTheme.colorScheme.surface)
                                    .verticalScroll(rememberScrollState())
                                    .padding(4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                filteredModels.forEach { m ->
                                    val selected = m == model.trim()
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                                            )
                                            .clickable { model = m }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = m,
                                            fontSize = 12.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (selected) {
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "当前",
                                                fontSize = 11.sp,
                                                color = MiuixTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                SmallTitle(text = "长期记忆（memory.md）")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperSwitch(
                        checked = memoryEnabled,
                        onCheckedChange = { memoryEnabled = it },
                        title = "启用记忆文件",
                        summary = "对话时自动注入并允许 AI 更新你的网络偏好",
                        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
                    BasicComponent(
                        title = "编辑记忆文件",
                        summary = if (memoryLen > 0) "已记录 $memoryLen 字（点击直接编辑 memory.md）" else "当前为空，点击直接编辑 memory.md",
                        onClick = { showMemoryEditor = true },
                        insideMargin = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }

            item {
                SmallTitle(text = "动态资料库（适配当前内核）")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = if (kbIsCustom) "当前：AI 自定义资料库（$kbLen 字）" else "当前：内置默认资料库（$kbLen 字）",
                            fontSize = 12.5.sp,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        TextButton(
                            text = if (working) "AI 正在读取内核并更新…" else "让 AI 适配当前内核更新资料库",
                            onClick = {
                                scope.launch {
                                    working = true
                                    kbStatus = null
                                    kbError = false
                                    val caps = AppState.backend.probeCoreCapabilities()
                                    AiConfigAgent.updateKnowledgeBaseWithAi( currentDraft(), caps)
                                        .onSuccess { len ->
                                            kbIsCustom = true
                                            kbLen = len
                                            kbStatus = "已按当前内核版本更新资料库（$len 字）"
                                        }
                                        .onFailure { err ->
                                            kbError = true
                                            kbStatus = "更新失败：${err.message}"
                                        }
                                    working = false
                                }
                            },
                            enabled = !working,
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextButton(
                                text = "查看 / 编辑",
                                onClick = { showKbEditor = true },
                                enabled = !working,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                text = "恢复内置默认",
                                onClick = {
                                    AiConfigAgent.resetKnowledgeBase()
                                    kbIsCustom = false
                                    kbLen = AiConfigAgent.loadKnowledgeBase().length
                                    kbError = false
                                    kbStatus = "已恢复内置默认资料库"
                                },
                                enabled = !working && kbIsCustom,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (!kbStatus.isNullOrBlank()) {
                            Text(
                                text = kbStatus.orEmpty(),
                                fontSize = 12.sp,
                                color = if (kbError) Color(0xFFDC2626) else Color(0xFF16A34A),
                            )
                        }
                    }
                }
            }
        }
    }

    AnimatedVisibility(
        visible = showMemoryEditor,
        enter = pageSlideEnter(),
        exit = pageSlideExit(),
    ) {
        TextConfigEditorScreen(
            title = "memory.md",
            warningText = "请勿在记忆中保存 API Key、密码或 EasyTier 密钥",
            allowEmpty = true,
            onLoad = { Result.success(AiConfigAgent.loadMemory()) },
            onSave = { text ->
                AiConfigAgent.saveMemory( text)
                true to ""
            },
            onSaved = {
                memoryLen = AiConfigAgent.loadMemory().length
                showMemoryEditor = false
            },
            onBack = { showMemoryEditor = false },
        )
    }

    AnimatedVisibility(
        visible = showKbEditor,
        enter = pageSlideEnter(),
        exit = pageSlideExit(),
    ) {
        TextConfigEditorScreen(
            title = "ai_knowledge.md",
            warningText = "修改会影响 AI 提示词规则，请保留代码块输出协议",
            onLoad = { Result.success(AiConfigAgent.loadKnowledgeBase()) },
            onSave = { text ->
                AiConfigAgent.saveCustomKnowledge( text)
                true to ""
            },
            onSaved = {
                kbIsCustom = AiConfigAgent.hasCustomKnowledge()
                kbLen = AiConfigAgent.loadKnowledgeBase().length
                showKbEditor = false
            },
            onBack = { showKbEditor = false },
        )
    }
    }
}

private val MdInlineRegex = Regex("""\*\*(.+?)\*\*|`([^`]+)`|\[([^\]]+)]\(([^)]+)\)|(?<!\*)\*([^*]+)\*(?!\*)""")
private val MdOrderedRegex = Regex("""^(\d+)[.)]\s+(.*)$""")

@Composable
private fun MarkdownMessageContent(
    text: String,
    textColor: Color,
    codeBg: Color,
    modifier: Modifier = Modifier,
) {
    val teal = Color(0xFF0F766E)
    val mutedColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val lines = text.lines()

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        var i = 0
        while (i < lines.size) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            if (trimmed.startsWith("```")) {
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                i++ // skip closing fence
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(codeBg)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = codeLines.joinToString("\n"),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = textColor,
                    )
                }
                continue
            }
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .height(0.5.dp)
                        .background(MiuixTheme.colorScheme.dividerLine),
                )
                i++
                continue
            }
            val headingMatch = Regex("""^(#{1,4})\s+(.*)$""").matchEntire(trimmed)
            if (headingMatch != null) {
                val level = headingMatch.groupValues[1].length
                val hSize = when (level) {
                    1 -> 15.5.sp
                    2 -> 14.5.sp
                    else -> 13.5.sp
                }
                Text(
                    text = renderInlineMarkdown(headingMatch.groupValues[2].trim(), textColor, teal),
                    fontSize = hSize,
                    lineHeight = (hSize.value + 6f).sp,
                    fontWeight = FontWeight.SemiBold,
                    color = textColor,
                    modifier = Modifier.padding(top = 2.dp),
                )
                i++
                continue
            }
            if (trimmed.startsWith("> ")) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(teal.copy(alpha = 0.08f))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(16.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(teal),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = renderInlineMarkdown(trimmed.removePrefix("> ").trim(), mutedColor, teal),
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = mutedColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                i++
                continue
            }
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("• ")) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Box(
                        modifier = Modifier
                            .padding(top = 8.dp, end = 8.dp)
                            .size(4.5.dp)
                            .clip(CircleShape)
                            .background(teal),
                    )
                    Text(
                        text = renderInlineMarkdown(trimmed.drop(2).trimStart(), textColor, teal),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = textColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                i++
                continue
            }
            val ordMatch = MdOrderedRegex.matchEntire(trimmed)
            if (ordMatch != null) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                    Text(
                        text = "${ordMatch.groupValues[1]}.",
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = teal,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Text(
                        text = renderInlineMarkdown(ordMatch.groupValues[2].trim(), textColor, teal),
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = textColor,
                        modifier = Modifier.weight(1f),
                    )
                }
                i++
                continue
            }
            Text(
                text = renderInlineMarkdown(trimmed, textColor, teal),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                color = textColor,
            )
            i++
        }
    }
}

private fun renderInlineMarkdown(
    text: String,
    textColor: Color,
    accentColor: Color,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    MdInlineRegex.findAll(text).forEach { m ->
        if (m.range.first > cursor) {
            append(text.substring(cursor, m.range.first))
        }
        val bold = m.groupValues[1]
        val code = m.groupValues[2]
        val linkLabel = m.groupValues[3]
        val italic = m.groupValues[5]
        when {
            bold.isNotEmpty() -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = textColor))
                append(bold)
                pop()
            }
            code.isNotEmpty() -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = accentColor,
                        background = accentColor.copy(alpha = 0.10f),
                    ),
                )
                append(code)
                pop()
            }
            linkLabel.isNotEmpty() -> {
                pushStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Medium))
                append(linkLabel)
                pop()
            }
            italic.isNotEmpty() -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(italic)
                pop()
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

private fun stripCodeBlocks(text: String): String =
    text.replace(Regex("""```(?:yaml|yml|toml|netbox-settings)(?::[^\r\n`]+)?\s*\r?\n[\s\S]*?```""", RegexOption.IGNORE_CASE), "").trim()
        .ifBlank { "已生成操作提案，请确认后应用：" }
