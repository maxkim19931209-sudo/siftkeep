package com.bx.xiutanmu.core.resolver

import java.net.URLEncoder

/**
 * 通用链接解析：从输入框文本、剪贴板或其他 App 的「分享文案」中识别链接。
 *
 * 只做纯文本规则解析，不访问任何第三方解析站或私有接口。
 */
object LinkResolver {

    /** 默认搜索引擎模板（%s 为已编码关键词） */
    const val DEFAULT_SEARCH = "https://www.bing.com/search?q=%s"

    // 链接在遇到空白、引号、尖括号、中文字符或全角标点时结束
    private val URL_REGEX = Regex(
        // 注意：不能用 \b，Java 会把中文视为单词字符，导致「看这个https://…」无法匹配
        "(?i)(?<![a-z0-9])https?://[^\\s<>\"'`\\u3000-\\u303F\\u4E00-\\u9FFF\\uFF00-\\uFFEF]+",
    )

    private val HOST_LIKE = Regex(
        "(?i)^(localhost|(\\d{1,3}\\.){3}\\d{1,3}|([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]{2,63})(:\\d{1,5})?([/?#].*)?$",
    )

    private const val TRAILING_PUNCT = ".,;:!?)]}>'\""

    /** 从任意文本中提取第一个 http(s) 链接；无则返回 null */
    fun extractFirstUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val raw = URL_REGEX.find(text)?.value ?: return null
        return raw.trimEnd { it in TRAILING_PUNCT }.takeIf { it.length > "https://".length }
    }

    /** 文本本身是否形如一个主机名/网址（无协议头） */
    fun looksLikeHost(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && !t.contains(' ') && HOST_LIKE.matches(t)
    }

    /**
     * 识别文本中可直接打开的链接（用于剪贴板提示）：完整链接或裸域名。
     */
    fun detectLink(text: String?): String? {
        if (text.isNullOrBlank()) return null
        extractFirstUrl(text)?.let { return it }
        val t = text.trim()
        return if (looksLikeHost(t)) "https://$t" else null
    }

    /**
     * 把地址栏输入转换为最终要加载的 URL：
     * 1. 文本中含链接（含分享文案）→ 取第一个链接；
     * 2. 形如域名 → 补全 https://；
     * 3. 其他 → 作为关键词搜索。
     */
    fun resolveInput(input: String, searchTemplate: String = DEFAULT_SEARCH): String? {
        val t = input.trim()
        if (t.isEmpty()) return null
        extractFirstUrl(t)?.let { return it }
        if (looksLikeHost(t)) return "https://$t"
        return searchTemplate.format(URLEncoder.encode(t, "UTF-8"))
    }
}
