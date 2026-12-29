package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt

/** 库内检索命中来源类别 */
enum class LibraryMatchSource {
    /** 划线批注 */
    HIGHLIGHT,
    /** 标签（Room tag 或 .meta.md 标签） */
    TAG,
    /** 正文内容 / 摘要 / 逐字稿 */
    BODY,
    /** 来源域名 / 文件夹路径 */
    DOMAIN,
    /** 文件名 */
    FILENAME,
}

/** 库内单条检索命中摘要（供卡片展示 1 行命中片段） */
data class LibrarySearchHit(
    val source: LibraryMatchSource,
    val snippet: String,
)

/**
 * 库内全文 / 划线 / 标签 / 来源域名检索引擎与续读定位计算（纯 Kotlin，零 Android 依赖，便于单元测试）。
 */
object LibrarySearchEngine {

    private const val SNIPPET_RADIUS = 18

    /** 从 URL 提取归一化域名（剥离常见移动端子域 `www.` / `m.` / `wap.`），无 URL 时回退 `sourceKey` */
    fun extractDomain(url: String?, sourceKey: String = ""): String {
        val raw = url?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            val host = runCatching { URI(raw).host }.getOrNull()
                ?.trim()
                ?.lowercase(Locale.US)
                ?.removePrefix("www.")
                ?.removePrefix("m.")
                ?.removePrefix("wap.")
            if (!host.isNullOrBlank()) return host
        }
        return sourceKey.trim().lowercase(Locale.US)
    }

    /** 汇总条目的标签列表（Room 主标签 + 伴生/知识缓存中的 tags 列表，去重归一化） */
    fun extractMetaTags(primaryTag: String, summaryJson: String?): List<String> {
        val out = LinkedHashSet<String>()
        primaryTag
            .split(',', '，', ';', '；', ' ')
            .map { it.trim().trimStart('#', '＃') }
            .filter { it.isNotEmpty() }
            .forEach { out += it }

        val rawJson = summaryJson?.trim().orEmpty()
        if (rawJson.startsWith("{")) {
            runCatching {
                val obj = JSONObject(rawJson)
                collectStringArray(obj.optJSONArray("tags"), out)
                collectStringArray(obj.optJSONArray("metaTags"), out)
            }
        }
        return out.toList()
    }

    /** 汇总条目的划线与批注文本（来自 `summaryJson` 的 highlights/notes/quotes 与正文 Markdown 引用行 `> `） */
    fun extractHighlights(summaryJson: String?, transcript: String?): List<String> {
        val out = ArrayList<String>()
        val rawJson = summaryJson?.trim().orEmpty()
        if (rawJson.startsWith("{")) {
            runCatching {
                val obj = JSONObject(rawJson)
                collectStringArray(obj.optJSONArray("highlights"), out)
                collectStringArray(obj.optJSONArray("annotations"), out)
                collectStringArray(obj.optJSONArray("quotes"), out)
            }
        }
        val body = transcript.orEmpty()
        if (body.contains(">")) {
            body.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith(">") }
                .map { it.trimStart('>').trim() }
                .filter { it.length >= 2 }
                .forEach { out += it }
        }
        return out.distinct()
    }

    /** 判断条目是否属于本地保险箱（绝对禁止参与搜索索引、全文检索与相关推荐） */
    fun isVaultRecord(record: DownloadEntity): Boolean {
        val uriLower = record.contentUri.orEmpty().lowercase(Locale.US)
        val folderLower = record.folderPath.lowercase(Locale.US)
        val urlLower = record.url.lowercase(Locale.US)
        val sourceLower = record.sourceKey.lowercase(Locale.US)
        return uriLower.contains("/vault/") ||
            uriLower.contains("\\vault\\") ||
            folderLower == "vault" ||
            folderLower.startsWith("vault/") ||
            folderLower.contains("/vault/") ||
            urlLower.contains("/vault/") ||
            sourceLower == "vault"
    }

    /**
     * 对单条库记录执行全文 / 划线 / 标签 / 来源域名 / 文件名综合匹配，返回最具信息量的 1 条命中片段。
     * 硬性边界：回收站条目（`deletedAtMs > 0`）与保险箱条目（`/vault/`）一律返回 `null`，绝不泄露。
     */
    fun matchRecord(
        record: DownloadEntity,
        knowledge: MediaKnowledgeEntity?,
        query: String,
        ftsMatched: Boolean = false,
        sidecarHighlights: List<HighlightEntry> = emptyList(),
    ): LibrarySearchHit? {
        if (record.deletedAtMs > 0L || isVaultRecord(record)) return null
        val q = query.trim()
        if (q.isEmpty()) return null
        val qLower = q.lowercase(Locale.US)

        // 1. 划线批注优先（涵盖同目录 .meta.md 还原的高亮批注与 Room knowledge 缓存）
        val mergedHighlights = buildList {
            if (sidecarHighlights.isNotEmpty()) {
                addAll(SidecarMetadataWriter.toSearchableHighlightStrings(sidecarHighlights))
            }
            addAll(extractHighlights(knowledge?.summaryJson, knowledge?.transcript))
        }.distinct()
        for (h in mergedHighlights) {
            val idx = h.lowercase(Locale.US).indexOf(qLower)
            if (idx >= 0) {
                return LibrarySearchHit(
                    source = LibraryMatchSource.HIGHLIGHT,
                    snippet = buildSnippet(h, idx, q.length),
                )
            }
        }

        // 2. 标签命中（Room tag 与 .meta.md / summaryJson tags）
        val tags = extractMetaTags(record.tag, knowledge?.summaryJson)
        val matchedTag = tags.firstOrNull { it.lowercase(Locale.US).contains(qLower) }
        if (matchedTag != null) {
            return LibrarySearchHit(
                source = LibraryMatchSource.TAG,
                snippet = "#$matchedTag",
            )
        }

        // 3. 正文 / 逐字稿 / 摘要命中
        val transcript = knowledge?.transcript.orEmpty()
        if (transcript.isNotBlank()) {
            val cleanBody = normalizeBodyForSnippet(transcript)
            val idx = cleanBody.lowercase(Locale.US).indexOf(qLower)
            if (idx >= 0) {
                return LibrarySearchHit(
                    source = LibraryMatchSource.BODY,
                    snippet = buildSnippet(cleanBody, idx, q.length),
                )
            }
        }
        val summaryText = extractPlainSummary(knowledge?.summaryJson)
        if (summaryText.isNotBlank()) {
            val idx = summaryText.lowercase(Locale.US).indexOf(qLower)
            if (idx >= 0) {
                return LibrarySearchHit(
                    source = LibraryMatchSource.BODY,
                    snippet = buildSnippet(summaryText, idx, q.length),
                )
            }
        }

        // 4. 来源域名 / 文件夹路径命中
        val domain = extractDomain(record.url, record.sourceKey)
        if (domain.isNotBlank() && domain.contains(qLower)) {
            return LibrarySearchHit(
                source = LibraryMatchSource.DOMAIN,
                snippet = domain,
            )
        }
        if (record.folderPath.isNotBlank() && record.folderPath.lowercase(Locale.US).contains(qLower)) {
            return LibrarySearchHit(
                source = LibraryMatchSource.DOMAIN,
                snippet = record.folderPath,
            )
        }

        // 5. 文件名命中
        if (record.fileName.lowercase(Locale.US).contains(qLower)) {
            return LibrarySearchHit(
                source = LibraryMatchSource.FILENAME,
                snippet = record.fileName,
            )
        }

        // 6. 仅由 Room FTS 全文索引命中的兜底展示
        if (ftsMatched) {
            val preview = normalizeBodyForSnippet(transcript).take(40).ifBlank { record.fileName }
            return LibrarySearchHit(
                source = LibraryMatchSource.BODY,
                snippet = preview,
            )
        }

        return null
    }

    /** 判断某条库记录是否支持「一键续读」卡片条（文档/书籍/笔记且已有阅读进度） */
    fun isResumableDocument(record: DownloadEntity): Boolean {
        if (record.readProgressPercent <= 0) return false
        val nameLower = record.fileName.lowercase(Locale.US)
        return record.kind == "DOCUMENT" ||
            record.kind == "NOTE" ||
            record.mimeType.startsWith("text/") ||
            record.mimeType == "application/pdf" ||
            record.mimeType.contains("wordprocessingml", ignoreCase = true) ||
            nameLower.endsWith(".md") ||
            nameLower.endsWith(".txt") ||
            nameLower.endsWith(".pdf") ||
            nameLower.endsWith(".docx")
    }

    /** 根据上次阅读百分比（0..100）计算目标滚动项索引，保证严格落在 `0..lastIndex` */
    fun resolveResumeIndex(readProgressPercent: Int, totalItems: Int): Int {
        if (totalItems <= 1) return 0
        val clamped = readProgressPercent.coerceIn(0, 100)
        if (clamped == 0) return 0
        val last = totalItems - 1
        if (clamped == 100) return last
        return ((clamped / 100.0) * last).roundToInt().coerceIn(0, last)
    }

    private fun buildSnippet(text: String, matchStart: Int, matchLen: Int): String {
        val compact = text.replace(Regex("""\s+"""), " ").trim()
        if (compact.isEmpty()) return ""
        val safeStart = matchStart.coerceIn(0, compact.length)
        val from = (safeStart - SNIPPET_RADIUS).coerceAtLeast(0)
        val to = (safeStart + matchLen + SNIPPET_RADIUS + 8).coerceAtMost(compact.length)
        val prefix = if (from > 0) "…" else ""
        val suffix = if (to < compact.length) "…" else ""
        return prefix + compact.substring(from, to).trim() + suffix
    }

    private fun normalizeBodyForSnippet(raw: String): String =
        raw.replace(Regex("""\[(?:§|P)\d+]\s*"""), "")
            .replace(Regex("""^#{1,6}\s+""", RegexOption.MULTILINE), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun extractPlainSummary(summaryJson: String?): String {
        val raw = summaryJson?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        if (!raw.startsWith("{")) return raw
        return runCatching {
            val obj = JSONObject(raw)
            val parts = ArrayList<String>()
            obj.optString("oneLiner").takeIf { it.isNotBlank() }?.let { parts += it }
            obj.optString("summary").takeIf { it.isNotBlank() }?.let { parts += it }
            collectStringArray(obj.optJSONArray("bullets"), parts)
            collectStringArray(obj.optJSONArray("keyPoints"), parts)
            parts.joinToString(" ")
        }.getOrDefault("")
    }

    private fun collectStringArray(arr: JSONArray?, target: MutableCollection<String>) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) target += s
        }
    }
}
