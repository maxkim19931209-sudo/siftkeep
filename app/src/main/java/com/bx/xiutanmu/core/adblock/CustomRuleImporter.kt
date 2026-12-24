package com.bx.xiutanmu.core.adblock

import java.util.Locale

/** 本地纯声明式规则解析结果 */
data class ParsedCustomRules(
    val domains: Set<String>,
    val cssSelectors: List<String>,
    val rejectedUnsafeLines: Int,
) {
    /** 生成纯声明式 CSS 文本（仅 display:none） */
    fun toCosmeticCss(): String {
        if (cssSelectors.isEmpty()) return ""
        return cssSelectors.joinToString(",\n") + " { display: none !important; }"
    }
}

/**
 * 本地纯声明式规则导入器（适配 EasyList China / AdGuard Mobile 精简规则，无网络请求、零遥测）。
 *
 * 安全红线：严禁可执行 JS 与外部资源加载。
 * 凡包含 `#%#`、`#+js`、`javascript:`、`<script`、`expression(`、`@import`、`url(` 的行一律拒绝。
 */
object CustomRuleImporter {

    private val FORBIDDEN_TOKENS = listOf(
        "#%#", "#+js", "javascript:", "<script", "</script", "expression(", "@import", "url(", "behavior:",
    )
    private val DOMAIN_RULE = Regex("""^\|\|([a-z0-9.-]+)\^?(\$[a-z0-9,=_-]+)?$""")
    private val PLAIN_DOMAIN = Regex("""^(?:0\.0\.0\.0\s+|127\.0\.0\.1\s+)?(?:\*\.)?([a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9-]+)+)$""")

    private const val MAX_CSS_SELECTORS = 800

    fun parse(text: String): ParsedCustomRules {
        val domains = LinkedHashSet<String>()
        val selectors = LinkedHashSet<String>()
        var rejected = 0

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("# ") || line.startsWith("[Adblock")) {
                continue
            }
            val lower = line.lowercase(Locale.US)
            if (FORBIDDEN_TOKENS.any { lower.contains(it) }) {
                rejected++
                continue
            }

            // 1. 纯声明式通用 CSS 隐藏规则：##selector
            if (line.startsWith("##") && !line.startsWith("###?")) {
                val sel = line.substring(2).trim()
                if (isSafeCssSelector(sel) && selectors.size < MAX_CSS_SELECTORS) {
                    selectors.add(sel)
                } else {
                    rejected++
                }
                continue
            }

            // 2. EasyList/AdGuard 域名规则：||ads.example.com^
            val dm = DOMAIN_RULE.matchEntire(lower)
            if (dm != null) {
                val host = dm.groupValues[1].trimStart('.').trimEnd('.')
                if (host.contains('.') && host != "localhost") domains.add(host)
                continue
            }

            // 3. 纯域名或 hosts 行
            val pm = PLAIN_DOMAIN.matchEntire(lower.substringBefore('#').trim())
            if (pm != null) {
                val host = pm.groupValues[1].trimEnd('.')
                if (host.contains('.') && host != "localhost") domains.add(host)
            }
        }
        return ParsedCustomRules(domains, selectors.toList(), rejected)
    }

    private fun isSafeCssSelector(selector: String): Boolean {
        if (selector.isEmpty() || selector.length > 160) return false
        if (selector.contains('{') || selector.contains('}') || selector.contains(';')) return false
        return true
    }
}
