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
        "作品目录",
        "查看全部目录",
        "全部目录",
        "展开目录",
        "收起目录",
        "作品简介",
        "内容简介",
        "作品评分",
        "正在阅读",
        "累计人气",
        "更新字数",
        "连载中",
        "已完结",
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
        "展开",
        "收起",
        "分享",
        "收藏",
        "点赞",
        "取消",
        "去阅读",
        "立即阅读",
        "继续阅读",
        "开始阅读",
        "免费看全本",
        "去app阅读",
        "打开七猫",
        "七猫免费小说",
        "七猫中文网",
    )

    // 七猫等小说站常见下载引导、统计数值与弹窗噪声行正则（仅整行匹配，绝不改写正文）
    private val NOISE_LINE_PATTERNS = listOf(
        Regex("""^下载[【\[]?七猫.*"""),
        Regex("""^下载并打开.*App.*$""", RegexOption.IGNORE_CASE),
        Regex("""^(?:作品评分|正在阅读|累计人气|更新字数)\s*[：:]?.*$"""),
        Regex("""^\d+(?:\.\d+)?\s*(?:分|万字|万人阅读|万人正在阅读|万人气|万点击|字)$"""),
        Regex("""^共\s*\d+\s*章.*$"""),
        Regex("""^更新至\s*第.*$"""),
    )

    // Unicode 私用区图标字符（iconfont 残留）
    private val PRIVATE_USE_CHAR_REGEX = Regex("""[\uE000-\uF8FF]""")
    private val INLINE_CHAPTER_HEAD_REGEX = Regex(
        """^(?:第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇](?:[\s　：:、.-].*)?|Chapter\s+\d+(?:[\s:.-].*)?)$""",
        RegexOption.IGNORE_CASE,
    )
    private val CHAPTER_NUMBER_EXTRACT_REGEX = Regex("""第([一二三四五六七八九十百千万零〇○\d]{1,8})[章节回卷集部篇]""")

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

    /**
     * 解析权威书名（追加合并时严禁用单章标题覆盖整本书的 H1 与 .meta.md 标签）：
     * 1. 优先保留已有 Markdown 首行 `# 书名`（排除异常章节名如「第X章…」）；
     * 2. 其次从已有文件名（去 `.md` 后缀）提取书名；
     * 3. 最后才回退传入的 fallbackBookTitle。
     */
    fun resolveCanonicalBookTitle(
        existingMarkdown: String,
        existingFileName: String,
        fallbackBookTitle: String,
    ): String {
        val existingH1 = existingMarkdown
            .replace("\r\n", "\n")
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")
            ?.let { cleanHeadingTitle(it) }
            .orEmpty()
        if (existingH1.isNotEmpty() && extractNormalizedChapterNumber(existingH1) == null) {
            return existingH1
        }
        val fromFile = existingFileName
            .trim()
            .removeSuffix(".md")
            .removeSuffix(".MD")
            .let { cleanHeadingTitle(it) }
        if (fromFile.isNotEmpty() && extractNormalizedChapterNumber(fromFile) == null) {
            return fromFile
        }
        return cleanHeadingTitle(fallbackBookTitle).ifBlank { fromFile.ifBlank { "未命名合集" } }
    }

    /** 排版整本合集 Markdown（唯一 `# 书名`，过滤简介页、按章号升序排列、超过 1 章自动维护顶部目录） */
    fun formatBookMarkdown(
        bookTitle: String,
        chapters: List<BookChapter>,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val safeBook = cleanHeadingTitle(bookTitle).ifBlank { "未命名合集" }
        val safeBookNorm = normalizeForCompare(safeBook)
        val iso = formatIsoUtc(updatedAtMs)
        val deduped = ArrayList<BookChapter>(chapters.size)
        for (ch in chapters) {
            val cleanTitle = cleanHeadingTitle(ch.title).ifBlank { "第 ${deduped.size + 1} 章" }
            val cleanBody = stripDuplicateLeadingTitle(cleanTitle, cleanBodyParagraphs(ch.body))
            if (isCatalogOrIntroOnly(cleanBody)) continue
            // 若该条标题就是书名（非「第X章/序章/楔子/尾声」）且已有正式章节存在，视为书本简介页跳过
            val chNum = extractNormalizedChapterNumber(cleanTitle)
            val isPrologueLike = cleanTitle.startsWith("序章") || cleanTitle.startsWith("楔子") || cleanTitle.startsWith("尾声")
            if (chNum == null && !isPrologueLike && safeBookNorm.isNotEmpty() && normalizeForCompare(cleanTitle) == safeBookNorm && chapters.size > 1) {
                continue
            }
            val candidate = BookChapter(title = cleanTitle, sourceUrl = ch.sourceUrl.trim(), body = cleanBody)
            if (deduped.any { isDuplicateChapter(it, candidate) }) continue
            deduped += candidate
        }

        // 按解析出的章节序号升序排列（无序号如序章/楔子排最前，保留同级稳定顺序）
        val ordered = deduped
            .withIndex()
            .sortedWith(
                compareBy<IndexedValue<BookChapter>>(
                    { extractNormalizedChapterNumber(it.value.title) ?: Int.MIN_VALUE },
                    { it.index },
                ),
            )
            .map { it.value }

        return buildString {
            appendLine("# $safeBook")
            appendLine()
            appendLine("- 已收章节：${ordered.size} 章")
            appendLine("- 更新时间：$iso")
            if (ordered.size > 1) {
                appendLine()
                appendLine("## 目录")
                appendLine()
                ordered.forEach { ch ->
                    val anchor = toMarkdownAnchor(ch.title)
                    appendLine("- [${ch.title}](#$anchor)")
                }
            }
            ordered.forEach { ch ->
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
     * 判断文本是否为纯目录列表或纯书本简介页（跳过不入库，绝不误杀正常短正文）。
     */
    fun isCatalogOrIntroOnly(rawBody: String): Boolean {
        val rawLines = rawBody.replace("\r\n", "\n").replace("\r", "\n")
            .lineSequence()
            .map { cleanSingleLine(it) }
            .filter { it.isNotEmpty() }
            .toList()
        if (rawLines.isEmpty()) return true
        val hasIntroMarkers = rawLines.any { line ->
            line.contains("作品简介") || line.contains("内容简介") ||
                line.contains("作品评分") || line.contains("累计人气") ||
                line.contains("作品目录") || line.contains("查看全部目录")
        }
        val lines = rawLines.filterNot { isNoiseLine(it) }
        if (lines.isEmpty()) return true
        val chapterListLines = lines.count { it.length <= 42 && INLINE_CHAPTER_HEAD_REGEX.matches(it) }
        // 若超过 55% 的行都是紧挨着的章节名（且至少 4 条），判定为纯目录列表
        if (chapterListLines >= 4 && chapterListLines * 100 / lines.size >= 55) return true
        // 含简介/目录标记但实质正文极少，判定为纯简介页
        val narrativeChars = lines
            .filterNot { it.length <= 42 && INLINE_CHAPTER_HEAD_REGEX.matches(it) }
            .sumOf { line -> line.count { it.isLetterOrDigit() || it in '\u4E00'..'\u9FFF' } }
        if (hasIntroMarkers && narrativeChars < 40) return true
        return narrativeChars == 0
    }

    /**
     * 若抓取到含多个「第X章」的整块文本（如 m.qimao.com 同 URL 渲染第 1～6 章），按章拆分为独立单章；
     * 自动过滤简介块与纯目录列表碎片。
     */
    fun splitMultiChapterBody(
        defaultTitle: String,
        sourceUrl: String,
        rawBody: String,
    ): List<BookChapter> {
        val cleaned = cleanBodyParagraphs(rawBody)
        if (cleaned.isEmpty() || isCatalogOrIntroOnly(cleaned)) return emptyList()

        val lines = cleaned.lines().map { it.trim() }.filter { it.isNotEmpty() }
        // 找出所有作为章节分隔头的行索引（要求其后存在实质正文，而非连续纯目录列表）
        val headingIndices = mutableListOf<Int>()
        for (i in lines.indices) {
            val line = lines[i]
            if (line.length <= 48 && INLINE_CHAPTER_HEAD_REGEX.matches(line)) {
                val nextLine = lines.getOrNull(i + 1)
                val nextIsHeading = nextLine != null && nextLine.length <= 48 && INLINE_CHAPTER_HEAD_REGEX.matches(nextLine)
                if (!nextIsHeading) {
                    headingIndices += i
                }
            }
        }

        if (headingIndices.size <= 1) {
            val title = headingIndices.firstOrNull()?.let { lines[it] } ?: cleanHeadingTitle(defaultTitle)
            val body = stripDuplicateLeadingTitle(title, cleaned)
            if (isCatalogOrIntroOnly(body)) return emptyList()
            return listOf(BookChapter(title = title.ifBlank { "章节" }, sourceUrl = sourceUrl.trim(), body = body))
        }

        val chapters = mutableListOf<BookChapter>()
        for (k in headingIndices.indices) {
            val start = headingIndices[k]
            val end = if (k + 1 < headingIndices.size) headingIndices[k + 1] else lines.size
            val chTitle = cleanHeadingTitle(lines[start])
            val chBody = lines.subList(start + 1, end).joinToString("\n\n").trim()
            if (chBody.isNotEmpty() && !isCatalogOrIntroOnly(chBody)) {
                chapters += BookChapter(title = chTitle, sourceUrl = sourceUrl.trim(), body = chBody)
            }
        }
        return chapters
    }

    /**
     * 向已有同书 Markdown 批量追加章节（支持单章或多章拆分结果）：
     * 严格按「规范化章节标题/章号 + 正文 SHA-256 指纹 + 正文高度重合/包含」三重去重。
     */
    fun appendChaptersIfAbsent(
        existingMarkdown: String,
        bookTitle: String,
        incomingChapters: List<BookChapter>,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): ChapterAppendResult {
        val existingChapters = parseBookChapters(existingMarkdown)
        if (incomingChapters.isEmpty()) {
            return ChapterAppendResult(
                alreadyExists = true,
                chapterCount = existingChapters.size,
                markdown = existingMarkdown,
                isDuplicateBody = false,
            )
        }

        val accepted = mutableListOf<BookChapter>()
        var hitDuplicateBodyDiffUrl = false

        for (rawCh in incomingChapters) {
            val cleanTitle = cleanHeadingTitle(rawCh.title).ifBlank { rawCh.title }
            val cleanBody = stripDuplicateLeadingTitle(cleanTitle, cleanBodyParagraphs(rawCh.body))
            if (isCatalogOrIntroOnly(cleanBody)) continue
            val candidate = BookChapter(title = cleanTitle, sourceUrl = rawCh.sourceUrl.trim(), body = cleanBody)

            val allCurrent = existingChapters + accepted
            val matched = allCurrent.firstOrNull { isDuplicateChapter(it, candidate) }
            if (matched != null) {
                val sameUrl = normalizeChapterUrl(matched.sourceUrl).isNotEmpty() &&
                    normalizeChapterUrl(matched.sourceUrl) == normalizeChapterUrl(candidate.sourceUrl)
                if (!sameUrl && bodyFingerprint(cleanBody) == bodyFingerprint(stripDuplicateLeadingTitle(cleanHeadingTitle(matched.title), cleanBodyParagraphs(matched.body)))) {
                    hitDuplicateBodyDiffUrl = true
                }
                continue
            }
            accepted += candidate
        }

        if (accepted.isEmpty()) {
            return ChapterAppendResult(
                alreadyExists = true,
                chapterCount = existingChapters.size,
                markdown = existingMarkdown,
                isDuplicateBody = hitDuplicateBodyDiffUrl,
            )
        }

        val merged = existingChapters + accepted
        val formatted = formatBookMarkdown(bookTitle, merged, updatedAtMs)
        val finalCount = extractChapterCount(formatted)
        return ChapterAppendResult(
            alreadyExists = false,
            chapterCount = finalCount,
            markdown = formatted,
            isDuplicateBody = false,
        )
    }

    /**
     * 向已有同书 Markdown 追加单章（自动先做多章拆分与三重去重）。
     */
    fun appendChapterIfAbsent(
        existingMarkdown: String,
        bookTitle: String,
        newChapter: BookChapter,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): ChapterAppendResult {
        val split = splitMultiChapterBody(newChapter.title, newChapter.sourceUrl, newChapter.body)
        val targets = if (split.isNotEmpty()) split else listOf(newChapter)
        return appendChaptersIfAbsent(existingMarkdown, bookTitle, targets, updatedAtMs)
    }

    /** 三重章节去重：1) 正文 SHA-256 指纹相同；2) 规范化章节标题或章号相同；3) 正文高度重合/互相包含 */
    internal fun isDuplicateChapter(existing: BookChapter, candidate: BookChapter): Boolean {
        val exTitle = cleanHeadingTitle(existing.title)
        val caTitle = cleanHeadingTitle(candidate.title)
        val exBody = stripDuplicateLeadingTitle(exTitle, cleanBodyParagraphs(existing.body))
        val caBody = stripDuplicateLeadingTitle(caTitle, cleanBodyParagraphs(candidate.body))

        val exFp = bodyFingerprint(exBody)
        val caFp = bodyFingerprint(caBody)
        if (exFp.isNotEmpty() && exFp == caFp) return true

        val exTitleNorm = normalizeForCompare(exTitle)
        val caTitleNorm = normalizeForCompare(caTitle)
        if (exTitleNorm.isNotEmpty() && exTitleNorm == caTitleNorm) return true

        val exNum = extractNormalizedChapterNumber(exTitle)
        val caNum = extractNormalizedChapterNumber(caTitle)
        if (exNum != null && caNum != null && exNum == caNum) return true

        // 正文高度重合/被已有整块包含检测（取去空白后前 120 字核验）
        val exCompact = exBody.replace(Regex("""[\s\u3000\u00A0]+"""), "")
        val caCompact = caBody.replace(Regex("""[\s\u3000\u00A0]+"""), "")
        if (exCompact.length >= 60 && caCompact.length >= 60) {
            val caProbe = caCompact.take(120)
            val exProbe = exCompact.take(120)
            if (exCompact.contains(caProbe) || caCompact.contains(exProbe)) return true
        }
        return false
    }

    /** 将「第一章 / 第1章 / 第01章」归一化为统一数字章号（如 "1"），用于同章号去重 */
    internal fun extractNormalizedChapterNumber(title: String): Int? {
        val raw = CHAPTER_NUMBER_EXTRACT_REGEX.find(title)?.groupValues?.getOrNull(1) ?: return null
        raw.toIntOrNull()?.let { return it }
        return chineseNumberToInt(raw)
    }

    private fun chineseNumberToInt(s: String): Int? {
        val map = mapOf('零' to 0, '〇' to 0, '○' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        var total = 0
        var current = 0
        var matchedAny = false
        for (ch in s) {
            when (ch) {
                '十' -> {
                    matchedAny = true
                    total += (if (current == 0) 1 else current) * 10
                    current = 0
                }
                '百' -> {
                    matchedAny = true
                    total += (if (current == 0) 1 else current) * 100
                    current = 0
                }
                '千' -> {
                    matchedAny = true
                    total += (if (current == 0) 1 else current) * 1000
                    current = 0
                }
                else -> {
                    val v = map[ch] ?: return null
                    matchedAny = true
                    current = v
                }
            }
        }
        return if (matchedAny) total + current else null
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
        PRIVATE_USE_CHAR_REGEX.replace(line, "")
            .trimStart(' ', '\t', '\u3000', '\u00A0')
            .trimEnd(' ', '\t', '\u3000', '\u00A0')
            .let { DUPLICATE_MD_LINK_REGEX.replace(it) { m -> m.groupValues[1] } }

    private fun cleanHeadingTitle(raw: String): String =
        PRIVATE_USE_CHAR_REGEX.replace(raw, "")
            .trim()
            .replace(Regex("""^(?:#{1,6}\s*)+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun isNoiseLine(cleanLine: String): Boolean {
        if (NOISE_LINE_PATTERNS.any { it.matches(cleanLine) }) return true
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
