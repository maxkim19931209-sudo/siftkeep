package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.ui.mine.parseSimpleMarkdown
import com.bx.xiutanmu.ui.mine.summarizeToolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.1-full 核心回归单测：B站空间桌面改写、版本号去重、AI 富文本解析与工具折叠摘要 */
class Siftkeep061Test {

    @Test
    fun bilibiliMobileSpaceRewritesToDesktop() {
        val raw = "https://m.bilibili.com/space/1188554306?spm_id_from=333"
        assertEquals("https://space.bilibili.com/1188554306", AuthorFeedFetcher.normalizeAuthorUrl(raw))
        assertTrue(AuthorFeedFetcher.isBilibiliSpacePage(raw))
        assertTrue(AuthorFeedFetcher.isBilibiliSpacePage("https://space.bilibili.com/1188554306"))
    }

    @Test
    fun versionNameDoesNotDuplicateSuffix() {
        assertEquals("0.6.1-full", SiftkeepToolExecutor.formatAppVersion("0.6.1-full", isFull = true))
        assertEquals("0.6.1-full", SiftkeepToolExecutor.formatAppVersion("0.6.1", isFull = true))
        assertEquals("0.6.1-lite", SiftkeepToolExecutor.formatAppVersion("0.6.1", isFull = false))
    }

    @Test
    fun simpleMarkdownStripsBackticksAndParsesBold() {
        val parsed = parseSimpleMarkdown("共找到 **3** 条 `audio.m4a` 记录")
        assertEquals("共找到 3 条 audio.m4a 记录", parsed.text)
        assertFalse(parsed.text.contains("**"))
        assertFalse(parsed.text.contains("`"))
        assertTrue(parsed.spanStyles.isNotEmpty())
    }

    @Test
    fun toolSummaryReadsMatchedCount() {
        val summary = summarizeToolJson(
            "search_library",
            """{"filter_type":"audio","matched":2,"total_items_in_library":5,"items":[]}""",
        )
        assertTrue(summary.contains("2"))
        assertFalse(summary.contains("5"))
    }
}
