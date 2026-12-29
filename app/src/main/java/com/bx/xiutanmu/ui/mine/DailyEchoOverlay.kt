package com.bx.xiutanmu.ui.mine

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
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
import com.bx.xiutanmu.core.echo.DailyRhythmBucket
import com.bx.xiutanmu.core.echo.EchoActionKind
import com.bx.xiutanmu.core.echo.EchoCoverRef
import com.bx.xiutanmu.core.echo.EchoDurationShare
import com.bx.xiutanmu.core.echo.EchoRange
import com.bx.xiutanmu.core.echo.EchoStats
import com.bx.xiutanmu.core.echo.EchoTone
import com.bx.xiutanmu.core.storage.LibrarySearchEngine
import com.bx.xiutanmu.core.storage.SmartFolderEngine
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.library.ImageViewerOverlay
import com.bx.xiutanmu.ui.library.TextBookReaderOverlay
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

/** 本地化格式化沉浸时长（跟随当前应用语言） */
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
private fun echoRangeLabel(range: EchoRange): String = when (range) {
    EchoRange.YESTERDAY -> stringResource(R.string.mvp_echo_range_yesterday)
    EchoRange.WEEK -> stringResource(R.string.mvp_echo_range_week)
    EchoRange.MONTH -> stringResource(R.string.mvp_echo_range_month)
    EchoRange.YEAR -> stringResource(R.string.mvp_echo_range_year)
}

/** 与 v1.3 阅读器一致的低饱和三色（返回：柔和底色 to 主强调色） */
private fun resolveEchoToneColors(tone: EchoTone, isDark: Boolean): Pair<Color, Color> = when {
    isDark -> when (tone) {
        EchoTone.SLATE -> Color(0xFF1E2B3B) to Color(0xFF7EA4CC)
        EchoTone.SAGE -> Color(0xFF1E2E26) to Color(0xFF7CAE8C)
        EchoTone.AMBER -> Color(0xFF332919) to Color(0xFFD1A44F)
        EchoTone.NEUTRAL -> Color(0xFF232936) to Color(0xFF94A3B8)
    }
    else -> when (tone) {
        EchoTone.SLATE -> Color(0xFFE8F0F8) to Color(0xFF6A8BB0)
        EchoTone.SAGE -> Color(0xFFE7F3EA) to Color(0xFF6B9A77)
        EchoTone.AMBER -> Color(0xFFFFF4D6) to Color(0xFFD0A042)
        EchoTone.NEUTRAL -> Color(0xFFF0EBE1) to Color(0xFF7C7468)
    }
}

/**
 * 澄镜 · 足迹（轻杂志翻阅纪念卡风）：
 * - 100% 本地 SQLite 零追踪统计，砍掉冷冰冰的 0 值报表；
 * - 低饱和三色（视频烟蓝 / 音频青苔 / 文档笔记琥珀）+ 横向分段占比条 + 周期节奏可视化；
 * - 可点击主角卡片（带真实缩略图与收工时刻徽章）与去复读化 AI 晨间短评（按日缓存，附可点行动按钮）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailyEchoOverlay(
    container: AppContainer,
    companionDays: Long,
    onPlayItem: ((DownloadEntity) -> Unit)? = null,
    onClose: () -> Unit,
) {
    val palette = Xiu.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isEn = remember { Locale.getDefault().language.startsWith("en", ignoreCase = true) }

    var selectedRange by remember { mutableStateOf(EchoRange.YESTERDAY) }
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

    // 读取库内有效条目与知识缓存（严格排除保险箱与回收站），用于真实缩略图、点击跳转与最近高亮线索
    val allRecords by container.downloads.records.collectAsState(initial = emptyList())
    val activeRecords = remember(allRecords) {
        allRecords.filter { it.deletedAtMs == 0L && !LibrarySearchEngine.isVaultRecord(it) }
    }
    val allKnowledge by container.database.mediaKnowledgeDao().observeAll().collectAsState(initial = emptyList())
    val knowledgeMap = remember(allKnowledge) { allKnowledge.associateBy { it.downloadId } }

    val recentHighlight = remember(activeRecords, allKnowledge) {
        val activeIds = activeRecords.map { it.id }.toSet()
        allKnowledge
            .asSequence()
            .filter { it.downloadId in activeIds }
            .sortedByDescending { it.updatedAt }
            .mapNotNull { k -> LibrarySearchEngine.extractHighlights(k.summaryJson, null).lastOrNull() }
            .firstOrNull { it.isNotBlank() }
    }

    val yesterdayDate = remember { DailyEchoRepository.dateBoundsFor(EchoRange.YESTERDAY, LocalDate.now()).first }
    val commentKeyDate = if (selectedRange == EchoRange.YESTERDAY) yesterdayDate else "${selectedRange.name.lowercase()}_${stats.endDate}"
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
    var exportingCard by remember { mutableStateOf(false) }
    var echoToastMessage by remember { mutableStateOf<String?>(null) }
    var previewBookRecord by remember { mutableStateOf<DownloadEntity?>(null) }
    var previewImageRecord by remember { mutableStateOf<DownloadEntity?>(null) }

    LaunchedEffect(echoToastMessage) {
        if (echoToastMessage != null) {
            delay(2200L)
            echoToastMessage = null
        }
    }

    // 若用户开启「次日早上自动生成 AI 短评」且昨日尚无缓存且有记录，自动生成一次（每日至多 1 次）
    LaunchedEffect(selectedRange, autoAiComment, stats.isQuiet, cachedComment?.comment, aiEnabled) {
        if (selectedRange == EchoRange.YESTERDAY && autoAiComment && !stats.isQuiet && cachedComment == null && aiEnabled && !generatingAi) {
            generatingAi = true
            aiErrorHint = null
            val res = container.dailyEcho.generateOrLoadAiComment(
                date = commentKeyDate,
                stats = stats,
                aiEnabled = aiEnabled,
                baseUrl = aiBaseUrl,
                model = aiModel,
                recentHighlight = recentHighlight,
            )
            res.onFailure { aiErrorHint = it.message }
            generatingAi = false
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
            echoToastMessage = context.getString(R.string.mvp_echo_item_not_found)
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
            else -> echoToastMessage = context.getString(R.string.mvp_echo_item_not_found)
        }
    }

    val topRecord = remember(stats.topReplayedItemId, stats.topReplayedTitle, activeRecords) {
        resolveRecord(stats.topReplayedItemId, stats.topReplayedTitle)
    }
    val editorialSuggestion = remember(stats, recentHighlight, isEn) {
        DailyEchoRepository.buildLocalEditorialSuggestion(stats, recentHighlight, isEn)
    }
    val nonZeroCapsules = remember(stats, isEn) {
        DailyEchoRepository.buildNonZeroCapsules(stats, isEn)
    }
    val durationShare = remember(stats) {
        DailyEchoRepository.computeDurationShare(stats)
    }
    val selectedRangeLabel = echoRangeLabel(selectedRange)

    // 轻杂志纸白/暗房柔和底色
    val pageBg = if (palette.isDark) Color(0xFF101319) else Color(0xFFF7F4EE)
    val cardBg = if (palette.isDark) Color(0xFF181D26) else Color(0xFFFDFBF7)
    val cardBorder = if (palette.isDark) Color(0xFF28303E) else Color(0xFFE6DFD3)
    val subtleSurface = if (palette.isDark) Color(0xFF222834) else Color(0xFFF2EDE3)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 顶栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircleIconButton(
                        icon = R.drawable.ic_back,
                        contentDescription = stringResource(R.string.mvp_back),
                        onClick = onClose,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.mvp_echo_title),
                            color = palette.ink,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.mvp_echo_subtitle, companionDays),
                            color = palette.inkSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                PillButton(
                    text = stringResource(if (exportingCard) R.string.mvp_echo_generating_card else R.string.mvp_echo_share_card),
                    filled = true,
                    enabled = !exportingCard,
                    onClick = {
                        if (exportingCard) return@PillButton
                        scope.launch {
                            exportingCard = true
                            val result = container.dailyEcho.exportShareCard(
                                stats = stats,
                                comment = cachedComment?.comment ?: editorialSuggestion.observation,
                                companionDays = companionDays,
                                darkTheme = palette.isDark,
                            )
                            exportingCard = false
                            result.onSuccess { uri ->
                                echoToastMessage = context.getString(R.string.mvp_echo_saved_card_toast)
                                runCatching {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, context.getString(R.string.mvp_echo_share_chooser)))
                                }
                            }.onFailure { e ->
                                echoToastMessage = context.getString(R.string.mvp_echo_save_card_fail, e.message.orEmpty())
                            }
                        }
                    },
                )
            }

            // 周期切换胶囊：昨日 | 本周 | 本月 | 今年
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(subtleSurface)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                EchoRange.entries.forEach { range ->
                    val active = range == selectedRange
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) cardBg else Color.Transparent)
                            .clickable {
                                selectedRange = range
                                aiErrorHint = null
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = echoRangeLabel(range),
                            color = if (active) palette.ink else palette.inkSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            // 1. 顶部轻杂志主纪念卡
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(22.dp))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 眉题行：日期 + 收工时刻 / 活跃天数徽章
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (stats.startDate == stats.endDate) stats.startDate else "${stats.startDate} ~ ${stats.endDate}",
                        color = palette.inkSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    val rightBadge = when {
                        stats.isQuiet -> stringResource(R.string.mvp_echo_quiet_badge)
                        selectedRange == EchoRange.YESTERDAY && !stats.latestActiveTime.isNullOrBlank() ->
                            stringResource(R.string.mvp_echo_wrapup_badge, stats.latestActiveTime!!)
                        selectedRange == EchoRange.YEAR ->
                            stringResource(R.string.mvp_echo_year_companion, companionDays)
                        stats.activeDaysCount == 1 -> stringResource(R.string.mvp_echo_active_day_one)
                        else -> stringResource(R.string.mvp_echo_active_days, stats.activeDaysCount)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(subtleSurface)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = rightBadge,
                            color = palette.inkSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                if (stats.isQuiet) {
                    // 温柔留白空状态（全 0 时展示柔和三色微插画 + 一句话）
                    QuietEmptyMemoryBlock(
                        title = if (selectedRange == EchoRange.YESTERDAY) {
                            stringResource(R.string.mvp_echo_quiet_yesterday)
                        } else {
                            stringResource(R.string.mvp_echo_quiet_range, selectedRangeLabel)
                        },
                        desc = stringResource(R.string.mvp_echo_quiet_desc),
                        isDark = palette.isDark,
                        subtleSurface = subtleSurface,
                    )
                } else {
                    // 大号沉浸时长
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.mvp_echo_duration_label),
                            color = palette.inkSecondary,
                            fontSize = 12.sp,
                        )
                        Text(
                            text = formatEchoDuration(stats.totalDurationSeconds),
                            color = palette.ink,
                            fontSize = 32.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Serif,
                        )
                    }

                    // 三色横向圆角分段占比条（烟蓝视频 / 青苔音频 / 琥珀文档与笔记）
                    if (durationShare.hasAny) {
                        TriToneProportionBar(
                            share = durationShare,
                            isDark = palette.isDark,
                            trackColor = subtleSurface,
                        )
                    }

                    // 仅非零维度简洁胶囊标签（严禁展示 0 值灰块）
                    if (nonZeroCapsules.isNotEmpty()) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            nonZeroCapsules.forEach { cap ->
                                val (pillBg, dotColor) = resolveEchoToneColors(cap.tone, palette.isDark)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(pillBg)
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(dotColor),
                                    )
                                    Text(
                                        text = cap.label,
                                        color = palette.ink,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }

                    // 周期专属可视化节奏区
                    when (selectedRange) {
                        EchoRange.WEEK -> if (stats.dailyBuckets.isNotEmpty()) {
                            WeekRhythmBars(
                                buckets = stats.dailyBuckets,
                                isDark = palette.isDark,
                                emptyDotColor = cardBorder,
                            )
                        }
                        EchoRange.MONTH -> if (stats.dailyBuckets.isNotEmpty()) {
                            MonthCompanionDots(
                                buckets = stats.dailyBuckets,
                                isDark = palette.isDark,
                                emptyDotColor = cardBorder,
                            )
                        }
                        EchoRange.YEAR -> if (stats.featuredItems.isNotEmpty()) {
                            YearCoverMosaicWall(
                                covers = stats.featuredItems,
                                resolveRecord = ::resolveRecord,
                                container = container,
                                isDark = palette.isDark,
                                onTapCover = { ref -> openLibraryRecord(resolveRecord(ref.itemId, ref.title)) },
                            )
                        }
                        EchoRange.YESTERDAY -> {}
                    }
                }
            }

            // 2. 主角卡片：「昨日最常回放」（带真实缩略图/封面 + 收工时刻徽章 + 点击直达打开/续播）
            if (!stats.isQuiet && !stats.topReplayedTitle.isNullOrBlank()) {
                HeroReplayCard(
                    title = DailyEchoRepository.stripFileExtension(stats.topReplayedTitle!!),
                    replayCount = stats.topReplayedCount,
                    latestActiveTime = stats.latestActiveTime,
                    isYesterday = selectedRange == EchoRange.YESTERDAY,
                    tone = DailyEchoRepository.toneForItemType(stats.topReplayedItemType),
                    record = topRecord,
                    container = container,
                    cardBg = cardBg,
                    cardBorder = cardBorder,
                    subtleSurface = subtleSurface,
                    onClick = { openLibraryRecord(topRecord) },
                )
            }

            // 3. AI 晨间短评（去复读化 + 结合最近高亮/最常回放 + 可点击行动按钮，按日缓存零后台耗电）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(22.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        XiuIcon(
                            res = R.drawable.ic_sparkles,
                            size = 16.dp,
                            tint = palette.ink,
                            contentDescription = null,
                        )
                        Text(
                            text = if (selectedRange == EchoRange.YESTERDAY) {
                                stringResource(R.string.mvp_echo_ai_title)
                            } else {
                                stringResource(R.string.mvp_echo_ai_title_range, selectedRangeLabel)
                            },
                            color = palette.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = stringResource(
                            when {
                                cachedComment != null -> R.string.mvp_echo_ai_cached
                                !stats.isQuiet -> R.string.mvp_echo_local_note_tag
                                else -> R.string.mvp_echo_ai_limit
                            },
                        ),
                        color = palette.inkMuted,
                        fontSize = 11.sp,
                    )
                }

                when {
                    generatingAi -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 6.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.ink,
                            )
                            Text(stringResource(R.string.mvp_echo_ai_loading), color = palette.inkSecondary, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        val displayNote = cachedComment?.comment?.takeIf { it.isNotBlank() }
                            ?: editorialSuggestion.observation
                        val (_, accentLine) = resolveEchoToneColors(
                            DailyEchoRepository.resolveDominantTone(stats),
                            palette.isDark,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .width(3.dp)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(accentLine),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = displayNote,
                                color = palette.ink,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (!aiErrorHint.isNullOrBlank()) {
                            Text(
                                text = aiErrorHint!!,
                                color = palette.inkMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                            )
                        }

                        // 可点击轻量行动区：查看原条目 / 整理成步骤卡 / 按需生成 AI 晨间短评
                        if (!stats.isQuiet) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (editorialSuggestion.primaryAction == EchoActionKind.OPEN_ITEM && topRecord != null) {
                                    PillButton(
                                        text = stringResource(R.string.mvp_echo_action_open_item),
                                        filled = true,
                                    ) {
                                        openLibraryRecord(topRecord)
                                    }
                                }
                                if (editorialSuggestion.secondaryAction == EchoActionKind.STEP_CARD && !editorialSuggestion.targetTitle.isNullOrBlank()) {
                                    val cleanName = DailyEchoRepository.stripFileExtension(editorialSuggestion.targetTitle!!)
                                    PillButton(
                                        text = stringResource(R.string.mvp_echo_action_step_card),
                                        filled = false,
                                    ) {
                                        container.pendingAiPrompt.value =
                                            context.getString(R.string.mvp_echo_step_card_prompt, cleanName)
                                        onClose()
                                    }
                                }
                                if (cachedComment == null) {
                                    PillButton(
                                        text = stringResource(R.string.mvp_echo_ai_generate_btn, selectedRangeLabel),
                                        filled = false,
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
                                                recentHighlight = recentHighlight,
                                            )
                                            res.onFailure { aiErrorHint = it.message }
                                            generatingAi = false
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. 偏好开关（全部默认关闭，零打扰、零后台耗电）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(cardBg)
                    .border(0.75.dp, cardBorder, RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.mvp_echo_auto_ai_title), color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.mvp_echo_auto_ai_desc), color = palette.inkSecondary, fontSize = 12.sp)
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
                        Text(stringResource(R.string.mvp_echo_notify_title), color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(stringResource(R.string.mvp_echo_notify_desc), color = palette.inkSecondary, fontSize = 12.sp, maxLines = 2)
                    }
                    Switch(
                        checked = morningNotify,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settings.setEchoMorningNotify(enabled) }
                        },
                    )
                }
            }

            // 隐私承诺页脚
            Text(
                text = stringResource(R.string.mvp_echo_privacy_footer),
                color = palette.inkMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(20.dp))
        }

        // 应用内底部轻提示胶囊（明确图标与文本 10dp 间距，杜绝头像文字重叠）
        AnimatedVisibility(
            visible = echoToastMessage != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 20.dp, vertical = 22.dp),
        ) {
            val toastBg = if (palette.isDark) Color(0xFF253041) else Color(0xFF1F242D)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(toastBg)
                    .border(0.5.dp, Color(0x33FFFFFF), RoundedCornerShape(999.dp))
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
                    text = echoToastMessage.orEmpty(),
                    color = Color(0xFFF8FAFC),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // 原地阅读文档/笔记（从主角卡或封面墙点开时不丢失足迹上下文）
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

/** 温柔留白空状态插画块（仅当全部维度为 0 时呈现） */
@Composable
private fun QuietEmptyMemoryBlock(
    title: String,
    desc: String,
    isDark: Boolean,
    subtleSurface: Color,
) {
    val palette = Xiu.palette
    val (_, slate) = resolveEchoToneColors(EchoTone.SLATE, isDark)
    val (_, sage) = resolveEchoToneColors(EchoTone.SAGE, isDark)
    val (_, amber) = resolveEchoToneColors(EchoTone.AMBER, isDark)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(subtleSurface),
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(
                res = R.drawable.ic_sparkles,
                size = 26.dp,
                tint = palette.inkSecondary,
                contentDescription = null,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(slate))
            Box(Modifier.size(7.dp).clip(CircleShape).background(sage))
            Box(Modifier.size(7.dp).clip(CircleShape).background(amber))
        }
        Text(
            text = title,
            color = palette.ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Serif,
        )
        Text(
            text = desc,
            color = palette.inkSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

/** 三色横向圆角分段占比条（烟蓝视频 / 青苔音频 / 琥珀文档与笔记） */
@Composable
private fun TriToneProportionBar(
    share: EchoDurationShare,
    isDark: Boolean,
    trackColor: Color,
) {
    val segments = remember(share) {
        listOf(
            EchoTone.SLATE to share.videoRatio,
            EchoTone.SAGE to share.audioRatio,
            EchoTone.AMBER to share.docNoteRatio,
        ).filter { it.second > 0f }
    }
    if (segments.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(10.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackColor),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        segments.forEach { (tone, ratio) ->
            val (_, barColor) = resolveEchoToneColors(tone, isDark)
            Box(
                modifier = Modifier
                    .weight(ratio.coerceAtLeast(0.06f))
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(barColor),
            )
        }
    }
}

/** 本周极简柔和 7 天竖柱状条 */
@Composable
private fun WeekRhythmBars(
    buckets: List<DailyRhythmBucket>,
    isDark: Boolean,
    emptyDotColor: Color,
) {
    val palette = Xiu.palette
    val maxScore = remember(buckets) {
        buckets.maxOfOrNull { if (it.durationSeconds > 0L) it.durationSeconds else it.eventCount.toLong() }
            ?.coerceAtLeast(1L) ?: 1L
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.mvp_echo_week_rhythm),
            color = palette.inkSecondary,
            fontSize = 11.5.sp,
        )
        Row(
            modifier = Modifier.fillMaxWidth().height(76.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom,
        ) {
            buckets.forEach { b ->
                val score = if (b.durationSeconds > 0L) b.durationSeconds else b.eventCount.toLong()
                val (_, barColor) = resolveEchoToneColors(b.dominantTone, isDark)
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Box(
                        modifier = Modifier.height(52.dp),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        if (score > 0L) {
                            val hDp = (10f + (score.toFloat() / maxScore.toFloat()) * 42f).dp
                            Box(
                                modifier = Modifier
                                    .width(14.dp)
                                    .height(hDp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(barColor),
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(emptyDotColor),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = b.label,
                        color = if (score > 0L) palette.ink else palette.inkMuted,
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

/** 本月 30 天柔和圆点活跃日历（10 列 × 3 行） */
@Composable
private fun MonthCompanionDots(
    buckets: List<DailyRhythmBucket>,
    isDark: Boolean,
    emptyDotColor: Color,
) {
    val palette = Xiu.palette
    val maxDur = remember(buckets) {
        buckets.maxOfOrNull { it.durationSeconds }?.coerceAtLeast(1L) ?: 1L
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.mvp_echo_month_rhythm),
            color = palette.inkSecondary,
            fontSize = 11.5.sp,
        )
        val rows = remember(buckets) { buckets.take(30).chunked(10) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowItems.forEach { b ->
                        val active = b.eventCount > 0 || b.durationSeconds > 0L
                        val (_, dotColor) = resolveEchoToneColors(b.dominantTone, isDark)
                        val alpha = if (!active) 1f else (0.55f + 0.45f * (b.durationSeconds.toFloat() / maxDur.toFloat())).coerceIn(0.55f, 1f)
                        Box(
                            modifier = Modifier.size(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (active) 11.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(if (active) dotColor.copy(alpha = alpha) else emptyDotColor),
                            )
                        }
                    }
                    repeat((10 - rowItems.size).coerceAtLeast(0)) {
                        Spacer(Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

/** 年度轻杂志封面拼图墙（3 列真实缩略图或三色封面，点击直达） */
@Composable
private fun YearCoverMosaicWall(
    covers: List<EchoCoverRef>,
    resolveRecord: (Long, String?) -> DownloadEntity?,
    container: AppContainer,
    isDark: Boolean,
    onTapCover: (EchoCoverRef) -> Unit,
) {
    val palette = Xiu.palette
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.mvp_echo_year_wall),
            color = palette.inkSecondary,
            fontSize = 11.5.sp,
        )
        val rows = remember(covers) { covers.take(6).chunked(3) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { ref ->
                        val rec = resolveRecord(ref.itemId, ref.title)
                        val (bgTint, accent) = resolveEchoToneColors(ref.tone, isDark)
                        val thumb = rememberEchoThumbnail(rec, container)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(0.92f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(bgTint)
                                .clickable { onTapCover(ref) },
                        ) {
                            if (thumb != null) {
                                Image(
                                    bitmap = thumb.asImageBitmap(),
                                    contentDescription = ref.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .background(Color(0x66000000)),
                                )
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(9.dp),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (thumb != null) Color(0xFFE2E8F0) else accent),
                                )
                                Text(
                                    text = DailyEchoRepository.stripFileExtension(ref.title),
                                    color = if (thumb != null) Color(0xFFF8FAFC) else palette.ink,
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    repeat((3 - row.size).coerceAtLeast(0)) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/** 独立主角卡片：昨日最常回放（真实缩略图/占位封面 + 收工时刻徽章 + 点击直达打开/续播） */
@Composable
private fun HeroReplayCard(
    title: String,
    replayCount: Int,
    latestActiveTime: String?,
    isYesterday: Boolean,
    tone: EchoTone,
    record: DownloadEntity?,
    container: AppContainer,
    cardBg: Color,
    cardBorder: Color,
    subtleSurface: Color,
    onClick: () -> Unit,
) {
    val palette = Xiu.palette
    val (coverBg, accentColor) = resolveEchoToneColors(tone, palette.isDark)
    val thumb = rememberEchoThumbnail(record, container)
    val fallbackIcon = when (tone) {
        EchoTone.SLATE -> R.drawable.ic_play
        EchoTone.SAGE -> R.drawable.ic_audio
        EchoTone.AMBER -> R.drawable.ic_article
        EchoTone.NEUTRAL -> R.drawable.ic_sparkles
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(cardBg)
            .border(0.75.dp, cardBorder, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 真实缩略图 / 低饱和杂志占位封面
        Box(
            modifier = Modifier
                .size(68.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(coverBg),
            contentAlignment = Alignment.Center,
        ) {
            if (thumb != null) {
                Image(
                    bitmap = thumb.asImageBitmap(),
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                XiuIcon(
                    res = fallbackIcon,
                    size = 26.dp,
                    tint = accentColor,
                    contentDescription = null,
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(if (isYesterday) R.string.mvp_echo_hero_yesterday else R.string.mvp_echo_hero_range),
                    color = accentColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (!latestActiveTime.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(subtleSurface)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.mvp_echo_wrapup_badge, latestActiveTime),
                            color = palette.inkSecondary,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Text(
                text = title,
                color = palette.ink,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                lineHeight = 20.sp,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.mvp_echo_replays_badge, replayCount),
                    color = palette.inkSecondary,
                    fontSize = 12.sp,
                )
                Text("·", color = palette.inkMuted, fontSize = 12.sp)
                Text(
                    text = stringResource(R.string.mvp_echo_hero_tap_hint),
                    color = palette.inkMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 异步加载库内真实缩略图（仅针对非保险箱有效记录） */
@Composable
private fun rememberEchoThumbnail(
    record: DownloadEntity?,
    container: AppContainer,
): Bitmap? {
    var bmp by remember(record?.id, record?.contentUri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(record?.id, record?.contentUri) {
        val rec = record ?: return@LaunchedEffect
        val uri = rec.contentUri?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
        val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
        val isImage = SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)
        val isVideo = rec.kind == "VIDEO" || rec.mimeType.startsWith("video/")
        if (isVideo || isAudio || isPdf || isImage) {
            bmp = container.thumbnails.load(
                id = rec.id,
                contentUri = uri,
                isAudio = isAudio,
                isPdf = isPdf,
                isImage = isImage,
            )
        }
    }
    return bmp
}
