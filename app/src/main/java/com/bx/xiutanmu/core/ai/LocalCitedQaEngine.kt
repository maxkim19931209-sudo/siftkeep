package com.bx.xiutanmu.core.ai

import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.storage.LibrarySearchEngine
import com.bx.xiutanmu.core.storage.LocalRelatedRecommender
import com.bx.xiutanmu.core.storage.SidecarMetadataWriter
import java.util.Locale

/** 单条带精确出处的本地证据片段（供离线摘录回响或 LLM 引用角标跳转） */
data class CitedEvidence(
    /** 1-based 引用编号 `[1]`, `[2]`... */
    val index: Int,
    val downloadId: Long,
    val fileName: String,
    val chapterTitle: String,
    val paragraphNo: Int,
    val excerpt: String,
    val score: Double,
)

/**
 * 严格基于本地 SAF 库的引用问答与阅读回响引擎（纯 Kotlin，零外部重依赖，可完整单元测试）：
 * - 未接入外部/本地 LLM 时：直接返回结构化「本地摘录回响卡片」，绝不编造；
 * - 已接入 LLM 时：生成强制带 `[1]`/`[2]` 引用角标的上下文提示词，无证据时诚实回答「库里暂未提到」；
 * - 严格排除回收站（`deletedAtMs > 0`）、未完成记录与 `.meta.md` 伴生文件。
 */
object LocalCitedQaEngine {

    const val NO_EVIDENCE_ZH = "库里暂未提到相关内容。"
    const val NO_EVIDENCE_EN = "Not mentioned in your local library yet."

    private val CITATION_REGEX = Regex("""\[(\d{1,2})]""")

    /**
     * 在本地活跃库中检索与 [query] 最相关的 Top-K 证据片段（带文件名、章节名、段号与原句）。
     */
    fun searchEvidence(
        query: String,
        records: List<DownloadEntity>,
        knowledgeMap: Map<Long, MediaKnowledgeEntity>,
        topK: Int = 4,
    ): List<CitedEvidence> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() || topK <= 0) return emptyList()
        val queryTokens = LocalRelatedRecommender.tokenize(cleanQuery).distinct()
        val qLower = cleanQuery.lowercase(Locale.US)

        data class RawCandidate(
            val downloadId: Long,
            val fileName: String,
            val chapterTitle: String,
            val paragraphNo: Int,
            val excerpt: String,
            val score: Double,
        )

        val candidates = ArrayList<RawCandidate>()
        for (rec in records) {
            if (rec.deletedAtMs > 0L || rec.status != "DONE") continue
            if (SidecarMetadataWriter.isSidecarFileName(rec.fileName)) continue

            val knowledge = knowledgeMap[rec.id]
            val titleClean = rec.fileName.substringBeforeLast('.', rec.fileName)
            var bestScore = 0.0
            var bestChapter = ""
            var bestPara = 1
            var bestExcerpt = ""

            // 1. 优先匹配划线批注
            val highlights = LibrarySearchEngine.extractHighlights(knowledge?.summaryJson, knowledge?.transcript)
            for ((idx, h) in highlights.withIndex()) {
                val sc = scoreTextMatch(h, qLower, queryTokens) * 1.35
                if (sc > bestScore) {
                    bestScore = sc
                    bestChapter = "划线批注"
                    bestPara = idx + 1
                    bestExcerpt = h.take(120)
                }
            }

            // 2. 逐段扫描正文，提取精准章节名与段号 §N
            val body = knowledge?.transcript.orEmpty()
            if (body.isNotBlank()) {
                var currentChapter = ""
                var paraCounter = 0
                for (rawLine in body.lineSequence()) {
                    val line = rawLine.trim()
                    if (line.isEmpty()) continue
                    if (line.startsWith("## ")) {
                        currentChapter = line.removePrefix("## ").trim()
                        continue
                    }
                    if (line.startsWith("# ")) {
                        if (currentChapter.isBlank()) currentChapter = line.removePrefix("# ").trim()
                        continue
                    }
                    paraCounter++
                    val sc = scoreTextMatch(line, qLower, queryTokens)
                    if (sc > bestScore) {
                        bestScore = sc
                        bestChapter = currentChapter
                        bestPara = paraCounter
                        bestExcerpt = line.take(140)
                    }
                }
            }

            // 3. 标签与文件名兜底匹配
            val tags = LibrarySearchEngine.extractMetaTags(rec.tag, knowledge?.summaryJson)
            val tagScore = tags.maxOfOrNull { scoreTextMatch(it, qLower, queryTokens) } ?: 0.0
            val titleScore = scoreTextMatch(titleClean, qLower, queryTokens)
            val metaScore = maxOf(tagScore * 1.1, titleScore)
            if (metaScore > bestScore && metaScore >= 0.6) {
                bestScore = metaScore
                if (bestExcerpt.isBlank()) {
                    bestExcerpt = body.lineSequence()
                        .map { it.trim() }
                        .firstOrNull { it.length >= 8 && !it.startsWith("#") }
                        ?.take(120)
                        ?: titleClean
                }
            }

            if (bestScore >= 0.6 && bestExcerpt.isNotBlank()) {
                candidates += RawCandidate(
                    downloadId = rec.id,
                    fileName = rec.fileName,
                    chapterTitle = bestChapter,
                    paragraphNo = bestPara,
                    excerpt = bestExcerpt,
                    score = bestScore,
                )
            }
        }

        return candidates
            .sortedByDescending { it.score }
            .take(topK)
            .mapIndexed { i, c ->
                CitedEvidence(
                    index = i + 1,
                    downloadId = c.downloadId,
                    fileName = c.fileName,
                    chapterTitle = c.chapterTitle,
                    paragraphNo = c.paragraphNo,
                    excerpt = c.excerpt,
                    score = c.score,
                )
            }
    }

    /** 未接入外部/本地 LLM 时，返回结构化「本地摘录回响卡片」（绝不编造） */
    fun buildOfflineEchoReply(
        query: String,
        evidences: List<CitedEvidence>,
        isEnglish: Boolean = false,
    ): String {
        if (evidences.isEmpty()) {
            return if (isEnglish) NO_EVIDENCE_EN else NO_EVIDENCE_ZH
        }
        return buildString {
            if (isEnglish) {
                appendLine("Local Library Echo for \"$query\" (${evidences.size} excerpts):")
            } else {
                appendLine("本地摘录回响（共找到 ${evidences.size} 处相关出处）：")
            }
            for (ev in evidences) {
                val title = ev.fileName.substringBeforeLast('.', ev.fileName)
                val paraLabel = if (isEnglish) "Para ${ev.paragraphNo}" else "第 ${ev.paragraphNo} 段"
                val loc = if (ev.chapterTitle.isNotBlank()) "${ev.chapterTitle} · $paraLabel" else paraLabel
                appendLine("[${ev.index}] 《$title》（$loc）")
                appendLine("「${ev.excerpt}」")
            }
        }.trimEnd()
    }

    /** 已接入 LLM 时，生成强制带 `[1]`/`[2]` 引用角标与诚实拒答约束的上下文块 */
    fun buildLlmCitationPromptBlock(
        evidences: List<CitedEvidence>,
        isEnglish: Boolean = false,
    ): String {
        if (evidences.isEmpty()) {
            return if (isEnglish) {
                "Local Library Evidence: None found. If the user asks about content in their local library, honestly answer \"$NO_EVIDENCE_EN\" without fabricating."
            } else {
                "本地库检索证据：未找到匹配段落。若用户在询问本地库资料，请诚实回答「$NO_EVIDENCE_ZH」，严禁编造。"
            }
        }
        return buildString {
            if (isEnglish) {
                appendLine("Local Library Evidence (cite with [1], [2], etc. for every claim; if not covered, say \"$NO_EVIDENCE_EN\"):")
            } else {
                appendLine("本地库证据片段（每条结论必须附带 [1]、[2] 等出处角标；若证据未覆盖，请诚实回答「$NO_EVIDENCE_ZH」，严禁编造）：")
            }
            for (ev in evidences) {
                val title = ev.fileName.substringBeforeLast('.', ev.fileName)
                val paraLabel = if (isEnglish) "Para ${ev.paragraphNo}" else "第 ${ev.paragraphNo} 段"
                val loc = if (ev.chapterTitle.isNotBlank()) "${ev.chapterTitle} · $paraLabel" else paraLabel
                appendLine("[${ev.index}] $title ($loc): ${ev.excerpt}")
            }
        }.trimEnd()
    }

    /** 解析回答中出现的有效引用角标编号（如 `[1]`、`[2]`），去重后按出现顺序返回 */
    fun parseCitationIndices(answerText: String, maxIndex: Int): List<Int> {
        if (answerText.isBlank() || maxIndex <= 0) return emptyList()
        val seen = LinkedHashSet<Int>()
        for (m in CITATION_REGEX.findAll(answerText)) {
            val n = m.groupValues[1].toIntOrNull() ?: continue
            if (n in 1..maxIndex) seen += n
        }
        return seen.toList()
    }

    private fun scoreTextMatch(text: String, qLower: String, queryTokens: List<String>): Double {
        if (text.isBlank()) return 0.0
        val lower = text.lowercase(Locale.US)
        var score = 0.0
        if (lower.contains(qLower)) {
            score += 2.0
        }
        if (queryTokens.isNotEmpty()) {
            var hits = 0
            for (tok in queryTokens) {
                if (lower.contains(tok)) hits++
            }
            score += (hits.toDouble() / queryTokens.size.toDouble()) * 1.5
        }
        return score
    }
}
