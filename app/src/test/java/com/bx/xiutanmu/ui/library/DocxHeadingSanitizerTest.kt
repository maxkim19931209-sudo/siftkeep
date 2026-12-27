package com.bx.xiutanmu.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocxHeadingSanitizerTest {

    @Test
    fun rejectsOfficialDocumentBodyParagraphsDatesAndLongNumberedLines() {
        // 公文正文段不应被判成标题
        val bodyText = "我市住宿业近年来保持稳步增长态势，整体服务质量持续提升，但仍存在旺季供给不足等问题。"
        assertEquals(0, DocxHeadingSanitizer.sanitizeHeadingLevel(2, bodyText))

        // 日期段不应被判成标题
        assertEquals(0, DocxHeadingSanitizer.sanitizeHeadingLevel(2, "2026年10月5日"))
        assertEquals(0, DocxHeadingSanitizer.sanitizeHeadingLevel(2, "2026年10月5日印发"))
        assertEquals(0, DocxHeadingSanitizer.sanitizeHeadingLevel(2, "2026-10-05"))

        // 普通编号长正文段不应被判成标题
        val numberedBody = "1. 各区县要结合实际情况，认真抓好任务分解和督导落实工作"
        assertEquals(0, DocxHeadingSanitizer.sanitizeHeadingLevel(2, numberedBody))
    }

    @Test
    fun keepsGenuineOfficialSecondLevelHeadings() {
        assertEquals(2, DocxHeadingSanitizer.sanitizeHeadingLevel(2, "（二）起草过程"))
        assertEquals(1, DocxHeadingSanitizer.sanitizeHeadingLevel(1, "一、总体要求"))
        assertEquals(2, DocxHeadingSanitizer.sanitizeHeadingLevel(2, "(三) 主要任务"))
    }

    @Test
    fun stripsSpuriousHashPrefixesWhileKeepingAnchors() {
        assertEquals(
            "[§3] 我市住宿业近年来保持稳步增长",
            DocxHeadingSanitizer.stripSpuriousHeadingPrefix("[§3] ## 我市住宿业近年来保持稳步增长"),
        )
        assertEquals(
            "[§5] 2026年10月5日",
            DocxHeadingSanitizer.stripSpuriousHeadingPrefix("[§5] ### 2026年10月5日"),
        )
        assertEquals(
            "（二）起草过程",
            DocxHeadingSanitizer.stripSpuriousHeadingPrefix("## （二）起草过程"),
        )
    }

    @Test
    fun docxXmlParserNeverEmitsBareMarkdownHashesForOfficialDoc() {
        val xml = """
            <w:document><w:body>
              <w:p><w:pPr><w:pStyle w:val="2"/></w:pPr><w:r><w:t>（二）起草过程</w:t></w:r></w:p>
              <w:p><w:pPr><w:pStyle w:val="2"/></w:pPr><w:r><w:t>我市住宿业近年来发展迅速，为进一步规范行业标准，起草本办法。</w:t></w:r></w:p>
              <w:p><w:pPr><w:pStyle w:val="2"/></w:pPr><w:r><w:t>2026年10月5日</w:t></w:r></w:p>
            </w:body></w:document>
        """.trimIndent()
        val blocks = DocxXmlParser.parseDocumentXml(xml)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is DocxBlock.Heading)
        assertTrue(blocks[1] is DocxBlock.Paragraph)
        assertTrue(blocks[2] is DocxBlock.Paragraph)

        val anchored = DocxXmlParser.toAnchoredPlainText(blocks, isEn = false)
        assertFalse(anchored.contains("##"))
        assertTrue(anchored.contains("[§1] （二）起草过程"))
        assertTrue(anchored.contains("[§3] 2026年10月5日"))
    }
}
