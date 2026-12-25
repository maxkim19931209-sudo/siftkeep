package com.bx.xiutanmu.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.net.Uri
import android.util.Rational
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.SubtitleSummaryHelper
import com.bx.xiutanmu.core.ai.SubtitleSummaryResult
import com.bx.xiutanmu.core.audio.NativePlayerController
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.XiuRadius

private val SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val SLEEP_PRESETS = listOf(10, 15, 30, 45, 60, 90)

/**
 * 极简全屏原生播放器覆盖层：
 * - 按真实视频宽高居中留黑边等比渲染（严禁拉伸变形）；
 * - 进入 PiP 时自动隐藏顶栏与底栏，画面 100% 等比铺满小窗；
 * - 支持纯音频封面展示、细进度条、扩展睡眠定时（含播完当前条/自定义分钟）。
 */
@Composable
fun PlayerOverlay(
    container: AppContainer,
    player: NativePlayerController,
    inPip: Boolean,
    onClose: () -> Unit,
    onHardClose: () -> Unit = onClose,
) {
    val state by player.state.collectAsStateWithLifecycle()
    val item = state.activeItem ?: return
    val context = LocalContext.current
    val view = LocalView.current
    val isAudio = item.mimeType.startsWith("audio/") || item.kind == "AUDIO"
    val scope = rememberCoroutineScope()
    val aiEnabled by container.settings.aiEnabled.collectAsStateWithLifecycle(initialValue = false)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsStateWithLifecycle(initialValue = "https://api.openai.com/v1")
    val aiModel by container.settings.aiModel.collectAsStateWithLifecycle(initialValue = "gpt-4o-mini")
    var showSleepDialog by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var showSummarySheet by remember { mutableStateOf(false) }
    var showVisionSheet by remember { mutableStateOf(false) }
    var hasTranscript by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        hasTranscript = if (item.id > 0L) {
            withContext(Dispatchers.IO) {
                val dao = container.database.mediaKnowledgeDao()
                val cached = dao.getByDownloadId(item.id)
                val durSec = (item.durationMs / 1000L).coerceAtLeast(0L)
                val valid = com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.hasValidTranscript(cached?.transcript, durSec)
                // 自动清理旧版遗留的短废稿脏缓存（如仅含「嗯」），避免顶部误标「已转写」
                if (cached != null && cached.transcript.isNotBlank() && !valid) {
                    dao.upsert(cached.copy(transcript = "", summaryJson = "", updatedAt = System.currentTimeMillis()))
                }
                valid
            }
        } else {
            false
        }
    }
    var distillStyle by remember { mutableStateOf(com.bx.xiutanmu.core.ai.DistillStyle.STUDY) }
    // 0 = 逐字稿，1 = 学习要点，2 = 会议纪要，3 = 灵感速记
    var summaryTab by remember(item.id) { mutableStateOf(0) }
    var summaryLoading by remember { mutableStateOf(false) }
    var summaryProgress by remember(item.id) { mutableStateOf("") }
    var cachedTranscript by remember(item.id) { mutableStateOf<String?>(null) }
    var knowledgeResult by remember(item.id) { mutableStateOf<com.bx.xiutanmu.core.ai.MediaKnowledgeSummary?>(null) }
    var summaryError by remember(item.id) { mutableStateOf<String?>(null) }
    var summaryReasonCode by remember(item.id) { mutableStateOf("") }
    var summaryNeedsSettings by remember(item.id) { mutableStateOf(false) }
    var summaryNeedsPlugins by remember(item.id) { mutableStateOf(false) }
    var visionMode by remember { mutableStateOf("current") }
    var visionQuestion by remember { mutableStateOf("") }
    var visionLoading by remember { mutableStateOf(false) }
    var visionAnswer by remember(item.id) { mutableStateOf<String?>(VisionAnswerCache.get(context, item.id)) }
    var visionError by remember(item.id) { mutableStateOf<String?>(null) }
    var visionNeedsSettings by remember(item.id) { mutableStateOf(false) }
    var coverBitmap by remember(item.id, state.coverUrl) { mutableStateOf<Bitmap?>(null) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    fun playModeLabelRes(mode: com.bx.xiutanmu.core.audio.PlayMode): Int = when (mode) {
        com.bx.xiutanmu.core.audio.PlayMode.SEQUENTIAL -> R.string.aim_play_mode_sequential
        com.bx.xiutanmu.core.audio.PlayMode.SHUFFLE -> R.string.aim_play_mode_shuffle
        com.bx.xiutanmu.core.audio.PlayMode.REPEAT_ALL -> R.string.aim_play_mode_repeat_all
        com.bx.xiutanmu.core.audio.PlayMode.REPEAT_ONE -> R.string.aim_play_mode_repeat_one
    }

    fun loadTranscriptOnly(forceRefresh: Boolean = false) {
        showSummarySheet = true
        if (!forceRefresh && !cachedTranscript.isNullOrBlank()) return
        if (summaryLoading) return
        summaryLoading = true
        summaryProgress = context.getString(R.string.aim_player_extracting_transcript)
        summaryError = null
        summaryReasonCode = ""
        summaryNeedsSettings = false
        summaryNeedsPlugins = false
        scope.launch {
            val res = com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.getOrExtractTranscriptOnly(
                context = context,
                container = container,
                item = item,
                forceRefresh = forceRefresh,
                onProgress = { msg -> scope.launch { summaryProgress = msg } },
            )
            summaryLoading = false
            summaryProgress = ""
            res.fold(
                onSuccess = { (tr, _) ->
                    cachedTranscript = tr
                    summaryReasonCode = ""
                },
                onFailure = { err ->
                    val cfg = err as? com.bx.xiutanmu.core.ai.KnowledgeConfigException
                    summaryNeedsSettings = cfg != null && (cfg.needsAsr || cfg.needsLlm || cfg.needsVlm)
                    summaryNeedsPlugins = cfg?.needsPluginCenter == true
                    summaryReasonCode = cfg?.reasonCode.orEmpty()
                    summaryError = err.message?.takeIf { it.isNotBlank() } ?: ErrorFormatter.toUserMessage(err)
                },
            )
        }
    }

    fun loadSubtitleSummary(
        forceRefresh: Boolean = false,
        style: com.bx.xiutanmu.core.ai.DistillStyle = distillStyle,
        forceReExtract: Boolean = false,
    ) {
        showSummarySheet = true
        if (!forceRefresh && !forceReExtract && knowledgeResult != null) return
        if (summaryLoading) return
        summaryLoading = true
        summaryProgress = context.getString(R.string.aim_player_preparing_media)
        summaryError = null
        summaryReasonCode = ""
        summaryNeedsSettings = false
        summaryNeedsPlugins = false
        scope.launch {
            val res = com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.getOrDistill(
                context = context,
                container = container,
                item = item,
                forceRefresh = forceRefresh,
                style = style,
                onProgress = { msg ->
                    scope.launch { summaryProgress = msg }
                },
                forceReExtractTranscript = forceReExtract,
            )
            summaryLoading = false
            summaryProgress = ""
            res.fold(
                onSuccess = {
                    knowledgeResult = it
                    summaryReasonCode = ""
                    if (it.transcript.isNotBlank()) cachedTranscript = it.transcript
                },
                onFailure = { err ->
                    val cfg = err as? com.bx.xiutanmu.core.ai.KnowledgeConfigException
                    summaryNeedsSettings = cfg != null && (cfg.needsAsr || cfg.needsLlm || cfg.needsVlm)
                    summaryNeedsPlugins = cfg?.needsPluginCenter == true
                    summaryReasonCode = cfg?.reasonCode.orEmpty()
                    summaryError = err.message?.takeIf { it.isNotBlank() } ?: ErrorFormatter.toUserMessage(err)
                },
            )
        }
    }

    fun runVisionAsk() {
        val uriStr = item.contentUri
        if (uriStr.isNullOrBlank() || item.id <= 0L) {
            visionError = context.getString(R.string.aim_vision_save_first)
            return
        }
        visionLoading = true
        visionError = null
        visionNeedsSettings = false
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val reuseLlm = container.settings.vlmReuseLlm.first()
                    val vBase = if (reuseLlm) container.settings.aiBaseUrl.first() else container.settings.vlmBaseUrl.first()
                    val vModel = container.settings.vlmModel.first()
                    val vKey = (if (reuseLlm) container.aiKeyStore.loadApiKey() else container.aiKeyStore.loadVlmApiKey()).orEmpty()
                    val uri = Uri.parse(uriStr)
                    val frames = if (visionMode == "full") {
                        com.bx.xiutanmu.core.ai.VideoFrameExtractor.extractKeyFrames(context, uri, state.durationMs).getOrThrow()
                    } else {
                        listOf(
                            com.bx.xiutanmu.core.ai.VideoFrameExtractor.extractCurrentFrame(context, uri, state.positionMs).getOrThrow(),
                        )
                    }
                    // 若已有逐字稿（已转写），自动融合逐字稿上下文联合理解
                    val cachedTranscript = runCatching {
                        container.database.mediaKnowledgeDao().getByDownloadId(item.id)?.transcript
                    }.getOrNull()
                    container.aiClient.askVisionFrames(
                        baseUrl = vBase,
                        model = vModel,
                        apiKey = vKey,
                        title = item.fileName,
                        frames = frames,
                        question = visionQuestion,
                        transcriptContext = cachedTranscript,
                    ).getOrThrow()
                }
            }
            visionLoading = false
            res.fold(
                onSuccess = { ans ->
                    visionAnswer = ans
                    VisionAnswerCache.put(context, item.id, ans)
                },
                onFailure = { err ->
                    visionNeedsSettings = err is com.bx.xiutanmu.core.ai.KnowledgeConfigException
                    visionError = err.message?.takeIf { it.isNotBlank() } ?: ErrorFormatter.toUserMessage(err)
                },
            )
        }
    }

    LaunchedEffect(item.id, item.contentUri, state.coverUrl) {
        coverBitmap = if (isAudio) {
            container.thumbnails.loadCover(item.id, item.contentUri, state.coverUrl)
        } else {
            item.contentUri?.let { container.thumbnails.load(item.id, it, false) }
        }
    }

    // 提取封面主色并压低饱和度做极低浓度光晕（零额外 Palette 依赖）
    val ambientGlow = remember(coverBitmap) { extractMutedAmbientColor(coverBitmap) }

    BackHandler(enabled = !inPip) { onClose() }

    Column(
        Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(ambientGlow, Color(0xFF0A0B0E)),
                    radius = 960f,
                ),
            )
            .then(if (inPip) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()),
    ) {
        // 顶栏（PiP 模式下彻底隐藏）：左 ⌄ 收起回迷你条 · 中标题与静默徽标 · 右 ⋮ 更多菜单
        if (!inPip) {
            val extBadge = item.fileName.substringAfterLast('.', "").uppercase().takeIf { it.length in 2..4 }
            val localBadge = stringResource(R.string.aim_badge_local)
            val audioBadge = stringResource(R.string.aim_badge_audio)
            val videoBadge = stringResource(R.string.aim_badge_video)
            val transcribedBadge = stringResource(R.string.aim_badge_transcribed)
            val badges = buildList {
                if (item.id > 0L) add(localBadge)
                if (isAudio) add(audioBadge) else if (extBadge != null) add(extBadge) else add(videoBadge)
                if (hasTranscript) add(transcribedBadge)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_chevron_down, stringResource(R.string.aim_player_minimize_cd), tint = Color(0xFFF4F3EF)) {
                    SiftkeepHaptics.tick(view)
                    onClose()
                }
                Spacer(Modifier.width(6.dp))
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        item.fileName.substringBeforeLast('.').ifBlank { item.fileName },
                        color = Color(0xFFF4F3EF),
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        badges.forEach { badge ->
                            Text(
                                badge,
                                color = Color(0xB8F4F3EF),
                                fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0x1FFFFFFF))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                CircleIconButton(R.drawable.ic_more_vert, stringResource(R.string.aim_more_options_cd), tint = Color(0xFFF4F3EF)) {
                    SiftkeepHaptics.tick(view)
                    showMoreSheet = true
                }
            }
            state.missingTrackHint?.let { hint ->
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0x33FFFFFF))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        hint,
                        color = Color(0xFFF4F3EF),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 画面区：按视频真实 aspectRatio 居中留黑边等比渲染；纯音频为居中封面唱片卡片
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(if (isAudio) Color.Transparent else Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (isAudio) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val bmp = coverBitmap
                    Box(
                        Modifier
                            .size(196.dp)
                            .clip(RoundedCornerShape(XiuRadius.Card))
                            .background(Color(0xFF131519))
                            .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(XiuRadius.Card)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = item.fileName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Image(
                                painter = painterResource(R.drawable.cover_audio_disc),
                                contentDescription = item.fileName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    if (!inPip) {
                        Spacer(Modifier.height(16.dp))
                        Text(stringResource(R.string.aim_player_bg_audio_hint), color = Color(0xFF9A9DA4), fontSize = 12.sp)
                    }
                }
            } else {
                // 多条目队列启用抖音式 VerticalPager 上下滑动连播（上滑下一条 / 下滑上一条），单条直接等比 FIT 渲染
                val containerMaxW = maxWidth
                val containerMaxH = maxHeight
                val useVerticalPager = state.queue.size > 1 && !inPip
                if (useVerticalPager) {
                    val pagerState = rememberPagerState(
                        initialPage = state.queueIndex.coerceIn(0, state.queue.lastIndex),
                        pageCount = { state.queue.size },
                    )
                    LaunchedEffect(state.queueIndex, state.queue.size) {
                        val target = state.queueIndex.coerceIn(0, state.queue.lastIndex)
                        if (pagerState.currentPage != target) {
                            pagerState.scrollToPage(target)
                        }
                    }
                    LaunchedEffect(pagerState.settledPage) {
                        if (pagerState.settledPage != state.queueIndex && pagerState.settledPage in state.queue.indices) {
                            SiftkeepHaptics.tick(view)
                            player.playAtQueueIndex(pagerState.settledPage)
                        }
                    }
                    VerticalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (page == state.queueIndex) {
                                VideoTextureFitSurface(
                                    itemId = item.id,
                                    videoWidth = state.videoWidth,
                                    videoHeight = state.videoHeight,
                                    maxW = containerMaxW,
                                    maxH = containerMaxH,
                                    player = player,
                                )
                            } else {
                                Text(
                                    state.queue.getOrNull(page)?.fileName.orEmpty(),
                                    color = Color(0x88F4F3EF),
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 24.dp),
                                )
                            }
                        }
                    }
                } else {
                    VideoTextureFitSurface(
                        itemId = item.id,
                        videoWidth = state.videoWidth,
                        videoHeight = state.videoHeight,
                        maxW = containerMaxW,
                        maxH = containerMaxH,
                        player = player,
                    )
                }
            }

            if (!inPip) {
                val errMsg = state.error?.let { ErrorFormatter.toUserMessage(it) } ?: state.previewBlackoutHint
                if (errMsg != null) {
                    Column(
                        Modifier
                            .padding(24.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xE616181D))
                            .border(0.5.dp, Color(0x26FFFFFF), RoundedCornerShape(20.dp))
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            errMsg,
                            color = Color(0xFFF4F3EF),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        if (item.id == -1L && item.url.startsWith("http")) {
                            Spacer(Modifier.height(12.dp))
                            PillButton(stringResource(R.string.aim_save_and_play), filled = true) {
                                container.downloads.enqueue(
                                    com.bx.xiutanmu.core.download.DownloadRequest(
                                        url = item.url,
                                        fileName = item.fileName,
                                        mimeType = item.mimeType,
                                        kind = if (isAudio) com.bx.xiutanmu.core.sniffer.MediaKind.AUDIO else com.bx.xiutanmu.core.sniffer.MediaKind.VIDEO,
                                        referer = state.previewHeaders["Referer"] ?: item.url,
                                        coverUrl = state.coverUrl,
                                        headers = state.previewHeaders,
                                    ),
                                )
                                onClose()
                            }
                        }
                    }
                }
            }
        }

        // 控制区（PiP 模式下彻底隐藏，高频控制全置下半屏拇指区）
        if (!inPip) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                val dur = state.durationMs.coerceAtLeast(1L)
                val fraction = (state.positionMs.toFloat() / dur).coerceIn(0f, 1f)
                // 极简细进度条：拖动时微膨起 + 经过整分钟刻度触发轻触感
                ThinSeekBar(
                    fraction = fraction,
                    durationMs = dur,
                    onMinuteTick = { SiftkeepHaptics.tick(view) },
                    onSeek = { f -> player.seekTo((f * dur).toLong()) },
                )
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        formatDuration(state.positionMs / 1000.0) ?: "00:00",
                        color = Color(0xFF989EA8),
                        fontSize = 11.sp,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Text(
                        formatDuration(state.durationMs / 1000.0) ?: "00:00",
                        color = Color(0xFF989EA8),
                        fontSize = 11.sp,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.height(14.dp))
                // 底部精简一行 5 个主控图标：顺序/随机 · 上一条 · 大圆主播放/暂停键 · 下一条 · 队列
                val hasMulti = state.queue.size > 1
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 1. 顺序 / 随机 / 循环模式
                    val modeIcon = if (state.playMode == com.bx.xiutanmu.core.audio.PlayMode.SHUFFLE) {
                        R.drawable.ic_shuffle
                    } else {
                        R.drawable.ic_repeat
                    }
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                val nextMode = player.togglePlayMode()
                                context.toast(context.getString(R.string.aim_play_mode_toast, context.getString(playModeLabelRes(nextMode))))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        XiuIcon(
                            res = modeIcon,
                            size = 20.dp,
                            tint = if (state.playMode == com.bx.xiutanmu.core.audio.PlayMode.SEQUENTIAL) Color(0x99F4F3EF) else Color(0xFFF4F3EF),
                            contentDescription = stringResource(playModeLabelRes(state.playMode)),
                        )
                        if (state.playMode == com.bx.xiutanmu.core.audio.PlayMode.REPEAT_ONE) {
                            Text(
                                "1",
                                color = Color(0xFFF4F3EF),
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 9.dp, bottom = 8.dp),
                            )
                        }
                    }

                    // 2. 上一条
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = hasMulti) {
                                SiftkeepHaptics.tick(view)
                                player.prev()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        XiuIcon(
                            res = R.drawable.ic_skip_prev,
                            size = 22.dp,
                            tint = if (hasMulti) Color(0xFFF4F3EF) else Color(0x44F4F3EF),
                            contentDescription = stringResource(R.string.aim_player_prev_cd),
                        )
                    }

                    // 3. 大圆主播放/暂停键
                    Box(
                        Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF4F3EF))
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                player.togglePlayPause()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        XiuIcon(
                            res = if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                            size = 24.dp,
                            tint = Color(0xFF0A0B0E),
                            contentDescription = stringResource(if (state.isPlaying) R.string.aim_pause else R.string.aim_play),
                        )
                    }

                    // 4. 下一条
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = hasMulti) {
                                SiftkeepHaptics.tick(view)
                                player.next()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        XiuIcon(
                            res = R.drawable.ic_skip_next,
                            size = 22.dp,
                            tint = if (hasMulti) Color(0xFFF4F3EF) else Color(0x44F4F3EF),
                            contentDescription = stringResource(R.string.aim_player_next_cd),
                        )
                    }

                    // 5. 队列
                    Box(
                        Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                showQueueSheet = true
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        XiuIcon(
                            res = R.drawable.ic_queue,
                            size = 20.dp,
                            tint = if (state.queue.isNotEmpty()) Color(0xFFF4F3EF) else Color(0x88F4F3EF),
                            contentDescription = stringResource(R.string.aim_player_queue_cd),
                        )
                        if (state.queue.size > 1) {
                            Text(
                                "${state.queue.size}",
                                color = Color(0xCCF4F3EF),
                                fontSize = 8.5.sp,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // 顶栏右上角 ⋮ 更多选项菜单（收进倍速、定时、问画面、摘要、小窗、外部打开、关闭播放器）
    if (showMoreSheet && !inPip) {
        val sheetP = com.bx.xiutanmu.ui.theme.Xiu.palette
        val sleepLabel = when {
            state.sleepAfterCurrent -> stringResource(R.string.aim_sleep_status_after_current)
            state.sleepRemainingSec > 0 -> stringResource(R.string.aim_sleep_status_countdown, state.sleepRemainingSec / 60, state.sleepRemainingSec % 60)
            state.sleepRemainingMin > 0 -> stringResource(R.string.aim_sleep_status_minutes, state.sleepRemainingMin)
            else -> stringResource(R.string.aim_tile_sleep)
        }
        XiuBottomSheet(onDismiss = { showMoreSheet = false }, title = stringResource(R.string.aim_player_options_title)) {
            Text(stringResource(R.string.aim_playback_speed), color = sheetP.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SPEEDS.forEach { spd ->
                    PillButton(
                        text = "${spd}x",
                        filled = state.speed == spd,
                        modifier = Modifier.weight(1f),
                    ) {
                        SiftkeepHaptics.tick(view)
                        player.setSpeed(spd)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SheetAction(sleepLabel) {
                showMoreSheet = false
                showSleepDialog = true
            }
            if (!isAudio) {
                SheetAction(stringResource(R.string.aim_ask_video_frame)) {
                    showMoreSheet = false
                    showVisionSheet = true
                }
            }
            SheetAction(stringResource(R.string.aim_ai_summary_transcript)) {
                showMoreSheet = false
                loadSubtitleSummary()
            }
            if (!isAudio) {
                SheetAction(stringResource(R.string.aim_pip_mode)) {
                    showMoreSheet = false
                    val act = context as? Activity
                    val ratio = clampPipRatio(state.videoWidth, state.videoHeight)
                    runCatching {
                        act?.enterPictureInPictureMode(
                            PictureInPictureParams.Builder().setAspectRatio(ratio).build(),
                        )
                    }
                }
            }
            if (item.contentUri != null) {
                SheetAction(stringResource(R.string.aim_open_external_player)) {
                    showMoreSheet = false
                    ExternalShare.openFile(context, Uri.parse(item.contentUri), item.mimeType)
                }
            }
            SheetAction(stringResource(R.string.aim_close_player_stop)) {
                showMoreSheet = false
                onHardClose()
            }
        }
    }

    if (showSummarySheet && !inPip) {
        val sheetP = com.bx.xiutanmu.ui.theme.Xiu.palette
        val sourceUrl = item.referer?.takeIf { it.startsWith("http") } ?: item.url.takeIf { it.startsWith("http") }
        XiuBottomSheet(onDismiss = { showSummarySheet = false }, title = stringResource(R.string.aim_ai_distill_chapters)) {
            val tabLabels = listOf(
                stringResource(R.string.aim_tab_transcript),
                stringResource(R.string.aim_style_study),
                stringResource(R.string.aim_style_meeting),
                stringResource(R.string.aim_style_idea),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                tabLabels.forEachIndexed { idx, label ->
                    PillButton(label, filled = summaryTab == idx, modifier = Modifier.weight(1f)) {
                        SiftkeepHaptics.tick(view)
                        summaryTab = idx
                        if (idx == 0) {
                            loadTranscriptOnly(forceRefresh = false)
                        } else {
                            val st = com.bx.xiutanmu.core.ai.DistillStyle.entries[idx - 1]
                            distillStyle = st
                            loadSubtitleSummary(forceRefresh = knowledgeResult != null && distillStyle != st, style = st)
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            when {
                summaryLoading -> {
                    Text(
                        summaryProgress.ifBlank { stringResource(R.string.aim_distill_loading_default) },
                        color = sheetP.inkSecondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(12.dp))
                }
                summaryError != null -> {
                    Text(summaryError!!, color = sheetP.ink, fontSize = 13.sp, lineHeight = 20.sp)
                    if (summaryReasonCode.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.aim_diag_code, summaryReasonCode),
                            color = sheetP.inkMuted,
                            fontSize = 10.5.sp,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (summaryNeedsPlugins) {
                            PillButton(stringResource(R.string.aim_go_plugin_center_download), filled = true) {
                                showSummarySheet = false
                                container.pendingOpenPlugins.value = true
                            }
                        } else if (summaryNeedsSettings) {
                            PillButton(stringResource(R.string.aim_go_configure_settings), filled = true) {
                                showSummarySheet = false
                                container.pendingOpenSettings.value = true
                            }
                        }
                        PillButton(stringResource(R.string.aim_retry), filled = !summaryNeedsSettings && !summaryNeedsPlugins) {
                            if (summaryTab == 0) loadTranscriptOnly(forceRefresh = true)
                            else loadSubtitleSummary(forceRefresh = true, forceReExtract = true)
                        }
                        if (sourceUrl != null) {
                            PillButton(stringResource(R.string.aim_open_in_browser)) {
                                showSummarySheet = false
                                container.pendingLink.value = sourceUrl
                                onClose()
                            }
                        }
                    }
                }
                summaryTab == 0 -> {
                    val tr = cachedTranscript ?: knowledgeResult?.transcript.orEmpty()
                    if (tr.isBlank()) {
                        PillButton(stringResource(R.string.aim_start_extract_transcript), filled = true) { loadTranscriptOnly(forceRefresh = false) }
                    } else {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                                tr.lineSequence().filter { it.isNotBlank() }.forEach { line ->
                                    val stampMatch = Regex("""\[(\d{1,2}):(\d{2})(?::(\d{2}))?]""").find(line)
                                    val jumpSec = stampMatch?.let { m ->
                                        val a = m.groupValues[1].toIntOrNull() ?: 0
                                        val b = m.groupValues[2].toIntOrNull() ?: 0
                                        val c = m.groupValues[3].toIntOrNull()
                                        if (c != null) a * 3600 + b * 60 + c else a * 60 + b
                                    }
                                    Text(
                                        text = line.trim(),
                                        color = sheetP.ink,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .then(
                                                if (jumpSec != null) {
                                                    Modifier.clickable {
                                                        SiftkeepHaptics.tick(view)
                                                        player.seekTo(jumpSec * 1000L)
                                                        showSummarySheet = false
                                                    }
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .padding(vertical = 4.dp, horizontal = 4.dp),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.aim_retranscribe)) { loadTranscriptOnly(forceRefresh = true) }
                            Spacer(Modifier.weight(1f))
                            PillButton(stringResource(R.string.aim_copy_full_text), filled = true) {
                                SiftkeepHaptics.tick(view)
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(tr))
                                context.toast(context.getString(R.string.aim_copied_full_transcript))
                            }
                        }
                    }
                }
                knowledgeResult != null -> {
                    val sr = knowledgeResult!!
                    androidx.compose.foundation.text.selection.SelectionContainer {
                    Column(Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        if (sr.oneLiner.isNotBlank()) {
                            Text(stringResource(R.string.aim_section_one_liner), color = sheetP.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(3.dp))
                            Text(sr.oneLiner, color = sheetP.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                            Spacer(Modifier.height(10.dp))
                        }
                        if (sr.bullets.isNotEmpty()) {
                            Text(stringResource(R.string.aim_section_bullets), color = sheetP.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            sr.bullets.forEach { b ->
                                Text("· $b", color = sheetP.ink, fontSize = 13.sp, lineHeight = 19.sp)
                                Spacer(Modifier.height(3.dp))
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (sr.actions.isNotEmpty()) {
                            Text(stringResource(R.string.aim_section_actions), color = sheetP.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            sr.actions.forEachIndexed { idx, a ->
                                Text("${idx + 1}. $a", color = sheetP.ink, fontSize = 13.sp, lineHeight = 19.sp)
                                Spacer(Modifier.height(3.dp))
                            }
                            Spacer(Modifier.height(8.dp))
                        }
                        if (sr.chapters.isNotEmpty()) {
                            Text(stringResource(R.string.aim_section_chapters_jump), color = sheetP.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.height(4.dp))
                            sr.chapters.forEach { ch ->
                                val stamp = "%02d:%02d".format(ch.timeSec / 60, ch.timeSec % 60)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable {
                                            SiftkeepHaptics.tick(view)
                                            player.seekTo(ch.timeSec * 1000L)
                                            showSummarySheet = false
                                        }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stamp, color = sheetP.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.width(10.dp))
                                    Text(ch.label, color = sheetP.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(stringResource(R.string.aim_copy)) {
                            SiftkeepHaptics.tick(view)
                            val copyText = buildString {
                                append(item.fileName).append("\n\n")
                                if (sr.oneLiner.isNotBlank()) {
                                    append(context.getString(R.string.aim_copy_label_conclusion)).append(sr.oneLiner).append("\n\n")
                                }
                                if (sr.bullets.isNotEmpty()) {
                                    append(context.getString(R.string.aim_copy_label_bullets))
                                    sr.bullets.forEach { append("• ").append(it).append('\n') }
                                    append('\n')
                                }
                                if (sr.actions.isNotEmpty()) {
                                    append(context.getString(R.string.aim_copy_label_actions))
                                    sr.actions.forEachIndexed { i, a -> append("${i + 1}. $a\n") }
                                    append('\n')
                                }
                                if (sr.chapters.isNotEmpty()) {
                                    append(context.getString(R.string.aim_copy_label_chapters))
                                    sr.chapters.forEach { ch ->
                                        append("[%02d:%02d] %s\n".format(ch.timeSec / 60, ch.timeSec % 60, ch.label))
                                    }
                                }
                            }.trim()
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(copyText))
                            context.toast(context.getString(R.string.aim_copied_distill_result))
                        }
                        PillButton(stringResource(R.string.aim_redistill)) { loadSubtitleSummary(forceRefresh = true) }
                        Spacer(Modifier.weight(1f))
                        PillButton(stringResource(R.string.aim_ask_ai_followup), filled = true) {
                            showSummarySheet = false
                            val ctxPrompt = buildString {
                                append(context.getString(R.string.aim_player_followup_header, item.fileName))
                                if (sr.oneLiner.isNotBlank()) append(context.getString(R.string.aim_player_followup_conclusion, sr.oneLiner))
                                if (sr.transcript.isNotBlank()) append(context.getString(R.string.aim_player_followup_transcript, sr.transcript.take(1800)))
                                append(context.getString(R.string.aim_player_followup_footer))
                            }
                            container.pendingAiPrompt.value = ctxPrompt
                        }
                    }
                }
            }
        }
    }

    if (showVisionSheet && !inPip) {
        val sheetP = com.bx.xiutanmu.ui.theme.Xiu.palette
        // 「分析中…」锁定防误触关闭
        XiuBottomSheet(
            onDismiss = { if (!visionLoading) showVisionSheet = false },
            title = stringResource(R.string.aim_vision_sheet_title),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.aim_vision_mode_current), filled = visionMode == "current", enabled = !visionLoading, modifier = Modifier.weight(1f)) {
                    visionMode = "current"
                }
                PillButton(stringResource(R.string.aim_vision_mode_full), filled = visionMode == "full", enabled = !visionLoading, modifier = Modifier.weight(1f)) {
                    visionMode = "full"
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(if (visionMode == "current") R.string.aim_vision_desc_current else R.string.aim_vision_desc_full),
                color = sheetP.inkSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(8.dp))
            XiuTextField(
                value = visionQuestion,
                onValueChange = { if (!visionLoading) visionQuestion = it },
                label = stringResource(R.string.aim_vision_question_label),
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    stringResource(if (visionLoading) R.string.aim_analyzing else R.string.aim_start_analyze),
                    filled = true,
                    enabled = !visionLoading,
                    modifier = Modifier.weight(1f),
                ) { runVisionAsk() }
                if (visionNeedsSettings && !visionLoading) {
                    PillButton(stringResource(R.string.aim_go_configure_vlm)) {
                        showVisionSheet = false
                        container.pendingOpenSettings.value = true
                    }
                }
            }
            visionError?.let { err ->
                Spacer(Modifier.height(10.dp))
                Text(err, color = sheetP.ink, fontSize = 12.5.sp, lineHeight = 18.sp)
            }
            visionAnswer?.let { ans ->
                val renderedVision = remember(ans) { com.bx.xiutanmu.ui.mine.parseSimpleMarkdown(ans) }
                Spacer(Modifier.height(12.dp))
                Column(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Text(renderedVision, color = sheetP.ink, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    PillButton(stringResource(R.string.aim_copy)) {
                        SiftkeepHaptics.tick(view)
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(renderedVision.text))
                        context.toast(context.getString(R.string.aim_copied_analysis_result))
                    }
                    PillButton(stringResource(R.string.aim_go_ai_followup_vision), filled = true) {
                        showVisionSheet = false
                        val q = visionQuestion.ifBlank { context.getString(R.string.aim_vision_default_question) }
                        container.pendingAiPrompt.value =
                            context.getString(R.string.aim_vision_followup_prompt, item.fileName, q, renderedVision.text)
                    }
                }
            }
        }
    }

    if (showSleepDialog && !inPip) {
        var customMin by remember { mutableStateOf("") }
        XiuBottomSheet(onDismiss = { showSleepDialog = false }, title = stringResource(R.string.aim_tile_sleep)) {
            SheetAction(stringResource(R.string.aim_sleep_off)) { player.setSleepTimer(0); showSleepDialog = false }
            SheetAction(stringResource(R.string.aim_sleep_after_current_long)) { player.setSleepAfterCurrent(); showSleepDialog = false }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SLEEP_PRESETS.take(3).forEach { m ->
                    PillButton(stringResource(R.string.aim_minutes_short, m)) { SiftkeepHaptics.tick(view); player.setSleepTimer(m); showSleepDialog = false }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SLEEP_PRESETS.drop(3).forEach { m ->
                    PillButton(stringResource(R.string.aim_minutes_short, m)) { SiftkeepHaptics.tick(view); player.setSleepTimer(m); showSleepDialog = false }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    XiuTextField(customMin, { customMin = it.filter(Char::isDigit) }, stringResource(R.string.aim_sleep_custom_minutes), KeyboardType.Number)
                }
                PillButton(stringResource(R.string.aim_confirm), filled = true) {
                    val m = customMin.toIntOrNull()?.coerceIn(1, 600) ?: return@PillButton
                    SiftkeepHaptics.confirm(view)
                    player.setSleepTimer(m)
                    showSleepDialog = false
                }
            }
        }
    }
    if (showQueueSheet && !inPip) {
        val sheetP = com.bx.xiutanmu.ui.theme.Xiu.palette
        val currentPlayModeLabel = stringResource(playModeLabelRes(state.playMode))
        XiuBottomSheet(
            onDismiss = { showQueueSheet = false },
            title = stringResource(R.string.aim_queue_sheet_title, state.queue.size, currentPlayModeLabel),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                state.queue.forEachIndexed { idx, qItem ->
                    val isCurrent = idx == state.queueIndex
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isCurrent) sheetP.surfaceMuted else Color.Transparent)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                player.playAtQueueIndex(idx)
                            }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (isCurrent) "▶" else "${idx + 1}",
                            color = if (isCurrent) sheetP.ink else sheetP.inkMuted,
                            fontSize = 11.sp,
                            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(24.dp),
                        )
                        Text(
                            qItem.fileName,
                            color = sheetP.ink,
                            fontSize = 13.sp,
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (idx > 0) {
                            Text(
                                "↑",
                                color = sheetP.inkSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.clickable { player.moveQueueItem(idx, idx - 1) }.padding(horizontal = 6.dp),
                            )
                        }
                        if (idx < state.queue.lastIndex) {
                            Text(
                                "↓",
                                color = sheetP.inkSecondary,
                                fontSize = 13.sp,
                                modifier = Modifier.clickable { player.moveQueueItem(idx, idx + 1) }.padding(horizontal = 6.dp),
                            )
                        }
                        if (state.queue.size > 1) {
                            Text(
                                "×",
                                color = sheetP.inkSecondary,
                                fontSize = 14.sp,
                                modifier = Modifier.clickable { player.removeFromQueue(idx) }.padding(horizontal = 6.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.aim_switch_play_mode, currentPlayModeLabel), modifier = Modifier.weight(1f)) {
                    SiftkeepHaptics.tick(view)
                    player.togglePlayMode()
                }
                PillButton(stringResource(R.string.aim_close), filled = true) { showQueueSheet = false }
            }
        }
    }
}

/**
 * 严格等比 FIT 的 TextureView 视频画布：
 * - 按真实 videoWidth / videoHeight 居中留黑边等比缩放，严禁拉伸变形；
 * - 切集时通过 key(itemId) 与 SurfaceTextureListener 自动解绑旧帧并重绑新 MediaPlayer，彻底根治画面停在上一条。
 */
@Composable
private fun VideoTextureFitSurface(
    itemId: Long,
    videoWidth: Int,
    videoHeight: Int,
    maxW: androidx.compose.ui.unit.Dp,
    maxH: androidx.compose.ui.unit.Dp,
    player: NativePlayerController,
) {
    val aspect = if (videoWidth > 0 && videoHeight > 0) {
        videoWidth.toFloat() / videoHeight.toFloat()
    } else {
        16f / 9f
    }
    val boxAspect = if (maxH.value > 0f) maxW.value / maxH.value else aspect
    val (targetW, targetH) = if (aspect > boxAspect) {
        maxW to (maxW / aspect)
    } else {
        (maxH * aspect) to maxH
    }
    androidx.compose.runtime.key(itemId) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    isOpaque = false
                    var boundSurface: Surface? = null
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                            boundSurface?.release()
                            val s = Surface(st)
                            boundSurface = s
                            player.attachOutputSurface(s)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            player.attachOutputSurface(null)
                            boundSurface?.release()
                            boundSurface = null
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
                    }
                }
            },
            modifier = Modifier.width(targetW).height(targetH),
        )
    }
}

@Composable
private fun ThinSeekBar(
    fraction: Float,
    durationMs: Long,
    onMinuteTick: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableStateOf(fraction) }
    var lastMinuteMark by remember { mutableIntStateOf(-1) }
    val displayFraction = if (dragging) dragFraction else fraction
    val trackHeight by animateDpAsState(if (dragging) 6.dp else 2.dp, label = "trackH")
    val thumbSize by animateDpAsState(if (dragging) 15.dp else 8.dp, label = "thumbSz")

    Column(Modifier.fillMaxWidth()) {
        if (dragging) {
            val previewSec = (displayFraction * durationMs) / 1000.0
            Box(Modifier.fillMaxWidth().padding(bottom = 4.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(Color(0xD916181D))
                        .padding(horizontal = 10.dp, vertical = 3.dp),
                ) {
                    Text(
                        formatDuration(previewSec) ?: "00:00",
                        color = Color(0xFFF4F3EF),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .pointerInput(durationMs) {
                    detectTapGestures { offset ->
                        if (size.width > 0) {
                            val f = (offset.x / size.width).coerceIn(0f, 1f)
                            onMinuteTick()
                            onSeek(f)
                        }
                    }
                }
                .pointerInput(durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragging = true
                            dragFraction = fraction
                            lastMinuteMark = -1
                        },
                        onDragEnd = {
                            dragging = false
                            onSeek(dragFraction)
                        },
                        onDragCancel = { dragging = false },
                    ) { change, _ ->
                        change.consume()
                        if (size.width > 0) {
                            val f = (change.position.x / size.width).coerceIn(0f, 1f)
                            dragFraction = f
                            val curMin = ((f * durationMs) / 60_000L).toInt()
                            if (lastMinuteMark >= 0 && curMin != lastMinuteMark) {
                                onMinuteTick()
                            }
                            lastMinuteMark = curMin
                            onSeek(f)
                        }
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier.fillMaxWidth().height(trackHeight).background(Color(0x33F4F3EF), CircleShape),
            )
            Box(
                Modifier.fillMaxWidth(displayFraction).height(trackHeight).background(Color(0xFFF4F3EF), CircleShape),
            )
            Box(
                Modifier
                    .padding(start = ((maxWidth - thumbSize) * displayFraction).coerceAtLeast(0.dp))
                    .size(thumbSize)
                    .background(Color(0xFFF4F3EF), CircleShape),
            )
        }
    }
}

/** 轻量像素采样提取封面主色，压低饱和度并降至 10% 低浓度做背景边缘情绪光（零第三方依赖） */
private fun extractMutedAmbientColor(bmp: Bitmap?): Color {
    if (bmp == null || bmp.width <= 0 || bmp.height <= 0) return Color(0xFF12141A)
    var rSum = 0L
    var gSum = 0L
    var bSum = 0L
    var count = 0
    val stepX = (bmp.width / 8).coerceAtLeast(1)
    val stepY = (bmp.height / 8).coerceAtLeast(1)
    var y = 0
    while (y < bmp.height) {
        var x = 0
        while (x < bmp.width) {
            val px = bmp.getPixel(x, y)
            rSum += (px shr 16) and 0xFF
            gSum += (px shr 8) and 0xFF
            bSum += px and 0xFF
            count++
            x += stepX
        }
        y += stepY
    }
    if (count == 0) return Color(0xFF12141A)
    val r = (rSum / count) / 255f
    val g = (gSum / count) / 255f
    val b = (bSum / count) / 255f
    val luma = 0.299f * r + 0.587f * g + 0.114f * b
    // 唯一动态情绪光：将饱和度压低至 10% 并融入暗房炭黑底，克制晕染
    val mr = (luma + (r - luma) * 0.12f) * 0.18f + 0.045f
    val mg = (luma + (g - luma) * 0.12f) * 0.18f + 0.048f
    val mb = (luma + (b - luma) * 0.12f) * 0.18f + 0.056f
    return Color(mr.coerceIn(0f, 1f), mg.coerceIn(0f, 1f), mb.coerceIn(0f, 1f), 1f)
}

/** 按 Android 系统 PiP 宽高比限制 clamp 在 [1/2.39, 2.39] */
private fun clampPipRatio(w: Int, h: Int): Rational {
    if (w <= 0 || h <= 0) return Rational(16, 9)
    val r = w.toDouble() / h.toDouble()
    return when {
        r > 2.39 -> Rational(239, 100)
        r < 1.0 / 2.39 -> Rational(100, 239)
        else -> Rational(w, h)
    }
}

/** 按 mediaId 持久化缓存最近一次「看视频画面问答」结果，关闭弹窗或重进播放器直接恢复 */
private object VisionAnswerCache {
    private val mem = java.util.concurrent.ConcurrentHashMap<Long, String>()

    fun get(context: android.content.Context, mediaId: Long): String? {
        if (mediaId <= 0L) return null
        mem[mediaId]?.let { return it }
        return runCatching {
            val f = java.io.File(java.io.File(context.cacheDir, "vision_cache"), "$mediaId.txt")
            if (f.exists() && f.length() > 0L) f.readText(Charsets.UTF_8).also { mem[mediaId] = it } else null
        }.getOrNull()
    }

    fun put(context: android.content.Context, mediaId: Long, answer: String) {
        if (mediaId <= 0L || answer.isBlank()) return
        mem[mediaId] = answer
        runCatching {
            val dir = java.io.File(context.cacheDir, "vision_cache").apply { mkdirs() }
            java.io.File(dir, "$mediaId.txt").writeText(answer, Charsets.UTF_8)
        }
    }
}
