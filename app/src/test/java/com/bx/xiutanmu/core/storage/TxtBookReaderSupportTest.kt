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
}
