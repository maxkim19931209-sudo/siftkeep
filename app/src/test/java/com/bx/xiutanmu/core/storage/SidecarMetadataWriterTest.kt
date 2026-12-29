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

    @Test
    fun highlightSerializeAndParseRoundTripSupportsAllTonesAndLegacyBlocks() {
        val ts = 1_766_966_400_000L // 2025-12-29 UTC
        val first = HighlightEntry(
            quote = "把复杂留给后台，把清净留给你。",
            chapterTitle = "第一章 序言",
            paragraphNo = 3,
            note = "产品核心原则",
            tone = HighlightTone.SAGE,
            createdAtMs = ts,
        )
        val second = HighlightEntry(
            quote = "所有原件保留在用户授权目录中，绝不静默上传。",
            chapterTitle = "第二章 边界",
            paragraphNo = 7,
            note = "",
            tone = HighlightTone.SLATE,
            createdAtMs = ts,
        )

        val meta1 = SidecarMetadataWriter.upsertHighlightToMetaMarkdown(
            existingMeta = null,
            originalFileName = "架构笔记.md",
            entry = first,
            folderPath = "文档",
            tags = listOf("架构"),
        )
        val meta2 = SidecarMetadataWriter.upsertHighlightToMetaMarkdown(
            existingMeta = meta1,
            originalFileName = "架构笔记.md",
            entry = second,
        )

        val parsed = SidecarMetadataWriter.parseHighlightsFromMetaMarkdown(meta2)
        assertEquals(2, parsed.size)
        assertEquals("把复杂留给后台，把清净留给你。", parsed[0].quote)
        assertEquals("第一章 序言", parsed[0].chapterTitle)
        assertEquals(3, parsed[0].paragraphNo)
        assertEquals("产品核心原则", parsed[0].note)
        assertEquals(HighlightTone.SAGE, parsed[0].tone)

        assertEquals("所有原件保留在用户授权目录中，绝不静默上传。", parsed[1].quote)
        assertEquals(7, parsed[1].paragraphNo)
        assertEquals("", parsed[1].note)
        assertEquals(HighlightTone.SLATE, parsed[1].tone)

        // 兼容旧版无色标记录与纯单行引用
        val legacyMd = """
            ---
            source_file: "旧文.md"
            ---

            ## 划线与批注

            > 旧版划线句子
            > — 第三章 · §12 · 批注：旧批注（2026-12-01）

            > 纯单行手写引用
        """.trimIndent()
        val legacyParsed = SidecarMetadataWriter.parseHighlightsFromMetaMarkdown(legacyMd)
        assertEquals(2, legacyParsed.size)
        assertEquals(HighlightTone.AMBER, legacyParsed[0].tone)
        assertEquals(12, legacyParsed[0].paragraphNo)
        assertEquals("旧批注", legacyParsed[0].note)
        assertEquals("纯单行手写引用", legacyParsed[1].quote)
    }

    @Test
    fun upsertUpdatesSameParagraphInPlaceAndPreservesCustomSections() {
        val initial = """
            ---
            source_file: "方案.docx"
            updated_at: "2026-01-01T00:00:00Z"
            tags:
              - "方案"
            ---

            ## 摘要
            这是一段原始摘要。

            ## 划线与批注
            （暂无划线批注）

            ## 个人待办
            - 下周复盘落地效果
        """.trimIndent() + "\n"

        val added = SidecarMetadataWriter.upsertHighlightToMetaMarkdown(
            existingMeta = initial,
            originalFileName = "方案.docx",
            entry = HighlightEntry(
                quote = "第一段关键结论",
                paragraphNo = 2,
                note = "初版批注",
                tone = HighlightTone.AMBER,
                createdAtMs = 1_766_966_400_000L,
            ),
        )
        val updated = SidecarMetadataWriter.upsertHighlightToMetaMarkdown(
            existingMeta = added,
            originalFileName = "方案.docx",
            entry = HighlightEntry(
                quote = "第一段关键结论",
                paragraphNo = 2,
                note = "修订后的批注",
                tone = HighlightTone.SLATE,
                createdAtMs = 1_767_052_800_000L,
            ),
        )

        val entries = SidecarMetadataWriter.parseHighlightsFromMetaMarkdown(updated)
        assertEquals(1, entries.size)
        assertEquals("修订后的批注", entries[0].note)
        assertEquals(HighlightTone.SLATE, entries[0].tone)
        // 自定义区块与原摘要均完好无损
        assertTrue(updated.contains("这是一段原始摘要。"))
        assertTrue(updated.contains("## 个人待办"))
        assertTrue(updated.contains("- 下周复盘落地效果"))

        // 移除高亮后优雅回写占位行，其余区块仍完好
        val removed = SidecarMetadataWriter.removeHighlightFromMetaMarkdown(
            existingMeta = updated,
            originalFileName = "方案.docx",
            paragraphNo = 2,
        )
        assertTrue(SidecarMetadataWriter.parseHighlightsFromMetaMarkdown(removed).isEmpty())
        assertTrue(removed.contains("（暂无划线批注）"))
        assertTrue(removed.contains("## 个人待办"))
    }

    @Test
    fun writeTextAtomicallyReplacesTargetCleanlyWithoutLeavingTempFiles() {
        val dir = kotlin.io.path.createTempDirectory("siftkeep_sidecar_atomic_").toFile()
        try {
            val target = java.io.File(dir, "测试文档.md.meta.md")
            val first = SidecarMetadataWriter.upsertHighlightToMetaMarkdown(
                existingMeta = null,
                originalFileName = "测试文档.md",
                entry = HighlightEntry(quote = "首次落盘内容", paragraphNo = 1, tone = HighlightTone.AMBER),
            )
            SidecarMetadataWriter.writeTextAtomically(target, first)
            assertEquals(first, target.readText(Charsets.UTF_8))

            val second = SidecarMetadataWriter.upsertHighlightToMetaMarkdown(
                existingMeta = first,
                originalFileName = "测试文档.md",
                entry = HighlightEntry(quote = "二次原子覆写", paragraphNo = 2, note = "完整落盘", tone = HighlightTone.SAGE),
            )
            SidecarMetadataWriter.writeTextAtomically(target, second)
            assertEquals(second, target.readText(Charsets.UTF_8))
            assertEquals(2, SidecarMetadataWriter.parseHighlightsFromMetaMarkdown(target.readText(Charsets.UTF_8)).size)

            val leftovers = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertTrue("不应残留任何 .tmp 临时文件: $leftovers", leftovers.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun formatUsesNaturalParagraphLabelAndParsesLegacyAndEnglishFormats() {
        val entry = HighlightEntry(
            quote = "保持克制与透明。",
            chapterTitle = "（一）出台背景",
            paragraphNo = 6,
            note = "重点背景",
            tone = HighlightTone.AMBER,
            createdAtMs = 1_766_966_400_000L,
        )
        val block = SidecarMetadataWriter.formatHighlightBlock(entry)
        assertTrue(block.contains("（一）出台背景 · 第 6 段 · [琥珀]"))
        assertFalse("面向用户的记录不应再输出 § 符号", block.contains("§"))

        assertEquals(
            "（一）出台背景 · 第 6 段",
            SidecarMetadataWriter.formatHighlightLocation(entry, isEnglish = false),
        )
        assertEquals(
            "（一）出台背景 · Para 6",
            SidecarMetadataWriter.formatHighlightLocation(entry, isEnglish = true),
        )
        assertEquals(
            "第 6 段",
            SidecarMetadataWriter.formatHighlightLocation(entry.copy(chapterTitle = ""), isEnglish = false),
        )
        assertEquals(
            "（一）出台背景 · 第 6 段",
            SidecarMetadataWriter.formatHighlightLocation(
                entry.copy(chapterTitle = ""),
                fallbackChapterTitle = "（一）出台背景",
                isEnglish = false,
            ),
        )

        val mixedMd = """
            ---
            source_file: "报告.docx"
            ---

            ## 划线与批注

            > 新格式中文段号
            > — （一）出台背景 · 第 6 段 · [琥珀]（2026-12-29）

            > 旧格式符号段号
            > — （二）起草过程 · §7 · [青苔]（2026-12-28）

            > 英文格式段号
            > — Overview · Para 12 · [烟蓝]（2026-12-27）
        """.trimIndent()
        val parsed = SidecarMetadataWriter.parseHighlightsFromMetaMarkdown(mixedMd)
        assertEquals(3, parsed.size)
        assertEquals(6, parsed[0].paragraphNo)
        assertEquals("（一）出台背景", parsed[0].chapterTitle)
        assertEquals(7, parsed[1].paragraphNo)
        assertEquals("（二）起草过程", parsed[1].chapterTitle)
        assertEquals(12, parsed[2].paragraphNo)
        assertEquals("Overview", parsed[2].chapterTitle)
    }
}
