package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import java.util.Locale
import kotlin.math.ln
import kotlin.math.sqrt

/** 本地相关推荐命中原因类别 */
enum class RelatedReasonKind {
    TAG,
    CONTENT,
    DOMAIN,
}

/** 单条本地相关推荐结果 */
data class LocalRelatedItem(
    val record: DownloadEntity,
    val score: Double,
    val reasonKind: RelatedReasonKind,
    val reasonDetail: String,
)

/**
 * 纯本地「相关 3 条」离线推荐引擎（零外部 API、零大模型、零重型向量 SDK）：
 * - 基于中文 Bigram + 英文词项的 TF-IDF 余弦相似度，结合标签重合与同源域名柔和加权；
 * - 严格过滤自身、回收站/已软删除条目、未完成条目、`.meta.md` 伴生文件及重复件。
 */
object LocalRelatedRecommender {

    const val DEFAULT_LIMIT = 3
    private const val MIN_SCORE_THRESHOLD = 0.08
    private const val MAX_BODY_CHARS = 1_200

    private val STOP_WORDS = setOf(
        "the", "and", "for", "with", "that", "this", "from", "are", "was", "have",
        "http", "https", "www", "com", "html", "htm", "md", "txt", "pdf", "docx",
    )

    /**
     * 为 [target] 从本地 [candidates] 中计算最多 [limit] 条相关推荐。
     */
    fun recommend(
        target: DownloadEntity,
        candidates: List<DownloadEntity>,
        knowledgeMap: Map<Long, MediaKnowledgeEntity> = emptyMap(),
        limit: Int = DEFAULT_LIMIT,
    ): List<LocalRelatedItem> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()

        // 1. 严格过滤自身、回收站、保险箱、未完成、伴生文件，并按规范键去重
        if (target.deletedAtMs > 0L || LibrarySearchEngine.isVaultRecord(target)) return emptyList()
        val targetNormKey = dedupeKey(target)
        val seenKeys = HashSet<String>().apply { add(targetNormKey) }
        val validCandidates = ArrayList<DownloadEntity>()
        for (c in candidates) {
            if (c.id == target.id) continue
            if (c.deletedAtMs > 0L) continue
            if (LibrarySearchEngine.isVaultRecord(c)) continue
            if (c.status != "DONE") continue
            if (SidecarMetadataWriter.isSidecarFileName(c.fileName)) continue
            val key = dedupeKey(c)
            if (!seenKeys.add(key)) continue
            validCandidates += c
        }
        if (validCandidates.isEmpty()) return emptyList()

        // 2. 构建加权词频（标题 x3、标签 x4、正文摘要 x1）
        val targetTerms = buildWeightedTerms(target, knowledgeMap[target.id])
        val candidateTermsList = validCandidates.map { c -> buildWeightedTerms(c, knowledgeMap[c.id]) }

        // 3. 计算平滑 IDF：ln((N + 1) / (df + 1)) + 1
        val docCount = validCandidates.size + 1
        val dfMap = HashMap<String, Int>()
        fun countDf(terms: Map<String, Double>) {
            for (t in terms.keys) {
                dfMap[t] = (dfMap[t] ?: 0) + 1
            }
        }
        countDf(targetTerms)
        candidateTermsList.forEach(::countDf)

        val idfMap = HashMap<String, Double>(dfMap.size)
        for ((term, df) in dfMap) {
            idfMap[term] = ln((docCount + 1.0) / (df + 1.0)) + 1.0
        }

        val targetVec = toTfIdfVector(targetTerms, idfMap)
        val targetTags = LibrarySearchEngine.extractMetaTags(target.tag, knowledgeMap[target.id]?.summaryJson)
            .map { it.lowercase(Locale.US) }
            .toSet()
        val targetDomain = LibrarySearchEngine.extractDomain(target.url, target.sourceKey)

        // 4. 综合余弦相似度 + 标签加权 + 同源域名加权打分
        val scored = ArrayList<LocalRelatedItem>()
        for (i in validCandidates.indices) {
            val cand = validCandidates[i]
            val candVec = toTfIdfVector(candidateTermsList[i], idfMap)
            val cosine = cosineSimilarity(targetVec, candVec)

            val candRawTags = LibrarySearchEngine.extractMetaTags(cand.tag, knowledgeMap[cand.id]?.summaryJson)
            val sharedTag = candRawTags.firstOrNull { it.lowercase(Locale.US) in targetTags }
            val sharedTagCount = candRawTags.count { it.lowercase(Locale.US) in targetTags }
            val tagBonus = (sharedTagCount * 0.25).coerceAtMost(0.50)

            val candDomain = LibrarySearchEngine.extractDomain(cand.url, cand.sourceKey)
            val sameDomain = targetDomain.isNotBlank() && targetDomain == candDomain
            val domainBonus = if (sameDomain) 0.12 else 0.0

            val sameFolder = target.folderPath.isNotBlank() && target.folderPath == cand.folderPath
            val folderBonus = if (sameFolder) 0.08 else 0.0

            val totalScore = cosine + tagBonus + domainBonus + folderBonus
            if (totalScore < MIN_SCORE_THRESHOLD) continue

            val (reasonKind, reasonDetail) = when {
                sharedTag != null && tagBonus >= cosine -> RelatedReasonKind.TAG to "#$sharedTag"
                cosine >= 0.12 -> RelatedReasonKind.CONTENT to ""
                sameDomain -> RelatedReasonKind.DOMAIN to candDomain
                sharedTag != null -> RelatedReasonKind.TAG to "#$sharedTag"
                else -> RelatedReasonKind.CONTENT to ""
            }
            scored += LocalRelatedItem(
                record = cand,
                score = totalScore,
                reasonKind = reasonKind,
                reasonDetail = reasonDetail,
            )
        }

        return scored
            .sortedWith(compareByDescending<LocalRelatedItem> { it.score }.thenByDescending { it.record.createdAt })
            .take(limit)
    }

    /**
     * 将本地推荐的相关条目（最多 [DEFAULT_LIMIT] 条）整理为精简参考上下文，
     * 供「问澄镜 / AI 整理」自动关联本地相关笔记（纯本地零联网，严格排除保险箱与回收站）。
     */
    fun buildRelatedContextSection(
        relatedItems: List<LocalRelatedItem>,
        knowledgeMap: Map<Long, MediaKnowledgeEntity> = emptyMap(),
        isEnglish: Boolean = false,
        maxSnippetChars: Int = 120,
    ): String {
        val cleanItems = relatedItems
            .filter { it.record.deletedAtMs <= 0L && !LibrarySearchEngine.isVaultRecord(it.record) }
            .take(DEFAULT_LIMIT)
        if (cleanItems.isEmpty()) return ""
        return buildString {
            appendLine()
            appendLine()
            appendLine(
                if (isEnglish) "Related local notes for cross-reference (up to 3):"
                else "本机相关笔记参考（最多 3 条，可结合对照整理）：",
            )
            cleanItems.forEachIndexed { idx, item ->
                val title = item.record.fileName.substringBeforeLast('.', item.record.fileName)
                val reason = when (item.reasonKind) {
                    RelatedReasonKind.TAG -> if (isEnglish) "tag ${item.reasonDetail}" else "同标签 ${item.reasonDetail}"
                    RelatedReasonKind.DOMAIN -> if (isEnglish) "source ${item.reasonDetail}" else "同来源 ${item.reasonDetail}"
                    RelatedReasonKind.CONTENT -> if (isEnglish) "similar topic" else "主题相关"
                }
                val snippet = knowledgeMap[item.record.id]?.transcript
                    .orEmpty()
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                    .take(maxSnippetChars)
                append("${idx + 1}. 《$title》($reason)")
                if (snippet.isNotBlank()) {
                    append("：").append(snippet)
                }
                appendLine()
            }
        }.trimEnd()
    }

    /** 中英文混合轻量分词：英文/数字按词切分，连续汉字按 Bigram（2-gram）切分 */
    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val tokens = ArrayList<String>()
        val lower = text.lowercase(Locale.US)
        val asciiBuf = StringBuilder()
        val cjkBuf = StringBuilder()

        fun flushAscii() {
            if (asciiBuf.length >= 2) {
                val w = asciiBuf.toString()
                if (w !in STOP_WORDS) tokens += w
            }
            asciiBuf.setLength(0)
        }

        fun flushCjk() {
            val len = cjkBuf.length
            if (len == 1) {
                tokens += cjkBuf.toString()
            } else if (len >= 2) {
                for (i in 0 until len - 1) {
                    tokens += cjkBuf.substring(i, i + 2)
                }
            }
            cjkBuf.setLength(0)
        }

        for (ch in lower) {
            when {
                ch in '\u4e00'..'\u9fff' -> {
                    flushAscii()
                    cjkBuf.append(ch)
                }
                ch in 'a'..'z' || ch in '0'..'9' -> {
                    flushCjk()
                    asciiBuf.append(ch)
                }
                else -> {
                    flushAscii()
                    flushCjk()
                }
            }
        }
        flushAscii()
        flushCjk()
        return tokens
    }

    private fun buildWeightedTerms(
        record: DownloadEntity,
        knowledge: MediaKnowledgeEntity?,
    ): Map<String, Double> {
        val weights = HashMap<String, Double>()
        fun addTokens(text: String, weight: Double) {
            for (tok in tokenize(text)) {
                weights[tok] = (weights[tok] ?: 0.0) + weight
            }
        }

        val cleanTitle = record.fileName.substringBeforeLast('.', record.fileName)
        addTokens(cleanTitle, 3.0)

        val tags = LibrarySearchEngine.extractMetaTags(record.tag, knowledge?.summaryJson)
        for (tag in tags) {
            addTokens(tag, 4.0)
        }

        val bodySnippet = knowledge?.transcript.orEmpty().take(MAX_BODY_CHARS)
        if (bodySnippet.isNotBlank()) {
            addTokens(bodySnippet, 1.0)
        }
        val summary = knowledge?.summaryJson.orEmpty().take(500)
        if (summary.isNotBlank()) {
            addTokens(summary, 1.2)
        }
        return weights
    }

    private fun toTfIdfVector(
        tfMap: Map<String, Double>,
        idfMap: Map<String, Double>,
    ): Map<String, Double> {
        val vec = HashMap<String, Double>(tfMap.size)
        for ((term, tf) in tfMap) {
            val idf = idfMap[term] ?: 1.0
            vec[term] = (1.0 + ln(tf.coerceAtLeast(1.0))) * idf
        }
        return vec
    }

    private fun cosineSimilarity(a: Map<String, Double>, b: Map<String, Double>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val (small, large) = if (a.size <= b.size) a to b else b to a
        var dot = 0.0
        for ((k, v) in small) {
            val bv = large[k]
            if (bv != null) dot += v * bv
        }
        if (dot <= 0.0) return 0.0
        var normA = 0.0
        for (v in a.values) normA += v * v
        var normB = 0.0
        for (v in b.values) normB += v * v
        if (normA <= 0.0 || normB <= 0.0) return 0.0
        return dot / (sqrt(normA) * sqrt(normB))
    }

    private fun dedupeKey(r: DownloadEntity): String {
        val name = r.fileName.trim().lowercase(Locale.US)
        val url = r.url.trim().lowercase(Locale.US)
        return if (url.isNotEmpty()) "$url|$name" else name
    }
}
