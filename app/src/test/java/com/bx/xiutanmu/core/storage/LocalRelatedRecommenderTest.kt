package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRelatedRecommenderTest {

    private fun doc(
        id: Long,
        fileName: String,
        url: String = "",
        tag: String = "",
        deletedAtMs: Long = 0L,
        status: String = "DONE",
        createdAt: Long = 1000L + id,
    ) = DownloadEntity(
        id = id,
        url = url,
        fileName = fileName,
        mimeType = "text/markdown",
        kind = "DOCUMENT",
        status = status,
        tag = tag,
        deletedAtMs = deletedAtMs,
        createdAt = createdAt,
    )

    @Test
    fun excludesSelfTrashedSidecarDuplicatesAndCapsAtThree() {
        val target = doc(1L, "Kotlin协程深度笔记.md", url = "https://blog.example.com/1", tag = "Kotlin")
        val candidates = listOf(
            target, // 自身必须排除
            doc(2L, "Kotlin协程深度实践与取消.md", url = "https://blog.example.com/2", tag = "Kotlin"),
            doc(3L, "Kotlin协程深度实践与取消.md", url = "https://blog.example.com/2", tag = "Kotlin"), // 重复件必须去重
            doc(4L, "已删Kotlin笔记.md", url = "https://blog.example.com/4", tag = "Kotlin", deletedAtMs = 99999L), // 回收站必须排除
            doc(5L, "Kotlin协程深度笔记.md.meta.md", url = "https://blog.example.com/1", tag = "Kotlin"), // 伴生文件必须排除
            doc(6L, "Android并发与协程调度.md", url = "https://blog.example.com/6", tag = "Kotlin"),
            doc(7L, "KotlinFlow响应式流实践.md", url = "https://blog.example.com/7", tag = "Kotlin"),
            doc(8L, "Kotlin基础语法速查.md", url = "https://blog.example.com/8", tag = "Kotlin"),
            doc(9L, "红烧肉家常做法.md", url = "https://cook.other.org/9", tag = "美食"), // 无关项
        )

        val knowledge = mapOf(
            1L to MediaKnowledgeEntity(1L, transcript = "Kotlin 协程挂起函数与结构化并发调度器"),
            2L to MediaKnowledgeEntity(2L, transcript = "Kotlin 协程挂起函数与结构化并发取消传播实践"),
            6L to MediaKnowledgeEntity(6L, transcript = "Android 并发调度模型简介"),
            7L to MediaKnowledgeEntity(7L, transcript = "Kotlin Flow 冷流热流与协程结合"),
            8L to MediaKnowledgeEntity(8L, transcript = "Kotlin 语法入门"),
            9L to MediaKnowledgeEntity(9L, transcript = "五花肉切块焯水放冰糖炒糖色慢炖"),
        )

        val results = LocalRelatedRecommender.recommend(target, candidates, knowledge, limit = 3)

        assertEquals(3, results.size)
        val ids = results.map { it.record.id }
        assertFalse(1L in ids)
        assertFalse(4L in ids)
        assertFalse(5L in ids)
        assertFalse(9L in ids)
        // 内容与标签最契合的 2 号应排在第 1 位
        assertEquals(2L, ids.first())
        assertTrue(results[0].score >= results[1].score)
        assertTrue(results[1].score >= results[2].score)
    }

    @Test
    fun tokenizeSplitsCjkBigramsAndAsciiWords() {
        val tokens = LocalRelatedRecommender.tokenize("澄镜笔记 Kotlin2026")
        assertTrue("澄镜" in tokens)
        assertTrue("镜笔" in tokens)
        assertTrue("笔记" in tokens)
        assertTrue("kotlin2026" in tokens)
    }

    @Test
    fun recommendAndAskAiContextStrictlyExcludeVaultAndCapAtThree() {
        val target = DownloadEntity(
            id = 10L,
            url = "",
            fileName = "本地 AI 工作台搭建指南.docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            kind = "DOCUMENT",
            status = "DONE",
            tag = "AI",
            contentUri = "file:///data/user/0/com.bx.xiutanmu/files/imported/guide.docx",
        )
        val vaultSecret = target.copy(
            id = 11L,
            fileName = "本地 AI 工作台私密密钥.md",
            contentUri = "file:///data/user/0/com.bx.xiutanmu/files/vault/key.enc",
        )
        val trashedNote = target.copy(
            id = 12L,
            fileName = "本地 AI 工作台草稿.md",
            deletedAtMs = 1_700_000_000_000L,
        )
        val normalNotes = (1..4).map { idx ->
            DownloadEntity(
                id = 20L + idx,
                url = "",
                fileName = "本地 AI 工作台步骤卡$idx.md",
                mimeType = "text/markdown",
                kind = "NOTE",
                status = "DONE",
                tag = "AI",
                contentUri = "file:///data/user/0/com.bx.xiutanmu/files/imported/step$idx.md",
                createdAt = 1000L + idx,
            )
        }
        val knowledgeMap = normalNotes.associate { rec ->
            rec.id to MediaKnowledgeEntity(
                downloadId = rec.id,
                transcript = "第 ${rec.id} 条关于本地 AI 工作台离线部署的详细记录",
            )
        }

        val related = LocalRelatedRecommender.recommend(
            target = target,
            candidates = listOf(vaultSecret, trashedNote) + normalNotes,
            knowledgeMap = knowledgeMap,
            limit = 3,
        )
        assertEquals(3, related.size)
        assertTrue(related.none { it.record.id == vaultSecret.id || it.record.id == trashedNote.id })
        assertTrue(LocalRelatedRecommender.recommend(vaultSecret, normalNotes, knowledgeMap).isEmpty())

        val ctxZh = LocalRelatedRecommender.buildRelatedContextSection(
            relatedItems = related + LocalRelatedItem(vaultSecret, 1.0, RelatedReasonKind.TAG, "#AI"),
            knowledgeMap = knowledgeMap,
            isEnglish = false,
        )
        assertTrue(ctxZh.contains("本机相关笔记参考"))
        assertTrue(!ctxZh.contains("私密密钥"))
        assertEquals(3, Regex("""^\d+\.\s+《""", RegexOption.MULTILINE).findAll(ctxZh).count())

        val ctxEn = LocalRelatedRecommender.buildRelatedContextSection(
            relatedItems = related,
            knowledgeMap = knowledgeMap,
            isEnglish = true,
        )
        assertTrue(ctxEn.contains("Related local notes for cross-reference"))
    }
}
