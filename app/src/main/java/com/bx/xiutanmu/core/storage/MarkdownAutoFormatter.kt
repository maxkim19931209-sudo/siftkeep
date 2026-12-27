package com.bx.xiutanmu.core.storage

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 合并书籍内的单章结构 */
data class BookChapter(
    val title: String,
    val sourceUrl: String,
    val body: String,
)

/** 同书追加章节结果 */
data class ChapterAppendResult(
    val alreadyExists: Boolean,
    val chapterCount: Int,
    val markdown: String,
    val isDuplicateBody: Boolean = false,
)

/**
 * 纯本地规则 Markdown 自动排版引擎（零模型、零三方依赖、严禁改写正文措辞与人名）。
 *
 * 职责：
 * 1. 规范标题层级（全书唯一 `# 书名`，各章节统一 `## 章节标题`），标题上下保留单一空行；
 * 2. 清理多余行首全角/半角缩进、行尾空格与孤立页面噪声按钮行；
 * 3. 段落之间统一为单一空行（`\n\n`），连续 3+ 换行压为 2 个；
 * 4. 统一链接格式为干净的 `- 原文链接：https://...`，不输出重复 `[https://...](https://...)`；
 * 5. 同书超过 1 章时，在顶部自动维护标准 Markdown 锚点目录；按章节 URL 去重追加。
 */
object MarkdownAutoFormatter {

    // 仅匹配整行孤立的页面噪声按钮词（绝不触碰包含正文的句子）
    private val NOISE_LINE_EXACT = setOf(
        "投诉",
        "举报",
        "章节报错",
        "报错",
        "立即领取",
        "马上领取",
        "返回顶部",
        "回到顶部",
        "上一章",
        "下一章",
        "上一页",
        "下一页",
        "目录",
        "返回目录",
        "加入书架",
        "移出书架",
        "投推荐票",
        "投月票",
        "打赏",
        "打开app",
        "下载app",
        "app内打开",
        "免费阅读",
        "猜你喜欢",
        "热门推荐",
        "点击加载更多",
        "展开全文",
        "分享",
        "收藏",
        "点赞",
    )

    private val DUPLICATE_MD_LINK_REGEX = Regex("""\[(https?://[^\]]+)]\(\1\)""")
    private val ANCHOR_MD_LINK_REGEX = Regex("""\[([^\]]+)]\(#[^)]+\)""")
    private val CHAPTER_HEADING_REGEX = Regex("""^##\s+(.+)$""")
    private val SOURCE_URL_LINE_REGEX = Regex("""^(?:-\s*|>\s*)?(?:原文链接|本章来源|Source)\s*[：:]\s*(?:\[([^\]]+)]\([^)]+\)|(https?://\S+))\s*$""", RegexOption.IGNORE_CASE)

    /** 清洗正文段落：保留段落分隔、去多余行首全角/半角缩进与行尾空白、过滤孤立页面噪声行 */
    fun cleanBodyParagraphs(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        val normalized = rawBody
            .replace("\r\n", "\n")
            .replace("\r", "\n")

        // 将单行或多个换行分段后逐行清洗
        val rawParagraphs = normalized.split(Regex("""\n{2,}"""))
        val cleanedParagraphs = ArrayList<String>(rawParagraphs.size)

        for (para in rawParagraphs) {
            val cleanedLines = para
                .lineSequence()
                .map { cleanSingleLine(it) }
                .filter { it.isNotEmpty() && !isNoiseLine(it) }
                .toList()
            if (cleanedLines.isEmpty()) continue
            // 块内若有多行自然句，保留各自独立段落避免粘连
            cleanedLines.forEach { line ->
                cleanedParagraphs += line
            }
        }

        return cleanedParagraphs
            .joinToString("\n\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    /** 排版单篇普通网页文章 Markdown（无同书目录） */
    fun formatSingleArticle(
        title: String,
        sourceUrl: String,
        rawBody: String,
        savedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val safeTitle = cleanHeadingTitle(title).ifBlank { "网页正文" }
        val cleanBody = cleanBodyParagraphs(rawBody)
        val cleanUrl = sourceUrl.trim()
        val iso = formatIsoUtc(savedAtMs)
        return buildString {
            appendLine("# $safeTitle")
            appendLine()
            if (cleanUrl.isNotEmpty()) {
                appendLine("- 原文链接：$cleanUrl")
            }
            appendLine("- 收存时间：$iso")
            if (cleanBody.isNotEmpty()) {
                appendLine()
                appendLine(cleanBody)
            }
        }
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trimEnd() + "\n"
    }

    /** 排版整本合集 Markdown（唯一 `# 书名`，超过 1 章自动在顶部维护目录，每章 `## 章节标题` + 来源 URL） */
    fun formatBookMarkdown(
        bookTitle: String,
        chapters: List<BookChapter>,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val safeBook = cleanHeadingTitle(bookTitle).ifBlank { "未命名合集" }
        val iso = formatIsoUtc(updatedAtMs)
        val deduped = ArrayList<BookChapter>(chapters.size)
        val seenFingerprints = HashSet<String>()
        val seenFallbackKeys = HashSet<String>()
        for (ch in chapters) {
            val cleanTitle = cleanHeadingTitle(ch.title).ifBlank { "第 ${deduped.size + 1} 章" }
            val cleanBody = stripDuplicateLeadingTitle(cleanTitle, cleanBodyParagraphs(ch.body))
            val fp = bodyFingerprint(cleanBody)
            if (fp.isNotEmpty()) {
                // 正文指纹优先：单 URL 小说站（如 m.qimao.com）多章共用同一 URL，绝不按 URL 误杀
                if (!seenFingerprints.add(fp)) continue
            } else {
                val fallbackKey = "${normalizeChapterUrl(ch.sourceUrl)}|$cleanTitle"
                if (!seenFallbackKeys.add(fallbackKey)) continue
            }
            deduped += BookChapter(title = cleanTitle, sourceUrl = ch.sourceUrl.trim(), body = cleanBody)
        }

        return buildString {
            appendLine("# $safeBook")
            appendLine()
            appendLine("- 已收章节：${deduped.size} 章")
            appendLine("- 更新时间：$iso")
            if (deduped.size > 1) {
                appendLine()
                appendLine("## 目录")
                appendLine()
                deduped.forEach { ch ->
                    val anchor = toMarkdownAnchor(ch.title)
                    appendLine("- [${ch.title}](#$anchor)")
                }
            }
            deduped.forEach { ch ->
                appendLine()
                appendLine("## ${ch.title}")
                appendLine()
                if (ch.sourceUrl.isNotEmpty()) {
                    appendLine("- 原文链接：${ch.sourceUrl}")
                    appendLine()
                }
                if (ch.body.isNotEmpty()) {
                    appendLine(ch.body)
                }
            }
        }
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trimEnd() + "\n"
    }

    /**
     * 从已有书本 Markdown 解析出章节列表（用于追加合并与 URL 去重）。
     */
    fun parseBookChapters(markdown: String): List<BookChapter> {
        if (markdown.isBlank()) return emptyList()
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").lines()
        val chapters = mutableListOf<BookChapter>()

        var currentTitle: String? = null
        var currentUrl = ""
        val currentBodyLines = mutableListOf<String>()
        var inToc = false

        fun flushCurrent() {
            val t = currentTitle ?: return
            val body = currentBodyLines.joinToString("\n").trim()
            chapters += BookChapter(title = t, sourceUrl = currentUrl, body = body)
            currentTitle = null
            currentUrl = ""
            currentBodyLines.clear()
        }

        for (rawLine in lines) {
            val trimmed = rawLine.trim()
            val headingMatch = CHAPTER_HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                val hText = cleanHeadingTitle(headingMatch.groupValues[1])
                if (hText == "目录" || hText.equals("Table of Contents", ignoreCase = true)) {
                    flushCurrent()
                    inToc = true
                    continue
                }
                inToc = false
                flushCurrent()
                currentTitle = hText
                continue
            }
            if (inToc) continue
            if (currentTitle != null) {
                val urlMatch = SOURCE_URL_LINE_REGEX.matchEntire(trimmed)
                if (urlMatch != null && currentUrl.isEmpty() && currentBodyLines.all { it.isBlank() }) {
                    currentUrl = (urlMatch.groupValues[1].ifBlank { urlMatch.groupValues[2] }).trim()
                } else {
                    currentBodyLines += rawLine
                }
            }
        }
        flushCurrent()

        // 兼容旧版单章文档（只有 # 标题和原文链接、尚无 ## 章节标题）
        if (chapters.isEmpty()) {
            var docTitle = ""
            var docUrl = ""
            val bodyLines = mutableListOf<String>()
            for (rawLine in lines) {
                val trimmed = rawLine.trim()
                if (docTitle.isEmpty() && trimmed.startsWith("# ")) {
                    docTitle = cleanHeadingTitle(trimmed.removePrefix("# "))
                    continue
                }
                val urlMatch = SOURCE_URL_LINE_REGEX.matchEntire(trimmed)
                if (urlMatch != null && docUrl.isEmpty()) {
                    docUrl = (urlMatch.groupValues[1].ifBlank { urlMatch.groupValues[2] }).trim()
                    continue
                }
                if (trimmed.startsWith("> 收存时间：") || trimmed.startsWith("- 收存时间：") ||
                    trimmed.startsWith("- 更新时间：") || trimmed.startsWith("- 已收章节：")
                ) {
                    continue
                }
                bodyLines += rawLine
            }
            val body = bodyLines.joinToString("\n").trim()
            if (body.isNotEmpty() || docUrl.isNotEmpty()) {
                chapters += BookChapter(
                    title = docTitle.ifBlank { "第 1 章" },
                    sourceUrl = docUrl,
                    body = body,
                )
            }
        }

        return chapters
    }

    /**
     * 向已有同书 Markdown 追加新章节（正文指纹优先）：
     * 1. 先计算规范化正文 SHA-256 指纹：
     *    - 若指纹已存在于任意已存章：同 URL 判为「已收过」（isDuplicateBody=false），不同 URL 判为 SPA DOM 未刷新（isDuplicateBody=true）；
     *    - 若指纹全新：哪怕 URL 完全相同（如 m.qimao.com 单 URL 阅读器），也视为新章节正常追加！
     * 2. 自动剔除与章节标题重复的正文首行并重新排版、维护顶部目录。
     */
    fun appendChapterIfAbsent(
        existingMarkdown: String,
        bookTitle: String,
        newChapter: BookChapter,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): ChapterAppendResult {
        val existingChapters = parseBookChapters(existingMarkdown)
        val newNormUrl = normalizeChapterUrl(newChapter.sourceUrl)
        val cleanNewTitle = cleanHeadingTitle(newChapter.title)
        val cleanNewBody = stripDuplicateLeadingTitle(cleanNewTitle, cleanBodyParagraphs(newChapter.body))
        val newFp = bodyFingerprint(cleanNewBody)

        if (newFp.isNotEmpty()) {
            val matchedByBody = existingChapters.firstOrNull { ex ->
                val exBody = stripDuplicateLeadingTitle(cleanHeadingTitle(ex.title), cleanBodyParagraphs(ex.body))
                bodyFingerprint(exBody) == newFp
            }
            if (matchedByBody != null) {
                val sameUrl = newNormUrl.isNotEmpty() && normalizeChapterUrl(matchedByBody.sourceUrl) == newNormUrl
                return ChapterAppendResult(
                    alreadyExists = true,
                    chapterCount = existingChapters.size,
                    markdown = existingMarkdown,
                    isDuplicateBody = !sameUrl,
                )
            }
        } else if (newNormUrl.isNotEmpty() && existingChapters.any { normalizeChapterUrl(it.sourceUrl) == newNormUrl }) {
            return ChapterAppendResult(
                alreadyExists = true,
                chapterCount = existingChapters.size,
                markdown = existingMarkdown,
                isDuplicateBody = false,
            )
        }

        val merged = existingChapters + newChapter.copy(title = cleanNewTitle.ifBlank { newChapter.title }, body = cleanNewBody)
        val formatted = formatBookMarkdown(bookTitle, merged, updatedAtMs)
        return ChapterAppendResult(
            alreadyExists = false,
            chapterCount = merged.size,
            markdown = formatted,
            isDuplicateBody = false,
        )
    }

    /** 剔除与 `## 章节标题` 完全一致（忽略空白与前导 `#`）的正文首行，避免章首标题重复 */
    fun stripDuplicateLeadingTitle(chapterTitle: String, cleanBody: String): String {
        if (chapterTitle.isBlank() || cleanBody.isBlank()) return cleanBody
        val normTitle = normalizeForCompare(chapterTitle)
        if (normTitle.isEmpty()) return cleanBody
        val lines = cleanBody.replace("\r\n", "\n").replace("\r", "\n").lines()
        val firstNonBlankIdx = lines.indexOfFirst { it.isNotBlank() }
        if (firstNonBlankIdx < 0) return cleanBody
        val firstLineNorm = normalizeForCompare(lines[firstNonBlankIdx])
        if (firstLineNorm != normTitle) return cleanBody
        return lines
            .drop(firstNonBlankIdx + 1)
            .joinToString("\n")
            .trimStart('\n', ' ', '\t', '\u3000')
            .trimEnd()
    }

    /** 计算规范化正文 SHA-256 指纹（去所有空白后哈希，用于检测 SPA DOM 未刷新导致的同正文重复） */
    fun bodyFingerprint(cleanBody: String): String {
        val compact = cleanBody.replace(Regex("""[\s\u3000\u00A0]+"""), "")
        if (compact.isEmpty()) return ""
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(compact.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun normalizeForCompare(raw: String): String =
        raw.trim()
            .replace(Regex("""^#{1,6}\s*"""), "")
            .replace(Regex("""[\s\u3000\u00A0]+"""), "")
            .lowercase(Locale.US)

    /** 统计 Markdown 合集中的章节数量（排除 `## 目录`） */
    fun extractChapterCount(markdown: String?): Int {
        if (markdown.isNullOrBlank()) return 0
        var count = 0
        markdown.lineSequence().forEach { line ->
            val m = CHAPTER_HEADING_REGEX.matchEntire(line.trim())
            if (m != null) {
                val h = m.groupValues[1].trim()
                if (h != "目录" && !h.equals("Table of Contents", ignoreCase = true)) {
                    count++
                }
            }
        }
        return count
    }

    /** 预览层文本清洗：将旧版重复链接 `[https://...](https://...)` 与锚点链接 `[文字](#slug)` 清洗为干净展示文本 */
    fun cleanPreviewLinks(markdown: String): String =
        DUPLICATE_MD_LINK_REGEX.replace(markdown) { m -> m.groupValues[1] }
            .let { ANCHOR_MD_LINK_REGEX.replace(it) { m -> m.groupValues[1] } }

    /**
     * 预览弹层专用清洗：
     * - 清洗重复 URL 与 `[文字](#锚点)` 裸锚点；
     * - 当 [hideTocSection] 为 true 时隐藏已由顶部「目录（N 章）」按钮承载的 `## 目录` 区块，避免重复堆叠。
     */
    fun cleanPreviewMarkdown(markdown: String, hideTocSection: Boolean = true): String {
        if (markdown.isBlank()) return ""
        val lines = markdown.replace("\r\n", "\n").replace("\r", "\n").lines()
        val out = ArrayList<String>(lines.size)
        var skippingToc = false
        for (line in lines) {
            val trimmed = line.trim()
            val hMatch = CHAPTER_HEADING_REGEX.matchEntire(trimmed)
            if (hMatch != null) {
                val h = hMatch.groupValues[1].trim()
                if (hideTocSection && (h == "目录" || h.equals("Table of Contents", ignoreCase = true))) {
                    skippingToc = true
                    continue
                }
                skippingToc = false
            }
            if (skippingToc) continue
            out += cleanPreviewLinks(line)
        }
        return out.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n").trim()
    }

    /** 生成标准 Markdown 锚点（保留中文与字母数字，空格转 `-`） */
    fun toMarkdownAnchor(heading: String): String =
        heading.trim()
            .lowercase(Locale.US)
            .replace(Regex("""[^\p{L}\p{N}\s-]"""), "")
            .replace(Regex("""\s+"""), "-")
            .trim('-')
            .ifBlank { "section" }

    internal fun normalizeChapterUrl(rawUrl: String?): String =
        rawUrl?.trim()?.substringBefore('#')?.trimEnd('/')?.lowercase(Locale.US).orEmpty()

    private fun cleanSingleLine(line: String): String =
        line.trimStart(' ', '\t', '\u3000', '\u00A0')
            .trimEnd(' ', '\t', '\u3000', '\u00A0')
            .let { DUPLICATE_MD_LINK_REGEX.replace(it) { m -> m.groupValues[1] } }

    private fun cleanHeadingTitle(raw: String): String =
        raw.trim()
            .replace(Regex("""^#{1,6}\s*"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun isNoiseLine(cleanLine: String): Boolean {
        val compact = cleanLine.lowercase(Locale.US).replace(Regex("""[\s\[\]【】()（）<>《》·|丨>»]+"""), "")
        if (compact.isEmpty()) return true
        return compact in NOISE_LINE_EXACT
    }

    private fun formatIsoUtc(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }
}
