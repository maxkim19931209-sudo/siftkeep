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
     * 按日期生成 AI 走心短评（2–3 句），每日最多生成 1 次并缓存至 SQLite。
     * - 若已有缓存则直接返回，绝不重复扣额度；
     * - 若断网或未配置 AI，返回明确失败原因，绝不瞎编。
     */
    suspend fun generateOrLoadAiComment(
        date: String,
        stats: EchoStats,
        aiEnabled: Boolean,
        baseUrl: String,
        model: String,
    ): Result<DailyEchoCacheEntity> = withContext(Dispatchers.IO) {
        val cached = dao.getEchoComment(date)
        if (cached != null && cached.comment.isNotBlank()) {
            return@withContext Result.success(cached)
        }
        if (stats.isQuiet) {
            return@withContext Result.failure(IllegalStateException("昨天很安静，暂无可回响的记录"))
        }
        if (!isNetworkAvailable()) {
            return@withContext Result.failure(IllegalStateException("当前离线，已为你展示本地统计"))
        }
        if (!aiEnabled || baseUrl.isBlank() || model.isBlank()) {
            return@withContext Result.failure(IllegalStateException("尚未启用 AI 助手，请先在「设置 → AI 助手」配置模型"))
        }

        val prompt = buildString {
            appendLine("请基于以下本地脱敏学习与媒体记录，写一段 2 到 3 句、克制温暖、不油腻的中文晨间短评（总字数控制在 55–90 字，不使用 Markdown 标题或列表）：")
            appendLine("- 日期：$date")
            appendLine("- 总沉浸时长：${formatDurationCompact(stats.totalDurationSeconds)}")
            appendLine("- 视频 ${stats.videoCount} 条 / 音频 ${stats.audioCount} 条 / 文档 ${stats.documentCount} 份 / 笔记 ${stats.noteCount} 篇 / AI 提炼 ${stats.aiActionCount} 次")
            if (stats.mutedPopupsCount > 0) appendLine("- 静音弹窗与跳转：${stats.mutedPopupsCount} 次")
            if (!stats.topReplayedTitle.isNullOrBlank()) appendLine("- 最常回看/回听：《${stats.topReplayedTitle}》（${stats.topReplayedCount} 次）")
            if (!stats.latestActiveTime.isNullOrBlank()) appendLine("- 最晚使用时间：${stats.latestActiveTime}")
        }

        val reply = aiClient.simpleChat(
            baseUrl = baseUrl,
            model = model,
            systemPrompt = "你是「澄镜 · Siftkeep」的晨间记录者。语气克制、清透、有分寸，像一张放在书桌上的纸笺，只写 2–3 句简洁短评，不要说教，不要编造未提供的数据。",
            userPrompt = prompt,
            callType = "SUMMARY",
        )
        reply.fold(
            onSuccess = { raw ->
                val text = raw
                    .replace(Regex("""[*#`>]"""), "")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .take(180)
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
     * 渲染 1080×1920 冷雾风竖屏分享长图，并保存至系统相册。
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
            val published = mediaStore.publishFile(
                source = tmpFile,
                displayName = "澄镜足迹-${stats.range.label}-${stats.endDate}.png",
                mimeType = "image/png",
                kind = MediaKind.IMAGE,
            )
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

        /** 纯函数聚合本地足迹记录，便于单测直接验证 */
        fun aggregateStats(
            range: EchoRange,
            startDate: String,
            endDate: String,
            records: List<DailyActivityEntity>,
            zoneId: ZoneId = ZoneId.systemDefault(),
        ): EchoStats {
            var totalDuration = 0L
            var videoCount = 0
            var audioCount = 0
            var documentCount = 0
            var noteCount = 0
            var aiActionCount = 0
            var mutedCount = 0
            // 优先按 itemId（> 0L）聚合回放计数并保留最新标题，避免重名文件误合并或改名后断开；仅 itemId == 0L 回退到 title
            val replayCounter = mutableMapOf<String, Int>()
            val replayTitleByKey = mutableMapOf<String, String>()
            val activeDates = mutableSetOf<String>()
            var latestTs = 0L

            records.forEach { rec ->
                if (rec.date.isNotBlank()) activeDates.add(rec.date)
                mutedCount += rec.mutedPopupsCount.coerceAtLeast(0)
                if (rec.action == "muted" || rec.itemType == "shield") return@forEach

                totalDuration += rec.durationSeconds.coerceAtLeast(0)
                if (rec.timestamp > latestTs) latestTs = rec.timestamp

                when (rec.itemType.lowercase()) {
                    "video" -> videoCount++
                    "audio" -> audioCount++
                    "pdf", "word", "excel", "document" -> documentCount++
                    "note" -> noteCount++
                }
                if (rec.action in setOf("transcribe", "summary")) {
                    aiActionCount++
                }
                if (rec.action in setOf("play", "read")) {
                    val key = when {
                        rec.itemId > 0L -> "id:${rec.itemId}"
                        rec.title.isNotBlank() -> "title:${rec.title}"
                        else -> null
                    }
                    if (key != null) {
                        replayCounter[key] = (replayCounter[key] ?: 0) + 1
                        if (rec.title.isNotBlank()) replayTitleByKey[key] = rec.title
                    }
                }
            }

            val topEntry = replayCounter.maxByOrNull { it.value }
            val topTitle = topEntry?.let { replayTitleByKey[it.key] }
            val latestTimeStr = if (latestTs > 0L) {
                val zdt: ZonedDateTime = Instant.ofEpochMilli(latestTs).atZone(zoneId)
                "%02d:%02d".format(zdt.hour, zdt.minute)
            } else {
                null
            }
            val contentEvents = records.count { it.action != "muted" && it.itemType != "shield" }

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
            )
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

        /** 绘制 1080×1920 冷雾风竖屏分享长图（纯 Android Canvas，零外部依赖） */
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

            val bgTop = if (darkTheme) Color.parseColor("#111318") else Color.parseColor("#F4F6F9")
            val bgBottom = if (darkTheme) Color.parseColor("#0B0C10") else Color.parseColor("#ECEFF4")
            val cardBg = if (darkTheme) Color.parseColor("#181B22") else Color.parseColor("#FFFFFF")
            val borderCol = if (darkTheme) Color.parseColor("#2A2F3A") else Color.parseColor("#E3E7EE")
            val textPrimary = if (darkTheme) Color.parseColor("#F4F3EF") else Color.parseColor("#14161A")
            val textSecondary = if (darkTheme) Color.parseColor("#9BA1AB") else Color.parseColor("#666D77")
            val accentMuted = if (darkTheme) Color.parseColor("#3B4454") else Color.parseColor("#DCE3EE")

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), bgTop, bgBottom, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

            // 顶部品牌与周期标签
            val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 34f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
            }
            canvas.drawText("澄镜 · Siftkeep  |  守护第 $companionDays 天", 84f, 150f, brandPaint)

            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 72f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val heading = if (stats.range == EchoRange.YESTERDAY) "昨日回响" else "澄镜足迹 · ${stats.range.label}"
            canvas.drawText(heading, 84f, 250f, titlePaint)

            val dateText = if (stats.startDate == stats.endDate) stats.startDate else "${stats.startDate} ~ ${stats.endDate}"
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 36f
            }
            canvas.drawText(dateText, 84f, 315f, subPaint)

            // 主数据卡片
            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardBg }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = borderCol
                style = Paint.Style.STROKE
                strokeWidth = 2.5f
            }
            val mainCard = RectF(72f, 380f, w - 72f, 1080f)
            canvas.drawRoundRect(mainCard, 44f, 44f, cardPaint)
            canvas.drawRoundRect(mainCard, 44f, 44f, strokePaint)

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 34f
            }
            val bigNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 84f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            canvas.drawText("沉浸听 / 看 / 读时长", 128f, 470f, labelPaint)
            canvas.drawText(formatDurationCompact(stats.totalDurationSeconds), 128f, 575f, bigNumPaint)

            // 2x2 指标格
            val metrics = listOf(
                "视频 / 音频" to "${stats.videoCount} / ${stats.audioCount}",
                "文档 / 笔记" to "${stats.documentCount} / ${stats.noteCount}",
                "AI 提炼次数" to "${stats.aiActionCount}",
                "静音弹窗与跳转" to "${stats.mutedPopupsCount}",
            )
            val metricNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 54f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            metrics.forEachIndexed { idx, (k, v) ->
                val col = idx % 2
                val row = idx / 2
                val x = 128f + col * 430f
                val y = 695f + row * 180f
                canvas.drawText(k, x, y, labelPaint)
                canvas.drawText(v, x, y + 72f, metricNumPaint)
            }

            // 亮点与短评卡片
            val echoCard = RectF(72f, 1130f, w - 72f, 1700f)
            canvas.drawRoundRect(echoCard, 44f, 44f, cardPaint)
            canvas.drawRoundRect(echoCard, 44f, 44f, strokePaint)

            var cursorY = 1220f
            val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textPrimary
                textSize = 40f
            }
            if (!stats.topReplayedTitle.isNullOrBlank()) {
                canvas.drawText("最常回放", 128f, cursorY, labelPaint)
                cursorY += 58f
                val cleanTitle = stripFileExtension(stats.topReplayedTitle)
                val suffix = "》 · ${stats.topReplayedCount} 次"
                val prefix = "《"
                val availTitleWidth = (w - 256f) - bodyPaint.measureText(prefix) - bodyPaint.measureText(suffix)
                val fittedTitle = ellipsizeTextToWidth(cleanTitle, bodyPaint, availTitleWidth)
                canvas.drawText("$prefix$fittedTitle$suffix", 128f, cursorY, bodyPaint)
                cursorY += 86f
            }
            if (!stats.latestActiveTime.isNullOrBlank()) {
                canvas.drawText("最晚陪伴时刻  ${stats.latestActiveTime}", 128f, cursorY, labelPaint)
                cursorY += 86f
            }

            // 分隔线
            val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentMuted
                strokeWidth = 2f
            }
            canvas.drawLine(128f, cursorY - 24f, w - 128f, cursorY - 24f, linePaint)
            cursorY += 40f

            val displayComment = comment?.takeIf { it.isNotBlank() }
                ?: if (stats.isQuiet) "昨天很安静，留白也是生活的一部分。" else "所有记录仅存于你的设备本地，克制而清晰。"
            drawWrappedText(canvas, displayComment, 128f, cursorY, w - 256f, 58f, bodyPaint, maxLines = 5)

            // 底部隐私声明
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textSecondary
                textSize = 28f
            }
            canvas.drawText("本地统计 · 加密保险箱内容不参与记录与分享", 84f, 1810f, footerPaint)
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
