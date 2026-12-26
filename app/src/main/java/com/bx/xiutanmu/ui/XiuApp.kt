package com.bx.xiutanmu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.ui.browse.BrowseScreen
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.library.LibraryFilter
import com.bx.xiutanmu.ui.library.LibraryScreen
import com.bx.xiutanmu.ui.mine.MineScreen
import com.bx.xiutanmu.ui.player.PlayerOverlay
import com.bx.xiutanmu.ui.sniff.ProcessOverlay
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 极简三栏主框架（0.4.0 过程/资产解耦）：浏览 | 库 | 我的。
 * 过程面板（嗅探/任务队列）由右上角图标呼出；下载完成顶部轻提示「已存入库 · 打开」。
 */
@Composable
fun XiuApp(container: AppContainer, inPip: Boolean = false) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val controller = remember { BrowserController(context, container.adBlocker, container.sniffer) }
    DisposableEffect(controller) { onDispose { controller.destroy() } }

    var tab by rememberSaveable { mutableStateOf(XiuTab.Browse) }
    var libraryInitialFilter by remember { mutableStateOf(LibraryFilter.ALL) }
    var showProcess by rememberSaveable { mutableStateOf(false) }
    var processInitialTab by rememberSaveable { mutableIntStateOf(0) }
    var completedToast by remember { mutableStateOf<DownloadEntity?>(null) }
    var inSecondaryPage by remember { mutableStateOf(false) }

    val sniffed by container.sniffer.items.collectAsStateWithLifecycle()
    val activeDownloads by container.downloads.activeCount.collectAsStateWithLifecycle()
    val browserState by controller.state.collectAsStateWithLifecycle()
    val pending by container.pendingLink.collectAsStateWithLifecycle()
    val pendingAiPrompt by container.pendingAiPrompt.collectAsStateWithLifecycle()
    val pendingOpenSettings by container.pendingOpenSettings.collectAsStateWithLifecycle()
    val pendingOpenPlugins by container.pendingOpenPlugins.collectAsStateWithLifecycle()
    val pendingOpenEcho by container.pendingOpenEcho.collectAsStateWithLifecycle()
    val playerState by container.player.state.collectAsStateWithLifecycle()
    val allRecords by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    var dismissedMiniId by rememberSaveable { mutableStateOf<Long?>(null) }
    val activeMiniItem = playerState.activeItem?.takeIf { playerState.minimized && it.id > 0L }
    val resumeCandidate = remember(allRecords) {
        allRecords
            .filter { rec ->
                val playable = rec.status == com.bx.xiutanmu.core.download.DownloadStatus.DONE &&
                    (rec.kind == "VIDEO" || rec.kind == "AUDIO" || rec.mimeType.startsWith("video/") || rec.mimeType.startsWith("audio/"))
                playable && rec.lastPositionMs > 0L && (rec.durationMs <= 0L || rec.lastPositionMs < rec.durationMs - 1_500L)
            }
            .maxByOrNull { it.lastPlayedAt }
    }
    val miniItem = activeMiniItem ?: resumeCandidate?.takeIf { it.id != dismissedMiniId }
    val playerFullScreen = playerState.activeItem != null && !playerState.minimized
    val showBottomDock = !inSecondaryPage && !showProcess && !playerFullScreen
    val showMiniBar = showBottomDock && miniItem != null && (tab == XiuTab.Library || activeMiniItem != null)
    var showCompanionChat by remember { mutableStateOf(false) }
    var showLocalQuickPanel by remember { mutableStateOf(false) }
    val proactiveTracker = remember { com.bx.xiutanmu.ui.common.ProactiveBubbleTracker() }
    var activeProactiveBubble by remember { mutableStateOf<com.bx.xiutanmu.ui.common.ProactiveBubble?>(null) }
    val inVault by container.inVaultSession.collectAsStateWithLifecycle()
    LaunchedEffect(tab, inVault) {
        proactiveTracker.onScreenChanged()
        activeProactiveBubble = null
        if (!inVault) {
            delay(1_200L)
            val suggestion = com.bx.xiutanmu.core.spirit.LocalSpiritEngine.evaluateProactiveBubble(container, proactiveTracker)
            if (suggestion != null && !container.inVaultSession.value) {
                proactiveTracker.markShown()
                activeProactiveBubble = suggestion
            }
        }
    }
    LaunchedEffect(inVault) {
        if (inVault) {
            activeProactiveBubble = null
            showCompanionChat = false
        }
    }
    val defaultSpeed by container.settings.defaultPlaybackSpeed.collectAsStateWithLifecycle(initialValue = 1.0f)
    val aiEnabled by container.settings.aiEnabled.collectAsStateWithLifecycle(initialValue = false)
    val aiAutoOrganize by container.settings.aiAutoOrganize.collectAsStateWithLifecycle(initialValue = false)
    val hapticsEnabled by container.settings.hapticsEnabled.collectAsStateWithLifecycle(initialValue = true)
    // 使用 null 作为初始未加载态，避免 DataStore 读取瞬间闪烁弹窗
    val complianceAccepted by container.settings.complianceAccepted.collectAsStateWithLifecycle(initialValue = null)
    val welcomeGuideSeen by container.settings.welcomeGuideSeen.collectAsStateWithLifecycle(initialValue = null)
    // 冷启动检查上次未捕获异常堆栈（写入 cache/last_crash.txt），支持一键复制定位新机问题
    var pendingCrashLog by remember {
        mutableStateOf(com.bx.xiutanmu.core.diagnostics.CrashReporter.readPendingCrash(context))
    }

    LaunchedEffect(hapticsEnabled) { SiftkeepHaptics.enabled = hapticsEnabled }
    LaunchedEffect(Unit) { container.settings.ensureFirstLaunchRecorded() }
    LaunchedEffect(Unit) {
        container.downloads.duplicateEvents.collect { msg ->
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    val pageBlocked by container.adBlocker.blockedOnPage.collectAsStateWithLifecycle()
    val pageIntercepted by container.adBlocker.interceptedOnPage.collectAsStateWithLifecycle()
    val pageOverlay by container.adBlocker.overlayBlockedOnPage.collectAsStateWithLifecycle()
    var lastPageMutedTotal by remember { mutableIntStateOf(0) }
    LaunchedEffect(pageBlocked, pageIntercepted, pageOverlay) {
        val nowTotal = pageBlocked + pageIntercepted + pageOverlay
        if (nowTotal > lastPageMutedTotal) {
            container.settings.addMutedCount((nowTotal - lastPageMutedTotal).toLong())
        }
        lastPageMutedTotal = nowTotal
    }

    val failedDownloads = remember(allRecords) {
        allRecords.count { it.status == com.bx.xiutanmu.core.download.DownloadStatus.FAILED }
    }
    val taskBadge = activeDownloads + failedDownloads
    val processBadge = sniffed.size + taskBadge

    // 监听下载完成：顶部弹出轻提示「已存入库 · 打开」+ 轻触感 + 触发澄镜小灵任务完成柔弧微闪 + 可选入库自动洗标题/打标签（仅改索引）
    LaunchedEffect(aiEnabled, aiAutoOrganize) {
        container.downloads.completedEvents.collect { rec ->
            SiftkeepHaptics.success(view)
            completedToast = rec
            container.appScope.launch {
                container.spiritHappyPulse.value = true
                delay(2_200L)
                container.spiritHappyPulse.value = false
            }
            if (proactiveTracker.canShow("download_done", rec.id, container.inVaultSession.value)) {
                proactiveTracker.markShown()
                activeProactiveBubble = com.bx.xiutanmu.ui.common.ProactiveBubble(
                    triggerType = "download_done",
                    itemId = rec.id,
                    message = context.getString(R.string.coreui_bubble_download_done_msg, rec.fileName.take(12)),
                    quickPrompt = context.getString(R.string.coreui_bubble_download_done_prompt, rec.fileName, rec.id),
                )
            }
            if (aiEnabled && aiAutoOrganize && rec.id > 0L) {
                val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
                val (cleanTitle, suggestedTag) = com.bx.xiutanmu.core.ai.SubtitleSummaryHelper
                    .cleanIndexTitleAndSuggestTag(rec.fileName, isAudio)
                if (cleanTitle != rec.fileName) {
                    container.downloads.updateDisplayTitle(rec.id, cleanTitle)
                }
                if (rec.tag.isBlank() && suggestedTag.isNotEmpty()) {
                    container.downloads.setTag(listOf(rec.id), suggestedTag)
                }
            }
        }
    }
    LaunchedEffect(completedToast) {
        if (completedToast != null) {
            delay(3_200)
            completedToast = null
        }
    }

    // 处理来自分享 / 外部打开的链接（抖音/B站主页与搜索页自动切桌面 UA，避免被强制重定向至移动端简版页）
    LaunchedEffect(pending) {
        pending?.let { raw ->
            val normalized = AuthorFeedFetcher.normalizeAuthorUrl(raw)
            if (normalized.contains("douyin.com", true)) {
                controller.setDesktopUaForHost("douyin.com", true)
                controller.setDesktopUaForHost("so.douyin.com", true)
            } else if (AuthorFeedFetcher.isBilibiliSpacePage(normalized)) {
                controller.setDesktopUaForHost("bilibili.com", true)
            }
            tab = XiuTab.Browse
            controller.load(normalized)
            container.pendingLink.value = null
        }
    }

    // 处理跨页联动：播放器/库/气泡原地拉起连续对话浮层，不跳走丢失当前页上下文
    LaunchedEffect(pendingAiPrompt) {
        if (!pendingAiPrompt.isNullOrBlank()) {
            container.player.close()
            showProcess = false
            showCompanionChat = true
        }
    }
    LaunchedEffect(pendingOpenSettings, pendingOpenPlugins, pendingOpenEcho) {
        if (pendingOpenSettings || pendingOpenPlugins || pendingOpenEcho) {
            container.player.close()
            showProcess = false
            tab = XiuTab.Mine
        }
    }

    BackHandler(enabled = tab != XiuTab.Browse && !showProcess && !playerFullScreen) {
        tab = XiuTab.Browse
    }

    val reserve = NavBarReserve + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 收起态仅为右侧小巧呼吸光标，列表底部保持常规底栏留白，把空间还给库内容
    val dockReserve = reserve

    Box(Modifier.fillMaxSize().background(p.background)) {
        MistBackdrop()
        when (tab) {
            XiuTab.Browse -> BrowseScreen(
                container = container,
                controller = controller,
                bottomReserve = dockReserve,
                processBadge = processBadge,
                taskBadge = taskBadge,
                onOpenProcess = {
                    processInitialTab = if (taskBadge > 0 && sniffed.isEmpty()) 1 else 0
                    showProcess = true
                },
                onOpenTasks = {
                    processInitialTab = 1
                    showProcess = true
                },
            )
            XiuTab.Library -> LibraryScreen(
                container = container,
                bottomReserve = dockReserve,
                initialFilter = libraryInitialFilter,
                processBadge = taskBadge,
                onOpenProcess = {
                    processInitialTab = 1
                    showProcess = true
                },
                onGoBrowse = { tab = XiuTab.Browse },
                onPlayItem = { container.player.open(it, defaultSpeed) },
            )
            XiuTab.Mine -> MineScreen(
                container = container,
                controller = controller,
                bottomReserve = dockReserve,
                taskBadge = taskBadge,
                onOpenTasks = {
                    processInitialTab = 1
                    showProcess = true
                },
                onJumpLibraryFavorites = {
                    libraryInitialFilter = LibraryFilter.FAVORITE
                    tab = XiuTab.Library
                },
                onPlayItem = { container.player.open(it, defaultSpeed) },
                onOpenInBrowser = { url ->
                    val normalized = AuthorFeedFetcher.normalizeAuthorUrl(url)
                    if (AuthorFeedFetcher.isDouyinUserPage(normalized)) {
                        controller.setDesktopUaForHost("douyin.com", true)
                    } else if (AuthorFeedFetcher.isBilibiliSpacePage(normalized)) {
                        controller.setDesktopUaForHost("bilibili.com", true)
                    }
                    tab = XiuTab.Browse
                    controller.load(normalized)
                },
                onSwitchToBrowse = { tab = XiuTab.Browse },
                onSecondaryPageChanged = { inSecondaryPage = it },
            )
        }

        // 底部导航栏恢复居中舒展全宽（澄镜小灵已拆入全局顶层自由拖动 Overlay）
        if (showBottomDock && !showCompanionChat) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FloatingNavBar(
                        selected = tab,
                        onSelect = { t ->
                            if (t == XiuTab.Browse && tab == XiuTab.Browse && browserState.active) controller.close()
                            if (t == XiuTab.Library && tab != XiuTab.Library) libraryInitialFilter = LibraryFilter.ALL
                            tab = t
                        },
                        compactDock = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 全局顶层自由拖动悬浮球：在「浏览首页」（顶栏已有坐姿组合标）与「澄镜」设置页自动隐藏，彻底避免重复与遮挡列表右侧 > 箭头
        val isLivePlaying = activeMiniItem != null && playerState.isPlaying
        val orbAllowedOnCurrentPage = !(tab == XiuTab.Browse && !browserState.active) && tab != XiuTab.Mine
        val activePageMediaCount = if (tab == XiuTab.Browse && browserState.active) processBadge else 0
        com.bx.xiutanmu.ui.common.FloatingMirrorSpiritHost(
            container = container,
            visible = showBottomDock && !showCompanionChat && orbAllowedOnCurrentPage,
            isPlaying = isLivePlaying,
            detectedMediaCount = activePageMediaCount,
            proactiveBubble = null,
            onDismissBubble = { b ->
                proactiveTracker.markDismissed(b.triggerType, b.itemId)
                activeProactiveBubble = null
            },
            onAcceptBubble = { b ->
                proactiveTracker.markDismissed(b.triggerType, b.itemId)
                activeProactiveBubble = null
                when (b.triggerType) {
                    "resume_relay", "habit_hour" -> {
                        val target = allRecords.firstOrNull { it.id == b.itemId }
                        if (target != null) {
                            container.player.open(target, defaultSpeed)
                        } else {
                            showCompanionChat = true
                        }
                    }
                    "memory_echo" -> {
                        if (b.itemId > 0L && b.quickPrompt.isNotBlank()) {
                            container.downloads.setTag(listOf(b.itemId), b.quickPrompt)
                            android.widget.Toast.makeText(context, context.getString(R.string.coreui_toast_auto_tagged, b.quickPrompt), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                    "orphan_cache" -> {
                        container.appScope.launch {
                            val freed = container.plugins.clearOrphanPluginCache()
                            val mb = ((freed + 524_288L) / (1024L * 1024L)).coerceAtLeast(1L)
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                android.widget.Toast.makeText(context, context.getString(R.string.coreui_toast_orphan_cache_cleared, mb), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    "backup_due" -> {
                        tab = XiuTab.Mine
                    }
                    else -> {
                        container.pendingAiPrompt.value = b.quickPrompt
                        showCompanionChat = true
                    }
                }
            },
            onTapOrb = {
                activeProactiveBubble = null
                val hasAiKey = aiEnabled && container.aiKeyStore.hasApiKey()
                val inWebPage = tab == XiuTab.Browse && browserState.active
                // 网页浏览态下点击悬浮球优先展开「当前页主动中枢面板」（媒体发现 + 纯净护航 + 快捷动作）
                if (inWebPage || !hasAiKey) {
                    showLocalQuickPanel = true
                } else {
                    showCompanionChat = true
                }
            },
        )

        // 主动中枢 / 零 AI 盲点即用快捷面板
        if (showLocalQuickPanel) {
            val hasAiKeyNow = aiEnabled && container.aiKeyStore.hasApiKey()
            com.bx.xiutanmu.ui.common.LocalQuickPanelSheet(
                container = container,
                controller = controller,
                isBrowseTabActive = tab == XiuTab.Browse,
                hasAiKey = hasAiKeyNow,
                detectedMediaCount = activePageMediaCount,
                onOpenEcho = { container.pendingOpenEcho.value = true },
                onJumpLibrarySearch = { tab = XiuTab.Library },
                onOpenPluginClean = { container.pendingOpenPlugins.value = true },
                onOpenAiSettings = { container.pendingOpenSettings.value = true },
                onOpenCompanionChat = { showCompanionChat = true },
                onSummarizeCurrentPage = {
                    container.pendingAiPrompt.value = context.getString(R.string.local_panel_summarize_page_prompt)
                    showCompanionChat = true
                },
                onOpenProcessDetect = {
                    processInitialTab = 0
                    showProcess = true
                },
                onSwitchToBrowse = { tab = XiuTab.Browse },
                onDismiss = { showLocalQuickPanel = false },
            )
        }

        // 原地冷雾毛玻璃 Muse 式连续对话浮层（与「我的 → 澄镜对话」共享唯一 AiChatStore，不跳走丢上下文）
        AnimatedVisibility(
            visible = showCompanionChat,
            enter = fadeIn() + scaleIn(initialScale = 0.96f),
            exit = fadeOut() + scaleOut(targetScale = 0.97f),
        ) {
            com.bx.xiutanmu.ui.mine.AiAssistantOverlay(
                container = container,
                controller = controller,
                onSwitchToBrowse = {
                    // 后台将底层切换至「浏览」Tab 确保 WebView 处于挂载活跃态，同时保持对话浮层可见，
                    // 让多步 ReAct（搜作者 -> 进主页 -> 弹「确认保存到库」卡片）在对话内无缝完成，不把用户踢出对话。
                    tab = XiuTab.Browse
                },
                onOpenSettings = {
                    showCompanionChat = false
                    container.pendingOpenSettings.value = true
                },
                onOpenMemories = {
                    showCompanionChat = false
                    tab = XiuTab.Mine
                },
                onJumpToLibraryItem = { itemId ->
                    showCompanionChat = false
                    val target = allRecords.firstOrNull { it.id == itemId && !it.contentUri.orEmpty().contains("/vault/", true) }
                    tab = XiuTab.Library
                    if (target != null && (target.kind == "VIDEO" || target.kind == "AUDIO" || target.mimeType.startsWith("video/") || target.mimeType.startsWith("audio/"))) {
                        container.player.open(target, defaultSpeed)
                    }
                },
                onClose = { showCompanionChat = false },
            )
        }

        // 顶部下载完成轻提示「已存入库 · 打开」
        AnimatedVisibility(
            visible = completedToast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 64.dp),
        ) {
            completedToast?.let { rec ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 10.dp)
                        .clickable {
                            completedToast = null
                            container.player.open(rec, defaultSpeed)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.coreui_toast_saved_to_library, rec.fileName),
                        color = p.ink,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.coreui_action_open), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // 右上角呼出的「下载/嗅探」过程面板
        if (showProcess) {
            ProcessOverlay(
                container = container,
                controller = controller,
                initialTab = processInitialTab,
                onOpenInLibrary = { rec ->
                    showProcess = false
                    container.player.open(rec, defaultSpeed)
                },
                onClose = { showProcess = false },
            )
        }

        // 轻量内置原生播放器覆盖层（丝滑缩放转场；点左上角收起为迷你续播条，不销毁播放状态）
        AnimatedVisibility(
            visible = playerState.activeItem != null && !playerState.minimized,
            enter = fadeIn() + scaleIn(initialScale = 0.94f),
            exit = fadeOut() + scaleOut(targetScale = 0.96f),
        ) {
            if (playerState.activeItem != null && !playerState.minimized) {
                PlayerOverlay(
                    container = container,
                    player = container.player,
                    inPip = inPip,
                    onClose = { container.player.minimize() },
                    onHardClose = { container.player.close() },
                )
            }
        }

        // 首次全新安装启动展示 1 次精简版《使用须知与合规承诺》，同意后仅存本地永不重复弹出
        if (complianceAccepted == false) {
            androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
                androidx.compose.foundation.layout.Column(
                    Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(22.dp), elevation = 8.dp, opaque = true)
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                ) {
                    Text(stringResource(R.string.coreui_compliance_title), color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
                    Text(
                        com.bx.xiutanmu.ui.mine.ComplianceNotices.localizedShortSummary(),
                        color = p.inkSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 16.dp))
                    com.bx.xiutanmu.ui.common.PillButton(
                        text = stringResource(R.string.coreui_compliance_agree),
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        container.appScope.launch { container.settings.setComplianceAccepted(true) }
                    }
                }
            }
        }

        // 零 Key 新用户冷启动引导卡（仅首次且未填任何 API Key 时展示一次，可一键跳过，绝不强制登录/付费）
        if (complianceAccepted == true && welcomeGuideSeen == false && !container.aiKeyStore.hasApiKey()) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = {
                    container.appScope.launch { container.settings.setWelcomeGuideSeen(true) }
                },
            ) {
                androidx.compose.foundation.layout.Column(
                    Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(24.dp), elevation = 10.dp, opaque = true)
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    com.bx.xiutanmu.ui.components.SiftkeepMascot(
                        state = com.bx.xiutanmu.ui.components.MascotState.SUCCESS,
                        size = 84.dp,
                        enableTouchLook = false,
                        compact = false,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
                    Text(stringResource(R.string.coreui_welcome_title), color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 8.dp))
                    Text(
                        stringResource(R.string.coreui_welcome_desc),
                        color = p.inkSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 14.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        com.bx.xiutanmu.ui.common.PillButton(
                            text = stringResource(R.string.coreui_welcome_config_ai),
                            modifier = Modifier.weight(1f),
                        ) {
                            container.appScope.launch { container.settings.setWelcomeGuideSeen(true) }
                            container.pendingOpenSettings.value = true
                        }
                        com.bx.xiutanmu.ui.common.PillButton(
                            text = stringResource(R.string.coreui_welcome_offline_pack),
                            modifier = Modifier.weight(1f),
                        ) {
                            container.appScope.launch { container.settings.setWelcomeGuideSeen(true) }
                            container.pendingOpenPlugins.value = true
                        }
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 10.dp))
                    com.bx.xiutanmu.ui.common.PillButton(
                        text = stringResource(R.string.coreui_welcome_explore),
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        container.appScope.launch { container.settings.setWelcomeGuideSeen(true) }
                    }
                }
            }
        }

        // 若上次运行发生未捕获崩溃，弹出本地堆栈摘要支持一键复制与清除
        pendingCrashLog?.let { crashText ->
            val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
            androidx.compose.ui.window.Dialog(onDismissRequest = {
                com.bx.xiutanmu.core.diagnostics.CrashReporter.clearPendingCrash(context)
                pendingCrashLog = null
            }) {
                androidx.compose.foundation.layout.Column(
                    Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(22.dp), elevation = 8.dp, opaque = true)
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                ) {
                    Text(stringResource(R.string.coreui_crash_title), color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 6.dp))
                    Text(
                        stringResource(R.string.coreui_crash_desc),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 8.dp))
                    Text(
                        crashText.take(1500),
                        color = p.inkSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 12,
                        overflow = TextOverflow.Ellipsis,
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 14.dp))
                    Row(Modifier.fillMaxWidth()) {
                        com.bx.xiutanmu.ui.common.PillButton(
                            text = stringResource(R.string.coreui_crash_copy),
                            filled = true,
                            modifier = Modifier.weight(1f),
                        ) {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(crashText))
                            android.widget.Toast.makeText(context, context.getString(R.string.coreui_crash_copied), android.widget.Toast.LENGTH_SHORT).show()
                            com.bx.xiutanmu.core.diagnostics.CrashReporter.clearPendingCrash(context)
                            pendingCrashLog = null
                        }
                        Spacer(Modifier.width(10.dp))
                        com.bx.xiutanmu.ui.common.PillButton(
                            text = stringResource(R.string.coreui_action_close),
                            modifier = Modifier.weight(1f),
                        ) {
                            com.bx.xiutanmu.core.diagnostics.CrashReporter.clearPendingCrash(context)
                            pendingCrashLog = null
                        }
                    }
                }
            }
        }
    }
}
