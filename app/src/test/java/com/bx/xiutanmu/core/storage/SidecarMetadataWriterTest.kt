package com.bx.xiutanmu.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SidecarMetadataWriterTest {

    @Test
    fun sidecarFileNamePreservesOriginalExtensionToPreventCollisions() {
        assertEquals("方案.docx.meta.md", SidecarMetadataWriter.sidecarFileNameFor("方案.docx"))
        assertEquals("方案.pdf.meta.md", SidecarMetadataWriter.sidecarFileNameFor("方案.pdf"))
        assertEquals("方案.docx.meta.md", SidecarMetadataWriter.sidecarFileNameFor("方案.docx.meta.md"))
        assertTrue(SidecarMetadataWriter.isSidecarFileName("方案.docx.meta.md"))
        assertTrue(SidecarMetadataWriter.isSidecarFileName("ARTICLE.MD.META.MD"))
        assertFalse(SidecarMetadataWriter.isSidecarFileName("方案.docx"))
        assertFalse(SidecarMetadataWriter.isSidecarFileName("note.md"))
    }

    @Test
    fun normalizeAndCapTagsReusesExistingVocabularyAndCapsAtFive() {
        val existing = listOf("产品方案", "Android", "阅读笔记")
        val candidates = listOf(
            "#android",
            "  产品方案 ",
            "产品方案",
            "开源工具",
            "本地存储",
            "智能文件夹",
            "多余标签六",
            "多余标签七",
        )
        val normalized = SidecarMetadataWriter.normalizeAndCapTags(candidates, existing)
        assertEquals(5, normalized.size)
        // 复用已有词表的规范大小写与写法
        assertEquals("Android", normalized[0])
        assertEquals("产品方案", normalized[1])
        assertEquals("开源工具", normalized[2])
        assertEquals("本地存储", normalized[3])
        assertEquals("智能文件夹", normalized[4])
    }

    @Test
    fun extractiveSummaryProvidesFallbackWithoutLlm() {
        val body = """
            澄镜是一款坚持本地优先的开源文件管理与知识整理应用。
            所有原件默认保留在用户授权的文件夹里，绝不静默上传任何私人数据。
            伴生元数据文件采用开放 Markdown 格式，拷走文件夹时知识依然跟着走。
            离线场景下也能通过本地抽取式摘要保底生成可读概览。
        """.trimIndent()
        val summary = SidecarMetadataWriter.buildExtractiveSummary("澄镜介绍", body)
        assertTrue(summary.oneLiner.contains("本地优先"))
        assertTrue(summary.bullets.isNotEmpty())
        assertTrue(summary.bullets.size <= 3)
    }

    @Test
    fun renderMetaMarkdownContainsYamlFrontmatterAndBodySections() {
        val md = SidecarMetadataWriter.renderMetaMarkdown(
            SidecarMetaDocument(
                sourceFileName = "方案.docx",
                sourceUrl = "https://example.com/doc",
                sourceKey = "wechat",
                folderPath = "来源/微信",
                tags = listOf("工作", "方案"),
                summaryMode = "extractive",
                oneLiner = "这是一份项目方案概览",
                bullets = listOf("第一条要点", "第二条要点"),
                highlights = listOf("关键批注内容"),
                updatedAtMs = 1_766_800_000_000L,
            ),
        )
        assertTrue(md.startsWith("---\n"))
        assertTrue(md.contains("source_file: \"方案.docx\""))
        assertTrue(md.contains("summary_mode: \"extractive\""))
        assertTrue(md.contains("  - \"工作\""))
        assertTrue(md.contains("## 摘要"))
        assertTrue(md.contains("这是一份项目方案概览"))
        assertTrue(md.contains("## 划线与批注"))
        assertTrue(md.contains("> 关键批注内容"))
    }
}
