package com.bx.xiutanmu.core.v13

import com.bx.xiutanmu.core.ai.LocalCitedQaEngine
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.storage.DeclarativeRuleTemplateItem
import com.bx.xiutanmu.core.storage.HighlightEntry
import com.bx.xiutanmu.core.storage.ReadingRuleTemplateCodec
import com.bx.xiutanmu.core.storage.SidecarMetadataWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SiftkeepV13Test {

    @Test
    fun appendHighlightWritesMetaOnlyWithoutTouchingOriginalMarkdown() {
        val tempDir = createTempDir(prefix = "siftkeep_v13_meta")
        try {
            val origMd = File(tempDir, "随笔.md")
            val origContent = "# 随笔\n\n第一段原正文内容，绝不能被改动。\n"
            origMd.writeText(origContent, Charsets.UTF_8)

            val initialMeta = SidecarMetadataWriter.renderMetaMarkdown(
                com.bx.xiutanmu.core.storage.SidecarMetaDocument(
                    sourceFileName = "随笔.md",
                    oneLiner = "这是一篇本地随笔",
                    updatedAtMs = 1_750_000_000_000L,
                ),
            )
            val updatedMeta = SidecarMetadataWriter.appendHighlightToMetaMarkdown(
                existingMeta = initialMeta,
                originalFileName = "随笔.md",
                entry = HighlightEntry(
                    quote = "第一段原正文内容",
                    chapterTitle = "序章",
                    paragraphNo = 1,
                    note = "非常克制的开头",
                    createdAtMs = 1_750_000_000_000L,
                ),
            )
            val sidecarFile = File(tempDir, SidecarMetadataWriter.sidecarFileNameFor(origMd.name))
            sidecarFile.writeText(updatedMeta, Charsets.UTF_8)

            // 原正文纹丝不动
            assertEquals(origContent, origMd.readText(Charsets.UTF_8))
            // .meta.md 正确写入划线、章节、段号与批注，且清除了空占位提示
            val metaText = sidecarFile.readText(Charsets.UTF_8)
            assertFalse(metaText.contains("（暂无划线批注）"))
            assertTrue(metaText.contains("## 划线与批注"))
            assertTrue(metaText.contains("第一段原正文内容"))
            assertTrue(metaText.contains("序章 · 第 1 段"))
            assertTrue(metaText.contains("批注：非常克制的开头"))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun citedQaExtractsEvidenceParsesCitationsAndFallsBackHonestly() {
        val activeRec = DownloadEntity(
            id = 10L,
            url = "https://blog.example.com/local-first",
            fileName = "本地优先架构.md",
            mimeType = "text/markdown",
            kind = "DOCUMENT",
            status = "DONE",
            tag = "架构",
        )
        val trashedRec = DownloadEntity(
            id = 11L,
            url = "https://blog.example.com/deleted",
            fileName = "已删草稿.md",
            mimeType = "text/markdown",
            kind = "DOCUMENT",
            status = "DONE",
            deletedAtMs = 1_750_000_000_000L,
        )
        val knowledge = mapOf(
            10L to MediaKnowledgeEntity(
                downloadId = 10L,
                transcript = "# 本地优先架构\n\n## 核心原则\n数据始终留在用户自己的设备上，不依赖中心服务器。",
            ),
            11L to MediaKnowledgeEntity(
                downloadId = 11L,
                transcript = "数据始终留在用户自己的设备上（回收站内条目不应被引用）",
            ),
        )

        val evidences = LocalCitedQaEngine.searchEvidence("不依赖中心服务器", listOf(activeRec, trashedRec), knowledge)
        assertEquals(1, evidences.size)
        assertEquals(10L, evidences.first().downloadId)
        assertEquals("核心原则", evidences.first().chapterTitle)
        assertEquals(1, evidences.first().paragraphNo)

        val offlineReply = LocalCitedQaEngine.buildOfflineEchoReply("不依赖中心服务器", evidences, isEnglish = false)
        assertTrue(offlineReply.contains("[1]"))
        assertTrue(offlineReply.contains("本地优先架构"))

        val parsedCitations = LocalCitedQaEngine.parseCitationIndices("结论如下[1]，另见[99]和[1]。", maxIndex = evidences.size)
        assertEquals(listOf(1), parsedCitations)

        // 无证据时诚实回答“库里暂未提到”
        val emptyEv = LocalCitedQaEngine.searchEvidence("量子火星殖民基地", listOf(activeRec), knowledge)
        assertTrue(emptyEv.isEmpty())
        assertEquals(
            LocalCitedQaEngine.NO_EVIDENCE_ZH,
            LocalCitedQaEngine.buildOfflineEchoReply("量子火星殖民基地", emptyEv, isEnglish = false),
        )
    }

    @Test
    fun declarativeRuleTemplateValidatesWhitelistAndBlocksScripts() {
        val items = listOf(
            DeclarativeRuleTemplateItem(
                sourceKey = "https://www.blog.example.com/feed",
                sourceLabel = "示例博客",
                targetSubfolder = "阅读/博客",
                autoAppendEnabled = false,
                rssUrl = "https://blog.example.com/rss.xml",
            ),
        )
        val exported = ReadingRuleTemplateCodec.exportJson(items)
        val imported = ReadingRuleTemplateCodec.importAndValidateJson(exported).getOrThrow()
        assertEquals(1, imported.size)
        assertEquals("blog.example.com", imported.first().sourceKey)
        assertEquals("阅读/博客", imported.first().targetSubfolder)

        // 冲突合并：已有来源不覆盖
        val merged = ReadingRuleTemplateCodec.mergeWithExisting(setOf("blog.example.com"), imported)
        assertTrue(merged.isEmpty())

        // 非法脚本字段必须被拦截
        val illegalKeyJson = """
            {
              "format": "siftkeep_reading_rules",
              "schemaVersion": 1,
              "rules": [
                {"sourceKey": "a.com", "targetSubfolder": "阅读", "script": "alert(1)"}
              ]
            }
        """.trimIndent()
        assertTrue(ReadingRuleTemplateCodec.importAndValidateJson(illegalKeyJson).isFailure)

        // 值内含 javascript: 或 <script> 必须被拦截
        val xssValueJson = """
            {
              "format": "siftkeep_reading_rules",
              "schemaVersion": 1,
              "rules": [
                {"sourceKey": "a.com", "targetSubfolder": "阅读", "rssUrl": "javascript:alert(1)"}
              ]
            }
        """.trimIndent()
        assertTrue(ReadingRuleTemplateCodec.importAndValidateJson(xssValueJson).isFailure)
    }
}
