package com.bx.xiutanmu.ui.mine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.AiChatMessage
import com.bx.xiutanmu.core.ai.AiChatSource
import kotlinx.coroutines.flow.first
import com.bx.xiutanmu.core.ai.CompanionGreetingEngine
import com.bx.xiutanmu.core.ai.CompanionMode
import com.bx.xiutanmu.core.ai.CompanionQuickChip
import com.bx.xiutanmu.core.ai.NativeVoiceHelper
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Siftkeep 语音/视觉/文字软件管家对话覆盖层（0.6.4）：
 * - 浅凹槽无边框圆角输入栏 + 系统 Photo Picker 选图发图 + 原生语音输入（失败/取消保留已识别文字）；
 * - 进入与新消息自动滚到底部，上滑出现「↓ 回到底部」；
 * - 右上角垃圾桶图标 + 二次确认弹窗（提示本地全存、每次仅带最近 20 条）；
 * - 顶部横向可滑快捷胶囊 + 6 步上限「继续执行」按钮 + 气泡长按复制/一键复制。
 */
@Composable
fun AiAssistantOverlay(
    container: AppContainer,
    controller: BrowserController,
    onSwitchToBrowse: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMemories: () -> Unit = {},
    onJumpToLibraryItem: (Long) -> Unit = {},
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val aiEnabled by container.settings.aiEnabled.collectAsStateWithLifecycle(initialValue = false)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsStateWithLifecycle(initialValue = "https://api.openai.com/v1")
    val aiModel by container.settings.aiModel.collectAsStateWithLifecycle(initialValue = "gpt-4o-mini")
    val ttsEnabled by container.settings.aiTtsEnabled.collectAsStateWithLifecycle(initialValue = false)
    val voiceGreetingOnOpen by container.settings.voiceGreetingOnOpen.collectAsStateWithLifecycle(initialValue = false)
    val companionMode by container.settings.companionMode.collectAsStateWithLifecycle(initialValue = CompanionMode.CHAT)
    val ttsMode by container.settings.ttsMode.collectAsStateWithLifecycle(initialValue = "system")
    val ttsBaseUrl by container.settings.ttsBaseUrl.collectAsStateWithLifecycle(initialValue = "")
    val ttsModel by container.settings.ttsModel.collectAsStateWithLifecycle(initialValue = "tts-1")
    val ttsVoice by container.settings.ttsVoice.collectAsStateWithLifecycle(initialValue = "alloy")
    val asrBaseUrl by container.settings.asrBaseUrl.collectAsStateWithLifecycle(initialValue = "")

    val messages = remember { mutableStateListOf<AiChatMessage>() }
    val listState = rememberLazyListState()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var stepLabel by remember { mutableStateOf("") }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var showContinueBtn by remember { mutableStateOf(false) }
    var autoMemorySaved by remember { mutableStateOf<com.bx.xiutanmu.core.ai.AutoMemorySaved?>(null) }
    var showClearDialog by remember { mutableStateOf(false) }
    var showSkillsSheet by remember { mutableStateOf(false) }
    var editingSkill by remember { mutableStateOf<com.bx.xiutanmu.core.database.AiSkillEntity?>(null) }
    var showSkillEditor by remember { mutableStateOf(false) }
    val skills by container.aiSkills.skills.collectAsStateWithLifecycle(initialValue = emptyList())
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { container.aiSkills.ensureDefaultsSeeded() }
    }

    // 选图预览（零存储权限 Photo Picker + 本地压缩 base64）
    var pendingImageBmp by remember { mutableStateOf<Bitmap?>(null) }
    var pendingImageDataUrl by remember { mutableStateOf<String?>(null) }

    var listening by remember { mutableStateOf(false) }
    var voiceLevel by remember { mutableFloatStateOf(0.2f) }
    var mascotPulse by remember { mutableStateOf<com.bx.xiutanmu.ui.components.MascotState?>(null) }
    val voiceHelper = remember(context) { NativeVoiceHelper(context) }
    val ttsState by voiceHelper.ttsState.collectAsStateWithLifecycle()
    val mascotState = when {
        listening -> com.bx.xiutanmu.ui.components.MascotState.LISTENING
        busy -> com.bx.xiutanmu.ui.components.MascotState.THINKING
        ttsState == NativeVoiceHelper.TtsState.SPEAKING && ttsEnabled -> com.bx.xiutanmu.ui.components.MascotState.SPEAKING
        mascotPulse != null -> mascotPulse!!
        else -> com.bx.xiutanmu.ui.components.MascotState.IDLE
    }
    LaunchedEffect(mascotPulse) {
        when (mascotPulse) {
            com.bx.xiutanmu.ui.components.MascotState.SUCCESS -> {
                kotlinx.coroutines.delay(1_600L)
                mascotPulse = null
            }
            com.bx.xiutanmu.ui.components.MascotState.ERROR -> {
                kotlinx.coroutines.delay(2_100L)
                mascotPulse = null
            }
            else -> Unit
        }
    }
    val pageVisibleRef = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    val ttsEnabledRef = remember { java.util.concurrent.atomic.AtomicBoolean(ttsEnabled) }
    LaunchedEffect(ttsEnabled) {
        ttsEnabledRef.set(ttsEnabled)
        if (!ttsEnabled) voiceHelper.stopAndCancelAll()
    }
    LaunchedEffect(voiceHelper) {
        voiceHelper.attachPlaybackGuard(
            isVoiceEnabled = { ttsEnabledRef.get() },
            isPageVisible = { pageVisibleRef.get() },
        )
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, voiceHelper) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP ||
                event == androidx.lifecycle.Lifecycle.Event.ON_DESTROY
            ) {
                pageVisibleRef.set(false)
                voiceHelper.stopAndCancelAll()
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_START) {
                pageVisibleRef.set(true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pageVisibleRef.set(false)
            // 不在此取消 activeJob：open_site_search / open_url 切去浏览页会触发 onDispose，
            // 让 appScope 内的协程继续跑完第二轮 AI 回复并持久化到 aiChatStore；
            // 但朗读与在途 TTS 预取必须立刻彻底打断，严禁离页后继续出声。
            voiceHelper.stopAndCancelAll()
            voiceHelper.release()
        }
    }

    val storeVersion by container.aiChatStore.version.collectAsStateWithLifecycle()
    val showScrollToBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 3 && lastVisible < total - 2
        }
    }
    LaunchedEffect(storeVersion) {
        val saved = withContext(Dispatchers.IO) { container.aiChatStore.load() }
        if (!busy && saved != messages.toList()) {
            messages.clear()
            messages.addAll(saved)
        }
    }
    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) { container.aiChatStore.load() }
        if (messages.isEmpty() && saved.isNotEmpty()) {
            messages.addAll(saved)
        }
        val incoming = container.pendingAiPrompt.value
        if (!incoming.isNullOrBlank()) {
            container.pendingAiPrompt.value = null
            input = incoming
        }
    }

    // 进入页面或有新消息时自动滚到最底部（+1 为顶部主形象与问候气泡 header）
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size)
        }
    }

    fun persistMessages() {
        val snapshot = messages.toList()
        container.appScope.launch(Dispatchers.IO) {
            container.aiChatStore.save(snapshot)
        }
    }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { compressImageToDataUrl(context, uri) }
            if (loaded != null) {
                pendingImageBmp = loaded.first
                pendingImageDataUrl = loaded.second
                SiftkeepHaptics.tick(view)
            } else {
                context.toast(context.getString(R.string.aim_image_read_failed))
            }
        }
    }

    val executor = remember(container, controller) {
        SiftkeepToolExecutor(
            context = context,
            container = container,
            controller = controller,
            onSwitchToBrowse = {
                onClose()
                onSwitchToBrowse()
            },
        )
    }

    val disabledErr = stringResource(R.string.ai_disabled_error)
    val noKeyErr = stringResource(R.string.ai_no_key_error)
    val clearedToast = stringResource(R.string.ai_cleared_toast)

    val currentGreetingRef = remember { java.util.concurrent.atomic.AtomicReference("") }

    fun send(prompt: String, attachedImageDataUrl: String? = pendingImageDataUrl) {
        val trimmed = prompt.trim()
        if ((trimmed.isEmpty() && attachedImageDataUrl == null) || busy) return
        // 发送前立即终止语音识别并屏蔽滞后流式回调，避免完整句子反写回输入框
        if (listening) {
            voiceHelper.stopListening()
            listening = false
        }
        // 最高优先：心理安全护栏（纯本地零延迟检测，零 Key 也可触发，不宣称诊疗资质）
        if (attachedImageDataUrl == null && CompanionGreetingEngine.detectCrisisSignal(trimmed)) {
            input = ""
            showContinueBtn = false
            voiceHelper.stopAndCancelAll()
            val isEnNow = java.util.Locale.getDefault().language.equals("en", true)
            messages += AiChatMessage(role = "user", content = trimmed)
            messages += AiChatMessage(
                role = "assistant",
                content = CompanionGreetingEngine.buildCrisisSupportReply(isEnNow),
            )
            persistMessages()
            return
        }
        // 第一优先：助手模式或明确动作指令下走纯本地「零 AI」快捷意图路由（0 网络、0 Token）
        if (attachedImageDataUrl == null && (companionMode == CompanionMode.ASSISTANT || CompanionGreetingEngine.shouldEnableToolsInChatMode(trimmed))) {
            val localIntent = com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent(trimmed)
            if (localIntent != null) {
                input = ""
                showContinueBtn = false
                messages += AiChatMessage(role = "user", content = trimmed)
                persistMessages()
                container.appScope.launch {
                    val res = com.bx.xiutanmu.core.spirit.LocalSpiritEngine.tryHandleQuickAction(container, controller, trimmed)
                    if (res.handled) {
                        withContext(Dispatchers.Main) {
                            messages += AiChatMessage(role = "assistant", content = res.replyText)
                            persistMessages()
                            if (res.openUrlInBrowser != null) onSwitchToBrowse()
                        }
                    }
                }
                return
            }
        }
        // 未命中本地确定性指令时，若无 Key 或未启用 AI：先走严格基于本地库的「摘录回响卡片」（绝不编造）
        if (!aiEnabled || !container.aiKeyStore.hasApiKey()) {
            input = ""
            messages += AiChatMessage(role = "user", content = trimmed)
            persistMessages()
            container.appScope.launch(Dispatchers.IO) {
                val allRecs = container.database.downloadDao().observeAll().first()
                val kMap = container.database.mediaKnowledgeDao().observeAll().first().associateBy { it.downloadId }
                val evidences = com.bx.xiutanmu.core.ai.LocalCitedQaEngine.searchEvidence(trimmed, allRecs, kMap, topK = 4)
                val isEn = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
                val replyText = if (evidences.isNotEmpty()) {
                    com.bx.xiutanmu.core.ai.LocalCitedQaEngine.buildOfflineEchoReply(trimmed, evidences, isEnglish = isEn)
                } else {
                    "${if (isEn) com.bx.xiutanmu.core.ai.LocalCitedQaEngine.NO_EVIDENCE_EN else com.bx.xiutanmu.core.ai.LocalCitedQaEngine.NO_EVIDENCE_ZH}\n${context.getString(R.string.aim_need_ai_key_reply)}"
                }
                val sources = evidences.map { ev ->
                    val paraLabel = if (isEn) "Para ${ev.paragraphNo}" else "第 ${ev.paragraphNo} 段"
                    val loc = if (ev.chapterTitle.isNotBlank()) "${ev.chapterTitle} · $paraLabel" else paraLabel
                    AiChatSource(
                        itemId = ev.downloadId,
                        title = "[${ev.index}] ${ev.fileName.substringBeforeLast('.', ev.fileName)}",
                        locator = loc,
                    )
                }
                withContext(Dispatchers.Main) {
                    messages += AiChatMessage(role = "assistant", content = replyText, sources = sources)
                    persistMessages()
                }
            }
            return
        }
        val priorHistory = messages.toList()
        val activeGreeting = currentGreetingRef.get().orEmpty().trim()
        // 当用户紧接着主动开场气泡回复时，将开场白作为 assistant 前置上下文，避免模型断链误答
        val effectiveHistory = if (priorHistory.isEmpty() && activeGreeting.isNotBlank()) {
            listOf(AiChatMessage(role = "assistant", content = activeGreeting))
        } else {
            priorHistory
        }
        val displayPrompt = when {
            attachedImageDataUrl != null && trimmed.isNotEmpty() -> context.getString(R.string.aim_image_tag_with_text, trimmed)
            attachedImageDataUrl != null -> context.getString(R.string.aim_image_tag)
            else -> trimmed
        }
        input = ""
        pendingImageBmp = null
        pendingImageDataUrl = null
        showContinueBtn = false
        messages += AiChatMessage(role = "user", content = displayPrompt)
        persistMessages()
        busy = true
        stepLabel = ""
        voiceHelper.stopAndCancelAll()

        val workingHistory = messages.toMutableList()
        // 使用 appScope 执行，避免 open_url / open_site_search 切到浏览页导致 UI scope 取消而丢失第二轮最终回复
        activeJob = container.appScope.launch {
            try {
                // 非保险箱态自动识别长期偏好并写入本地记忆（带严格脱敏与一键撤销）
                if (!container.inVaultSession.value && attachedImageDataUrl == null) {
                    val savedMem = com.bx.xiutanmu.core.ai.AutoMemoryExtractor.maybeExtractAndSave(trimmed, container.aiMemories)
                    if (savedMem != null) {
                        withContext(Dispatchers.Main) { autoMemorySaved = savedMem }
                    }
                }
                // 按需注入精简启用记忆 + 近 24 小时新收清单（若回应主动开场气泡）+ 本地库 Top-K 引用证据
                val (memBlock, citedEvidences) = withContext(Dispatchers.IO) {
                    val baseMem = container.aiMemories.getEnabledPromptBlock()
                    val allRecs = container.database.downloadDao().observeAll().first()
                    val kMap = container.database.mediaKnowledgeDao().observeAll().first().associateBy { it.downloadId }
                    val evs = com.bx.xiutanmu.core.ai.LocalCitedQaEngine.searchEvidence(trimmed, allRecs, kMap, topK = 4)
                    val isEn = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
                    val recent24hBlock = if (!container.inVaultSession.value &&
                        (CompanionGreetingEngine.isGreetingAboutRecent24h(activeGreeting) || priorHistory.isEmpty())
                    ) {
                        CompanionGreetingEngine.buildRecent24hContextBlock(allRecs, isEn = isEn, maxItems = 8)
                    } else {
                        ""
                    }
                    val citeBlock = com.bx.xiutanmu.core.ai.LocalCitedQaEngine.buildLlmCitationPromptBlock(evs, isEnglish = isEn)
                    val merged = listOfNotNull(
                        baseMem?.takeIf { it.isNotBlank() },
                        recent24hBlock.takeIf { it.isNotBlank() },
                        citeBlock.takeIf { it.isNotBlank() },
                    ).joinToString("\n\n")
                    merged to evs
                }
                val res = container.aiClient.runInstruction(
                    baseUrl = aiBaseUrl,
                    model = aiModel,
                    userPrompt = trimmed,
                    executor = executor,
                    history = effectiveHistory,
                    imageDataUrl = attachedImageDataUrl,
                    memoryBlock = memBlock,
                    companionMode = companionMode,
                    onStepProgress = { step, max, label ->
                        container.appScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                            stepLabel = "$step/$max · $label"
                        }
                    },
                    onToolEvent = { toolName, rawJson ->
                        val snap: List<AiChatMessage> = synchronized(workingHistory) {
                            val existingIdx = workingHistory.indexOfLast {
                                it.role == "tool" && it.toolName == toolName && it.content == AiAssistantClient.TOOL_RUNNING_MARKER
                            }
                            if (existingIdx >= 0 && rawJson != AiAssistantClient.TOOL_RUNNING_MARKER) {
                                workingHistory[existingIdx] = workingHistory[existingIdx].copy(content = rawJson)
                            } else {
                                workingHistory += AiChatMessage(role = "tool", content = rawJson, toolName = toolName)
                            }
                            workingHistory.toList()
                        }
                        container.appScope.launch(Dispatchers.IO) { container.aiChatStore.save(snap) }
                        container.appScope.launch(Dispatchers.Main) {
                            val existingIdx = messages.indexOfLast {
                                it.role == "tool" && it.toolName == toolName && it.content == AiAssistantClient.TOOL_RUNNING_MARKER
                            }
                            if (existingIdx >= 0 && rawJson != AiAssistantClient.TOOL_RUNNING_MARKER) {
                                messages[existingIdx] = messages[existingIdx].copy(content = rawJson)
                            } else {
                                messages += AiChatMessage(role = "tool", content = rawJson, toolName = toolName)
                            }
                        }
                    },
                )
                res.fold(
                    onSuccess = { runRes ->
                        val citedIndices = com.bx.xiutanmu.core.ai.LocalCitedQaEngine.parseCitationIndices(
                            runRes.reply,
                            citedEvidences.size,
                        )
                        val isEnNow = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
                        val citedSources = citedIndices.mapNotNull { idx ->
                            val ev = citedEvidences.getOrNull(idx - 1) ?: return@mapNotNull null
                            val paraLabel = if (isEnNow) "Para ${ev.paragraphNo}" else "第 ${ev.paragraphNo} 段"
                            val loc = if (ev.chapterTitle.isNotBlank()) "${ev.chapterTitle} · $paraLabel" else paraLabel
                            AiChatSource(
                                itemId = ev.downloadId,
                                title = "[${ev.index}] ${ev.fileName.substringBeforeLast('.', ev.fileName)}",
                                locator = loc,
                            )
                        }
                        val mergedSources = (runRes.sources + citedSources).distinctBy { "${it.itemId}|${it.locator}" }
                        val replyMsg = AiChatMessage(
                            role = "assistant",
                            content = runRes.reply,
                            sources = mergedSources,
                        )
                        val snap: List<AiChatMessage> = synchronized(workingHistory) {
                            workingHistory += replyMsg
                            workingHistory.toList()
                        }
                        withContext(Dispatchers.IO) { container.aiChatStore.save(snap) }
                        withContext(Dispatchers.Main) {
                            messages += replyMsg
                            showContinueBtn = runRes.reachedStepLimit
                            mascotPulse = com.bx.xiutanmu.ui.components.MascotState.SUCCESS
                        }
                        if (ttsEnabledRef.get() && pageVisibleRef.get()) {
                            val job = scope.launch {
                                val isMiMoTts = NativeVoiceHelper.isMiMoTts(ttsModel, ttsBaseUrl)
                                val effectiveTtsUrl = ttsBaseUrl.trim().ifEmpty {
                                    if (isMiMoTts) asrBaseUrl.trim().ifEmpty { "https://api.xiaomimimo.com/v1" } else ""
                                }
                                val effectiveTtsKey = container.aiKeyStore.resolveTtsApiKey(isMiMoTts)
                                voiceHelper.speakReply(
                                    raw = runRes.reply,
                                    http = container.http,
                                    useCustomApi = ttsMode == "custom_api",
                                    baseUrl = effectiveTtsUrl,
                                    model = ttsModel,
                                    voice = ttsVoice,
                                    apiKey = effectiveTtsKey,
                                    fallbackApiKey = if (isMiMoTts) container.aiKeyStore.loadAsrApiKey() else null,
                                    usageTracker = container.aiUsage,
                                    onFallbackToLocal = { reason ->
                                        if (ttsEnabledRef.get() && pageVisibleRef.get()) {
                                            context.toast(context.getString(R.string.aim_cloud_tts_fallback, reason))
                                        }
                                    },
                                )
                            }
                            voiceHelper.trackPlaybackJob(job)
                        }
                    },
                    onFailure = { err ->
                        if (err !is CancellationException) {
                            val msg = err.message?.takeIf { it.contains("不支持看图") || it.contains("does not support images") }
                                ?: ErrorFormatter.toUserMessage(err)
                            val errMsg = AiChatMessage(role = "error", content = msg)
                            val snap: List<AiChatMessage> = synchronized(workingHistory) {
                                workingHistory += errMsg
                                workingHistory.toList()
                            }
                            withContext(Dispatchers.IO) { container.aiChatStore.save(snap) }
                            withContext(Dispatchers.Main) {
                                messages += errMsg
                                mascotPulse = com.bx.xiutanmu.ui.components.MascotState.ERROR
                            }
                        }
                    },
                )
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    busy = false
                    stepLabel = ""
                    activeJob = null
                }
            }
        }
    }

    fun startVoice() {
        SiftkeepHaptics.confirm(view)
        listening = true
        voiceHelper.startListening(
            onPartial = { partial ->
                if (listening && partial.isNotBlank()) input = partial
            },
            onRmsChanged = { lvl -> voiceLevel = lvl },
            onResult = { text ->
                // 等待最终识别回调后将完整文本写入输入框，由用户确认或补充后再点发送，杜绝半截提前发送
                listening = false
                SiftkeepHaptics.tick(view)
                if (text.isNotBlank()) input = text
            },
            onError = { msg ->
                // 识别失败或取消时保留已识别文字，绝不清空 input
                if (msg.isNotBlank()) context.toast(msg)
            },
            onEnded = { listening = false },
        )
    }

    val micPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice() else context.toast(context.getString(R.string.aim_mic_permission_denied))
    }

    fun toggleVoice() {
        if (listening) {
            voiceHelper.stopListening()
            listening = false
            SiftkeepHaptics.tick(view)
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) startVoice() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    LaunchedEffect(listening, busy) {
        container.spiritListening.value = listening
        container.spiritThinking.value = busy
    }
    DisposableEffect(Unit) {
        onDispose {
            container.spiritListening.value = false
            container.spiritThinking.value = false
        }
    }

    val aiSuggestionsEnabled by container.settings.aiSuggestionsEnabled.collectAsStateWithLifecycle(initialValue = true)
    val browserStateNow by controller.state.collectAsStateWithLifecycle()
    val libraryRecordsNow by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val playerStateNow by container.player.state.collectAsStateWithLifecycle()
    val inVaultNow by container.inVaultSession.collectAsStateWithLifecycle()
    val usageVersion by container.suggestionUsage.version.collectAsStateWithLifecycle()
    val knowledgeRows by container.database.mediaKnowledgeDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val transcribedItemIds = remember(knowledgeRows) {
        knowledgeRows.asSequence()
            .filter { it.transcript.trim().length >= 5 }
            .map { it.downloadId }
            .toSet()
    }
    val recentLibraryItem = remember(libraryRecordsNow, playerStateNow.activeItem) {
        playerStateNow.activeItem ?: libraryRecordsNow
            .filter { it.status == com.bx.xiutanmu.core.download.DownloadStatus.DONE }
            .maxByOrNull { it.createdAt }
    }
    val hasAiKeyNow = remember(aiEnabled) { aiEnabled && container.aiKeyStore.hasApiKey() }
    val usageStatsSnapshot = remember(usageVersion, inVaultNow) {
        if (inVaultNow) emptyMap() else container.suggestionUsage.loadAll()
    }
    val isEnLocale = java.util.Locale.getDefault().language.equals("en", true)
    val failedTaskCount = remember(libraryRecordsNow, inVaultNow) {
        if (inVaultNow) 0 else libraryRecordsNow.count { it.status == com.bx.xiutanmu.core.download.DownloadStatus.FAILED }
    }
    val recent24hCount = remember(libraryRecordsNow, inVaultNow) {
        if (inVaultNow) 0 else {
            val since = System.currentTimeMillis() - 24L * 3600L * 1000L
            libraryRecordsNow.count {
                it.status == com.bx.xiutanmu.core.download.DownloadStatus.DONE && it.createdAt >= since
            }
        }
    }
    val greetingText = remember(companionMode, isEnLocale, hasAiKeyNow, inVaultNow, failedTaskCount, recent24hCount) {
        CompanionGreetingEngine.buildGreeting(
            mode = companionMode,
            isEn = isEnLocale,
            hasAiKey = hasAiKeyNow,
            inVault = inVaultNow,
            failedTaskCount = failedTaskCount,
            recent24hCount = recent24hCount,
        )
    }
    LaunchedEffect(greetingText) { currentGreetingRef.set(greetingText) }

    // 打开对话时语音问候（默认关闭；仅开启开关且未静音、非保险箱时朗读一次本地开场白，静音或离页立即停播）
    var greetingSpokenOnce by remember { mutableStateOf(false) }
    LaunchedEffect(voiceGreetingOnOpen, ttsEnabled, inVaultNow, greetingText) {
        if (voiceGreetingOnOpen && ttsEnabled && !inVaultNow && !busy && !greetingSpokenOnce && greetingText.isNotBlank()) {
            greetingSpokenOnce = true
            val speakText = greetingText.replace('\n', ' ')
            val job = scope.launch {
                val isMiMoTts = NativeVoiceHelper.isMiMoTts(ttsModel, ttsBaseUrl)
                val effectiveTtsUrl = ttsBaseUrl.trim().ifEmpty {
                    if (isMiMoTts) asrBaseUrl.trim().ifEmpty { "https://api.xiaomimimo.com/v1" } else ""
                }
                val effectiveTtsKey = container.aiKeyStore.resolveTtsApiKey(isMiMoTts)
                voiceHelper.speakReply(
                    raw = speakText,
                    http = container.http,
                    useCustomApi = ttsMode == "custom_api",
                    baseUrl = effectiveTtsUrl,
                    model = ttsModel,
                    voice = ttsVoice,
                    apiKey = effectiveTtsKey,
                    fallbackApiKey = if (isMiMoTts) container.aiKeyStore.loadAsrApiKey() else null,
                    usageTracker = container.aiUsage,
                )
            }
            voiceHelper.trackPlaybackJob(job)
        }
    }

    val (_, contextSuggestions) = remember(
        aiSuggestionsEnabled,
        browserStateNow.active,
        browserStateNow.url,
        browserStateNow.title,
        recentLibraryItem?.id,
        libraryRecordsNow.size,
        transcribedItemIds.size,
        inVaultNow,
        usageVersion,
        hasAiKeyNow,
        isEnLocale,
    ) {
        if (!aiSuggestionsEnabled) {
            com.bx.xiutanmu.core.ai.ContextSuggestionResolver.SceneKind.DEFAULT to emptyList()
        } else {
            com.bx.xiutanmu.core.ai.ContextSuggestionResolver.resolve(
                browserActive = browserStateNow.active,
                browserUrl = browserStateNow.url,
                browserTitle = browserStateNow.title,
                recentItem = recentLibraryItem,
                inVault = inVaultNow,
                libraryRecords = libraryRecordsNow,
                transcribedItemIds = transcribedItemIds,
                usageStats = usageStatsSnapshot,
                hasAiKey = hasAiKeyNow,
                isEn = isEnLocale,
            )
        }
    }
    val impressionKey = remember(contextSuggestions, companionMode) {
        if (companionMode == CompanionMode.ASSISTANT) contextSuggestions.joinToString("|") { it.actionId } else ""
    }
    LaunchedEffect(aiSuggestionsEnabled, impressionKey, inVaultNow, companionMode) {
        if (companionMode == CompanionMode.ASSISTANT && aiSuggestionsEnabled && !inVaultNow && contextSuggestions.isNotEmpty()) {
            container.suggestionUsage.recordImpressions(contextSuggestions.map { it.actionId })
        }
    }

    val companionBgBrush = remember(p.isDark) {
        if (p.isDark) {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color(0xFF0D121C),
                    0.45f to Color(0xFF0E141F),
                    1.0f to Color(0xFF101722),
                ),
            )
        } else {
            Brush.verticalGradient(
                colorStops = arrayOf(
                    0.0f to Color(0xFFF7FBFE),
                    0.45f to Color(0xFFF1F7FD),
                    1.0f to Color(0xFFE9F3FB),
                ),
            )
        }
    }
    val dotPulse = rememberInfiniteTransition(label = "statusDotPulse")
    val dotGlowAlpha by dotPulse.animateFloat(
        initialValue = if (busy || listening || ttsState != NativeVoiceHelper.TtsState.IDLE) 0.25f else 0.16f,
        targetValue = if (busy || listening || ttsState != NativeVoiceHelper.TtsState.IDLE) 0.65f else 0.36f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (busy || listening) 900 else 2400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "dotGlowAlpha",
    )

    BackHandler {
        mascotPulse = null
        listening = false
        voiceHelper.stopAndCancelAll()
        onClose()
    }

    Box(Modifier.fillMaxSize()) {
        MistBackdrop()
        Box(Modifier.fillMaxSize().background(companionBgBrush))
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            CompanionTopBar(
                dotGlowAlpha = dotGlowAlpha,
                inVaultNow = inVaultNow,
                ttsEnabled = ttsEnabled,
                onBack = {
                    mascotPulse = null
                    listening = false
                    voiceHelper.stopAndCancelAll()
                    onClose()
                },
                onToggleMute = {
                    SiftkeepHaptics.tick(view)
                    if (ttsState != NativeVoiceHelper.TtsState.IDLE) {
                        mascotPulse = null
                        voiceHelper.stopAndCancelAll()
                        if (ttsEnabled) {
                            ttsEnabledRef.set(false)
                            container.appScope.launch { container.settings.setAiTtsEnabled(false) }
                        }
                    } else {
                        val next = !ttsEnabled
                        ttsEnabledRef.set(next)
                        if (!next) {
                            mascotPulse = null
                            voiceHelper.stopAndCancelAll()
                        }
                        container.appScope.launch { container.settings.setAiTtsEnabled(next) }
                    }
                },
                onToggleTheme = {
                    SiftkeepHaptics.tick(view)
                    val nextTheme = if (p.isDark) {
                        com.bx.xiutanmu.core.settings.ThemeMode.PAPER
                    } else {
                        com.bx.xiutanmu.core.settings.ThemeMode.DARKROOM
                    }
                    container.appScope.launch { container.settings.setThemeMode(nextTheme) }
                },
                onOpenSettings = {
                    SiftkeepHaptics.tick(view)
                    voiceHelper.stopAndCancelAll()
                    onClose()
                    onOpenSettings()
                },
                onClearChat = {
                    SiftkeepHaptics.tick(view)
                    showClearDialog = true
                },
            )

            // 顶栏下方极简胶囊分段切换「助手 | 陪聊」（Assistant | Chat）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                CompanionSegmentedModeToggle(
                    mode = companionMode,
                    onSelect = { nextMode ->
                        if (nextMode != companionMode) {
                            SiftkeepHaptics.tick(view)
                            container.appScope.launch { container.settings.setCompanionMode(nextMode) }
                        }
                    },
                )
            }

        // 自动记忆提取成功轻提示条（支持一键撤销，严禁记录敏感词与保险箱内容）
        autoMemorySaved?.let { savedMem ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(XiuRadius.Control))
                    .background(p.surfaceMuted)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.fin_ai_memory_saved, savedMem.summary),
                    color = p.ink,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.fin_lib_undo),
                    color = p.ink,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            val idToRemove = savedMem.id
                            autoMemorySaved = null
                            container.appScope.launch { container.aiMemories.delete(idToRemove) }
                            context.toast(context.getString(R.string.fin_ai_memory_undone))
                        }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        // 多步执行状态栏 + 「停止」按钮
        if (busy && stepLabel.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(XiuRadius.Control))
                    .background(p.surfaceMuted)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stepLabel,
                    color = p.inkSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    stringResource(R.string.ai_stop),
                    color = p.ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            activeJob?.cancel()
                            busy = false
                            stepLabel = ""
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        // 消息列表 + 顶部主形象与带尖角主动问候气泡 + 悬浮「↓ 回到底部」胶囊
        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 52.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 居中大形象（168dp）+ 淡冰蓝呼吸椭圆投影 + 点击 Q 弹微笑与涟漪 + 紧贴脚下的带尖角磨砂白主动问候气泡
                item(key = "companion_hero") {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CompanionHeroMascotWithBubble(
                            state = mascotState,
                            voiceLevel = if (listening || ttsState == NativeVoiceHelper.TtsState.SPEAKING) voiceLevel else 0f,
                            greetingText = greetingText,
                            onTapMascot = {
                                SiftkeepHaptics.tick(view)
                                mascotPulse = com.bx.xiutanmu.ui.components.MascotState.SUCCESS
                            },
                            onTapGreeting = {
                                if (!busy) {
                                    SiftkeepHaptics.tick(view)
                                    val triggerPrompt = if (CompanionGreetingEngine.isGreetingAboutRecent24h(greetingText)) {
                                        context.getString(R.string.v13_greeting_tap_organize)
                                    } else {
                                        greetingText.replace('\n', ' ')
                                    }
                                    send(triggerPrompt)
                                }
                            },
                        )
                        if (messages.isNotEmpty() && !busy) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.companion_clear_short),
                                color = p.inkMuted.copy(alpha = 0.72f),
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        SiftkeepHaptics.tick(view)
                                        showClearDialog = true
                                    }
                                    .padding(horizontal = 10.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
                items(messages, key = { it.id }) { m ->
                    when (m.role) {
                        // 用户气泡：右对齐、雾灰蓝底圆角气泡 + 右侧 38dp 动效虹彩框用户头像（距右边缘保持 16dp）
                        "user" -> Row(
                            Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.Top,
                        ) {
                            val userBubbleBg = if (p.isDark) Color(0xFF2B3544) else Color(0xFFCFD8E2)
                            Box(
                                Modifier
                                    .widthIn(max = 252.dp)
                                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp))
                                    .background(userBubbleBg)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = m.content,
                                    color = p.ink,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            com.bx.xiutanmu.ui.components.UserAvatarView(
                                size = 38.dp,
                                modifier = Modifier.padding(top = 1.dp),
                            )
                        }

                        "tool" -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            CollapsibleToolCard(
                                toolName = m.toolName.orEmpty(),
                                rawResult = m.content,
                                enabled = !busy,
                                onRetryStep = {
                                    SiftkeepHaptics.tick(view)
                                    val label = friendlyToolLabel(m.toolName.orEmpty(), isEn = isEnLocale)
                                    send(context.getString(R.string.aim_retry_step_prompt, label))
                                },
                                onSwitchFallback = {
                                    SiftkeepHaptics.tick(view)
                                    val fallbackPrompt = when (m.toolName) {
                                        "open_author_profile", "preview_latest_video", "preview_video" ->
                                            context.getString(R.string.aim_fallback_prompt_video)
                                        "download_url", "enqueue_media_url" ->
                                            context.getString(R.string.aim_fallback_prompt_download)
                                        "search_library", "compare_library_items" ->
                                            context.getString(R.string.aim_fallback_prompt_library)
                                        else -> context.getString(R.string.aim_fallback_prompt_generic)
                                    }
                                    send(fallbackPrompt)
                                },
                            )
                            if (m.toolName == "preview_latest_video" || m.toolName == "preview_video") {
                                val previewObj = remember(m.content) { runCatching { JSONObject(m.content) }.getOrNull() }
                                if (previewObj != null && previewObj.optBoolean("ok", false)) {
                                    val pTitle = previewObj.optString("title")
                                    val pDur = previewObj.optString("duration")
                                    val pUrl = previewObj.optString("url")
                                    val pFallback = previewObj.optString("fallback_source")
                                    val pSubText = when {
                                        pFallback == "extracted_page_links" && (pDur.isBlank() || pDur == "时长未知") ->
                                            stringResource(R.string.aim_preview_detected_confirm)
                                        pFallback == "extracted_page_links" ->
                                            stringResource(R.string.aim_preview_dur_detected, pDur)
                                        else -> pDur
                                    }
                                    // 检查该链接是否已在当前会话中成功加入保存队列，防止重复点击入队
                                    val alreadyQueued = remember(messages.size, pUrl) {
                                        messages.any { msg ->
                                            msg.role == "tool" &&
                                                (msg.toolName == "enqueue_media_url" || msg.toolName == "download_url") &&
                                                msg.content.contains("\"ok\":true") &&
                                                (msg.content.contains(pUrl) || (pTitle.isNotBlank() && msg.content.contains(pTitle)))
                                        }
                                    }
                                    if (pUrl.isNotBlank()) {
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 1.dp)
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(stringResource(R.string.aim_title_quoted, pTitle), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(pSubText, color = p.inkMuted, fontSize = 11.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                                            }
                                            Spacer(Modifier.width(8.dp))
                                            PillButton(
                                                text = stringResource(if (alreadyQueued) R.string.aim_queued else R.string.aim_confirm_save_library),
                                                filled = !alreadyQueued,
                                                enabled = !busy && !alreadyQueued,
                                            ) {
                                                SiftkeepHaptics.confirm(view)
                                                messages += AiChatMessage(role = "user", content = context.getString(R.string.aim_confirm_save_user_msg, pTitle))
                                                persistMessages()
                                                busy = true
                                                stepLabel = context.getString(R.string.aim_enqueueing_progress)
                                                container.appScope.launch {
                                                    try {
                                                        val args = JSONObject()
                                                            .put("url", pUrl)
                                                            .put("title", pTitle)
                                                            .toString()
                                                        val rawRes = executor.execute("enqueue_media_url", args)
                                                        val resObj = runCatching { JSONObject(rawRes) }.getOrNull()
                                                        val ok = resObj?.optBoolean("ok", false) == true
                                                        val reply = if (ok) {
                                                            context.getString(R.string.aim_enqueue_success_reply, pTitle)
                                                        } else {
                                                            val err = resObj?.optString("error").orEmpty().ifBlank { context.getString(R.string.aim_enqueue_failed_default) }
                                                            context.getString(R.string.aim_enqueue_failed_reply, err)
                                                        }
                                                        withContext(Dispatchers.Main) {
                                                            messages += AiChatMessage(role = "tool", content = rawRes, toolName = "enqueue_media_url")
                                                            messages += AiChatMessage(role = "assistant", content = reply)
                                                            persistMessages()
                                                        }
                                                    } finally {
                                                        withContext(Dispatchers.Main) {
                                                            busy = false
                                                            stepLabel = ""
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (m.toolName == "export_table_file") {
                                val tblObj = remember(m.content) { runCatching { JSONObject(m.content) }.getOrNull() }
                                if (tblObj != null && tblObj.optBoolean("ok", false)) {
                                    val tFileName = tblObj.optString("file_name")
                                    val tFormat = tblObj.optString("format", "xlsx")
                                    val tMime = tblObj.optString("mime_type")
                                    val tUriStr = tblObj.optString("content_uri")
                                    val tRowCount = tblObj.optInt("row_count", 0)
                                    val headersList = remember(m.content) {
                                        val arr = tblObj.optJSONArray("headers")
                                        if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it) }
                                    }
                                    val previewRows = remember(m.content) {
                                        val arr = tblObj.optJSONArray("preview_rows")
                                        if (arr == null) emptyList() else (0 until arr.length()).map { r ->
                                            val rowArr = arr.optJSONArray(r)
                                            if (rowArr == null) emptyList() else (0 until rowArr.length()).map { c -> rowArr.optString(c) }
                                        }
                                    }
                                    val allRows = remember(m.content) {
                                        val arr = tblObj.optJSONArray("all_rows") ?: tblObj.optJSONArray("preview_rows")
                                        if (arr == null) emptyList() else (0 until arr.length()).map { r ->
                                            val rowArr = arr.optJSONArray(r)
                                            if (rowArr == null) emptyList() else (0 until rowArr.length()).map { c -> rowArr.optString(c) }
                                        }
                                    }
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 1.dp)
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                tFileName,
                                                color = p.ink,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                stringResource(R.string.aim_table_rows_format, tRowCount, tFormat.uppercase()),
                                                color = p.inkMuted,
                                                fontSize = 11.sp,
                                                style = TextStyle(fontFeatureSettings = "tnum"),
                                            )
                                        }
                                        if (headersList.isNotEmpty()) {
                                            Text(
                                                headersList.joinToString(" | "),
                                                color = p.ink,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        previewRows.take(5).forEach { r ->
                                            Text(
                                                r.joinToString(" | "),
                                                color = p.inkSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            if (tUriStr.isNotBlank()) {
                                                PillButton(stringResource(R.string.aim_share_file), filled = true) {
                                                    SiftkeepHaptics.tick(view)
                                                    com.bx.xiutanmu.core.download.ExternalShare.shareFile(
                                                        context,
                                                        android.net.Uri.parse(tUriStr),
                                                        tMime.ifBlank { "*/*" },
                                                    )
                                                }
                                            }
                                            val altFmt = if (tFormat == "xlsx") "csv" else "xlsx"
                                            PillButton(stringResource(R.string.aim_export_format, altFmt)) {
                                                SiftkeepHaptics.confirm(view)
                                                scope.launch {
                                                    val savedAlt = withContext(Dispatchers.IO) {
                                                        val base = tFileName.substringBeforeLast('.')
                                                        val altName = "$base.$altFmt"
                                                        val altMime = if (altFmt == "csv") "text/csv" else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                                                        val bytes = if (altFmt == "csv") {
                                                            com.bx.xiutanmu.core.ai.SpreadsheetEngine.generateCsvBytes(headersList, allRows)
                                                        } else {
                                                            com.bx.xiutanmu.core.ai.SpreadsheetEngine.generateXlsxBytes(headersList, allRows, sheetName = base.take(20))
                                                        }
                                                        container.downloads.saveExportedDocument(altName, altMime, bytes, tag = context.getString(R.string.aim_tag_table))
                                                    }
                                                    context.toast(context.getString(R.string.aim_saved_as_to_library, savedAlt.fileName))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        "error" -> Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                        ) {
                            Box(
                                Modifier
                                    .width(2.dp)
                                    .height(34.dp)
                                    .background(p.inkMuted, CircleShape),
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.ai_notice_title),
                                    color = p.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(m.content, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }

                        // 她的气泡：左对齐、冰蓝猫耳少女圆形小头像 + 磨砂白圆角气泡
                        else -> Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 4.dp),
                        ) {
                            val isNeedAiHint = remember(m.content) {
                                m.content.contains("需要接上 AI") ||
                                    m.content.contains("needs an AI connection", ignoreCase = true) ||
                                    m.content.contains("requires AI", ignoreCase = true)
                            }
                            val localizedBody = if (isNeedAiHint) {
                                stringResource(R.string.aim_need_ai_key_reply)
                            } else {
                                m.content
                            }
                            val rendered = remember(localizedBody) { parseSimpleMarkdown(localizedBody) }
                            var showMsgActions by remember(m.id) { mutableStateOf(false) }
                            val botBubbleBg = if (p.isDark) Color(0xFF1A222E).copy(alpha = 0.92f) else Color(0xFFF6FAFF).copy(alpha = 0.94f)
                            val botBubbleBorder = if (p.isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.95f)
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 1.dp)
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(if (p.isDark) Color(0xFF1E2937) else Color(0xFFE9F3FD))
                                        .border(1.dp, botBubbleBorder, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.mascot_siftkeep_idle),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().padding(1.dp),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Box(
                                        Modifier
                                            .widthIn(max = 290.dp)
                                            .shadow(
                                                elevation = if (p.isDark) 0.dp else 4.dp,
                                                shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
                                                ambientColor = Color(0x185A8EC8),
                                                spotColor = Color(0x185A8EC8),
                                            )
                                            .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp))
                                            .background(botBubbleBg)
                                            .border(
                                                1.dp,
                                                botBubbleBorder,
                                                RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
                                            )
                                            .clickable(
                                                interactionSource = remember { MutableInteractionSource() },
                                                indication = null,
                                            ) { showMsgActions = !showMsgActions }
                                            .padding(horizontal = 14.dp, vertical = 11.dp),
                                    ) {
                                        SelectionContainer {
                                            Text(
                                                text = rendered,
                                                color = p.ink,
                                                fontSize = 14.sp,
                                                lineHeight = 21.5.sp,
                                            )
                                        }
                                    }
                                    if (isNeedAiHint) {
                                        Row(
                                            Modifier.padding(top = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            PillButton(stringResource(R.string.aim_go_connect_ai), filled = true) {
                                                SiftkeepHaptics.tick(view)
                                                voiceHelper.stopAndCancelAll()
                                                onClose()
                                                onOpenSettings()
                                            }
                                        }
                                    }
                                    if (m.sources.isNotEmpty()) {
                                        LazyRow(
                                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            items(m.sources, key = { "${m.id}_${it.itemId}" }) { src ->
                                                val locSuffix = if (src.locator.isNotBlank()) " · ${src.locator}" else ""
                                                SmallContextActionChip(label = stringResource(R.string.aim_source_label, "${src.title}$locSuffix")) {
                                                    SiftkeepHaptics.tick(view)
                                                    onJumpToLibraryItem(src.itemId)
                                                }
                                            }
                                        }
                                    }
                                    val hasTimestamp = remember(m.content) {
                                        Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""").containsMatchIn(m.content)
                                    }
                                    val nasProto by container.settings.nasProtocol.collectAsStateWithLifecycle(initialValue = com.bx.xiutanmu.core.settings.NasProtocol.WEBHOOK)
                                    val nasEp by container.settings.nasEndpoint.collectAsStateWithLifecycle(initialValue = "")
                                    val webDavReady = nasProto == com.bx.xiutanmu.core.settings.NasProtocol.WEBDAV && nasEp.isNotBlank()
                                    // 助手模式默认展示轻操作；陪聊模式保持纯净气泡，点击气泡即可展开轻操作
                                    if (companionMode == CompanionMode.ASSISTANT || showMsgActions) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            SmallContextActionChip(label = stringResource(R.string.aim_save_as_note)) {
                                                SiftkeepHaptics.confirm(view)
                                                scope.launch {
                                                    val snippet = rendered.text.lineSequence().firstOrNull { it.isNotBlank() }?.take(18)
                                                        ?: context.getString(R.string.aim_ai_note_fallback_name)
                                                    val noteTitle = context.getString(R.string.aim_ai_note_title_prefix, snippet)
                                                    val noteTag = context.getString(R.string.aim_tag_ai_note)
                                                    val id = withContext(Dispatchers.IO) {
                                                        val created = container.downloads.saveQuickNote(noteTitle, m.content, noteTag).id
                                                        if (created > 0L) {
                                                            runCatching {
                                                                com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                                                                    container.database,
                                                                    created,
                                                                    noteTitle,
                                                                    noteTag,
                                                                    m.content,
                                                                )
                                                            }
                                                        }
                                                        created
                                                    }
                                                    context.toast(
                                                        context.getString(
                                                            if (id > 0L) R.string.aim_saved_to_library_note else R.string.aim_save_note_failed,
                                                        ),
                                                    )
                                                }
                                            }
                                            SmallContextActionChip(label = stringResource(R.string.aim_copy)) {
                                                SiftkeepHaptics.tick(view)
                                                clipboard.setText(AnnotatedString(rendered.text))
                                                context.toast(context.getString(R.string.aim_copied))
                                            }
                                            if (hasTimestamp) {
                                                SmallContextActionChip(label = stringResource(R.string.aim_ask_by_timestamp)) {
                                                    SiftkeepHaptics.tick(view)
                                                    input = context.getString(R.string.aim_ask_by_timestamp_prompt)
                                                }
                                            }
                                            if (webDavReady) {
                                                SmallContextActionChip(label = stringResource(R.string.aim_push_to_nas)) {
                                                    SiftkeepHaptics.tick(view)
                                                    send(context.getString(R.string.aim_webdav_archive_prompt))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (showContinueBtn && !busy) {
                    item(key = "continue_action") {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                            PillButton(stringResource(R.string.ai_continue), filled = true) {
                                SiftkeepHaptics.tick(view)
                                send(context.getString(R.string.aim_continue_prompt))
                            }
                        }
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = showScrollToBottom,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 14.dp),
            ) {
                Box(
                    Modifier
                        .xiuSurface(p, CircleShape, elevation = 6.dp)
                        .clickable {
                            scope.launch {
                                if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        "↓ ${stringResource(R.string.ai_back_to_bottom)}",
                        color = p.ink,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }

        if (listening) {
            VoiceWaveformBar(level = voiceLevel)
        }

        // 底部区：3 个圆角快捷接话胶囊 + 悬浮白色胶囊输入栏 + 极小无句号隐私底注
        val quickChips: List<CompanionQuickChip> = remember(companionMode, isEnLocale, aiSuggestionsEnabled, contextSuggestions) {
            if (companionMode == CompanionMode.CHAT) {
                CompanionGreetingEngine.chatQuickChips(isEnLocale)
            } else if (aiSuggestionsEnabled) {
                contextSuggestions.take(3).mapIndexed { idx, s ->
                    val kind = when (idx) {
                        0 -> CompanionQuickChip.IconKind.SPARK
                        1 -> CompanionQuickChip.IconKind.CHAT
                        else -> CompanionQuickChip.IconKind.MOON
                    }
                    CompanionQuickChip(s.actionId, s.label, s.prompt, kind)
                }
            } else {
                emptyList()
            }
        }
        CompanionBottomInputBar(
            quickChips = quickChips,
            listening = listening,
            busy = busy,
            input = input,
            onInputChange = { input = it },
            pendingImageBmp = pendingImageBmp,
            hasPendingImage = pendingImageDataUrl != null,
            onClearImage = {
                pendingImageBmp = null
                pendingImageDataUrl = null
            },
            onPickImage = {
                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            onToggleVoice = { toggleVoice() },
            onStopBusy = {
                SiftkeepHaptics.tick(view)
                activeJob?.cancel()
                busy = false
                stepLabel = ""
            },
            onSend = {
                SiftkeepHaptics.tick(view)
                send(input)
            },
            onClickChip = { chip ->
                SiftkeepHaptics.tick(view)
                if (companionMode == CompanionMode.ASSISTANT && !inVaultNow) {
                    container.suggestionUsage.recordClick(chip.id)
                }
                send(chip.prompt)
            },
        )
    }
    }

    // 个人技能 / 常用指令模板抽屉（一键执行、填入输入框、新建/编辑/删除）
    if (showSkillsSheet) {
        com.bx.xiutanmu.ui.common.XiuBottomSheet(
            onDismiss = { showSkillsSheet = false },
            title = stringResource(R.string.aim_skills_title),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.aim_skills_hint), color = p.inkSecondary, fontSize = 12.sp)
                PillButton(stringResource(R.string.aim_new_plus), filled = true) {
                    editingSkill = null
                    showSkillsSheet = false
                    showSkillEditor = true
                }
            }
            Spacer(Modifier.height(10.dp))
            skills.forEach { sk ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.surfaceMuted)
                        .clickable {
                            showSkillsSheet = false
                            send(sk.prompt)
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(sk.title, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        Text(sk.prompt, color = p.inkSecondary, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.aim_edit_short),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                editingSkill = sk
                                showSkillsSheet = false
                                showSkillEditor = true
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }

    if (showSkillEditor) {
        val init = editingSkill
        var skTitle by remember(init) { mutableStateOf(init?.title.orEmpty()) }
        var skPrompt by remember(init) { mutableStateOf(init?.prompt.orEmpty()) }
        com.bx.xiutanmu.ui.common.XiuBottomSheet(
            onDismiss = { showSkillEditor = false },
            title = stringResource(if (init == null) R.string.aim_skill_create_title else R.string.aim_skill_edit_title),
        ) {
            com.bx.xiutanmu.ui.common.XiuTextField(skTitle, { skTitle = it }, stringResource(R.string.aim_skill_name_placeholder))
            Spacer(Modifier.height(8.dp))
            com.bx.xiutanmu.ui.common.XiuTextField(skPrompt, { skPrompt = it }, stringResource(R.string.aim_skill_prompt_placeholder))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (init != null) {
                    PillButton(stringResource(R.string.aim_delete), modifier = Modifier.weight(0.8f)) {
                        container.appScope.launch { container.aiSkills.delete(init.id) }
                        showSkillEditor = false
                        context.toast(context.getString(R.string.aim_skill_deleted))
                    }
                }
                PillButton(stringResource(R.string.aim_save), filled = true, modifier = Modifier.weight(1.2f)) {
                    scope.launch {
                        container.aiSkills.upsert(init?.id ?: 0L, skTitle, skPrompt).fold(
                            onSuccess = {
                                showSkillEditor = false
                                context.toast(context.getString(R.string.aim_skill_saved))
                            },
                            onFailure = { context.toast(it.message ?: context.getString(R.string.aim_save_failed)) },
                        )
                    }
                }
            }
        }
    }

    // 清空对话二次确认弹窗（含本地保留 + 20 条上下文说明）
    if (showClearDialog) {
        XiuDialog(onDismiss = { showClearDialog = false }, title = stringResource(R.string.ai_clear_confirm_title)) {
            Text(
                stringResource(R.string.ai_clear_confirm_desc),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.action_cancel), textOnly = true) { showClearDialog = false }
                PillButton(stringResource(R.string.ai_clear_chat), filled = true) {
                    showClearDialog = false
                    SiftkeepHaptics.confirm(view)
                    messages.clear()
                    showContinueBtn = false
                    container.appScope.launch(Dispatchers.IO) { container.aiChatStore.clear() }
                    context.toast(clearedToast)
                }
            }
        }
    }
}

/** 本地压缩选中的图片（最长边 <= 1536px，JPEG 85%，保证截图数字与账号 ID 清晰）并编码为 OpenAI Vision data URL */
private fun compressImageToDataUrl(context: Context, uri: Uri): Pair<Bitmap, String>? = runCatching {
    val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
    val maxDim = maxOf(raw.width, raw.height)
    val scaled = if (maxDim > 1536) {
        val ratio = 1536f / maxDim
        Bitmap.createScaledBitmap(raw, (raw.width * ratio).toInt().coerceAtLeast(1), (raw.height * ratio).toInt().coerceAtLeast(1), true)
    } else {
        raw
    }
    if (scaled !== raw) raw.recycle()
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
    val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    scaled to "data:image/jpeg;base64,$b64"
}.getOrNull()

/** 7 根极简竖向磨砂声波条（呼吸起伏 + 轻重字重对比文案「正在 聆听」） */
@Composable
private fun VoiceWaveformBar(level: Float) {
    val p = Xiu.palette
    val transition = rememberInfiniteTransition(label = "voiceWave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283185f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )
    val baseWeights = listOf(0.35f, 0.62f, 0.88f, 1.0f, 0.84f, 0.58f, 0.36f)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 4.dp)
            .padding(vertical = 12.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(28.dp),
        ) {
            baseWeights.forEachIndexed { idx, w ->
                val breath = 0.55f + 0.45f * kotlin.math.sin(phase + idx * 0.72f).toFloat()
                val factor = (0.35f + 0.65f * maxOf(level, breath)) * w
                val h by animateDpAsState(targetValue = (6 + 20 * factor).dp, label = "waveBar$idx")
                Box(
                    Modifier
                        .width(3.5.dp)
                        .height(h)
                        .clip(CircleShape)
                        .background(p.ink.copy(alpha = 0.55f + 0.45f * w)),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.ai_voice_listening_prefix),
                color = p.inkSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Light,
            )
            Spacer(Modifier.width(3.dp))
            Text(
                stringResource(R.string.ai_voice_listening_main),
                color = p.ink,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** 将底层英文工具名映射为自然中文/英文人话标签，彻底去工程师味（纯 Kotlin 可单测） */
internal fun friendlyToolLabel(toolName: String, isEn: Boolean = java.util.Locale.getDefault().language.equals("en", true)): String = when (toolName) {
    "open_site_search" -> if (isEn) "Searching public page" else "搜索公开网页"
    "open_author_profile" -> if (isEn) "Opening creator profile" else "进入作者主页"
    "click_element_by_text" -> if (isEn) "Clicking page item" else "点击页面元素"
    "preview_latest_video" -> if (isEn) "Checking latest video" else "查看最新视频"
    "preview_video" -> if (isEn) "Loading video details" else "读取视频信息"
    "enqueue_media_url", "download_url" -> if (isEn) "Saving to Library" else "加入保存队列"
    "open_url" -> if (isEn) "Opening web page" else "打开公开网页"
    "reload_current_page" -> if (isEn) "Reloading page" else "刷新当前网页"
    "extract_page_links" -> if (isEn) "Scanning page items" else "识别本页作品"
    "extract_page_article" -> if (isEn) "Reading web article" else "读取网页正文"
    "inspect_current_page" -> if (isEn) "Inspecting current page" else "查看当前页状态"
    "search_library" -> if (isEn) "Searching Library" else "检索本地库"
    "compare_library_items" -> if (isEn) "Comparing Library items" else "跨条目对比资料"
    "list_recent_library" -> if (isEn) "Listing recent items" else "查看最近资料"
    "read_library_document" -> if (isEn) "Reading document" else "读取文档正文"
    "read_library_transcript" -> if (isEn) "Reading transcript" else "读取语音逐字稿"
    "read_library_note" -> if (isEn) "Reading note" else "读取库内笔记"
    "create_library_note", "append_library_note" -> if (isEn) "Writing note" else "整理并保存笔记"
    "export_table_file" -> if (isEn) "Exporting spreadsheet" else "生成并导出表格"
    "check_library_health", "run_self_check" -> if (isEn) "Running health check" else "执行本地体检"
    "search_ai_memory", "save_ai_memory" -> if (isEn) "Updating local memory" else "读写本地记忆"
    "play_library_item", "control_playback", "set_sleep_timer" -> if (isEn) "Controlling playback" else "控制媒体播放"
    else -> if (isEn) "Running action" else "执行本地操作"
}

/** 极轻灰字注脚样式的工具调用记录：默认展示人话进度，原始 JSON 折叠可展开；失败时提供「重试这一步」「切换备用方式」 */
@Composable
private fun CollapsibleToolCard(
    toolName: String,
    rawResult: String,
    enabled: Boolean = true,
    onRetryStep: (() -> Unit)? = null,
    onSwitchFallback: (() -> Unit)? = null,
) {
    val p = Xiu.palette
    var expanded by remember { mutableStateOf(false) }
    val running = rawResult == AiAssistantClient.TOOL_RUNNING_MARKER || rawResult == "执行中..."
    val isEn = java.util.Locale.getDefault().language.equals("en", true)
    val friendlyLabel = remember(toolName, isEn) { friendlyToolLabel(toolName, isEn) }
    val summary = if (running) {
        stringResource(R.string.ai_tool_running)
    } else {
        summarizeToolJson(toolName, rawResult)
    }
    val failed = remember(rawResult, running) {
        if (running) false
        else runCatching { !JSONObject(rawResult).optBoolean("ok", false) }.getOrDefault(false)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !running) { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "· $friendlyLabel · $summary",
                color = p.inkMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!running) {
                Text(
                    if (expanded) "▴" else "▾",
                    color = p.inkMuted,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (failed && onRetryStep != null && onSwitchFallback != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmallContextActionChip(label = stringResource(R.string.aim_retry_step)) {
                    if (enabled) onRetryStep()
                }
                SmallContextActionChip(label = stringResource(R.string.aim_switch_fallback)) {
                    if (enabled) onSwitchFallback()
                }
            }
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            Text(
                rawResult,
                color = p.inkMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 14.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.surfaceMuted)
                    .padding(10.dp),
            )
        }
    }
}

/** 将全部 20 个工具的原始 JSON 彻底去 JSON 化为干净的中/英文短状态，绝不截断暴露大括号 */
internal fun summarizeToolJson(toolName: String, raw: String): String {
    val isEn = java.util.Locale.getDefault().language.equals("en", true)
    val obj = runCatching { JSONObject(raw) }.getOrNull()
    val failed = obj == null || obj.has("error") || (obj.has("ok") && !obj.optBoolean("ok", true))
    return when (toolName) {
        "search_library" -> {
            if (failed) return if (isEn) "query failed" else "查询失败"
            val matched = obj!!.optInt("matched", 0)
            if (isEn) "$matched matched" else "命中 $matched 条"
        }
        "get_diagnostics" -> if (failed) (if (isEn) "failed" else "诊断失败") else (if (isEn) "ready" else "已获取诊断")
        "run_self_check" -> if (failed) (if (isEn) "check failed" else "体检失败") else (if (isEn) "check complete" else "体检完成")
        "get_recent_errors" -> {
            if (failed) return if (isEn) "query failed" else "读取失败"
            val n = obj!!.optInt("count", 0)
            if (isEn) "$n recent errors" else "近期 $n 条错误"
        }
        "inspect_current_page" -> if (failed) (if (isEn) "inspect failed" else "检测失败") else (if (isEn) "page inspected" else "已检测页面")
        "extract_and_summarize_media" -> if (failed) (if (isEn) "distill failed" else "提炼失败") else (if (isEn) "summary ready" else "已提炼要点")
        "inspect_video_frames" -> if (failed) (if (isEn) "vision failed" else "画面分析失败") else {
            val n = obj!!.optInt("frame_count", 1)
            if (isEn) "$n frames analyzed" else "已分析 $n 帧画面"
        }
        "extract_page_links" -> {
            if (failed) return if (isEn) "extract failed" else "提取失败"
            val creators = obj!!.optInt("creator_count", 0)
            val videos = obj.optInt("video_count", obj.optInt("count", 0))
            when {
                creators > 0 && videos > 0 ->
                    if (isEn) "$creators creators · $videos videos" else "找到 $creators 位作者 · $videos 条视频"
                creators > 0 ->
                    if (isEn) "$creators creators found" else "找到 $creators 位作者"
                videos > 0 ->
                    if (isEn) "$videos videos found" else "找到 $videos 条视频"
                else -> if (isEn) "none found" else "未找到作品"
            }
        }
        "parse_url" -> {
            if (failed) return if (isEn) "parse failed" else "解析失败"
            val count = obj!!.optInt("count", 0)
            if (count > 0) (if (isEn) "$count items" else "解析 $count 条")
            else (if (isEn) "parsed" else "已解析")
        }
        "download_url" -> {
            if (failed) return if (isEn) "queue failed" else "入队失败"
            val f = obj!!.optString("enqueued_file").take(24)
            if (f.isNotEmpty()) (if (isEn) "queued · $f" else "已入队 · $f") else (if (isEn) "queued" else "已入队")
        }
        "batch_download" -> {
            if (failed) return if (isEn) "batch failed" else "批量入队失败"
            val n = obj!!.optInt("enqueued", 0)
            if (isEn) "$n queued" else "已入队 $n 条"
        }
        "get_download_queue" -> {
            if (failed) return if (isEn) "query failed" else "查询失败"
            val n = obj!!.optInt("count", 0)
            if (isEn) "$n active" else "队列 $n 条"
        }
        "control_download" -> if (failed) (if (isEn) "failed" else "操作失败") else (if (isEn) "updated" else "已更新任务")
        "open_site_search" -> if (failed) (if (isEn) "search failed" else "打开搜索页失败") else (if (isEn) "search page opened" else "已打开搜索结果页")
        "open_author_profile" -> if (failed) (if (isEn) "profile open failed" else "未能自动进入主页") else (if (isEn) "creator profile opened" else "已自动进入作者主页")
        "click_element_by_text" -> if (failed) (if (isEn) "click failed" else "未找到可点击元素") else (if (isEn) "element clicked" else "已点击页面元素")
        "preview_latest_video" -> if (failed) (if (isEn) "preview unavailable" else "未找到公开视频") else (if (isEn) "latest video found" else "已找到最新一条，待确认")
        "preview_video" -> if (failed) (if (isEn) "preview unavailable" else "未找到匹配视频") else (if (isEn) "video metadata ready" else "已获取真实标题与时长，待确认")
        "extract_page_article" -> if (failed) (if (isEn) "article extract failed" else "正文提取失败") else (if (isEn) "article extracted" else "已提取网页正文")
        "list_recent_library" -> if (failed) (if (isEn) "list failed" else "读取列表失败") else (if (isEn) "listed recent items" else "已读取最近库内列表")
        "get_item_detail" -> if (failed) (if (isEn) "detail failed" else "读取详情失败") else (if (isEn) "item detail loaded" else "已读取条目详情")
        "read_library_transcript" -> if (failed) (if (isEn) "no transcript" else "暂无逐字稿") else (if (isEn) "transcript loaded" else "已读取逐字稿")
        "read_library_document" -> if (failed) (if (isEn) "document read failed" else "文档读取受限") else (if (isEn) "document loaded" else "已读取文档正文")
        "create_library_note" -> if (failed) (if (isEn) "note create failed" else "新建笔记失败") else (if (isEn) "note saved" else "已保存为库内笔记")
        "append_library_note" -> if (failed) (if (isEn) "note append failed" else "追加笔记失败") else (if (isEn) "note updated" else "已追加至笔记")
        "manage_playlist" -> if (failed) (if (isEn) "playlist action failed" else "播单操作失败") else (if (isEn) "playlist updated" else "已更新播单")
        "remove_library_item" -> if (failed) (if (isEn) "confirmation required" else "需确认移出索引") else (if (isEn) "removed from library" else "已移出库索引")
        "check_library_health" -> if (failed) (if (isEn) "check failed" else "体检失败") else (if (isEn) "health check done" else "库健康体检完成")
        "search_ai_memory" -> if (failed) (if (isEn) "memory search failed" else "检索记忆失败") else (if (isEn) "memories loaded" else "已检索 AI 记忆")
        "save_ai_memory" -> if (failed) (if (isEn) "memory save failed" else "保存记忆失败") else (if (isEn) "memory saved" else "已写入 AI 记忆")
        "ffmpeg_extract_audio" -> if (failed) (if (isEn) "audio extract failed" else "提取音频失败") else (if (isEn) "audio extracted" else "已提取纯音频")
        "ffmpeg_capture_keyframes" -> if (failed) (if (isEn) "keyframe capture failed" else "抽帧失败") else (if (isEn) "keyframes captured" else "已抽取关键帧")
        "export_table_file" -> if (failed) (if (isEn) "table export failed" else "导出表格失败") else (if (isEn) "table exported to Library" else "已生成表格并入库")
        "trigger_webdav_archive" -> if (failed) (if (isEn) "archive failed" else "归档遇到异常") else (if (isEn) "WebDAV archived" else "WebDAV 增量归档完成")
        "enqueue_media_url" -> if (failed) (if (isEn) "queue failed" else "入队失败") else (if (isEn) "queued to Library" else "已确认加入保存队列")
        "open_url" -> if (failed) (if (isEn) "open failed" else "打开失败") else (if (isEn) "opened" else "已打开")
        "reload_current_page" -> if (failed) (if (isEn) "reload failed" else "刷新失败") else (if (isEn) "reloaded" else "已刷新")
        "update_library_meta" -> if (failed) (if (isEn) "update failed" else "更新失败") else (if (isEn) "metadata updated" else "已更新索引")
        "play_library_item", "play_queue" -> if (failed) (if (isEn) "play failed" else "播放失败") else (if (isEn) "playing" else "开始播放")
        "control_playback" -> if (failed) (if (isEn) "failed" else "控制失败") else (if (isEn) "applied" else "已切换播放")
        "set_sleep_timer" -> if (failed) (if (isEn) "failed" else "设置失败") else (if (isEn) "timer set" else "已设睡眠定时")
        "update_app_setting" -> if (failed) (if (isEn) "failed" else "修改失败") else (if (isEn) "setting updated" else "已更新设置")
        "manage_shield_rule" -> if (failed) (if (isEn) "failed" else "规则失败") else (if (isEn) "rule updated" else "已更新盾牌规则")
        else -> if (failed) (if (isEn) "failed" else "未完成") else (if (isEn) "done" else "已完成")
    }
}

/** 轻量富文本解析：渲染 `**粗体**`、将 `- ` 列表转为干净圆点、去除行内反引号与长破折号 */
internal fun parseSimpleMarkdown(raw: String): AnnotatedString {
    val cleaned = raw
        .replace("`", "")
        .replace("——", "，")
        .replace(Regex("""(?m)^\s*#{1,6}\s+(.+)$"""), "**$1**")
        .replace(Regex("""(?m)^\s*-\s+"""), "• ")
    return buildAnnotatedString {
        var idx = 0
        while (idx < cleaned.length) {
            val start = cleaned.indexOf("**", idx)
            if (start < 0) {
                append(cleaned.substring(idx))
                break
            }
            val end = cleaned.indexOf("**", start + 2)
            if (end < 0) {
                append(cleaned.substring(idx))
                break
            }
            if (start > idx) append(cleaned.substring(idx, start))
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(cleaned.substring(start + 2, end))
            }
            idx = end + 2
        }
    }
}

@Composable
private fun SmallContextActionChip(label: String, onClick: () -> Unit) {
    val p = Xiu.palette
    Box(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(p.surfaceMuted)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(label, color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 极简居中顶栏：左返回、中「澄镜对话 + 淡冰蓝状态圆点」、右仅留「静音开关 + ··· 更多菜单」（防误触） */
@Composable
private fun CompanionTopBar(
    dotGlowAlpha: Float,
    inVaultNow: Boolean,
    ttsEnabled: Boolean,
    onBack: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleTheme: () -> Unit,
    onOpenSettings: () -> Unit,
    onClearChat: () -> Unit,
) {
    val p = Xiu.palette
    var moreMenuExpanded by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.action_close),
                tint = p.ink.copy(alpha = 0.86f),
                modifier = Modifier.size(22.dp),
            )
        }

        Row(
            modifier = Modifier.align(Alignment.Center),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                text = stringResource(R.string.mine_ai_command),
                color = p.ink,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
            Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF7EC4FF).copy(alpha = dotGlowAlpha),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = size.minDimension / 2f,
                        ),
                    )
                    drawCircle(
                        color = if (inVaultNow) Color(0xFF9AA5B4) else Color(0xFF8CCBFF),
                        radius = 3.2.dp.toPx(),
                        center = center,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onToggleMute),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (ttsEnabled) R.drawable.ic_volume else R.drawable.ic_volume_off),
                    contentDescription = stringResource(R.string.ai_tts_toggle),
                    tint = if (ttsEnabled) p.ink.copy(alpha = 0.88f) else p.ink.copy(alpha = 0.56f),
                    modifier = Modifier.size(20.dp),
                )
            }
            // 「···」更多菜单：收进深浅色切换、AI 设置与置底柔和警示红的清空记录（二次确认防误删）
            Box {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable { moreMenuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    val dotColor = p.ink.copy(alpha = 0.80f)
                    Canvas(Modifier.size(18.dp)) {
                        val r = 1.65.dp.toPx()
                        val cy = size.height / 2f
                        drawCircle(dotColor, r, Offset(size.width * 0.20f, cy))
                        drawCircle(dotColor, r, Offset(size.width * 0.50f, cy))
                        drawCircle(dotColor, r, Offset(size.width * 0.80f, cy))
                    }
                }
                androidx.compose.material3.DropdownMenu(
                    expanded = moreMenuExpanded,
                    onDismissRequest = { moreMenuExpanded = false },
                    shape = RoundedCornerShape(16.dp),
                    containerColor = p.sheetSurface,
                ) {
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.icon_theme),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    contentScale = ContentScale.Fit,
                                )
                                Text(
                                    text = stringResource(if (p.isDark) R.string.local_panel_theme_to_light else R.string.local_panel_theme_to_dark),
                                    color = p.ink,
                                    fontSize = 14.sp,
                                )
                            }
                        },
                        onClick = {
                            moreMenuExpanded = false
                            onToggleTheme()
                        },
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.icon_settings_all),
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    contentScale = ContentScale.Fit,
                                )
                                Text(
                                    text = stringResource(R.string.chat_menu_ai_settings),
                                    color = p.ink,
                                    fontSize = 14.sp,
                                )
                            }
                        },
                        onClick = {
                            moreMenuExpanded = false
                            onOpenSettings()
                        },
                    )
                    androidx.compose.material3.HorizontalDivider(
                        color = p.hairline,
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    androidx.compose.material3.DropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_trash),
                                    contentDescription = null,
                                    tint = if (p.isDark) Color(0xFFF27373) else Color(0xFFD94B4B),
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = stringResource(R.string.ai_clear_chat),
                                    color = if (p.isDark) Color(0xFFF27373) else Color(0xFFD94B4B),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        },
                        onClick = {
                            moreMenuExpanded = false
                            onClearChat()
                        },
                    )
                }
            }
        }
    }
}

/** 底部快捷接话胶囊 + 悬浮白色胶囊输入栏 + 无句号隐私底注 */
@Composable
private fun CompanionBottomInputBar(
    quickChips: List<CompanionQuickChip>,
    listening: Boolean,
    busy: Boolean,
    input: String,
    onInputChange: (String) -> Unit,
    pendingImageBmp: Bitmap?,
    hasPendingImage: Boolean,
    onClearImage: () -> Unit,
    onPickImage: () -> Unit,
    onToggleVoice: () -> Unit,
    onStopBusy: () -> Unit,
    onSend: () -> Unit,
    onClickChip: (CompanionQuickChip) -> Unit,
) {
    val p = Xiu.palette
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (quickChips.isNotEmpty() && !listening) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                quickChips.forEach { chip ->
                    CompanionQuickChipPill(
                        chip = chip,
                        enabled = !busy,
                        onClick = { onClickChip(chip) },
                    )
                }
            }
        }

        pendingImageBmp?.let { bmp ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp, start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(10.dp))) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Spacer(Modifier.width(8.dp))
                PillButton(stringResource(R.string.action_cancel), textOnly = true, onClick = onClearImage)
            }
        }

        val inputCapsuleBg = if (p.isDark) Color(0xFF1A222E) else Color.White.copy(alpha = 0.96f)
        val inputCapsuleBorder = if (p.isDark) Color.White.copy(alpha = 0.08f) else Color.White
        Row(
            Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (p.isDark) 0.dp else 8.dp,
                    shape = RoundedCornerShape(28.dp),
                    ambientColor = Color(0x1C4B7BB8),
                    spotColor = Color(0x1C4B7BB8),
                )
                .clip(RoundedCornerShape(28.dp))
                .background(inputCapsuleBg)
                .border(1.dp, inputCapsuleBorder, RoundedCornerShape(28.dp))
                .padding(start = 10.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !busy, onClick = onPickImage),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_image_add),
                    contentDescription = stringResource(R.string.ai_pick_image),
                    tint = p.inkSecondary.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp),
                )
            }
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (listening) Color(0xFF8CCBFF).copy(alpha = 0.22f) else Color.Transparent)
                    .clickable(enabled = !busy, onClick = onToggleVoice),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_mic),
                    contentDescription = stringResource(R.string.ai_voice_input),
                    tint = if (listening) Color(0xFF2B7CE9) else p.inkSecondary.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp),
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = input,
                    onValueChange = onInputChange,
                    textStyle = TextStyle(color = p.ink, fontSize = 14.5.sp, lineHeight = 20.sp),
                    cursorBrush = SolidColor(p.ink),
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                    decorationBox = { inner ->
                        if (input.isEmpty()) {
                            Text(
                                stringResource(if (listening) R.string.ai_voice_listening else R.string.companion_input_hint),
                                color = p.inkMuted,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    },
                )
            }
            if (busy) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (p.isDark) Color(0xFFDCE6F2) else Color(0xFF424A56))
                        .clickable(onClick = onStopBusy),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(11.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (p.isDark) Color(0xFF141922) else Color.White),
                    )
                }
            } else {
                val canSend = input.isNotBlank() || hasPendingImage
                val sendBg = when {
                    canSend && !p.isDark -> Color(0xFF3E4652)
                    canSend && p.isDark -> Color(0xFFDDE7F2)
                    !p.isDark -> Color(0xFF4A5360).copy(alpha = 0.72f)
                    else -> Color(0xFF384252)
                }
                val sendTint = if (p.isDark && canSend) Color(0xFF131922) else Color.White
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(sendBg)
                        .clickable(enabled = canSend, onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_up),
                        contentDescription = stringResource(R.string.ai_send),
                        tint = sendTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.companion_privacy_footer),
            color = p.inkMuted.copy(alpha = 0.76f),
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 极简居中胶囊分段切换「助手 | 陪聊」（英文：Assistant | Chat） */
@Composable
private fun CompanionSegmentedModeToggle(
    mode: CompanionMode,
    onSelect: (CompanionMode) -> Unit,
) {
    val p = Xiu.palette
    val containerBg = if (p.isDark) Color(0xFF1A222E).copy(alpha = 0.90f) else Color.White.copy(alpha = 0.86f)
    val borderColor = if (p.isDark) Color.White.copy(alpha = 0.08f) else Color.White
    val activeBg = if (p.isDark) Color(0xFFE4ECF6) else Color(0xFF2B3440)
    val activeText = if (p.isDark) Color(0xFF141922) else Color.White
    val inactiveText = if (p.isDark) Color(0xFF93A1B4) else Color(0xFF6A7585)

    Row(
        modifier = Modifier
            .shadow(
                elevation = if (p.isDark) 0.dp else 6.dp,
                shape = CircleShape,
                ambientColor = Color(0x185588C0),
                spotColor = Color(0x185588C0),
            )
            .clip(CircleShape)
            .background(containerBg)
            .border(1.dp, borderColor, CircleShape)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            CompanionMode.ASSISTANT to stringResource(R.string.companion_mode_assistant),
            CompanionMode.CHAT to stringResource(R.string.companion_mode_chat),
        ).forEach { (itemMode, label) ->
            val selected = mode == itemMode
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (selected) activeBg else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(itemMode) }
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) activeText else inactiveText,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/**
 * 陪伴式主形象舞台 + 随呼吸明暗变化的淡冰蓝径向椭圆投影 + 点击 Q 弹微笑与涟漪 + 紧贴脚下的带向上小尖角磨砂白问候气泡。
 */
@Composable
private fun CompanionHeroMascotWithBubble(
    state: com.bx.xiutanmu.ui.components.MascotState,
    voiceLevel: Float,
    greetingText: String,
    onTapMascot: () -> Unit,
    onTapGreeting: () -> Unit = {},
) {
    val p = Xiu.palette
    val scope = rememberCoroutineScope()
    val breathTransition = rememberInfiniteTransition(label = "companionHeroBreath")
    val glowAlpha by breathTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.56f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "shadowGlowAlpha",
    )
    val floatOffsetDp by breathTransition.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heroFloatDp",
    )
    val particlePhase by breathTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heroParticles",
    )

    // 点击 Q 弹微弹跳 + 冰蓝涟漪扩散动效
    val tapScale = remember { Animatable(1f) }
    val rippleProgress = remember { Animatable(0f) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(width = 210.dp, height = 192.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    onTapMascot()
                    scope.launch {
                        tapScale.snapTo(0.93f)
                        tapScale.animateTo(
                            1f,
                            animationSpec = spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMedium),
                        )
                    }
                    scope.launch {
                        rippleProgress.snapTo(0.05f)
                        rippleProgress.animateTo(1f, animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing))
                        rippleProgress.snapTo(0f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 真透明底高清主形象（彻底消除浅/深色正方形色差边缘）+ ±4dp 零变形呼吸漂浮
            Image(
                painter = painterResource(R.drawable.mascot_chat_hero_seamless),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(188.dp)
                    .offset(y = floatOffsetDp.dp)
                    .scale(tapScale.value),
            )

            // 脚下淡冰蓝径向椭圆呼吸光环 + 少量极淡微光粒 + 点击涟漪环
            Canvas(
                modifier = Modifier
                    .fillMaxSize(),
            ) {
                val glowTop = size.height * 0.76f
                val glowH = size.height * 0.22f
                val glowW = size.width * 0.84f
                val stateBoost = if (state == com.bx.xiutanmu.ui.components.MascotState.SPEAKING || state == com.bx.xiutanmu.ui.components.MascotState.THINKING) 0.14f else 0f
                drawOval(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color(0xFF8CCBFF).copy(alpha = (glowAlpha * 0.55f + stateBoost).coerceAtMost(0.75f)),
                            Color(0xFFB5DEFF).copy(alpha = glowAlpha * 0.22f),
                            Color.Transparent,
                        ),
                        center = Offset(size.width / 2f, glowTop + glowH / 2f),
                        radius = glowW * 0.48f,
                    ),
                    topLeft = Offset((size.width - glowW) / 2f, glowTop),
                    size = Size(glowW, glowH),
                )
                // 少量极淡漂浮光粒
                val sparkColor = if (p.isDark) Color(0xFFAAD8FF) else Color(0xFF7BBDF8)
                val sparks = listOf(
                    Triple(0.18f, 0.28f, 2.2f),
                    Triple(0.82f, 0.24f, 1.8f),
                    Triple(0.14f, 0.66f, 1.6f),
                    Triple(0.86f, 0.62f, 2.0f),
                )
                sparks.forEachIndexed { i, (rx, ry, rDp) ->
                    val drift = (particlePhase - 0.5f) * (if (i % 2 == 0) 6f else -6f)
                    val a = 0.16f + 0.28f * kotlin.math.abs(kotlin.math.sin((particlePhase + i * 0.35f) * kotlin.math.PI)).toFloat()
                    drawCircle(
                        color = sparkColor.copy(alpha = a),
                        radius = rDp.dp.toPx(),
                        center = Offset(size.width * rx, size.height * ry + drift.dp.toPx()),
                    )
                }
                val rp = rippleProgress.value
                if (rp > 0.01f && rp < 0.99f) {
                    val rw = glowW * (0.45f + rp * 0.55f)
                    val rh = glowH * (0.42f + rp * 0.52f)
                    drawOval(
                        color = Color(0xFF7EC4FF).copy(alpha = (1f - rp) * 0.65f),
                        topLeft = Offset((size.width - rw) / 2f, glowTop + (glowH - rh) / 2f),
                        size = Size(rw, rh),
                        style = Stroke(width = 1.6.dp.toPx()),
                    )
                }
            }
        }

        // 紧贴脚下的带向上小尖角磨砂白主动问候气泡
        val bubbleBg = if (p.isDark) Color(0xFF1A222E).copy(alpha = 0.92f) else Color(0xFFF7FAFF).copy(alpha = 0.94f)
        val bubbleBorder = if (p.isDark) Color.White.copy(alpha = 0.10f) else Color.White
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(
                modifier = Modifier
                    .size(width = 16.dp, height = 8.dp)
                    .offset(y = 1.dp),
            ) {
                val tri = Path().apply {
                    moveTo(size.width / 2f, 0f)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(tri, color = bubbleBg)
                drawLine(
                    color = bubbleBorder,
                    start = Offset(0f, size.height),
                    end = Offset(size.width / 2f, 0f),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = bubbleBorder,
                    start = Offset(size.width / 2f, 0f),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            Box(
                modifier = Modifier
                    .widthIn(min = 180.dp, max = 276.dp)
                    .shadow(
                        elevation = if (p.isDark) 0.dp else 8.dp,
                        shape = RoundedCornerShape(16.dp),
                        ambientColor = Color(0x1C588BC4),
                        spotColor = Color(0x1C588BC4),
                    )
                    .clip(RoundedCornerShape(16.dp))
                    .background(bubbleBg)
                    .border(1.dp, bubbleBorder, RoundedCornerShape(16.dp))
                    .clickable(onClick = onTapGreeting)
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = greetingText,
                    color = p.ink,
                    fontSize = 14.sp,
                    lineHeight = 20.5.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 底部圆角磨砂快捷接话胶囊（带轻量淡冰蓝微图标） */
@Composable
private fun CompanionQuickChipPill(
    chip: CompanionQuickChip,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val chipBg = if (p.isDark) Color(0xFF1A222E).copy(alpha = 0.88f) else Color(0xFFF6FAFF).copy(alpha = 0.90f)
    val chipBorder = if (p.isDark) Color.White.copy(alpha = 0.08f) else Color.White
    val iconColor = if (p.isDark) Color(0xFF8CCBFF) else Color(0xFF6DAFE8)
    Row(
        modifier = Modifier
            .shadow(
                elevation = if (p.isDark) 0.dp else 3.dp,
                shape = CircleShape,
                ambientColor = Color(0x145588C0),
                spotColor = Color(0x145588C0),
            )
            .clip(CircleShape)
            .background(chipBg)
            .border(1.dp, chipBorder, CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(Modifier.size(13.dp)) {
            when (chip.iconKind) {
                CompanionQuickChip.IconKind.MOON -> {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFFAAD7FF), iconColor),
                            center = Offset(size.width * 0.42f, size.height * 0.42f),
                            radius = size.minDimension * 0.65f,
                        ),
                        radius = size.minDimension * 0.44f,
                    )
                }
                CompanionQuickChip.IconKind.CHAT -> {
                    drawRoundRect(
                        color = iconColor.copy(alpha = 0.24f),
                        size = Size(size.width, size.height * 0.86f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()),
                    )
                    val cy = size.height * 0.43f
                    listOf(0.28f, 0.50f, 0.72f).forEach { rx ->
                        drawCircle(color = iconColor, radius = 1.1.dp.toPx(), center = Offset(size.width * rx, cy))
                    }
                }
                CompanionQuickChip.IconKind.SPARK -> {
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val r = size.minDimension * 0.46f
                    val star = Path().apply {
                        moveTo(cx, cy - r)
                        quadraticTo(cx, cy, cx + r, cy)
                        quadraticTo(cx, cy, cx, cy + r)
                        quadraticTo(cx, cy, cx - r, cy)
                        quadraticTo(cx, cy, cx, cy - r)
                        close()
                    }
                    drawPath(star, color = iconColor)
                }
            }
        }
        Text(
            text = chip.label,
            color = p.ink.copy(alpha = if (enabled) 0.90f else 0.45f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
