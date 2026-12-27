package com.bx.xiutanmu.ui.library

/**
 * Word（`.docx`）公文/正文标题判定净化器（纯 Kotlin 可单测）。
 *
 * 解决国产公文模板把正文段落、落款日期段、普通长编号段统一套用 `Heading2`/`w:val="2"` 样式，
 * 导致阅读器与「AI 提炼 → 原文」误加裸 `##` 前缀的问题。
 */
object DocxHeadingSanitizer {

    // 纯日期段或日期落款段（如「2026年10月5日」「2026年10月5日印发」「2026-10-05」「二〇二六年十月五日」）
    private val DATE_LINE_REGEX = Regex(
        """^(?:\d{4}\s*[年./-]\s*\d{1,2}\s*[月./-]\s*\d{1,2}\s*日?|[一二三四五六七八九零〇○]{4}年[一二三四五六七八九十]{1,3}月[一二三四五六七八九十]{1,3}日)(?:[\s（(].*|[印发公布施行起草成文].*)?$"""
    )

    // 公文标准一级/二级章节标题（如「一、总体要求」「（二）起草过程」「第一章 总则」）
    private val FORMAL_HEADING_REGEX = Regex(
        """^(?:第[一二三四五六七八九十百\d]+[章节条款部分][\s　：:]*|[一二三四五六七八九十]+、|（[一二三四五六七八九十]+）|\([一二三四五六七八九十]+\)).+"""
    )

    // 普通阿拉伯数字编号段（如「1. 我市……」「1、……」「（1）……」），若为长叙述句不应判作标题
    private val PLAIN_NUMBERED_ITEM_REGEX = Regex(
        """^(?:\d+[.、)）]|（\d+）|\(\d+\))\s*.+"""
    )

    // 展示层误加的裸 Markdown 标题前缀（含可选 `[§N] ` 或 `[PN] ` 锚点）
    private val SPURIOUS_HEADING_PREFIX_REGEX = Regex("""^(\[(?:§|P|第\s*)\d+(?:\s*页)?]\s*)#{1,6}\s+""")
    private val BARE_HEADING_PREFIX_REGEX = Regex("""^#{1,6}\s+""")

    /**
     * 复核段落是否真正构成标题：
     * - 仅当原始样式判定为标题（`rawHeadingLevel > 0`）时介入过滤；
     * - 过滤日期段、含句号/分号的叙述性正文段、过长段落、以及普通编号正文段；
     * - 保留合法的公文一级/二级标题（如「（二）起草过程」）与简短无句号标题。
     */
    fun sanitizeHeadingLevel(rawHeadingLevel: Int, rawText: String): Int {
        if (rawHeadingLevel <= 0) return 0
        val text = rawText.trim()
        if (text.isEmpty()) return 0

        // 1. 日期/落款段绝不是标题
        if (DATE_LINE_REGEX.matches(text)) return 0

        // 2. 含中文句号、分号、问号、感叹号或超过 1 个逗号，属于正文叙述段
        val hasSentencePunctuation = text.any { it == '。' || it == '；' || it == '？' || it == '！' || it == ';' }
        val commaCount = text.count { it == '，' || it == ',' }
        if (hasSentencePunctuation || commaCount >= 2) return 0

        // 3. 普通编号段（1. / 1、 / （1））若含逗号/冒号或长度超过 18 字，视为正文条目而非标题
        if (PLAIN_NUMBERED_ITEM_REGEX.matches(text)) {
            if (text.length > 18 || commaCount >= 1 || text.contains('：') || text.contains(':')) {
                return 0
            }
        }

        // 4. 明确的公文章节标题（如「（二）起草过程」「一、基本情况」）放行（长度不超过 36 字）
        if (FORMAL_HEADING_REGEX.matches(text) && text.length <= 36) {
            return rawHeadingLevel.coerceIn(1, 3)
        }

        // 5. 普通短标题：不含句末标点、不含逗号、长度不超过 28 字才保留
        if (text.length > 28 || commaCount >= 1) return 0
        if (text.endsWith('：') || text.endsWith(':')) return 0

        return rawHeadingLevel.coerceIn(1, 3)
    }

    /**
     * 展示层剥离误加的裸 `##` 前缀，同时保留 `[§N] ` 或 `[PN] ` 锚点。
     */
    fun stripSpuriousHeadingPrefix(blockText: String): String {
        val trimmed = blockText.trim()
        if (trimmed.isEmpty()) return ""
        return trimmed
            .lineSequence()
            .joinToString("\n") { line ->
                val withAnchorStripped = SPURIOUS_HEADING_PREFIX_REGEX.replace(line, "$1")
                if (withAnchorStripped != line) {
                    withAnchorStripped
                } else {
                    BARE_HEADING_PREFIX_REGEX.replace(line, "")
                }
            }
    }
}
