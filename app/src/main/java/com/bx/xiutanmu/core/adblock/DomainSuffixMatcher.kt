package com.bx.xiutanmu.core.adblock

import java.util.Collections

/**
 * 基于「父域后缀」的域名匹配器。
 *
 * 规则集合在构建后封装为不可变 [HashSet]，查询时从完整主机名开始逐级剥离最左侧标签：
 * `a.b.ads.example.com` → `b.ads.example.com` → `ads.example.com` → `example.com`，
 * 任一级命中即视为拦截；不会匹配到单独的顶级域（如 `com`）。
 * 单次查询复杂度 O(标签数)，与规则条数无关。
 */
class DomainSuffixMatcher private constructor(private val domains: Set<String>) {

    /** 规则条数 */
    val size: Int get() = domains.size

    /** 判断主机名（或其任一父域）是否在规则集中 */
    fun matches(host: String?): Boolean {
        if (host.isNullOrEmpty() || domains.isEmpty()) return false
        var h = host.lowercase().trimEnd('.')
        while (true) {
            if (h in domains) return true
            val dot = h.indexOf('.')
            if (dot < 0) return false
            h = h.substring(dot + 1)
            // 剩余部分已是单标签顶级域，停止
            if (h.indexOf('.') < 0) return false
        }
    }

    companion object {
        val EMPTY = DomainSuffixMatcher(emptySet())

        /**
         * 从文本行解析规则。支持：
         * - 纯域名：`ads.example.com`
         * - hosts 格式：`0.0.0.0 ads.example.com`
         * - 通配前缀：`*.ads.example.com` / `.ads.example.com`
         * - `#` 开头或行尾注释
         */
        fun fromLines(lines: Sequence<String>): DomainSuffixMatcher {
            val set = HashSet<String>()
            for (raw in lines) {
                val line = raw.substringBefore('#').trim().lowercase()
                if (line.isEmpty()) continue
                val token = line.split(WHITESPACE).last()
                    .removePrefix("*.")
                    .trimStart('.')
                    .trimEnd('.')
                if (token.contains('.') && token != "localhost" && !token.contains('/')) {
                    set.add(token)
                }
            }
            return DomainSuffixMatcher(Collections.unmodifiableSet(set))
        }

        private val WHITESPACE = Regex("\\s+")
    }
}
