package com.bx.xiutanmu.core.echo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.database.DailyActivityDao
import com.bx.xiutanmu.core.database.DailyActivityEntity
import com.bx.xiutanmu.core.database.DailyEchoCacheEntity
import com.bx.xiutanmu.core.download.MediaStoreWriter
import com.bx.xiutanmu.core.sniffer.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 澄镜足迹统计周期 */
enum class EchoRange(val label: String) {
    YESTERDAY("昨日"),
    WEEK("本周"),
    MONTH("本月"),
    YEAR("年度"),
}

/** 澄镜足迹低饱和三色视觉分类（与 v1.3 阅读器保持一致：视频烟蓝 / 音频青苔 / 文档与笔记琥珀） */
enum class EchoTone {
    /** 视频 · 烟蓝 */
    SLATE,
    /** 音频 · 青苔 */
    SAGE,
    /** 文档与笔记 · 琥珀 */
    AMBER,
    /** 中性辅助标签 */
    NEUTRAL,
}

/** 单个自然日（或年度月份）的陪伴节奏桶 */
data class DailyRhythmBucket(
    /** yyyy-MM-dd（年度模式下为 yyyy-MM） */
    val date: String,
    /** 展示短标（如「周一」「29」「12月」） */
    val label: String,
    val durationSeconds: Long,
    val eventCount: Int,
    /** 当日主陪伴品类色 */
    val dominantTone: EchoTone,
)

/** 足迹主角/拼图墙关联条目引用 */
data class EchoCoverRef(
    val itemId: Long,
    val itemType: String,
    val title: String,
    val playCount: Int,
    val tone: EchoTone,
)

/** 三色横向分段占比（0 值维度严格为 0f） */
data class EchoDurationShare(
    val videoRatio: Float,
    val audioRatio: Float,
    val docNoteRatio: Float,
) {
    val hasAny: Boolean
        get() = videoRatio > 0f || audioRatio > 0f || docNoteRatio > 0f
}

/** 非零维度胶囊标签 */
data class EchoCapsuleItem(
    val tone: EchoTone,
    val label: String,
)

/** 晨间短评附带的可点击轻量行动 */
enum class EchoActionKind {
    /** 打开或续播原条目 */
    OPEN_ITEM,
    /** 用澄镜整理成步骤卡 / 要点 */
    STEP_CARD,
    /** 无额外行动 */
    NONE,
}

/** 去复读化的本地短评与轻量行动建议 */
data class EchoEditorialSuggestion(
    val observation: String,
    val primaryAction: EchoActionKind,
    val secondaryAction: EchoActionKind = EchoActionKind.NONE,
    val targetItemId: Long = 0L,
    val targetTitle: String? = null,
    val targetItemType: String? = null,
)

/**
 * 100% 本地 SQLite 实时聚合的足迹统计摘要（零 Token 消耗，严格排除加密保险箱）。
 */
data class EchoStats(
    val range: EchoRange,
    val startDate: String,
    val endDate: String,
    val totalDurationSeconds: Long,
    val totalEvents: Int,
    val videoCount: Int,
    val audioCount: Int,
    val documentCount: Int,
    val noteCount: Int,
    val aiActionCount: Int,
    val mutedPopupsCount: Int,
    val topReplayedTitle: String?,
    val topReplayedCount: Int,
    val latestActiveTime: String?,
    val activeDaysCount: Int,
    val videoDurationSeconds: Long = 0L,
    val audioDurationSeconds: Long = 0L,
    val docNoteDurationSeconds: Long = 0L,
    val topReplayedItemId: Long = 0L,
    val topReplayedItemType: String? = null,
    val dailyBuckets: List<DailyRhythmBucket> = emptyList(),
    val featuredItems: List<EchoCoverRef> = emptyList(),
) {
    val isQuiet: Boolean
        get() = totalEvents == 0 && mutedPopupsCount == 0
}

/**
 * 澄镜足迹 · 昨日回响仓库：
 * - 负责非保险箱行为的轻量异步打点；
 * - 100% 本地 SQLite 聚合统计（昨日 / 本周 / 本月 / 年度）；
 * - 按日缓存 AI 走心短评（每日最多 1 次，断网不瞎编）；
 * - 生成冷雾风竖屏分享长图并保存至相册。
 */
class DailyEchoRepository(
    private val context: Context,
    private val dao: DailyActivityDao,
    private val aiClient: AiAssistantClient,
    private val mediaStore: MediaStoreWriter,
) {
    /**
     * 记录一条普通库内或浏览行为。
     * 硬红线：[isVault] 为 true 时直接丢弃，绝不写入 `daily_activity_log`。
     */
    suspend fun recordActivity(
        itemId: Long = 0L,
        itemType: String,
        title: String,
        action: String,
        durationSeconds: Int = 0,
        mutedPopupsCount: Int = 0,
        isVault: Boolean = false,
        timestampMs: Long = System.currentTimeMillis(),
    ) = withContext(Dispatchers.IO) {
        if (isVault) return@withContext
        val zdt = Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
        val safeTitle = sanitizeTitle(title)
        runCatching {
            dao.insert(
                DailyActivityEntity(
                    date = zdt.toLocalDate().format(DATE_FMT),
                    itemId = itemId,
                    itemType = itemType.lowercase(),
                    title = safeTitle,
                    action = action.lowercase(),
                    durationSeconds = durationSeconds.coerceAtLeast(0),
                    activeHour = zdt.hour,
                    timestamp = timestampMs,
                    mutedPopupsCount = mutedPopupsCount.coerceAtLeast(0),
                ),
            )
        }
    }

    /** 订阅指定周期的本地实时统计 */
    fun observeStats(range: EchoRange, today: LocalDate = LocalDate.now()): Flow<EchoStats> {
        val (start, end) = dateBoundsFor(range, today)
        return dao.observeByDateRange(start, end).map { list ->
            aggregateStats(range, start, end, list)
        }
    }

    /** 一次性查询指定周期统计 */
    suspend fun loadStats(range: EchoRange, today: LocalDate = LocalDate.now()): EchoStats = withContext(Dispatchers.IO) {
        val (start, end) = dateBoundsFor(range, today)
        aggregateStats(range, start, end, dao.getByDateRange(start, end))
    }

    /** 订阅指定日期的缓存 AI 走心短评 */
    fun observeCachedComment(date: String): Flow<DailyEchoCacheEntity?> = dao.observeEchoComment(date)

    /** 读取指定日期的缓存 AI 走心短评 */
    suspend fun getCachedComment(date: String): DailyEchoCacheEntity? = withContext(Dispatchers.IO) {
        dao.getEchoComment(date)
    }

    /**
     * 按日期生成 AI 走心短评（1–2 句去复读化轻观察），每日最多生成 1 次并缓存至 SQLite。
     * - 严禁复读各项时长与数量清单，而是结合最常回放、收工时刻或最近高亮批注写出简洁克制的观察；
     * - 若已有缓存则直接返回，绝不重复扣额度；断网或未配置 AI 时返回明确提示，绝不瞎编。
     */
    suspend fun generateOrLoadAiComment(
        date: String,
        stats: EchoStats,
        aiEnabled: Boolean,
        baseUrl: String,
        model: String,
        recentHighlight: String? = null,
    ): Result<DailyEchoCacheEntity> = withContext(Dispatchers.IO) {
        val cached = dao.getEchoComment(date)
        if (cached != null && cached.comment.isNotBlank()) {
            return@withContext Result.success(cached)
        }
        if (stats.isQuiet) {
            return@withContext Result.failure(IllegalStateException("昨天很安静，暂无可回响的记录"))
        }
        if (!isNetworkAvailable()) {
            return@withContext Result.failure(IllegalStateException("当前离线，已为你展示本地轻观察"))
        }
        if (!aiEnabled || baseUrl.isBlank() || model.isBlank()) {
            return@withContext Result.failure(IllegalStateException("尚未启用 AI 助手，可在「设置 → AI 助手」配置模型"))
        }

        val dominantLabel = when (resolveDominantTone(stats)) {
            EchoTone.SLATE -> "影像观看"
            EchoTone.SAGE -> "音频陪伴"
            EchoTone.AMBER -> "文档与笔记阅读"
            EchoTone.NEUTRAL -> "安静整理"
        }
        val prompt = buildString {
            appendLine("请基于以下本地脱敏线索，写 1 到 2 句克制、温润、像纸质书签一样的中文短评（总字数 35–65 字，不要用 Markdown 符号）：")
            appendLine("【硬性要求】禁止把时长、视频条数、音频条数、文档数量或静音次数逐项报数念出来，只给出一句有温度的观察或轻提醒。")
            appendLine("- 周期：${stats.range.label}（$date）")
            appendLine("- 主氛围：$dominantLabel")
            if (!stats.topReplayedTitle.isNullOrBlank()) {
                val cleanTop = stripFileExtension(stats.topReplayedTitle)
                appendLine("- 最常回放：《$cleanTop》（反复回味 ${stats.topReplayedCount} 次）")
            }
            if (!recentHighlight.isNullOrBlank()) {
                appendLine("- 最近记下的一句高亮/批注：「${recentHighlight.trim().take(70)}」")
            }
            if (!stats.latestActiveTime.isNullOrBlank()) {
                appendLine("- 收工时刻：${stats.latestActiveTime}")
            }
        }

        val reply = aiClient.simpleChat(
            baseUrl = baseUrl,
            model = model,
            systemPrompt = "你是「澄镜 · Siftkeep」的轻杂志编者。语气克制、清透、不煽情不说教，严禁复读任何统计报表数字清单，只用 1–2 句自然中文写下简短观察，绝不编造未提供的内容。",
            userPrompt = prompt,
            callType = "SUMMARY",
        )
        reply.fold(
            onSuccess = { raw ->
                val text = raw
                    .replace(Regex("""[*#`>]"""), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .take(150)
                if (text.length < 6) {
                    Result.failure(IllegalStateException("模型未返回有效短评，请稍后重试"))
                } else {
                    val entity = DailyEchoCacheEntity(date = date, comment = text)
                    dao.upsertEchoComment(entity)
                    Result.success(entity)
                }
            },
            onFailure = { e ->
                Result.failure(IllegalStateException("生成短评失败：${e.message ?: "请检查 AI 配置"}"))
            },
        )
    }

    /**
     * 渲染 1080×1920 纸白/暗房轻杂志风竖屏分享长图，并保存至系统相册。
     */
    suspend fun exportShareCard(
        stats: EchoStats,
        comment: String?,
        companionDays: Long,
        darkTheme: Boolean,
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = renderShareCardBitmap(stats, comment, companionDays, darkTheme)
            val tmpDir = File(context.cacheDir, "echo_share").apply { mkdirs() }
            val tmpFile = File(tmpDir, "Siftkeep-Echo-${stats.endDate}.png")
            FileOutputStream(tmpFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            bmp.recycle()
            val published = mediaStore.publishToSystemGallery(
                displayName = "澄镜足迹-${stats.range.label}-${stats.endDate}.png",
                mimeType = "image/png",
                kind = MediaKind.IMAGE,
            ) { out ->
                tmpFile.inputStream().use { it.copyTo(out, 64 * 1024) }
            }
            tmpFile.delete()
            published.uri
        }
    }

    private fun isNetworkAvailable(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val active = cm?.activeNetwork
        val caps = if (active != null) cm.getNetworkCapabilities(active) else null
        caps != null &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: SecurityException) {
        false
    } catch (_: Throwable) {
        false
    }

    companion object {
        private val DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

        /**
         * 按本地自然日计算守护天数（跨午夜自动 +1，覆盖安装不归零）。
         * 取 [firstLaunchMs] 与 [packageFirstInstallMs] 中有效的更早值。
         */
        fun computeCompanionDays(
            firstLaunchMs: Long,
            packageFirstInstallMs: Long,
            today: LocalDate = LocalDate.now(),
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): Long {
            val candidates = listOf(firstLaunchMs, packageFirstInstallMs).filter { it > 0L }
            val earliestMs = candidates.minOrNull() ?: return 1L
            val startDate = Instant.ofEpochMilli(earliestMs).atZone(zoneId).toLocalDate()
            val diff = ChronoUnit.DAYS.between(startDate, today)
            return (diff + 1L).coerceAtLeast(1L)
        }

        /** 计算指定周期对应的 `[startDate, endDate]`（闭区间 yyyy-MM-dd） */
        fun dateBoundsFor(range: EchoRange, today: LocalDate = LocalDate.now()): Pair<String, String> {
            return when (range) {
                EchoRange.YESTERDAY -> {
                    val y = today.minusDays(1)
                    y.format(DATE_FMT) to y.format(DATE_FMT)
                }
                EchoRange.WEEK -> {
                    today.minusDays(6).format(DATE_FMT) to today.format(DATE_FMT)
                }
                EchoRange.MONTH -> {
                    today.minusDays(29).format(DATE_FMT) to today.format(DATE_FMT)
                }
                EchoRange.YEAR -> {
                    LocalDate.of(today.year, 1, 1).format(DATE_FMT) to today.format(DATE_FMT)
                }
            }
        }

        /** 将条目类型映射为低饱和三色（视频烟蓝 / 音频青苔 / 文档与笔记琥珀） */
        fun toneForItemType(itemType: String?): EchoTone = when (itemType?.trim()?.lowercase()) {
            "video" -> EchoTone.SLATE
            "audio" -> EchoTone.SAGE
            "pdf", "word", "excel", "document", "note", "docx", "md" -> EchoTone.AMBER
            else -> EchoTone.NEUTRAL
        }

        /** 计算当前周期的主氛围色调 */
        fun resolveDominantTone(stats: EchoStats): EchoTone {
            val share = computeDurationShare(stats)
            if (!share.hasAny) return EchoTone.NEUTRAL
            return when {
                share.videoRatio >= share.audioRatio && share.videoRatio >= share.docNoteRatio -> EchoTone.SLATE
                share.audioRatio >= share.docNoteRatio -> EchoTone.SAGE
                else -> EchoTone.AMBER
            }
        }

        /**
         * 计算横向圆角三色分段占比条比例（纯 Kotlin 可单测）：
         * - 优先按真实沉浸时长（视频 / 音频 / 文档与笔记）计算比例；
         * - 若某类有交互次数但总时长为 0，则优雅回退按条目计数比例；
         * - 值为 0 的品类严格返回 0f，不占任何像素。
         */
        fun computeDurationShare(stats: EchoStats): EchoDurationShare {
            val docNoteCount = stats.documentCount + stats.noteCount
            val vDur = stats.videoDurationSeconds.coerceAtLeast(0L)
            val aDur = stats.audioDurationSeconds.coerceAtLeast(0L)
            val dDur = stats.docNoteDurationSeconds.coerceAtLeast(0L)
            val totalDur = vDur + aDur + dDur
            if (totalDur > 0L) {
                return EchoDurationShare(
                    videoRatio = vDur.toFloat() / totalDur.toFloat(),
                    audioRatio = aDur.toFloat() / totalDur.toFloat(),
                    docNoteRatio = dDur.toFloat() / totalDur.toFloat(),
                )
            }
            val totalCnt = stats.videoCount + stats.audioCount + docNoteCount
            if (totalCnt > 0) {
                return EchoDurationShare(
                    videoRatio = stats.videoCount.toFloat() / totalCnt.toFloat(),
                    audioRatio = stats.audioCount.toFloat() / totalCnt.toFloat(),
                    docNoteRatio = docNoteCount.toFloat() / totalCnt.toFloat(),
                )
            }
            return EchoDurationShare(0f, 0f, 0f)
        }

        /**
         * 构造非零维度胶囊标签（纯 Kotlin 可单测）：
         * 严禁展示任何 0 值维度，仅按需输出简洁胶囊（如「视频 5」「音频 1」「笔记 1」）。
         */
        fun buildNonZeroCapsules(stats: EchoStats, isEn: Boolean = false): List<EchoCapsuleItem> {
            val out = ArrayList<EchoCapsuleItem>()
            if (stats.videoCount > 0) {
                out += EchoCapsuleItem(EchoTone.SLATE, if (isEn) "Video ${stats.videoCount}" else "视频 ${stats.videoCount}")
            }
            if (stats.audioCount > 0) {
                out += EchoCapsuleItem(EchoTone.SAGE, if (isEn) "Audio ${stats.audioCount}" else "音频 ${stats.audioCount}")
            }
            if (stats.documentCount > 0) {
                out += EchoCapsuleItem(EchoTone.AMBER, if (isEn) "Docs ${stats.documentCount}" else "文档 ${stats.documentCount}")
            }
            if (stats.noteCount > 0) {
                out += EchoCapsuleItem(EchoTone.AMBER, if (isEn) "Notes ${stats.noteCount}" else "笔记 ${stats.noteCount}")
            }
            if (stats.aiActionCount > 0) {
                out += EchoCapsuleItem(EchoTone.NEUTRAL, if (isEn) "AI Notes ${stats.aiActionCount}" else "AI 整理 ${stats.aiActionCount}")
            }
            if (stats.mutedPopupsCount > 0) {
                out += EchoCapsuleItem(EchoTone.NEUTRAL, if (isEn) "Muted ${stats.mutedPopupsCount}" else "静默护航 ${stats.mutedPopupsCount}")
            }
            return out
        }

        /**
         * 纯本地去复读化晨间轻观察模板 + 可点击行动建议（纯 Kotlin 可单测，零网络零耗电）：
         * - 绝不把时长、视频/音频/文档条数逐项念一遍；
         * - 优先围绕最常回放条目或最近划线批注给出 1 句简洁克制的观察，并配可点行动按钮。
         */
        fun buildLocalEditorialSuggestion(
            stats: EchoStats,
            recentHighlight: String? = null,
            isEn: Boolean = false,
        ): EchoEditorialSuggestion {
            if (stats.isQuiet) {
                return EchoEditorialSuggestion(
                    observation = if (isEn) {
                        "A quiet pause in your library. Leaving blank pages is part of keeping things calm."
                    } else {
                        "这段时间很安静，留白也是日常里舒服的节奏。"
                    },
                    primaryAction = EchoActionKind.NONE,
                )
            }

            val topTitle = stats.topReplayedTitle?.takeIf { it.isNotBlank() }?.let { stripFileExtension(it) }
            val topType = stats.topReplayedItemType?.lowercase().orEmpty()
            val highlight = recentHighlight?.trim()?.takeIf { it.length >= 4 }?.take(44)
            val lateHour = stats.latestActiveTime?.substringBefore(':')?.toIntOrNull()
            val isLateNight = lateHour != null && (lateHour >= 22 || lateHour < 5)

            val observation = when {
                topTitle != null && highlight != null -> if (isEn) {
                    "You kept returning to \"$topTitle\" and saved a thought worth revisiting: \"$highlight\"."
                } else {
                    "反复翻看了《$topTitle》，也顺手留下了「$highlight」这句想法，适合趁热收进笔记。"
                }
                topTitle != null && stats.topReplayedCount >= 2 -> if (isEn) {
                    "\"$topTitle\" stayed with you across multiple replays — worth turning its key takeaways into a crisp note."
                } else {
                    "《$topTitle》被你反复回味了好几遍，里头大概有值得留存的关键片段。"
                }
                highlight != null -> if (isEn) {
                    "A line you marked recently stood out: \"$highlight\"."
                } else {
                    "最近留下的那句「$highlight」，读起来依然很耐回味。"
                }
                topTitle != null && isLateNight -> if (isEn) {
                    "You wrapped up the evening with \"$topTitle\" around ${stats.latestActiveTime}. Pick up right where you paused."
                } else {
                    "夜里 ${stats.latestActiveTime} 还在看《$topTitle》，想接着翻的话随时点开就能续上。"
                }
                topTitle != null -> if (isEn) {
                    "\"$topTitle\" was your main companion this ${stats.range.name.lowercase()} — open it anytime to continue."
                } else {
                    "这段时间最常陪在手边的是《$topTitle》，随时可以接着翻阅。"
                }
                isLateNight -> if (isEn) {
                    "You called it a night at ${stats.latestActiveTime}. Everything stays neatly organized right on your device."
                } else {
                    "在 ${stats.latestActiveTime} 轻轻收了工，所有翻阅过的痕迹都安静留在本地。"
                }
                else -> if (isEn) {
                    "Calm, unhurried pace — every file and note stays neatly in your own folders."
                } else {
                    "不紧不慢的陪伴节奏，所有看过的、听过的都安安静静留在自己的目录里。"
                }
            }

            val hasTarget = topTitle != null
            val primaryAction = if (hasTarget) EchoActionKind.OPEN_ITEM else EchoActionKind.NONE
            val secondaryAction = when {
                !hasTarget -> EchoActionKind.NONE
                topType in setOf("video", "audio", "document", "pdf", "word", "note", "docx", "md") -> EchoActionKind.STEP_CARD
                else -> EchoActionKind.STEP_CARD
            }
            return EchoEditorialSuggestion(
                observation = observation,
                primaryAction = primaryAction,
                secondaryAction = secondaryAction,
                targetItemId = stats.topReplayedItemId,
                targetTitle = stats.topReplayedTitle,
                targetItemType = stats.topReplayedItemType,
            )
        }

        /** 纯函数聚合本地足迹记录，便于单测直接验证 */
        fun aggregateStats(
            range: EchoRange,
            startDate: String,
            endDate: String,
            records: List<DailyActivityEntity>,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): EchoStats {
            var totalDuration = 0L
            var videoDuration = 0L
            var audioDuration = 0L
            var docNoteDuration = 0L
            var videoCount = 0
            var audioCount = 0
            var documentCount = 0
            var noteCount = 0
            var aiActionCount = 0
            var mutedCount = 0
            // 优先按 itemId（> 0L）聚合回放计数并保留最新标题，避免重名文件误合并或改名后断开；仅 itemId == 0L 回退到 title
            val replayCounter = mutableMapOf<String, Int>()
            val replayTitleByKey = mutableMapOf<String, String>()
            val replayItemIdByKey = mutableMapOf<String, Long>()
            val replayTypeByKey = mutableMapOf<String, String>()
            val activeDates = mutableSetOf<String>()
            var latestTs = 0L

            // 按自然日/月收集节奏桶中间态
            class DayAcc {
                var duration: Long = 0L
                var events: Int = 0
                var vDur: Long = 0L
                var aDur: Long = 0L
                var dDur: Long = 0L
                var vCnt: Int = 0
                var aCnt: Int = 0
                var dCnt: Int = 0
                fun dominantTone(): EchoTone {
                    val durSum = vDur + aDur + dDur
                    if (durSum > 0L) {
                        return when {
                            vDur >= aDur && vDur >= dDur -> EchoTone.SLATE
                            aDur >= dDur -> EchoTone.SAGE
                            else -> EchoTone.AMBER
                        }
                    }
                    val cntSum = vCnt + aCnt + dCnt
                    if (cntSum > 0) {
                        return when {
                            vCnt >= aCnt && vCnt >= dCnt -> EchoTone.SLATE
                            aCnt >= dCnt -> EchoTone.SAGE
                            else -> EchoTone.AMBER
                        }
                    }
                    return EchoTone.NEUTRAL
                }
            }
            val bucketMap = mutableMapOf<String, DayAcc>()

            records.forEach { rec ->
                if (rec.date.isNotBlank()) activeDates.add(rec.date)
                mutedCount += rec.mutedPopupsCount.coerceAtLeast(0)
                if (rec.action == "muted" || rec.itemType == "shield") return@forEach

                val dur = rec.durationSeconds.coerceAtLeast(0)
                totalDuration += dur
                if (rec.timestamp > latestTs) latestTs = rec.timestamp

                val bucketKey = if (range == EchoRange.YEAR && rec.date.length >= 7) rec.date.substring(0, 7) else rec.date
                val acc = if (bucketKey.isNotBlank()) bucketMap.getOrPut(bucketKey) { DayAcc() } else null
                acc?.let {
                    it.duration += dur
                    it.events += 1
                }

                when (val t = rec.itemType.lowercase()) {
                    "video" -> {
                        videoCount++
                        videoDuration += dur
                        acc?.let { it.vDur += dur; it.vCnt++ }
                    }
                    "audio" -> {
                        audioCount++
                        audioDuration += dur
                        acc?.let { it.aDur += dur; it.aCnt++ }
                    }
                    "pdf", "word", "excel", "document" -> {
                        documentCount++
                        docNoteDuration += dur
                        acc?.let { it.dDur += dur; it.dCnt++ }
                    }
                    "note" -> {
                        noteCount++
                        docNoteDuration += dur
                        acc?.let { it.dDur += dur; it.dCnt++ }
                    }
                    else -> {
                        if (t.isNotBlank()) acc?.let { it.dDur += dur; it.dCnt++ }
                    }
                }
                if (rec.action in setOf("transcribe", "summary")) {
                    aiActionCount++
                }
                if (rec.action in setOf("play", "read", "note_created", "summary", "transcribe")) {
                    val isReplayAction = rec.action in setOf("play", "read")
                    val key = when {
                        rec.itemId > 0L -> "id:${rec.itemId}"
                        rec.title.isNotBlank() -> "title:${rec.title}"
                        else -> null
                    }
                    if (key != null && isReplayAction) {
                        replayCounter[key] = (replayCounter[key] ?: 0) + 1
                        if (rec.title.isNotBlank()) replayTitleByKey[key] = rec.title
                        if (rec.itemId > 0L) replayItemIdByKey[key] = rec.itemId
                        if (rec.itemType.isNotBlank()) replayTypeByKey[key] = rec.itemType.lowercase()
                    }
                }
            }

            // 为封面拼图墙汇总最多 6 个代表条目（先放回放最多的，再补非回放的新建/整理条目）
            val featuredCounter = LinkedHashMap<String, EchoCoverRef>()
            replayCounter.entries
                .sortedByDescending { it.value }
                .forEach { (key, cnt) ->
                    val title = replayTitleByKey[key].orEmpty()
                    if (title.isNotBlank()) {
                        val t = replayTypeByKey[key].orEmpty()
                        featuredCounter[key] = EchoCoverRef(
                            itemId = replayItemIdByKey[key] ?: 0L,
                            itemType = t,
                            title = title,
                            playCount = cnt,
                            tone = toneForItemType(t),
                        )
                    }
                }
            if (featuredCounter.size < 6) {
                records.asReversed().forEach { rec ->
                    if (featuredCounter.size >= 6) return@forEach
                    if (rec.action == "muted" || rec.itemType == "shield" || rec.title.isBlank()) return@forEach
                    val key = if (rec.itemId > 0L) "id:${rec.itemId}" else "title:${rec.title}"
                    if (!featuredCounter.containsKey(key)) {
                        val t = rec.itemType.lowercase()
                        featuredCounter[key] = EchoCoverRef(
                            itemId = rec.itemId,
                            itemType = t,
                            title = rec.title,
                            playCount = 1,
                            tone = toneForItemType(t),
                        )
                    }
                }
            }

            val topEntry = replayCounter.maxByOrNull { it.value }
            val topTitle = topEntry?.let { replayTitleByKey[it.key] }
            val topItemId = topEntry?.let { replayItemIdByKey[it.key] } ?: 0L
            val topItemType = topEntry?.let { replayTypeByKey[it.key] }
            val latestTimeStr = if (latestTs > 0L) {
                val zdt: ZonedDateTime = Instant.ofEpochMilli(latestTs).atZone(zoneId)
                "%02d:%02d".format(zdt.hour, zdt.minute)
            } else {
                null
            }
            val contentEvents = records.count { it.action != "muted" && it.itemType != "shield" }

            // 构建完整连续的周期节奏桶（供本周竖柱条、本月圆点日历、年度月度节奏使用）
            val dailyBuckets = buildRhythmBuckets(range, startDate, endDate) { key ->
                val acc = bucketMap[key]
                Triple(acc?.duration ?: 0L, acc?.events ?: 0, acc?.dominantTone() ?: EchoTone.NEUTRAL)
            }

            return EchoStats(
                range = range,
                startDate = startDate,
                endDate = endDate,
                totalDurationSeconds = totalDuration,
                totalEvents = contentEvents,
                videoCount = videoCount,
                audioCount = audioCount,
                documentCount = documentCount,
                noteCount = noteCount,
                aiActionCount = aiActionCount,
                mutedPopupsCount = mutedCount,
                topReplayedTitle = topTitle,
                topReplayedCount = topEntry?.value ?: 0,
                latestActiveTime = latestTimeStr,
                activeDaysCount = activeDates.size,
                videoDurationSeconds = videoDuration,
                audioDurationSeconds = audioDuration,
                docNoteDurationSeconds = docNoteDuration,
                topReplayedItemId = topItemId,
                topReplayedItemType = topItemType,
                dailyBuckets = dailyBuckets,
                featuredItems = featuredCounter.values.take(6),
            )
        }

        private fun buildRhythmBuckets(
            range: EchoRange,
            startDate: String,
            endDate: String,
            lookup: (String) -> Triple<Long, Int, EchoTone>,
        ): List<DailyRhythmBucket> {
            val start = runCatching { LocalDate.parse(startDate, DATE_FMT) }.getOrNull() ?: return emptyList()
            val end = runCatching { LocalDate.parse(endDate, DATE_FMT) }.getOrNull() ?: return emptyList()
            if (end.isBefore(start)) return emptyList()
            return when (range) {
                EchoRange.YESTERDAY -> {
                    val (dur, ev, tone) = lookup(startDate)
                    listOf(DailyRhythmBucket(startDate, start.dayOfMonth.toString(), dur, ev, tone))
                }
                EchoRange.WEEK, EchoRange.MONTH -> {
                    val out = ArrayList<DailyRhythmBucket>()
                    var cur = start
                    while (!cur.isAfter(end)) {
                        val key = cur.format(DATE_FMT)
                        val (dur, ev, tone) = lookup(key)
                        val label = if (range == EchoRange.WEEK) weekdayShortZh(cur.dayOfWeek.value) else cur.dayOfMonth.toString()
                        out += DailyRhythmBucket(key, label, dur, ev, tone)
                        cur = cur.plusDays(1)
                    }
                    out
                }
                EchoRange.YEAR -> {
                    val out = ArrayList<DailyRhythmBucket>()
                    val maxMonth = end.monthValue.coerceIn(1, 12)
                    for (m in 1..maxMonth) {
                        val key = "%04d-%02d".format(start.year, m)
                        val (dur, ev, tone) = lookup(key)
                        out += DailyRhythmBucket(key, "${m}月", dur, ev, tone)
                    }
                    out
                }
            }
        }

        private fun weekdayShortZh(isoDayOfWeek: Int): String = when (isoDayOfWeek) {
            1 -> "一"
            2 -> "二"
            3 -> "三"
            4 -> "四"
            5 -> "五"
            6 -> "六"
            else -> "日"
        }

        fun formatDurationCompact(
            totalSeconds: Long,
            isEn: Boolean = java.util.Locale.getDefault().language.startsWith("en", ignoreCase = true),
        ): String {
            if (isEn) {
                if (totalSeconds <= 0L) return "0 min"
                val hours = totalSeconds / 3600L
                val mins = (totalSeconds % 3600L) / 60L
                return when {
                    hours > 0L && mins > 0L -> "${hours}h ${mins}m"
                    hours > 0L -> "${hours}h"
                    mins > 0L -> "${mins} min"
                    else -> "${totalSeconds}s"
                }
            }
            if (totalSeconds <= 0L) return "0 分钟"
            val hours = totalSeconds / 3600L
            val mins = (totalSeconds % 3600L) / 60L
            return when {
                hours > 0L && mins > 0L -> "${hours} 小时 ${mins} 分钟"
                hours > 0L -> "${hours} 小时"
                mins > 0L -> "${mins} 分钟"
                else -> "${totalSeconds} 秒"
            }
        }

        /** 去掉常见媒体与文档文件扩展名（如 .m4a / .mp4 / .mp3 / .pdf），保留纯标题展示（纯 Kotlin 可单测） */
        fun stripFileExtension(raw: String): String {
            val cleaned = raw.trim()
            if (cleaned.isEmpty()) return ""
            return cleaned.replace(
                Regex("""\.(m4a|mp4|mp3|wav|aac|flac|ogg|opus|webm|mkv|mov|avi|ts|pdf|docx?|xlsx?|csv|txt|md|png|jpe?g|webp)$""", RegexOption.IGNORE_CASE),
                "",
            ).trim().ifEmpty { cleaned }
        }

        private fun sanitizeTitle(raw: String): String {
            return raw.substringAfterLast('/')
                .substringAfterLast('\\')
                .replace(Regex("""\s+"""), " ")
                .trim()
                .take(48)
        }

        /** 绘制 1080×1920 纸白/暗房轻杂志风竖屏分享长图（纯 Android Canvas，零外部依赖，与足迹页风格严格对齐） */
        fun renderShareCardBitmap(
            stats: EchoStats,
            comment: String?,
            companionDays: Long,
            darkTheme: Boolean,
        ): Bitmap {
            val w = 1080
            val h = 1920
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)

            // 温润纸白 / 暗房轻杂志色板
            val bgTop = if (darkTheme) Color.parseColor("#12151C") else Color.parseColor("#F7F4EE")
            val bgBottom = if (darkTheme) Color.parseColor("#0D1016") else Color.parseColor("#EFEAE0")
            val cardBg = if (darkTheme) Color.parseColor("#1A1F29") else Color.parseColor("#FDFBF7")
            val subtleBg = if (darkTheme) Color.parseColor("#232936") else Color.parseColor("#F2EDE3")
            val borderCol = if (darkTheme) Color.parseColor("#2B3342") else Color.parseColor("#E5DFD3")
            val textPrimary = if (darkTheme) Color.parseColor("#F1EFEA") else Color.parseColor("#1A1916")
            val textSecondary = if (darkTheme) Color.parseColor("#9BA3B0") else Color.parseColor("#666157")

            // 低饱和三色（烟蓝视频 / 青苔音频 / 琥珀文档笔记）
            val slateBar = if (darkTheme) Color.parseColor("#7EA4CC") else Color.parseColor("#6A8BB0")
            val sageBar = if (darkTheme) Color.parseColor("#7CAE8C") else Color.parseColor("#6B9A77")
            val amberBar = if (darkTheme) Color.parseColor("#D1A44F") else Color.parseColor("#D0A042")
            val slateTint = if (darkTheme) Color.parseColor("#1E2B3B") else Color.parseColor("#E8F0F8")
            val sageTint = if (darkTheme) Color.parseColor("#1E2E26") else Color.parseColor("#E7F3EA")
            val amberTint = if (darkTheme) Color.parseColor("#332919") else Color.parseColor("#FFF4D6")

            fun barColorOf(tone: EchoTone): Int = when (tone) {
                EchoTone.SLATE -> slateBar
                EchoTone.SAGE -> sageBar
                EchoTone.AMBER -> amberBar
                EchoTone.NEUTRAL -> textSecondary
            }
            fun pillBgOf(tone: EchoTone): Int = when (tone) {
                EchoTone.SLATE -> slateTint
                EchoTone.SAGE -> sageTint
                EchoTone.AMBER -> amberTint
                EchoTone.NEUTRAL -> subtleBg
            }

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), bgTop, bgBottom, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            // 顶部杂志眉题（品牌 + 守护天数）
            val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 31f
                letterSpacing = 0.06f
            }
            canvas.drawText("澄镜 · Siftkeep   |   守护第 $companionDays 天", 84f, 138f, eyebrowPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 72f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            val heading = if (stats.range == EchoRange.YESTERDAY) "昨日回响" else "澄镜足迹 · ${stats.range.label}"
            canvas.drawText(heading, 84f, 238f, titlePaint)

            val dateText = if (stats.startDate == stats.endDate) stats.startDate else "${stats.startDate} ~ ${stats.endDate}"
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 34f
                typeface = Typeface.MONOSPACE
            }
            canvas.drawText(dateText, 84f, 302f, subPaint)

            // 收工时刻右上角徽章
            if (!stats.latestActiveTime.isNullOrBlank()) {
                val badgeText = "${stats.latestActiveTime} 收工"
                val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = textSecondary
                    textSize = 30f
                }
                val bw = badgePaint.measureText(badgeText) + 48f
                val badgeRect = RectF(w - 84f - bw, 260f, w - 84f, 318f)
                val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = subtleBg }
                canvas.drawRoundRect(badgeRect, 29f, 29f, badgeBgPaint)
                canvas.drawText(badgeText, badgeRect.left + 24f, 299f, badgePaint)
            }

            // 1. 顶部轻杂志主卡（大号沉浸时长 + 三色分段占比条 + 非零胶囊 + 节奏可视）
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardBg }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = borderCol
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }
            val mainCardBottom = if (stats.range == EchoRange.WEEK || stats.range == EchoRange.MONTH) 1040f else 890f
            val mainCard = RectF(72f, 360f, w - 72f, mainCardBottom)
            canvas.drawRoundRect(mainCard, 40f, 40f, cardPaint)
            canvas.drawRoundRect(mainCard, 40f, 40f, strokePaint)

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 32f
            }
            val bigNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 86f
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            }
            if (stats.isQuiet) {
                canvas.drawText("安静留白", 128f, 480f, bigNumPaint)
                val qBody = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textSecondary; textSize = 36f }
                drawWrappedText(canvas, "这段时间很安静，留白也是日常里舒服的节奏。", 128f, 570f, w - 256f, 54f, qBody, 3)
            } else {
                canvas.drawText("沉浸听 / 看 / 读时长", 128f, 444f, labelPaint)
                canvas.drawText(formatDurationCompact(stats.totalDurationSeconds, isEn = false), 128f, 554f, bigNumPaint)

                // 三色横向圆角分段占比条（仅绘非零项）
                val share = computeDurationShare(stats)
                val barLeft = 128f
                val barRight = w - 128f
                val barTop = 602f
                val barHeight = 24f
                val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = subtleBg }
                canvas.drawRoundRect(RectF(barLeft, barTop, barRight, barTop + barHeight), 12f, 12f, trackPaint)
                if (share.hasAny) {
                    val segs = listOf(
                        EchoTone.SLATE to share.videoRatio,
                        EchoTone.SAGE to share.audioRatio,
                        EchoTone.AMBER to share.docNoteRatio,
                    ).filter { it.second > 0f }
                    val gap = 8f
                    val availW = (barRight - barLeft) - gap * (segs.size - 1).coerceAtLeast(0)
                    var curX = barLeft
                    segs.forEachIndexed { idx, (tone, ratio) ->
                        val segW = if (idx == segs.lastIndex) (barRight - curX).coerceAtLeast(18f) else (availW * ratio).coerceAtLeast(18f)
                        val pSeg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColorOf(tone) }
                        canvas.drawRoundRect(RectF(curX, barTop, (curX + segW).coerceAtMost(barRight), barTop + barHeight), 12f, 12f, pSeg)
                        curX += segW + gap
                    }
                }

                // 仅非零维度简洁胶囊（0 值严格不展示）
                val capsules = buildNonZeroCapsules(stats, isEn = false)
                val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textPrimary; textSize = 31f }
                var pillX = 128f
                var pillY = 678f
                val pillH = 62f
                for (cap in capsules) {
                    val tw = pillTextPaint.measureText(cap.label)
                    val pw = tw + 66f
                    if (pillX + pw > w - 128f) {
                        pillX = 128f
                        pillY += pillH + 16f
                    }
                    if (pillY + pillH > mainCardBottom - 30f) break
                    val pBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pillBgOf(cap.tone) }
                    canvas.drawRoundRect(RectF(pillX, pillY, pillX + pw, pillY + pillH), 31f, 31f, pBg)
                    val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColorOf(cap.tone) }
                    canvas.drawCircle(pillX + 26f, pillY + pillH / 2f, 8f, dotP)
                    canvas.drawText(cap.label, pillX + 44f, pillY + 42f, pillTextPaint)
                    pillX += pw + 16f
                }

                // 本周 7 天柱状条 / 本月 30 天圆点日历
                if (stats.range == EchoRange.WEEK && stats.dailyBuckets.isNotEmpty()) {
                    val maxDur = stats.dailyBuckets.maxOf { it.durationSeconds.coerceAtLeast(it.eventCount.toLong()) }.coerceAtLeast(1L)
                    val chartLeft = 128f
                    val chartW = w - 256f
                    val step = chartW / stats.dailyBuckets.size.toFloat()
                    val baseLine = mainCardBottom - 76f
                    val maxBarH = 120f
                    val dayLabPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = textSecondary
                        textSize = 26f
                        textAlign = Paint.Align.CENTER
                    }
                    stats.dailyBuckets.forEachIndexed { idx, b ->
                        val cx = chartLeft + step * idx + step / 2f
                        val score = if (b.durationSeconds > 0L) b.durationSeconds else b.eventCount.toLong()
                        if (score > 0L) {
                            val bh = ((score.toFloat() / maxDur.toFloat()) * maxBarH).coerceAtLeast(22f)
                            val bp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = barColorOf(b.dominantTone) }
                            canvas.drawRoundRect(RectF(cx - 18f, baseLine - bh, cx + 18f, baseLine), 14f, 14f, bp)
                        } else {
                            val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = borderCol }
                            canvas.drawCircle(cx, baseLine - 10f, 8f, dp)
                        }
                        canvas.drawText(b.label, cx, baseLine + 38f, dayLabPaint)
                    }
                } else if (stats.range == EchoRange.MONTH && stats.dailyBuckets.isNotEmpty()) {
                    val cols = 10
                    val gridLeft = 136f
                    val cellW = (w - 272f) / cols.toFloat()
                    val startY = mainCardBottom - 165f
                    stats.dailyBuckets.take(30).forEachIndexed { idx, b ->
                        val col = idx % cols
                        val row = idx / cols
                        val cx = gridLeft + col * cellW + cellW / 2f
                        val cy = startY + row * 48f
                        val active = b.eventCount > 0 || b.durationSeconds > 0L
                        val dp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = if (active) barColorOf(b.dominantTone) else borderCol
                        }
                        canvas.drawCircle(cx, cy, if (active) 14f else 8f, dp)
                    }
                }
            }

            // 2. 主角卡片（最常回放）+ 轻杂志短评卡
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 38f
            }
            var cursorCardTop = mainCardBottom + 36f
            if (!stats.topReplayedTitle.isNullOrBlank()) {
                val heroCard = RectF(72f, cursorCardTop, w - 72f, cursorCardTop + 210f)
                canvas.drawRoundRect(heroCard, 36f, 36f, cardPaint)
                canvas.drawRoundRect(heroCard, 36f, 36f, strokePaint)
                val accentColor = barColorOf(toneForItemType(stats.topReplayedItemType))
                val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
                canvas.drawRoundRect(RectF(108f, cursorCardTop + 44f, 118f, cursorCardTop + 166f), 5f, 5f, accentPaint)

                canvas.drawText("最常回放", 148f, cursorCardTop + 76f, labelPaint)
                val cleanTitle = stripFileExtension(stats.topReplayedTitle)
                val suffix = "》 · ${stats.topReplayedCount} 次"
                val prefix = "《"
                val availW = (w - 260f) - bodyPaint.measureText(prefix) - bodyPaint.measureText(suffix)
                val fitted = ellipsizeTextToWidth(cleanTitle, bodyPaint, availW)
                canvas.drawText("$prefix$fitted$suffix", 148f, cursorCardTop + 148f, bodyPaint)
                cursorCardTop += 244f
            }

            // 3. 轻杂志短评卡
            val noteCard = RectF(72f, cursorCardTop, w - 72f, 1730f)
            canvas.drawRoundRect(noteCard, 36f, 36f, cardPaint)
            canvas.drawRoundRect(noteCard, 36f, 36f, strokePaint)
            val noteTitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 31f
            }
            canvas.drawText("澄镜轻笺", 128f, cursorCardTop + 74f, noteTitlePaint)
            val displayComment = comment?.takeIf { it.isNotBlank() }
                ?: buildLocalEditorialSuggestion(stats, isEn = false).observation
            drawWrappedText(canvas, displayComment, 128f, cursorCardTop + 144f, w - 256f, 60f, bodyPaint, maxLines = 5)

            // 底部隐私承诺
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 27f
            }
            canvas.drawText("纯本地零追踪统计 · 加密保险箱内容绝不参与记录与分享", 84f, 1824f, footerPaint)
            return bmp
        }

        private fun drawWrappedText(
            canvas: Canvas,
            text: String,
            x: Float,
            startY: Float,
            maxWidth: Float,
            lineHeight: Float,
            paint: Paint,
            maxLines: Int,
        ) {
            var line = StringBuilder()
            var y = startY
            var lineCount = 0
            for (ch in text) {
                val candidate = line.toString() + ch
                if (paint.measureText(candidate) > maxWidth && line.isNotEmpty()) {
                    canvas.drawText(line.toString(), x, y, paint)
                    line = StringBuilder().append(ch)
                    y += lineHeight
                    lineCount++
                    if (lineCount >= maxLines - 1) break
                } else {
                    line.append(ch)
                }
            }
            if (line.isNotEmpty() && lineCount < maxLines) {
                canvas.drawText(line.toString(), x, y, paint)
            }
        }

        private fun ellipsizeTextToWidth(text: String, paint: Paint, maxWidth: Float): String {
            if (maxWidth <= 0f || paint.measureText(text) <= maxWidth) return text
            val ellipsis = "…"
            val ellipsisW = paint.measureText(ellipsis)
            val limit = (maxWidth - ellipsisW).coerceAtLeast(0f)
            val sb = StringBuilder()
            for (ch in text) {
                if (paint.measureText(sb.toString() + ch) > limit) break
                sb.append(ch)
            }
            return sb.toString().trimEnd() + ellipsis
        }
    }
}
