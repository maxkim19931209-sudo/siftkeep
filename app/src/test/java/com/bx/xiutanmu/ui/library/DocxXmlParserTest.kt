package com.bx.xiutanmu.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocxXmlParserTest {

    @Test
    fun extractsHeadingsParagraphsAndTablesToMarkdown() {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>项目方案总览</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t>本方案坚持本地优先与零追踪设计。</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>模块</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>状态</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>阅读器</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>已上线</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val docxBytes = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zos ->
                zos.putNextEntry(ZipEntry("word/document.xml"))
                zos.write(documentXml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }.toByteArray()

        val blocks = DocxXmlParser.parseFromStream(ByteArrayInputStream(docxBytes))
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is DocxBlock.Heading)
        assertTrue(blocks[1] is DocxBlock.Paragraph)
        assertTrue(blocks[2] is DocxBlock.Table)

        val md = DocxXmlParser.extractMarkdownFromStream(ByteArrayInputStream(docxBytes)).getOrThrow()
        assertTrue(md.contains("# 项目方案总览"))
        assertTrue(md.contains("本方案坚持本地优先与零追踪设计。"))
        assertTrue(md.contains("| 模块 | 状态 |"))
        assertTrue(md.contains("| 阅读器 | 已上线 |"))
    }

    @Test
    fun corruptedOrNonZipFileFallsBackSafelyWithoutCrash() {
        val corrupted = "not-a-valid-zip-stream-bytes".toByteArray(Charsets.UTF_8)
        val blocks = DocxXmlParser.parseFromStream(ByteArrayInputStream(corrupted))
        assertTrue(blocks.isEmpty())
        val md = DocxXmlParser.extractMarkdownFromStream(ByteArrayInputStream(corrupted)).getOrThrow()
        assertEquals("", md)
    }
}
