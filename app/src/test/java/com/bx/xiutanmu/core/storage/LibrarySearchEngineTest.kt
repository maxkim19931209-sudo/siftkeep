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
    }
}
