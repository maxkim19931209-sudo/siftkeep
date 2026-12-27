package com.bx.xiutanmu.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownAutoFormatterTest {

    @Test
    fun cleansIndentsCompressesBlankLinesFiltersNoiseAndFormatsLinks() {
        val raw = """
            　　第一段正文内容，保留原话和人名林清远。   



            　　第二段继续推进剧情。
            投诉
            立即领取
            返回顶部
            [https://example.com/a](https://example.com/a)
        """.trimIndent()

        val formatted = MarkdownAutoFormatter.formatSingleArticle(
            title = "## 示例文章",
            sourceUrl = "https://example.com/a",
            rawBody = raw,
            savedAtMs = 1_766_800_000_000L,
        )

        assertTrue(formatted.startsWith("# 示例文章\n\n- 原文链接：https://example.com/a\n"))
        assertFalse(formatted.contains("[https://example.com/a](https://example.com/a)"))
        assertFalse(formatted.contains("　　"))
        assertFalse(formatted.contains("\n投诉\n"))
        assertFalse(formatted.contains("立即领取"))
        assertFalse(formatted.contains("返回顶部"))
        assertFalse(formatted.contains("\n\n\n"))
        assertTrue(formatted.contains("第一段正文内容，保留原话和人名林清远。\n\n第二段继续推进剧情。"))
    }

    @Test
    fun appendsBookChaptersDeduplicatesByUrlAndMaintainsTopToc() {
        val ch1 = BookChapter(
            title = "第一章 初遇",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1001.html",
            body = "第一段。\n\n第二段。",
        )
        val initial = MarkdownAutoFormatter.formatBookMarkdown("示例长篇", listOf(ch1), 1_766_800_000_000L)
        assertEquals(1, MarkdownAutoFormatter.extractChapterCount(initial))
        // 仅 1 章时不生成多余目录
        assertFalse(initial.contains("## 目录"))

        // 重复追加同一 URL 不应增加章节
        val dup = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "示例长篇", ch1)
        assertTrue(dup.alreadyExists)
        assertEquals(1, dup.chapterCount)

        // 追加第 2 章后自动维护顶部标准 Markdown 锚点目录
        val ch2 = BookChapter(
            title = "第二章 夜雨",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            body = "雨声渐密。\n\n灯光未熄。",
        )
        val appended = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "示例长篇", ch2)
        assertFalse(appended.alreadyExists)
        assertEquals(2, appended.chapterCount)
        assertEquals(2, MarkdownAutoFormatter.extractChapterCount(appended.markdown))
        assertTrue(appended.markdown.contains("## 目录"))
        assertTrue(appended.markdown.contains("- [第一章 初遇](#第一章-初遇)"))
        assertTrue(appended.markdown.contains("- [第二章 夜雨](#第二章-夜雨)"))
        assertTrue(appended.markdown.contains("## 第二章 夜雨"))
    }

    @Test
    fun cleanPreviewLinksStripsDuplicateMarkdownUrls() {
        val legacy = "> 原文链接：[https://h5.17k.com/chapter/3448211/1.html](https://h5.17k.com/chapter/3448211/1.html)"
        val cleaned = MarkdownAutoFormatter.cleanPreviewLinks(legacy)
        assertEquals("> 原文链接：https://h5.17k.com/chapter/3448211/1.html", cleaned)

        val anchor = "- [第一章 费钱](#第一章-费钱)"
        assertEquals("- 第一章 费钱", MarkdownAutoFormatter.cleanPreviewLinks(anchor))
    }

    @Test
    fun cleanPreviewMarkdownHidesDuplicateTocAndStripsAnchors() {
        val md = MarkdownAutoFormatter.formatBookMarkdown(
            bookTitle = "偷欢",
            chapters = listOf(
                BookChapter("第一章 费钱", "https://h5.17k.com/chapter/3448211/1.html", "正文一。"),
                BookChapter("第二章 夜雨", "https://h5.17k.com/chapter/3448211/2.html", "正文二。"),
            ),
            updatedAtMs = 1_766_800_000_000L,
        )
        val preview = MarkdownAutoFormatter.cleanPreviewMarkdown(md, hideTocSection = true)
        assertFalse(preview.contains("## 目录"))
        assertFalse(preview.contains("](#"))
        assertTrue(preview.contains("## 第一章 费钱"))
        assertTrue(preview.contains("## 第二章 夜雨"))
    }

    @Test
    fun blocksDuplicateBodyAcrossDifferentUrlsAndStripsLeadingRepeatedTitle() {
        val ch1 = BookChapter(
            title = "第一章 伐魏",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1001.html",
            // 正文第一行故意重复章节标题
            body = "第一章 伐魏\n\n大秦铁骑整装待发，旗帜猎猎作响。",
        )
        val initial = MarkdownAutoFormatter.formatBookMarkdown("大秦：我杀敌就能变强", listOf(ch1), 1_766_800_000_000L)
        // 章首重复标题已被自动剔除（正文不再紧跟一行相同的「第一章 伐魏」）
        val occurrences = Regex("""第一章 伐魏""").findAll(initial).count()
        assertEquals(1, occurrences)

        // 模拟 SPA URL 已变但 DOM 正文未刷新：不同 URL 但正文完全相同，禁止重复追加
        val staleSpaChapter = BookChapter(
            title = "第二章 新URL但旧正文",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            body = "大秦铁骑整装待发，旗帜猎猎作响。",
        )
        val res = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "大秦：我杀敌就能变强", staleSpaChapter)
        assertTrue(res.alreadyExists)
        assertTrue(res.isDuplicateBody)
        assertEquals(1, res.chapterCount)
    }
}
