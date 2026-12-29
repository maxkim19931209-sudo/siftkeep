package com.bx.xiutanmu.ui.mine

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.echo.DailyEchoRepository
import com.bx.xiutanmu.core.echo.EchoRange
import com.bx.xiutanmu.core.echo.EchoStats
import com.bx.xiutanmu.core.echo.EchoTone
import com.bx.xiutanmu.core.echo.StoryAtmospherePalette
import com.bx.xiutanmu.core.echo.StoryAtmospherePreset
import com.bx.xiutanmu.core.echo.StoryDeckEngine
import com.bx.xiutanmu.core.echo.StoryPosterRenderer
import com.bx.xiutanmu.core.echo.StoryQuoteSource
import com.bx.xiutanmu.core.echo.StorySlide
import com.bx.xiutanmu.core.storage.LibrarySearchEngine
import com.bx.xiutanmu.core.storage.SidecarMetadataWriter
import com.bx.xiutanmu.core.storage.SmartFolderEngine
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.library.ImageViewerOverlay
import com.bx.xiutanmu.ui.library.TextBookReaderOverlay
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.absoluteValue
import kotlin.math.cos
import kotlin.math.sin

/** 本地化格式化沉浸时长（保持跨页面调用兼容） */
@Composable
internal fun formatEchoDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return stringResource(R.string.mvp_dur_zero)
    val hours = totalSeconds / 3600L
    val mins = (totalSeconds % 3600L) / 60L
    return when {
        hours > 0L && mins > 0L -> stringResource(R.string.mvp_dur_hm, hours, mins)
        hours > 0L -> stringResource(R.string.mvp_dur_h, hours)
        mins > 0L -> stringResource(R.string.mvp_dur_m, mins)
        else -> stringResource(R.string.mvp_dur_s, totalSeconds)
    }
}

@Composable
private fun storyRangeLabel(range: EchoRange): String = when (range) {
    EchoRange.WEEK -> stringResource(R.string.mvp_echo_range_week)
    EchoRange.MONTH -> stringResource(R.string.mvp_echo_range_month)
    EchoRange.YEAR -> stringResource(R.string.mvp_echo_range_year)
    EchoRange.YESTERDAY -> stringResource(R.string.mvp_echo_range_yesterday)
}

/**
 * 澄镜 · 阶段/年度回响故事（Story Deck）：
 * - 100% 本地零追踪统计，严格排除回收站与加密保险箱；
 * - 全屏 HorizontalPager 9:16 视觉海报体验，所见即所得直接导出同构 1080×1920 高清海报；
 * - 周期精简为「本周 / 本月 / 今年」，无数据自动跳过对应页，空周期仅展示「待拆封」封面并隐藏分享按钮。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyEchoOverlay(
    container: AppContainer,
    companionDays: Long,
    onPlayItem: ((DownloadEntity) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEn = remember { Locale.getDefault().language.startsWith("en", ignoreCase = true) }

    BackHandler(onBack = onClose)

    // 精选周期：默认停在「本周」，不再默认停在容易全 0 的「昨日」
    var selectedRange by remember { mutableStateOf(EchoRange.WEEK) }
    // 手动氛围色盘覆盖（null = 随每页主题与主角封面动态取色自动浸染）
    var presetOverride by remember { mutableStateOf<StoryAtmospherePreset?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }

    val statsFlow = remember(selectedRange) { container.dailyEcho.observeStats(selectedRange) }
    val stats by statsFlow.collectAsState(
        initial = EchoStats(
            range = selectedRange,
            startDate = "",
            endDate = "",
            totalDurationSeconds = 0L,
            totalEvents = 0,
            videoCount = 0,
            audioCount = 0,
            documentCount = 0,
            noteCount = 0,
            aiActionCount = 0,
            mutedPopupsCount = 0,
            topReplayedTitle = null,
            topReplayedCount = 0,
            latestActiveTime = null,
            activeDaysCount = 0,
        ),
    )

    // 读取库内有效记录与知识缓存（硬性排除回收站与加密保险箱）
    val allRecords by container.downloads.records.collectAsState(initial = emptyList())
    val activeRecords = remember(allRecords) {
        allRecords.filter { it.deletedAtMs == 0L && !LibrarySearchEngine.isVaultRecord(it) }
    }
    val allKnowledge by container.database.mediaKnowledgeDao().observeAll().collectAsState(initial = emptyList())
    val knowledgeMap = remember(allKnowledge) { allKnowledge.associateBy { it.downloadId } }

    // 异步读取非保险箱 .meta.md 高亮与知识缓存高亮，供「你划下的光」金句书摘页使用
    var storyQuotes by remember { mutableStateOf<List<StoryQuoteSource>>(emptyList()) }
    LaunchedEffect(activeRecords, allKnowledge) {
        storyQuotes = withContext(Dispatchers.IO) {
            val out = ArrayList<StoryQuoteSource>()
            val recById = activeRecords.associateBy { it.id }

            // 1. 优先读取最近 6 篇活跃文档的本地 .meta.md 高亮原句
            val docCandidates = activeRecords
                .filter { rec ->
                    val lower = rec.fileName.lowercase(Locale.US)
                    rec.kind == "NOTE" || rec.kind == "DOCUMENT" ||
                        lower.endsWith(".md") || lower.endsWith(".docx") || lower.endsWith(".txt")
                }
                .sortedByDescending { it.lastPlayedAt.coerceAtLeast(it.createdAt) }
                .take(6)

            for (doc in docCandidates) {
                val entries = runCatching {
                    SidecarMetadataWriter.readHighlightsForRecord(context, doc, container.smartFolders)
                }.getOrDefault(emptyList())
                for (h in entries) {
                    out += StoryQuoteSource(
                        quote = h.quote,
                        sourceTitle = doc.fileName,
                        chapterTitle = h.chapterTitle,
                        note = h.note,
                        downloadId = doc.id,
                    )
                }
            }

            // 2. 补充 Room media_knowledge 中同步过的非保险箱高亮
            allKnowledge
                .asSequence()
                .sortedByDescending { it.updatedAt }
                .forEach { k ->
                    val rec = recById[k.downloadId] ?: return@forEach
                    val hs = LibrarySearchEngine.extractHighlights(k.summaryJson, null)
                    hs.forEach { raw ->
                        out += StoryQuoteSource(
                            quote = raw,
                            sourceTitle = rec.fileName,
                            downloadId = rec.id,
                        )
                    }
                }
            out
        }
    }

    val commentKeyDate = "${selectedRange.name.lowercase()}_${stats.endDate}"
    val cachedComment by remember(commentKeyDate) {
        container.dailyEcho.observeCachedComment(commentKeyDate)
    }.collectAsState(initial = null)

    val aiEnabled by container.settings.aiEnabled.collectAsState(initial = false)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsState(initial = "")
    val aiModel by container.settings.aiModel.collectAsState(initial = "")
    val autoAiComment by container.settings.echoAutoAiComment.collectAsState(initial = false)
    val morningNotify by container.settings.echoMorningNotify.collectAsState(initial = false)

    var generatingAi by remember { mutableStateOf(false) }
    var aiErrorHint by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf(false) }
    var storyToastMessage by remember { mutableStateOf<String?>(null) }
    var previewBookRecord by remember { mutableStateOf<DownloadEntity?>(null) }
    var previewImageRecord by remember { mutableStateOf<DownloadEntity?>(null) }

    LaunchedEffect(storyToastMessage) {
        if (storyToastMessage != null) {
            delay(2300L)
            storyToastMessage = null
        }
    }

    fun resolveRecord(itemId: Long, rawTitle: String?): DownloadEntity? {
        if (itemId > 0L) {
            activeRecords.firstOrNull { it.id == itemId }?.let { return it }
        }
        val cleanTarget = rawTitle?.let { DailyEchoRepository.stripFileExtension(it) }?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
            ?: return null
        return activeRecords.firstOrNull { rec ->
            DailyEchoRepository.stripFileExtension(rec.fileName).lowercase(Locale.US) == cleanTarget
        }
    }

    fun openLibraryRecord(rec: DownloadEntity?) {
        if (rec == null) {
            storyToastMessage = context.getString(R.string.mvp_echo_item_not_found)
            return
        }
        val nameLower = rec.fileName.lowercase(Locale.US)
        val isMedia = rec.kind == "VIDEO" || rec.kind == "AUDIO" ||
            rec.mimeType.startsWith("video/") || rec.mimeType.startsWith("audio/")
        val isTextOrDocx = rec.kind == "NOTE" || rec.mimeType.startsWith("text/") ||
            nameLower.endsWith(".md") || nameLower.endsWith(".txt") ||
            nameLower.endsWith(".docx") || rec.mimeType.contains("wordprocessingml", true)
        val isImage = SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)

        when {
            isMedia && onPlayItem != null -> onPlayItem(rec)
            isTextOrDocx -> previewBookRecord = rec
            isImage && !rec.contentUri.isNullOrBlank() -> previewImageRecord = rec
            !rec.contentUri.isNullOrBlank() -> {
                ExternalShare.openFile(context, Uri.parse(rec.contentUri), rec.mimeType.ifBlank { "*/*" })
            }
            else -> storyToastMessage = context.getString(R.string.mvp_echo_item_not_found)
        }
    }

    // 异步加载「陪伴之最」封面缩略图，用于主角页展示与动态提取主色整屏浸染
    val topRecord = remember(stats.topReplayedItemId, stats.topReplayedTitle, activeRecords) {
        resolveRecord(stats.topReplayedItemId, stats.topReplayedTitle)
    }
    var topCoverBitmap by remember(topRecord?.id, topRecord?.contentUri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(topRecord?.id, topRecord?.contentUri) {
        topCoverBitmap = withContext(Dispatchers.IO) {
            val rec = topRecord ?: return@withContext null
            val uri = rec.contentUri?.takeIf { it.isNotBlank() } ?: return@withContext null
            val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
            val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
            val isImage = SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)
            val isVideo = rec.kind == "VIDEO" || rec.mimeType.startsWith("video/")
            if (isVideo || isAudio || isPdf || isImage) {
                container.thumbnails.load(rec.id, uri, isAudio = isAudio, isPdf = isPdf, isImage = isImage)
            } else {
                null
            }
        }
    }

    // 构建动态 Story Deck（自动跳过无真实数据的页面）
    val slides = remember(stats, companionDays, storyQuotes, cachedComment?.comment, isEn) {
        StoryDeckEngine.buildDeck(
            stats = stats,
            companionDays = companionDays,
            quotes = storyQuotes,
            cachedAiReflection = cachedComment?.comment,
            isEn = isEn,
        )
    }

    // 解析每一页的实际氛围色盘（P2 优先从封面缩略图动态取主色做浸染，并受 WCAG 对比度安全兜底）
    val dynamicTopPalette = remember(topCoverBitmap, stats.topReplayedItemType) {
        val fallbackPreset = when (DailyEchoRepository.toneForItemType(stats.topReplayedItemType)) {
            EchoTone.SLATE -> StoryAtmospherePreset.DEEP_SEA
            EchoTone.SAGE -> StoryAtmospherePreset.MOSS_DARK
            EchoTone.AMBER -> StoryAtmospherePreset.TERRACOTTA
            EchoTone.NEUTRAL -> StoryAtmospherePreset.OBSIDIAN
        }
        StoryPosterRenderer.extractDynamicPaletteFromBitmap(
            cover = topCoverBitmap,
            fallback = StoryDeckEngine.paletteOf(fallbackPreset),
        )
    }

    fun resolvePaletteForSlide(slide: StorySlide): StoryAtmospherePalette {
        val manual = presetOverride
        if (manual != null) return StoryDeckEngine.paletteOf(manual)
        if (slide is StorySlide.TopCompanion && topCoverBitmap != null) {
            return dynamicTopPalette
        }
        return StoryDeckEngine.paletteOf(slide.defaultPreset)
    }

    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size.coerceAtLeast(1) })
    // 切换周期时平滑回到第 1 页
    LaunchedEffect(selectedRange, slides.size) {
        if (pagerState.currentPage >= slides.size) {
            pagerState.scrollToPage(0)
        }
    }

    val currentSlide = slides.getOrElse(pagerState.currentPage) { slides.first() }
    val activePalette = resolvePaletteForSlide(currentSlide)
    val selectedRangeLabel = storyRangeLabel(selectedRange)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(activePalette.bgTop)),
    ) {
        // 全屏 9:16 Story 翻页主体
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val slide = slides[page]
            val slidePalette = resolvePaletteForSlide(slide)
            val pageOffset = ((pagerState.currentPage - page) + pagerState.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
            val scale = 1f - 0.05f * pageOffset
            val alpha = 1f - 0.35f * pageOffset

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(slides.size, page) {
                        detectTapGestures { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val yRatio = offset.y / size.height.toFloat().coerceAtLeast(1f)
                            // 避开顶栏与底部按钮操作区
                            if (yRatio in 0.16f..0.82f) {
                                if (offset.x < w * 0.28f && page > 0) {
                                    scope.launch { pagerState.animateScrollToPage(page - 1) }
                                } else if (offset.x > w * 0.72f && page < slides.lastIndex) {
                                    scope.launch { pagerState.animateScrollToPage(page + 1) }
                                }
                            }
                        }
                    },
            ) {
                StorySlideCanvasBackdrop(palette = slidePalette)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                        }
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(top = 86.dp, bottom = 22.dp, start = 26.dp, end = 26.dp),
                ) {
                    when (slide) {
                        is StorySlide.UnsealedEmpty -> UnsealedEmptySlideContent(slide = slide, palette = slidePalette)
                        is StorySlide.Cover -> CoverSlideContent(
                            slide = slide,
                            palette = slidePalette,
                            isEn = isEn,
                            onSavePage = {
                                if (!exporting) {
                                    scope.launch {
                                        exporting = true
                                        val res = container.dailyEcho.exportStorySlide(
                                            slide = slide,
                                            palette = slidePalette,
                                            companionDays = companionDays,
                                            rangeLabel = selectedRangeLabel,
                                            dateTag = stats.endDate,
                                            isEn = isEn,
                                        )
                                        exporting = false
                                        storyToastMessage = res.fold(
                                            onSuccess = { context.getString(R.string.mvp_story_saved_one) },
                                            onFailure = { context.getString(R.string.mvp_echo_save_card_fail, it.message.orEmpty()) },
                                        )
                                    }
                                }
                            },
                            exporting = exporting,
                        )
                        is StorySlide.TopCompanion -> TopCompanionSlideContent(
                            slide = slide,
                            palette = slidePalette,
                            coverBitmap = topCoverBitmap,
                            isEn = isEn,
                            exporting = exporting,
                            onOpenItem = { openLibraryRecord(topRecord) },
                            onSavePage = {
                                if (!exporting) {
                                    scope.launch {
                                        exporting = true
                                        val res = container.dailyEcho.exportStorySlide(
                                            slide = slide,
                                            palette = slidePalette,
                                            companionDays = companionDays,
                                            rangeLabel = selectedRangeLabel,
                                            dateTag = stats.endDate,
                                            coverBitmap = topCoverBitmap,
                                            isEn = isEn,
                                        )
                                        exporting = false
                                        storyToastMessage = res.fold(
                                            onSuccess = { context.getString(R.string.mvp_story_saved_one) },
                                            onFailure = { context.getString(R.string.mvp_echo_save_card_fail, it.message.orEmpty()) },
                                        )
                                    }
                                }
                            },
                        )
                        is StorySlide.LateNightSlice -> LateNightSlideContent(
                            slide = slide,
                            palette = slidePalette,
                            exporting = exporting,
                            onTapTitle = if (slide.companionTitle != null) {
                                { openLibraryRecord(resolveRecord(slide.itemId, slide.companionTitle)) }
                            } else {
                                null
                            },
                            onSavePage = {
                                if (!exporting) {
                                    scope.launch {
                                        exporting = true
                                        val res = container.dailyEcho.exportStorySlide(
                                            slide = slide,
                                            palette = slidePalette,
                                            companionDays = companionDays,
                                            rangeLabel = selectedRangeLabel,
                                            dateTag = stats.endDate,
                                            isEn = isEn,
                                        )
                                        exporting = false
                                        storyToastMessage = res.fold(
                                            onSuccess = { context.getString(R.string.mvp_story_saved_one) },
                                            onFailure = { context.getString(R.string.mvp_echo_save_card_fail, it.message.orEmpty()) },
                                        )
                                    }
                                }
                            },
                        )
                        is StorySlide.MarkedLight -> MarkedLightSlideContent(
                            slide = slide,
                            palette = slidePalette,
                            isEn = isEn,
                            exporting = exporting,
                            onTapSource = { openLibraryRecord(resolveRecord(slide.downloadId, slide.sourceTitle)) },
                            onSavePage = {
                                if (!exporting) {
                                    scope.launch {
                                        exporting = true
                                        val res = container.dailyEcho.exportStorySlide(
                                            slide = slide,
                                            palette = slidePalette,
                                            companionDays = companionDays,
                                            rangeLabel = selectedRangeLabel,
                                            dateTag = stats.endDate,
                                            isEn = isEn,
                                        )
                                        exporting = false
                                        storyToastMessage = res.fold(
                                            onSuccess = { context.getString(R.string.mvp_story_saved_one) },
                                            onFailure = { context.getString(R.string.mvp_echo_save_card_fail, it.message.orEmpty()) },
                                        )
                                    }
                                }
                            },
                        )
                        is StorySlide.PersonalSign -> PersonalSignSlideContent(
                            slide = slide,
                            palette = slidePalette,
                            totalExportableCount = slides.count { it !is StorySlide.UnsealedEmpty },
                            exporting = exporting,
                            onSavePage = {
                                if (!exporting) {
                                    scope.launch {
                                        exporting = true
                                        val res = container.dailyEcho.exportStorySlide(
                                            slide = slide,
                                            palette = slidePalette,
                                            companionDays = companionDays,
                                            rangeLabel = selectedRangeLabel,
                                            dateTag = stats.endDate,
                                            isEn = isEn,
                                        )
                                        exporting = false
                                        storyToastMessage = res.fold(
                                            onSuccess = { context.getString(R.string.mvp_story_saved_one) },
                                            onFailure = { context.getString(R.string.mvp_echo_save_card_fail, it.message.orEmpty()) },
                                        )
                                    }
                                }
                            },
                            onSaveDeck = {
                                if (!exporting) {
                                    scope.launch {
                                        exporting = true
                                        val res = container.dailyEcho.exportStoryDeck(
                                            slides = slides,
                                            paletteResolver = ::resolvePaletteForSlide,
                                            companionDays = companionDays,
                                            rangeLabel = selectedRangeLabel,
                                            dateTag = stats.endDate,
                                            coverBitmap = topCoverBitmap,
                                            isEn = isEn,
                                        )
                                        exporting = false
                                        storyToastMessage = res.fold(
                                            onSuccess = { uris -> context.getString(R.string.mvp_story_saved_all, uris.size) },
                                            onFailure = { context.getString(R.string.mvp_echo_save_card_fail, it.message.orEmpty()) },
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        // 顶部浮动极简 HUD（分段 Story 进度条 + 返回 + 周期胶囊「本周|本月|今年」+ 设置抽屉入口）
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 18.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 细长分段进度条
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                slides.indices.forEach { idx ->
                    val active = idx <= pagerState.currentPage
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (active) Color(activePalette.textPrimary)
                                else Color(activePalette.textPrimary).copy(alpha = 0.22f),
                            ),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // 返回按钮
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(activePalette.chipBg))
                        .clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    XiuIcon(
                        res = R.drawable.ic_back,
                        size = 18.dp,
                        tint = Color(activePalette.textPrimary),
                        contentDescription = stringResource(R.string.mvp_back),
                    )
                }

                // 精选周期胶囊：本周 | 本月 | 今年
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(activePalette.chipBg))
                        .border(0.5.dp, Color(activePalette.hairline), RoundedCornerShape(999.dp))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    StoryDeckEngine.STORY_RANGES.forEach { range ->
                        val selected = range == selectedRange
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (selected) Color(activePalette.textPrimary) else Color.Transparent,
                                )
                                .clickable {
                                    if (selectedRange != range) {
                                        selectedRange = range
                                        aiErrorHint = null
                                        scope.launch { pagerState.scrollToPage(0) }
                                    }
                                }
                                .padding(horizontal = 13.dp, vertical = 5.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = storyRangeLabel(range),
                                color = if (selected) Color(activePalette.bgTop) else Color(activePalette.textPrimary),
                                fontSize = 12.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                // 右上角极简设置入口（收纳氛围色盘、AI 润色与提醒开关，不打扰全屏海报）
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(activePalette.chipBg))
                        .clickable { showSettingsSheet = true },
                    contentAlignment = Alignment.Center,
                ) {
                    XiuIcon(
                        res = R.drawable.ic_settings,
                        size = 18.dp,
                        tint = Color(activePalette.textPrimary),
                        contentDescription = stringResource(R.string.mvp_story_settings_title),
                    )
                }
            }
        }

        // 应用内底部轻提示胶囊（明确图标与文本 10dp 水平间距，绝不重叠）
        AnimatedVisibility(
            visible = storyToastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 74.dp),
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xEE181C24))
                    .border(0.5.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                XiuIcon(
                    res = R.drawable.ic_sparkles,
                    size = 16.dp,
                    tint = Color(0xFFE2E8F0),
                    contentDescription = null,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = storyToastMessage.orEmpty(),
                    color = Color(0xFFF8FAFC),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // 右上角极简设置抽屉：5 套氛围色盘 + AI 润色 + 偏好开关
    if (showSettingsSheet) {
        val uiPalette = Xiu.palette
        XiuBottomSheet(
            onDismiss = { showSettingsSheet = false },
            title = stringResource(R.string.mvp_story_settings_title),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = stringResource(R.string.mvp_story_palette_title),
                    color = uiPalette.inkSecondary,
                    fontSize = 12.sp,
                )
                val paletteChoices: List<Pair<StoryAtmospherePreset?, Int>> = listOf(
                    null to R.string.mvp_story_palette_auto,
                    StoryAtmospherePreset.OBSIDIAN to R.string.mvp_story_palette_obsidian,
                    StoryAtmospherePreset.DEEP_SEA to R.string.mvp_story_palette_deep_sea,
                    StoryAtmospherePreset.MOSS_DARK to R.string.mvp_story_palette_moss,
                    StoryAtmospherePreset.TERRACOTTA to R.string.mvp_story_palette_terracotta,
                    StoryAtmospherePreset.WARM_EDITORIAL to R.string.mvp_story_palette_paper,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    paletteChoices.forEach { (preset, labelRes) ->
                        val active = presetOverride == preset
                        val dotColor = preset?.let { Color(StoryDeckEngine.paletteOf(it).accent) } ?: uiPalette.ink
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (active) uiPalette.ink else uiPalette.surfaceMuted)
                                .clickable { presetOverride = preset }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (active) uiPalette.background else dotColor),
                            )
                            Text(
                                text = stringResource(labelRes),
                                color = if (active) uiPalette.background else uiPalette.ink,
                                fontSize = 12.5.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }

                // 可选按日缓存 AI 润色终页短句
                if (!stats.isQuiet) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(if (cachedComment != null) R.string.mvp_echo_ai_cached else R.string.mvp_echo_ai_limit),
                            color = uiPalette.inkSecondary,
                            fontSize = 12.sp,
                        )
                        if (generatingAi) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = uiPalette.ink)
                        } else {
                            PillButton(
                                text = stringResource(R.string.mvp_story_ai_polish_btn),
                                filled = false,
                                enabled = cachedComment == null,
                            ) {
                                scope.launch {
                                    generatingAi = true
                                    aiErrorHint = null
                                    val res = container.dailyEcho.generateOrLoadAiComment(
                                        date = commentKeyDate,
                                        stats = stats,
                                        aiEnabled = aiEnabled,
                                        baseUrl = aiBaseUrl,
                                        model = aiModel,
                                        recentHighlight = storyQuotes.firstOrNull()?.quote,
                                    )
                                    generatingAi = false
                                    res.onSuccess {
                                        storyToastMessage = context.getString(R.string.mvp_echo_ai_cached)
                                    }.onFailure {
                                        aiErrorHint = it.message
                                    }
                                }
                            }
                        }
                    }
                    if (!aiErrorHint.isNullOrBlank()) {
                        Text(text = aiErrorHint!!, color = uiPalette.inkMuted, fontSize = 12.sp)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.mvp_echo_auto_ai_title), color = uiPalette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.mvp_echo_auto_ai_desc), color = uiPalette.inkSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = autoAiComment,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settings.setEchoAutoAiComment(enabled) }
                        },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.mvp_echo_notify_title), color = uiPalette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.mvp_echo_notify_desc), color = uiPalette.inkSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = morningNotify,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settings.setEchoMorningNotify(enabled) }
                        },
                    )
                }

                Text(
                    text = stringResource(R.string.mvp_echo_privacy_footer),
                    color = uiPalette.inkMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }

    // 原地文档/笔记阅读
    previewBookRecord?.let { rec ->
        Dialog(
            onDismissRequest = { previewBookRecord = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            TextBookReaderOverlay(
                record = rec,
                cachedText = knowledgeMap[rec.id]?.transcript.orEmpty(),
                container = container,
                onOpenExternal = rec.contentUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                    {
                        previewBookRecord = null
                        ExternalShare.openFile(context, Uri.parse(uriStr), rec.mimeType.ifBlank { "text/plain" })
                    }
                },
                onClose = { previewBookRecord = null },
            )
        }
    }

    // 原地沉浸看图
    previewImageRecord?.let { rec ->
        val uriStr = rec.contentUri
        if (!uriStr.isNullOrBlank()) {
            Dialog(
                onDismissRequest = { previewImageRecord = null },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                ImageViewerOverlay(
                    title = rec.fileName,
                    contentUri = uriStr,
                    container = container,
                    onShare = {
                        ExternalShare.shareFile(context, Uri.parse(uriStr), rec.mimeType.ifBlank { "image/*" }, displayNameHint = rec.fileName)
                    },
                    onOpenExternal = {
                        previewImageRecord = null
                        ExternalShare.openFile(context, Uri.parse(uriStr), rec.mimeType.ifBlank { "image/*" })
                    },
                    onClose = { previewImageRecord = null },
                )
            }
        } else {
            previewImageRecord = null
        }
    }
}

/** 杂志感整屏氛围背景（线性渐变 + 柔和光晕 + 极细装饰画框线，彻底告别白框套灰框） */
@Composable
private fun StorySlideCanvasBackdrop(palette: StoryAtmospherePalette) {
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(Color(palette.bgTop), Color(palette.bgBottom)),
                start = Offset.Zero,
                end = Offset(size.width * 0.35f, size.height),
            ),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(palette.orbTint), Color.Transparent),
                center = Offset(size.width * 0.82f, size.height * 0.22f),
                radius = size.width * 0.72f,
            ),
            center = Offset(size.width * 0.82f, size.height * 0.22f),
            radius = size.width * 0.72f,
        )
        val inset = 14.dp.toPx()
        drawRoundRect(
            color = Color(palette.hairline),
            topLeft = Offset(inset, inset),
            size = Size(size.width - inset * 2, size.height - inset * 2),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx(), 16.dp.toPx()),
            style = Stroke(width = 1.dp.toPx()),
        )
    }
}

/** 空周期唯一「待拆封」封面页（无分享按钮，极简克制，不拆断词汇） */
@Composable
private fun UnsealedEmptySlideContent(
    slide: StorySlide.UnsealedEmpty,
    palette: StoryAtmospherePalette,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.padding(top = 36.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = slide.periodLabel.uppercase(Locale.US),
                color = Color(palette.accent),
                fontSize = 12.sp,
                letterSpacing = 2.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = slide.heroGlyph,
                color = Color(palette.textPrimary),
                fontSize = 76.sp,
                lineHeight = 80.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
                maxLines = 1,
            )
            Box(
                modifier = Modifier
                    .width(52.dp)
                    .height(2.dp)
                    .background(Color(palette.accent)),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = slide.headline,
                color = Color(palette.textPrimary),
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Serif,
            )
            Text(
                text = slide.body,
                color = Color(palette.textSecondary),
                fontSize = 14.5.sp,
                lineHeight = 23.sp,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.75.dp)
                    .background(Color(palette.hairline)),
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.mvp_story_day_badge, slide.companionDays),
                    color = Color(palette.textSecondary),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = slide.dateSpan,
                    color = Color(palette.textSecondary),
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
        }
    }
}

/** P1：封面拆封页 */
@Composable
private fun CoverSlideContent(
    slide: StorySlide.Cover,
    palette: StoryAtmospherePalette,
    isEn: Boolean,
    exporting: Boolean,
    onSavePage: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.padding(top = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = slide.subGlyph,
                color = Color(palette.accent),
                fontSize = 13.sp,
                letterSpacing = 2.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = slide.heroGlyph,
                color = Color(palette.textPrimary),
                fontSize = 84.sp,
                lineHeight = 88.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
                maxLines = 1,
            )
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .height(2.5.dp)
                    .background(Color(palette.accent)),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = slide.periodLabel,
                color = Color(palette.textPrimary),
                fontSize = 24.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Serif,
            )
            Text(
                text = slide.dateSpan,
                color = Color(palette.textSecondary),
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (slide.durationLabel.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (isEn) "IMMERSED TIME" else "沉浸陪伴",
                        color = Color(palette.textSecondary),
                        fontSize = 11.sp,
                        letterSpacing = 1.5.sp,
                    )
                    Text(
                        text = slide.durationLabel,
                        color = Color(palette.textPrimary),
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Serif,
                    )
                }
            }
            Text(
                text = slide.tagline,
                color = Color(palette.textSecondary),
                fontSize = 15.sp,
                lineHeight = 23.sp,
            )
            StoryBottomActionRow(
                leftHint = "${stringResource(R.string.mvp_story_day_badge, slide.companionDays)} · ${stringResource(R.string.mvp_story_tap_hint)}",
                palette = palette,
                exporting = exporting,
                onSavePage = onSavePage,
            )
        }
    }
}

/** P2：陪伴之最主角页（居中封面 + 封面动态主色全屏浸染 + 点击直达原条目） */
@Composable
private fun TopCompanionSlideContent(
    slide: StorySlide.TopCompanion,
    palette: StoryAtmospherePalette,
    coverBitmap: Bitmap?,
    isEn: Boolean,
    exporting: Boolean,
    onOpenItem: () -> Unit,
    onSavePage: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.mvp_story_companion_eyebrow),
            color = Color(palette.accent),
            fontSize = 12.sp,
            letterSpacing = 2.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            // 居中高清封面（无封面时为精美衬线排版渐变色块，绝无灰框）
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.68f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .border(1.dp, Color(palette.hairline), RoundedCornerShape(24.dp))
                    .clickable(onClick = onOpenItem),
                contentAlignment = Alignment.Center,
            ) {
                if (coverBitmap != null && !coverBitmap.isRecycled) {
                    Image(
                        bitmap = coverBitmap.asImageBitmap(),
                        contentDescription = slide.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(Color(palette.accent), Color(palette.bgBottom)),
                                ),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = slide.title.firstOrNull()?.uppercaseChar()?.toString() ?: "S",
                            color = Color(palette.textPrimary).copy(alpha = 0.88f),
                            fontSize = 72.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Serif,
                        )
                    }
                }
            }

            Text(
                text = if (isEn) "${slide.replayCount}×" else "回看 ${slide.replayCount} 次",
                color = Color(palette.accent),
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
            )
            Text(
                text = "《${slide.title}》",
                color = Color(palette.textPrimary),
                fontSize = 21.sp,
                lineHeight = 29.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Serif,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 打开 / 续播原条目主行动胶囊
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(palette.textPrimary))
                    .clickable(onClick = onOpenItem)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(
                    text = stringResource(R.string.mvp_story_open_companion),
                    color = Color(palette.bgTop),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            StorySavePill(
                label = stringResource(if (exporting) R.string.mvp_story_saving else R.string.mvp_story_save_page),
                palette = palette,
                enabled = !exporting,
                onClick = onSavePage,
            )
        }
    }
}

/** P3：深夜切片时间印记页（超大时刻 + 极简时间光弧 + 陪伴内容标题） */
@Composable
private fun LateNightSlideContent(
    slide: StorySlide.LateNightSlice,
    palette: StoryAtmospherePalette,
    exporting: Boolean,
    onTapTitle: (() -> Unit)?,
    onSavePage: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.mvp_story_late_night_eyebrow),
            color = Color(palette.accent),
            fontSize = 12.sp,
            letterSpacing = 2.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            // 极简时间光弧 + 超大时刻排印
            Box(
                modifier = Modifier.size(240.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val pad = 16.dp.toPx()
                    val arcSize = Size(size.width - pad * 2, size.height - pad * 2)
                    drawArc(
                        color = Color(palette.hairline),
                        startAngle = 150f,
                        sweepAngle = 240f,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                    )
                    val minsFrom22 = ((slide.hour24 - 22 + 24) % 24) * 60 + slide.minute
                    val progress = (minsFrom22.toFloat() / (7f * 60f)).coerceIn(0.08f, 0.98f)
                    val sweep = 240f * progress
                    drawArc(
                        color = Color(palette.accent),
                        startAngle = 150f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(pad, pad),
                        size = arcSize,
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round),
                    )
                    val rad = Math.toRadians((150f + sweep).toDouble())
                    val r = arcSize.width / 2f
                    val dotX = center.x + (r * cos(rad)).toFloat()
                    val dotY = center.y + (r * sin(rad)).toFloat()
                    drawCircle(color = Color(palette.textPrimary), radius = 5.dp.toPx(), center = Offset(dotX, dotY))
                }
                Text(
                    text = slide.timeText,
                    color = Color(palette.textPrimary),
                    fontSize = 62.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Serif,
                )
            }

            if (!slide.companionTitle.isNullOrBlank()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = onTapTitle != null) { onTapTitle?.invoke() }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = stringResource(R.string.mvp_story_late_night_with),
                        color = Color(palette.textSecondary),
                        fontSize = 12.5.sp,
                    )
                    Text(
                        text = "《${slide.companionTitle}》",
                        color = Color(palette.textPrimary),
                        fontSize = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Serif,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Text(
                text = slide.caption,
                color = Color(palette.textSecondary),
                fontSize = 14.sp,
                lineHeight = 21.sp,
                textAlign = TextAlign.Center,
            )
        }

        StoryBottomActionRow(
            leftHint = stringResource(R.string.mvp_story_tap_hint),
            palette = palette,
            exporting = exporting,
            onSavePage = onSavePage,
        )
    }
}

/** P4：你划下的光金句书摘页 */
@Composable
private fun MarkedLightSlideContent(
    slide: StorySlide.MarkedLight,
    palette: StoryAtmospherePalette,
    isEn: Boolean,
    exporting: Boolean,
    onTapSource: () -> Unit,
    onSavePage: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.mvp_story_marked_eyebrow),
            color = Color(palette.accent),
            fontSize = 12.sp,
            letterSpacing = 2.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(top = 12.dp),
        )

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                text = "“",
                color = Color(palette.accent).copy(alpha = 0.78f),
                fontSize = 86.sp,
                lineHeight = 68.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
            )
            Text(
                text = slide.quote,
                color = Color(palette.textPrimary),
                fontSize = if (slide.quote.length <= 45) 23.sp else 19.sp,
                lineHeight = if (slide.quote.length <= 45) 35.sp else 30.sp,
                fontFamily = FontFamily.Serif,
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .width(44.dp)
                    .height(2.dp)
                    .background(Color(palette.accent)),
            )
            val sourceLine = buildString {
                append("—— 《${slide.sourceTitle}》")
                if (slide.chapterTitle.isNotBlank()) append(" · ${slide.chapterTitle}")
            }
            Text(
                text = sourceLine,
                color = Color(palette.textSecondary),
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.clickable(onClick = onTapSource),
            )
            if (slide.note.isNotBlank()) {
                val prefix = if (isEn) "Note · " else "批注 · "
                Text(
                    text = "$prefix${slide.note}",
                    color = Color(palette.accent),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        }

        StoryBottomActionRow(
            leftHint = stringResource(R.string.mvp_story_tap_hint),
            palette = palette,
            exporting = exporting,
            onSavePage = onSavePage,
        )
    }
}

/** P5：专属关键词终页（个人签 + 极细三色占比线 + 保存单页 / 保存整套海报） */
@Composable
private fun PersonalSignSlideContent(
    slide: StorySlide.PersonalSign,
    palette: StoryAtmospherePalette,
    totalExportableCount: Int,
    exporting: Boolean,
    onSavePage: () -> Unit,
    onSaveDeck: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.padding(top = 34.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                text = stringResource(R.string.mvp_story_signature_eyebrow),
                color = Color(palette.accent),
                fontSize = 12.sp,
                letterSpacing = 2.2.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                text = slide.persona.keyword,
                color = Color(palette.textPrimary),
                fontSize = 48.sp,
                lineHeight = 56.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif,
            )
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .height(2.5.dp)
                    .background(Color(palette.accent)),
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = slide.editorialNote,
                color = Color(palette.textPrimary).copy(alpha = 0.9f),
                fontSize = 17.sp,
                lineHeight = 27.sp,
                fontFamily = FontFamily.Serif,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // 底部极细三色占比线（SLATE / SAGE / AMBER）
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${slide.periodLabel} · ${slide.dateSpan}",
                    color = Color(palette.textSecondary),
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
                val segs = listOf(
                    EchoTone.SLATE to slide.durationShare.videoRatio,
                    EchoTone.SAGE to slide.durationShare.audioRatio,
                    EchoTone.AMBER to slide.durationShare.docNoteRatio,
                ).filter { it.second > 0f }
                if (segs.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(5.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        segs.forEach { (tone, ratio) ->
                            Box(
                                modifier = Modifier
                                    .weight(ratio.coerceAtLeast(0.06f))
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(StoryDeckEngine.toneLineColor(tone, palette.isDark))),
                            )
                        }
                    }
                }
            }

            // 保存这一页 / 保存整套海报
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(palette.chipBg))
                        .border(0.75.dp, Color(palette.hairline), RoundedCornerShape(999.dp))
                        .clickable(enabled = !exporting, onClick = onSavePage)
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(if (exporting) R.string.mvp_story_saving else R.string.mvp_story_save_page),
                        color = Color(palette.textPrimary),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1.15f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(palette.textPrimary))
                        .clickable(enabled = !exporting, onClick = onSaveDeck)
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(if (exporting) R.string.mvp_story_saving else R.string.mvp_story_save_deck, totalExportableCount),
                        color = Color(palette.bgTop),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryBottomActionRow(
    leftHint: String,
    palette: StoryAtmospherePalette,
    exporting: Boolean,
    onSavePage: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = leftHint,
            color = Color(palette.textSecondary),
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 10.dp),
        )
        StorySavePill(
            label = stringResource(if (exporting) R.string.mvp_story_saving else R.string.mvp_story_save_page),
            palette = palette,
            enabled = !exporting,
            onClick = onSavePage,
        )
    }
}

@Composable
private fun StorySavePill(
    label: String,
    palette: StoryAtmospherePalette,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color(palette.chipBg))
            .border(0.75.dp, Color(palette.hairline), RoundedCornerShape(999.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            color = Color(palette.textPrimary),
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
