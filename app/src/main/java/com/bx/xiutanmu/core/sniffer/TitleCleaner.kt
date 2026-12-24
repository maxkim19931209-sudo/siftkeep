package com.bx.xiutanmu.core.sniffer

import java.util.Locale

/**
 * 纯 Kotlin 标题清洗器（无 Android 依赖，可单元测试）。
 *
 * 候选优先级：`og:title` → `h1`/可见标题 → `document.title` → 原文件名/时间戳。
 * 清洗规则：去除站点后缀、`#话题`、`（转自...）` 与非法文件名字符；
 * 超长（>32 字符）时优先在语义分隔符（`|｜-：，`）处截断，否则按词边界截断。
 */
object TitleCleaner {

    const val MIN_TRUNCATE = 28
    const val MAX_LENGTH = 32

    private val SITE_SUFFIXES = listOf(
        Regex("""[\s_\-|｜·]+哔哩哔哩[\s_\-|｜·]*bilibili$""", RegexOption.IGNORE_CASE),
        Regex("""[\s_\-|｜·]+bilibili$""", RegexOption.IGNORE_CASE),
        Regex("""[\s_\-|｜·]+哔哩哔哩$"""),
        Regex("""[\s_\-|｜·]+小红书$"""),
        Regex("""[\s_\-|｜·]+汽水音乐$"""),
        Regex("""[\s_\-|｜·]+YouTube$""", RegexOption.IGNORE_CASE),
        Regex("""[\s_\-|｜·]+抖音$"""),
        Regex("""[\s_\-|｜·]+Douyin$""", RegexOption.IGNORE_CASE),
        Regex("""[\s_\-|｜·]+快手$"""),
        Regex("""[\s_\-|｜·]+微博视频?$"""),
        Regex("""[\s_\-|｜·]+知乎$"""),
        Regex("""[\s_\-|｜·]+豆瓣$"""),
    )

    // #话题（支持 #话题# 与 #话题 两种形式）
    private val HASHTAG_REGEX = Regex("""#[^\s#]+#?""")
    // （转自...） / (转自...) / 【转自...】
    private val REPOST_REGEX = Regex("""[（(\[【]\s*转自[^）)\]】]*[）)\]】]""")
    private val ILLEGAL_FILE_CHARS = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
    private val MULTI_SPACE = Regex("""\s+""")
    private val SEMANTIC_SEPARATORS = charArrayOf('|', '｜', '-', '：', '，', ',', '—')

    private val GENERIC_TITLES = setOf(
        "抖音", "抖音短视频", "抖音-记录美好生活", "抖音记录美好生活", "douyin",
        "小红书", "哔哩哔哩", "bilibili", "汽水音乐", "youtube", "快手", "微博",
    )

    /** 风控/过渡页与整站宣传/SEO 通用描述黑名单：命中时跳过该候选 */
    private val BLOCKED_TITLE_KEYWORDS = listOf(
        "验证码中间页", "安全验证", "请稍候", "跳转中", "访问验证",
        "人机验证", "验证中", "正在跳转", "加载中", "captcha", "verify",
        "抖音精选电脑版", "下载抖音精选", "打开抖音",
        "海量优质视频内容", "海量短视频", "记录美好生活", "发现更多精彩",
        "抖音是一个帮助用户", "看精彩视频", "来抖音发现",
    )

    fun isBlockedTitle(title: String): Boolean {
        val lower = title.trim().lowercase(Locale.US)
        if (lower.isEmpty() || lower in GENERIC_TITLES) return true
        return BLOCKED_TITLE_KEYWORDS.any { lower.contains(it) }
    }

    /**
     * 按优先级选取首个非空且非风控/泛称的候选标题并清洗（`og:title` → `h1` → `document.title` → 页面正文/描述兜底）；
     * 若全部为空或命中黑名单，返回 null（由调用方回退原文件名/时间戳）。
     */
    fun pickAndClean(
        ogTitle: String? = null,
        h1Title: String? = null,
        docTitle: String? = null,
        descFallback: String? = null,
    ): String? {
        val candidates = listOf(ogTitle, h1Title, docTitle, descFallback)
        for (raw in candidates) {
            val cleaned = clean(raw)
            if (cleaned.isNotEmpty() && !isBlockedTitle(cleaned)) {
                return cleaned
            }
        }
        return null
    }

    /** 清洗单条标题文本 */
    fun clean(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw.trim()

        // 循环剥离尾部站点后缀（兼容多层后缀如 "标题 - 抖音 - 汽水音乐"）
        var changed: Boolean
        do {
            changed = false
            for (rx in SITE_SUFFIXES) {
                val next = rx.replace(s, "").trim()
                if (next != s) {
                    s = next
                    changed = true
                }
            }
        } while (changed && s.isNotEmpty())

        s = REPOST_REGEX.replace(s, " ")
        s = HASHTAG_REGEX.replace(s, " ")
        s = MULTI_SPACE.replace(s, " ").trim().trim('-', '_', '.', '·', '|', '｜', '：', '，', ',')
        if (s.isEmpty()) return ""

        s = truncateSemantically(s)
        s = ILLEGAL_FILE_CHARS.replace(s, " ")
        return MULTI_SPACE.replace(s, " ").trim()
    }

    /**
     * 将清洗后的标题拼装为带扩展名的文件名；若标题为空则回退原文件名。
     */
    fun toFileName(title: String?, extension: String?, fallbackFileName: String): String {
        val cleaned = clean(title)
        if (cleaned.isEmpty()) return fallbackFileName
        val ext = extension?.trimStart('.')?.lowercase(Locale.US)?.takeIf { it.isNotEmpty() && it.length <= 6 }
            ?: fallbackFileName.substringAfterLast('.', "").lowercase(Locale.US).takeIf { it.isNotEmpty() && it.length <= 6 }
        return if (ext != null) FileNames.sanitize("$cleaned.$ext") else FileNames.sanitize(cleaned)
    }

    private fun truncateSemantically(text: String): String {
        if (text.length <= MAX_LENGTH) return text

        // 1. 优先在 [10..MAX_LENGTH] 范围内找靠后的语义分隔符（尽量落在 28-32 附近，或合理语义断点）
        val searchLimit = text.length.coerceAtMost(MAX_LENGTH)
        for (i in searchLimit - 1 downTo 10) {
            if (text[i] in SEMANTIC_SEPARATORS) {
                val candidate = text.substring(0, i).trim().trimEnd('-', '_', '|', '｜', '：', '，', ',')
                if (candidate.length >= 10) return candidate
            }
        }

        // 2. 无语义分隔符时，在 [MIN_TRUNCATE..MAX_LENGTH] 内按空格词边界截断（适合英文）
        for (i in searchLimit downTo MIN_TRUNCATE) {
            if (i < text.length && text[i] == ' ') {
                return text.substring(0, i).trimEnd()
            }
        }
        // 向前扩大空格查找（避免把英文单词拦腰截断）
        val lastSpace = text.lastIndexOf(' ', startIndex = searchLimit - 1)
        if (lastSpace >= 16) {
            return text.substring(0, lastSpace).trimEnd()
        }

        // 3. 连续中文等无空格文本，直接截断到 MAX_LENGTH
        return text.substring(0, MAX_LENGTH).trimEnd()
    }
}
