package com.bx.xiutanmu.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** 单条视频带图步骤卡条目 */
data class StepCardEntry(
    val stepNo: Int,
    val timeSec: Int,
    val caption: String,
    val jpegBytes: ByteArray? = null,
    val shortTitle: String = "",
)

/** 跨库二次创作模式 */
enum class SynthesisMode(val label: String, val formatHint: String) {
    OVERVIEW("综合综述", "输出清晰的分段综述，提炼共识、分歧与核心结论"),
    REPORT("研究报告", "输出包含背景、核心发现、证据对照与行动建议的简明报告"),
    OUTLINE("结构化大纲", "输出最多三层的 Markdown 结构化大纲，条理分明"),
    CSV_LEDGER("CSV 台账", "严格输出标准 UTF-8 CSV 表格（含表头：来源,时间戳,核心主题,关键信息,备注），逗号分隔，不要附加多余解释"),
}

/** 二次创作产物中的可回跳原视频时间戳锚点 */
data class CitationAnchor(
    val downloadId: Long,
    val title: String,
    val timeSec: Int,
)

/**
 * 跨媒体深加工与二次创作引擎（v1.0）：
 * 1. 视频转带图步骤卡：抽关键帧 + 自动对齐本地转写文本，离线合成高清长图 PNG 或 Markdown 图文教程；
 * 2. 跨库素材二次创作：汇总 2–5 条库内素材生成综述/报告/大纲/CSV 台账，提取来源与 `[MM:SS]` 时间戳支持一键回跳。
 */
object MediaStudioEngine {

    private val STAMP_LINE = Regex("""\[?(\d{1,2}):(\d{2})\]?\s*(.+)""")
    private val FILLER_PATTERNS = listOf(
        Regex("""(?:大家好|大家|哈喽|hello|嗨)[，,\s]*(?:欢迎来到|欢迎收看|今天给大家|本期视频)[^。！？!?\n]*[。！？!?\n]?""", RegexOption.IGNORE_CASE),
        Regex("""(?:别忘了|记得|请|麻烦)?(?:点赞|点个赞|关注|点关注|收藏|一键三连|投币|转发|分享|订阅|开启小铃铛)[^。！？!?\n]*[。！？!?\n]?"""),
        Regex("""(?:评论区|弹幕里|下方)(?:告诉我|留言|扣|打在|见)[^。！？!?\n]*[。！？!?\n]?"""),
        Regex("""(?:下期|下次|咱们下期|我们下期|下个视频)(?:再见|见|聊|继续)[^。！？!?\n]*[。！？!?\n]?"""),
    )

    /** 过滤视频片头片尾常见互动套话（点赞/关注/收藏/评论区/下期再见等），保留干货正文 */
    fun stripFillerChatter(raw: String): String {
        var text = raw.replace(Regex("""\s+"""), " ").trim()
        for (pattern in FILLER_PATTERNS) {
            text = text.replace(pattern, " ")
        }
        return text.replace(Regex("""\s+"""), " ").trim().trimStart('，', ',', '、', '；', ';', '。', ' ')
    }

    /**
     * 按标点/语义边界切分单步正文，绝不在词句中间硬截断：
     * 优先保留若干完整句子（以 `。！？!?；;` 结尾），确保每张卡开头和结尾都是完整句子。
     */
    fun trimToSentenceBoundary(raw: String, maxChars: Int = 180): String {
        val cleaned = stripFillerChatter(raw)
        if (cleaned.isEmpty()) return ""
        // 按句末标点拆分成带标点的完整句子
        val sentences = Regex("""[^。！？!?；;\n]+[。！？!?；;]?""")
            .findAll(cleaned)
            .map { it.value.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (sentences.isEmpty()) return cleaned.take(maxChars)

        val sb = StringBuilder()
        for (s in sentences) {
            if (sb.isEmpty()) {
                if (s.length <= maxChars) {
                    sb.append(s)
                } else {
                    // 单句超长时优先在逗号/分号等语义停顿处截断，避免半个词断裂
                    val slice = s.take(maxChars)
                    val lastComma = slice.lastIndexOfAny(charArrayOf('，', ',', '、', '：', ':'))
                    val neat = if (lastComma >= maxChars / 2) slice.substring(0, lastComma) else slice
                    sb.append(neat.trimEnd()).append("…")
                    break
                }
            } else {
                if (sb.length + 1 + s.length <= maxChars) {
                    sb.append(s)
                } else {
                    break
                }
            }
        }
        val out = sb.toString().trim()
        return if (out.isNotEmpty() && out.last() !in charArrayOf('。', '！', '？', '!', '?', '…', '.')) {
            "$out。"
        } else {
            out
        }
    }

    /** 将关键帧时间戳与本地转写逐字稿按最邻近秒数自动对齐，并按完整句语义边界切分 */
    fun alignFramesWithTranscript(
        frameSeconds: List<Int>,
        transcript: String?,
        frameBytesList: List<ByteArray?> = emptyList(),
    ): List<StepCardEntry> {
        val parsedLines = parseTimestampedLines(transcript.orEmpty())
        val sortedFrames = frameSeconds.distinct().sorted()
        return sortedFrames.mapIndexed { idx, sec ->
            val nextSec = sortedFrames.getOrNull(idx + 1) ?: Int.MAX_VALUE
            val rawJoined = parsedLines
                .filter { (t, _) -> t in sec until nextSec }
                .joinToString(" ") { it.second }
                .ifBlank {
                    parsedLines.minByOrNull { kotlin.math.abs(it.first - sec) }?.second.orEmpty()
                }
            val polished = trimToSentenceBoundary(rawJoined, maxChars = 180)
                .ifBlank { "关键画面节点（${formatStamp(sec)}）" }
            StepCardEntry(
                stepNo = idx + 1,
                timeSec = sec,
                caption = polished,
                jpegBytes = frameBytesList.getOrNull(idx),
            )
        }
    }

    /**
     * 可选轻量 AI 整理（已配置本地/云端「澄镜」模型时调用；未配置或失败时静默返回纯离线步骤卡）：
     * - 为每步生成 6–10 字短标题；
     * - 修正明显同音错字；
     * - 进一步过滤片头片尾互动套话。
     */
    suspend fun polishStepCardsWithAi(
        steps: List<StepCardEntry>,
        aiClient: AiAssistantClient,
        baseUrl: String,
        model: String,
    ): List<StepCardEntry> {
        if (steps.isEmpty()) return steps
        val inputJson = org.json.JSONArray().apply {
            steps.forEach { s ->
                put(
                    org.json.JSONObject()
                        .put("stepNo", s.stepNo)
                        .put("time", formatStamp(s.timeSec))
                        .put("caption", s.caption),
                )
            }
        }
        val sysPrompt = "你是精简的步骤卡编辑。请对输入的视频步骤逐条整理：" +
            "1）为每步生成 6-10 字短标题 shortTitle；" +
            "2）修正 caption 中明显的语音同音错字，去掉片头片尾点赞/收藏/评论区/下期再见等互动套话，保持首尾完整句子；" +
            "3）严格只输出 JSON 数组：[{\"stepNo\":1,\"shortTitle\":\"...\",\"caption\":\"...\"}]，不要附加任何解释或代码块标记。"
        val reply = aiClient.simpleChat(
            baseUrl = baseUrl,
            model = model,
            systemPrompt = sysPrompt,
            userPrompt = inputJson.toString(),
            maxTokens = 900,
        ).getOrNull()?.trim().orEmpty()
        if (reply.isBlank()) return steps
        return applyAiPolishedJson(steps, reply)
    }

    /** 纯 Kotlin 可单测：将模型返回的轻量整理 JSON 合并回步骤卡（解析失败原样返回离线版） */
    fun applyAiPolishedJson(steps: List<StepCardEntry>, rawJson: String): List<StepCardEntry> {
        val clean = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val arr = runCatching { org.json.JSONArray(clean) }.getOrNull() ?: return steps
        val byNo = HashMap<Int, Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val no = obj.optInt("stepNo", -1)
            if (no <= 0) continue
            val st = obj.optString("shortTitle", "").trim().take(16)
            val cap = obj.optString("caption", "").trim()
            if (cap.isNotBlank() || st.isNotBlank()) {
                byNo[no] = st to cap
            }
        }
        if (byNo.isEmpty()) return steps
        return steps.map { s ->
            val upd = byNo[s.stepNo] ?: return@map s
            s.copy(
                shortTitle = upd.first.ifBlank { s.shortTitle },
                caption = upd.second.ifBlank { s.caption },
            )
        }
    }

    /** 导出带时间戳锚点的 Markdown 图文教程 */
    fun exportStepCardMarkdown(title: String, steps: List<StepCardEntry>): String = buildString {
        val cleanTitle = title.substringBeforeLast('.').ifBlank { title }
        appendLine("# $cleanTitle · 带图步骤卡")
        appendLine()
        steps.forEach { step ->
            val headingTitle = if (step.shortTitle.isNotBlank()) {
                "## 步骤 ${step.stepNo}：${step.shortTitle} · `${formatStamp(step.timeSec)}`"
            } else {
                "## 步骤 ${step.stepNo} · `${formatStamp(step.timeSec)}`"
            }
            appendLine(headingTitle)
            appendLine()
            appendLine(step.caption)
            appendLine()
        }
        appendLine("---")
        appendLine("_由澄镜 · Siftkeep 本地离线生成_")
    }

    /** 离线使用 Android 原生 Canvas 合成纸白光学极简长图 PNG（零第三方渲染依赖） */
    suspend fun renderStepCardLongImage(
        context: Context,
        title: String,
        steps: List<StepCardEntry>,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(steps.isNotEmpty()) { "暂无可合成的步骤帧" }
            val width = 1080
            val pad = 48
            val innerW = width - pad * 2
            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#111214")
                textSize = 44f
                isFakeBoldText = true
            }
            val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#6B6D72")
                textSize = 26f
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#25272C")
                textSize = 30f
            }

            val cleanTitle = title.substringBeforeLast('.').ifBlank { title }
            val titleLayout = StaticLayout.Builder.obtain(cleanTitle, 0, cleanTitle.length, titlePaint, innerW)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .build()

            data class MeasuredStep(
                val step: StepCardEntry,
                val bmp: Bitmap?,
                val imgH: Int,
                val textLayout: StaticLayout,
                val blockH: Int,
            )

            val measured = steps.map { s ->
                val bmp = s.jpegBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                val imgH = if (bmp != null && bmp.width > 0) {
                    (innerW.toFloat() * bmp.height / bmp.width).toInt().coerceIn(220, 620)
                } else {
                    0
                }
                val textLayout = StaticLayout.Builder.obtain(s.caption, 0, s.caption.length, bodyPaint, innerW - 32)
                    .setLineSpacing(8f, 1.0f)
                    .build()
                val blockH = 56 + (if (imgH > 0) imgH + 20 else 0) + textLayout.height + 36
                MeasuredStep(s, bmp, imgH, textLayout, blockH)
            }

            val headerH = pad + titleLayout.height + 16 + 34 + 32
            val footerH = 84
            val totalH = (headerH + measured.sumOf { it.blockH + 24 } + footerH).coerceAtMost(14_000)

            val outBmp = Bitmap.createBitmap(width, totalH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(outBmp)
            canvas.drawColor(Color.parseColor("#F6F7F9"))

            val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#E3E5EA")
                style = Paint.Style.STROKE
                strokeWidth = 2f
            }

            var y = pad.toFloat()
            canvas.save()
            canvas.translate(pad.toFloat(), y)
            titleLayout.draw(canvas)
            canvas.restore()
            y += titleLayout.height + 16f
            canvas.drawText("带图步骤卡 · 共 ${steps.size} 步 · Siftkeep 本地离线合成", pad.toFloat(), y + 24f, metaPaint)
            y += 60f

            measured.forEach { m ->
                val rect = RectF(pad.toFloat(), y, (width - pad).toFloat(), y + m.blockH)
                canvas.drawRoundRect(rect, 28f, 28f, cardPaint)
                canvas.drawRoundRect(rect, 28f, 28f, borderPaint)

                var curY = y + 38f
                val stepHeader = if (m.step.shortTitle.isNotBlank()) {
                    "STEP ${m.step.stepNo} · ${m.step.shortTitle}  ·  ${formatStamp(m.step.timeSec)}"
                } else {
                    "STEP ${m.step.stepNo}  ·  ${formatStamp(m.step.timeSec)}"
                }
                canvas.drawText(stepHeader, pad + 20f, curY, metaPaint)
                curY += 18f

                if (m.bmp != null && m.imgH > 0) {
                    val dst = Rect(pad + 16, curY.toInt(), width - pad - 16, curY.toInt() + m.imgH)
                    canvas.drawBitmap(m.bmp, null, dst, null)
                    m.bmp.recycle()
                    curY += m.imgH + 20f
                }

                canvas.save()
                canvas.translate(pad + 16f, curY)
                m.textLayout.draw(canvas)
                canvas.restore()

                y += m.blockH + 24f
            }

            canvas.drawText("澄镜 · Siftkeep · 模型是租的，记忆是你的", pad.toFloat(), totalH - 36f, metaPaint)

            val outDir = File(context.cacheDir, "step_cards").apply { mkdirs() }
            val outFile = File(outDir, "step_card_${System.currentTimeMillis()}.png")
            FileOutputStream(outFile).use { fos ->
                outBmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            outBmp.recycle()
            outFile
        }
    }

    /** 一键从本地视频抽关键帧并生成带图步骤卡数据 */
    suspend fun buildVideoStepCard(
        context: Context,
        item: DownloadEntity,
        transcript: String?,
    ): Result<List<StepCardEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val uriStr = item.contentUri ?: throw IllegalStateException("本地文件不存在")
            val frames = VideoFrameExtractor.extractKeyFrames(context, Uri.parse(uriStr), item.durationMs).getOrThrow()
            val secs = frames.map { it.timeSec }
            val bytes = frames.map { frame ->
                val b64 = frame.dataUrl.substringAfter("base64,", frame.dataUrl)
                android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            }
            alignFramesWithTranscript(secs, transcript, bytes)
        }
    }

    /** 构造跨库素材二次创作提示词（要求带来源编号与 `[MM:SS]` 时间戳引用） */
    fun buildCrossMediaPrompt(
        mode: SynthesisMode,
        items: List<DownloadEntity>,
        knowledgeMap: Map<Long, MediaKnowledgeEntity>,
        customQuestion: String = "",
    ): String = buildString {
        appendLine("请基于以下 ${items.size} 条本地「库」内素材进行「${mode.label}」二次创作。")
        appendLine("输出要求：${mode.formatHint}。")
        if (customQuestion.isNotBlank()) {
            appendLine("额外聚焦问题：${customQuestion.trim()}")
        }
        appendLine("引用规范：涉及具体观点或事实时，请用 `[素材ID@MM:SS]` 标注来源与时间戳（例如 `[12@01:25]`），便于用户一键回跳原视频。")
        appendLine()
        items.forEach { rec ->
            val k = knowledgeMap[rec.id]
            val body = k?.transcript?.takeIf { it.isNotBlank() }?.take(1200)
                ?: k?.summaryJson?.takeIf { it.isNotBlank() }?.take(800)
                ?: "(暂无转写正文，仅按文件名与标签参与整理)"
            appendLine("【素材#${rec.id}】${rec.fileName}（类型：${rec.kind}，标签：${rec.tag.ifBlank { "无" }}）")
            appendLine(body)
            appendLine()
        }
    }

    /** 从二次创作结果中提取可一键回跳原视频的引用锚点 `[id@MM:SS]` */
    fun extractCitations(text: String, items: List<DownloadEntity>): List<CitationAnchor> {
        val byId = items.associateBy { it.id }
        val regex = Regex("""\[(?:素材#?)?(\d+)@(\d{1,2}):(\d{2})]""")
        val seen = linkedSetOf<String>()
        return buildList {
            regex.findAll(text).forEach { m ->
                val id = m.groupValues[1].toLongOrNull() ?: return@forEach
                val rec = byId[id] ?: return@forEach
                val sec = (m.groupValues[2].toIntOrNull() ?: 0) * 60 + (m.groupValues[3].toIntOrNull() ?: 0)
                val key = "$id:$sec"
                if (seen.add(key)) {
                    add(CitationAnchor(downloadId = id, title = rec.fileName.substringBeforeLast('.'), timeSec = sec))
                }
            }
        }
    }

    internal fun parseTimestampedLines(transcript: String): List<Pair<Int, String>> {
        if (transcript.isBlank()) return emptyList()
        return transcript.lineSequence().mapNotNull { line ->
            val m = STAMP_LINE.find(line.trim()) ?: return@mapNotNull null
            val min = m.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val sec = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val content = m.groupValues[3].trim()
            if (content.isEmpty()) null else (min * 60 + sec) to content
        }.toList()
    }

    fun formatStamp(sec: Int): String {
        val s = sec.coerceAtLeast(0)
        return "%02d:%02d".format(s / 60, s % 60)
    }
}
