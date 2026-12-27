package com.bx.xiutanmu.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class TxtBookReaderSupportTest {

    @Test
    fun decodesUtf8AndGb18030WithoutGarbledChinese() {
        val sample = "第一章 初雪\n\n江南的冬夜安静而湿润。"

        val utf8Bytes = sample.toByteArray(Charsets.UTF_8)
        val (decodedUtf8, charsetUtf8) = TxtBookReaderSupport.decodeBytesSmart(utf8Bytes)
        assertEquals("UTF-8", charsetUtf8)
        assertEquals(sample, decodedUtf8)

        val gbBytes = sample.toByteArray(Charset.forName("GB18030"))
        val (decodedGb, charsetGb) = TxtBookReaderSupport.decodeBytesSmart(gbBytes)
        assertTrue(charsetGb.contains("GB", ignoreCase = true))
        assertEquals(sample, decodedGb)
    }

    @Test
    fun extractsChapterTocFromTxtAndMergedMarkdown() {
        val txt = """
            序章 远行
            很久以前的故事。

            第一章 风起
            风从山谷吹来。

            第2章 云涌
            天色渐暗。

            Chapter 3 Dawn
            Light returns.
        """.trimIndent()
        val toc = TxtBookReaderSupport.extractChapterToc(txt)
        assertEquals(4, toc.size)
        assertEquals("序章 远行", toc[0].title)
        assertEquals("第一章 风起", toc[1].title)
        assertEquals("第2章 云涌", toc[2].title)
        assertEquals("Chapter 3 Dawn", toc[3].title)
    }

    @Test
    fun markdownTocCountsStrictlySixChaptersIgnoringTocSectionAndBodyMentions() {
        val chapters = (1..6).map { idx ->
            BookChapter(
                title = "第${idx}章 章节标题$idx",
                sourceUrl = "https://h5.17k.com/chapter/3448211/100$idx.html",
                // 正文首行故意重复出现「第三章」/「第X章」字样，验证绝不会被重复计入目录
                body = "第三章 回忆段落\n\n这是第${idx}章的正文内容，里面还提到了第五章 伏笔。",
            )
        }
        val md = MarkdownAutoFormatter.formatBookMarkdown("示例书名", chapters, 1_766_800_000_000L)
        assertTrue(md.contains("## 目录"))

        val toc = TxtBookReaderSupport.extractChapterToc(md)
        assertEquals(6, toc.size)
        assertEquals("第1章 章节标题1", toc.first().title)
        assertEquals("第6章 章节标题6", toc.last().title)
    }

    @Test
    fun decodesLargeUtf8ChineseTextOver64KbWithoutMidCharacterTruncationCorruption() {
        // 构造超过 64KB（~90KB）的纯中文 UTF-8 长文，确保 65,536 字节正好落在 3 字节汉字中间
        val unit = "极道剑尊二十七杯酒剑气纵横三万里一剑光寒十九州。\n"
        val bigText = buildString {
            repeat(1_500) { append(unit) }
        }
        val bytes = bigText.toByteArray(Charsets.UTF_8)
        assertTrue(bytes.size > 64 * 1024)

        val (decoded, charset) = TxtBookReaderSupport.decodeBytesSmart(bytes)
        assertEquals("UTF-8", charset)
        assertEquals(bigText, decoded)
    }
}
