package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrarySearchEngineTest {

    private fun sampleRecord(
        id: Long = 1L,
        url: String = "https://m.qimao.com/shuku/12345/",
        fileName: String = "一介布衣.md",
        mimeType: String = "text/markdown",
        kind: String = "DOCUMENT",
        tag: String = "历史连载",
        sourceKey: String = "qimao",
        readProgressPercent: Int = 37,
    ) = DownloadEntity(
        id = id,
        url = url,
        fileName = fileName,
        mimeType = mimeType,
        kind = kind,
        status = "DONE",
        tag = tag,
        sourceKey = sourceKey,
        readProgressPercent = readProgressPercent,
    )

    @Test
    fun matchesHighlightFromJsonOrMarkdownQuote() {
        val rec = sampleRecord()
        val knowledge = MediaKnowledgeEntity(
            downloadId = rec.id,
            transcript = "普通正文段落\n> 君子不器，守心如镜。",
            summaryJson = """{"highlights":["关键批注：本地优先零云端依赖"]}""",
        )

        val hitJson = LibrarySearchEngine.matchRecord(rec, knowledge, "本地优先")
        assertNotNull(hitJson)
        assertEquals(LibraryMatchSource.HIGHLIGHT, hitJson!!.source)
        assertTrue(hitJson.snippet.contains("本地优先"))

        val hitQuote = LibrarySearchEngine.matchRecord(rec, knowledge, "守心如镜")
        assertNotNull(hitQuote)
        assertEquals(LibraryMatchSource.HIGHLIGHT, hitQuote!!.source)
        assertTrue(hitQuote.snippet.contains("守心如镜"))
    }

    @Test
    fun matchesRoomTagAndMetaTags() {
        val rec = sampleRecord(tag = "长文精读")
        val knowledge = MediaKnowledgeEntity(
            downloadId = rec.id,
            summaryJson = """{"tags":["架构设计","隐私保护"]}""",
        )

        val hitPrimary = LibrarySearchEngine.matchRecord(rec, knowledge, "精读")
        assertEquals(LibraryMatchSource.TAG, hitPrimary?.source)
        assertEquals("#长文精读", hitPrimary?.snippet)

        val hitMeta = LibrarySearchEngine.matchRecord(rec, knowledge, "隐私")
        assertEquals(LibraryMatchSource.TAG, hitMeta?.source)
        assertEquals("#隐私保护", hitMeta?.snippet)
    }

    @Test
    fun matchesBodySnippetAndNormalizedDomain() {
        val rec = sampleRecord(url = "https://m.qimao.com/shuku/12345/", fileName = "长篇小说.md", tag = "")
        val knowledge = MediaKnowledgeEntity(
            downloadId = rec.id,
            transcript = "## 第一章\n夜色沉沉，长安城外马蹄声疾，少年提灯前行。",
        )

        val hitBody = LibrarySearchEngine.matchRecord(rec, knowledge, "长安城外")
        assertEquals(LibraryMatchSource.BODY, hitBody?.source)
        assertTrue(hitBody!!.snippet.contains("长安城外"))

        val hitDomain = LibrarySearchEngine.matchRecord(rec, knowledge, "qimao")
        assertEquals(LibraryMatchSource.DOMAIN, hitDomain?.source)
        assertEquals("qimao.com", hitDomain?.snippet)

        assertNull(LibrarySearchEngine.matchRecord(rec, knowledge, "完全不存在的词"))
    }

    @Test
    fun resumableDocumentAndIndexResolutionWorkAcrossBoundaries() {
        assertTrue(LibrarySearchEngine.isResumableDocument(sampleRecord(readProgressPercent = 37)))
        assertFalse(LibrarySearchEngine.isResumableDocument(sampleRecord(readProgressPercent = 0)))
        assertFalse(
            LibrarySearchEngine.isResumableDocument(
                sampleRecord(fileName = "demo.mp4", mimeType = "video/mp4", kind = "VIDEO", readProgressPercent = 50),
            ),
        )

        assertEquals(0, LibrarySearchEngine.resolveResumeIndex(0, 100))
        assertEquals(37, LibrarySearchEngine.resolveResumeIndex(37, 101))
        assertEquals(99, LibrarySearchEngine.resolveResumeIndex(100, 100))
        assertEquals(0, LibrarySearchEngine.resolveResumeIndex(50, 0))

        // .docx 与步骤卡笔记均支持续读进度恢复
        assertTrue(
            LibrarySearchEngine.isResumableDocument(
                sampleRecord(
                    fileName = "方案说明.docx",
                    mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    kind = "DOCUMENT",
                    readProgressPercent = 42,
                ),
            ),
        )
        assertTrue(
            LibrarySearchEngine.isResumableDocument(
                sampleRecord(
                    fileName = "AI 工作台步骤卡.md",
                    mimeType = "text/markdown",
                    kind = "NOTE",
                    readProgressPercent = 68,
                ),
            ),
        )
    }

    @Test
    fun matchRecordStrictlyExcludesTrashAndVaultEntries() {
        val trashed = sampleRecord(fileName = "长安笔记.md").copy(deletedAtMs = 1_700_000_000_000L)
        val vaultByUri = sampleRecord(fileName = "长安私密.md").copy(
            contentUri = "file:///data/user/0/com.bx.xiutanmu/files/vault/secret.enc",
        )
        val vaultByFolder = sampleRecord(fileName = "长安保险箱.md").copy(folderPath = "vault/private")
        val knowledge = MediaKnowledgeEntity(downloadId = 1L, transcript = "长安城外秘密内容")

        assertNull(LibrarySearchEngine.matchRecord(trashed, knowledge, "长安", ftsMatched = true))
        assertNull(LibrarySearchEngine.matchRecord(vaultByUri, knowledge, "长安", ftsMatched = true))
        assertNull(LibrarySearchEngine.matchRecord(vaultByFolder, knowledge, "长安", ftsMatched = true))
        assertTrue(LibrarySearchEngine.isVaultRecord(vaultByUri))
        assertTrue(LibrarySearchEngine.isVaultRecord(vaultByFolder))
        assertFalse(LibrarySearchEngine.isVaultRecord(sampleRecord()))
    }

    @Test
    fun matchRecordSearchesSidecarHighlightsAndStillBlocksTrashAndVault() {
        val sidecarEntries = listOf(
            HighlightEntry(
                quote = "零锁定伴生文件让笔记脱离应用依然可读",
                chapterTitle = "第一章",
                paragraphNo = 4,
                note = "换机迁移非常安心",
                tone = HighlightTone.SAGE,
            ),
        )
        val active = sampleRecord(fileName = "设计原则.md", tag = "")
        val hitQuote = LibrarySearchEngine.matchRecord(
            record = active,
            knowledge = null,
            query = "零锁定",
            sidecarHighlights = sidecarEntries,
        )
        assertNotNull(hitQuote)
        assertEquals(LibraryMatchSource.HIGHLIGHT, hitQuote!!.source)
        assertTrue(hitQuote.snippet.contains("零锁定"))

        val hitNote = LibrarySearchEngine.matchRecord(
            record = active,
            knowledge = null,
            query = "换机迁移",
            sidecarHighlights = sidecarEntries,
        )
        assertNotNull(hitNote)
        assertEquals(LibraryMatchSource.HIGHLIGHT, hitNote!!.source)
        assertTrue(hitNote.snippet.contains("换机迁移"))

        // 即使携带同关键词的侧车高亮，回收站与保险箱仍必须严格排除
        val trashed = active.copy(deletedAtMs = 1_766_966_400_000L)
        val vault = active.copy(sourceKey = "vault")
        assertNull(LibrarySearchEngine.matchRecord(trashed, null, "换机迁移", ftsMatched = true, sidecarHighlights = sidecarEntries))
        assertNull(LibrarySearchEngine.matchRecord(vault, null, "换机迁移", ftsMatched = true, sidecarHighlights = sidecarEntries))
    }
}
