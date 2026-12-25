package com.bx.xiutanmu.core.database

import android.content.Context
import android.net.Uri
import com.bx.xiutanmu.core.ai.LibraryDocumentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** FTS5 混合检索命中条目（携带精确出处：页码或时间戳） */
data class LibraryFtsHit(
    val downloadId: Long,
    val title: String,
    val tag: String,
    val snippet: String,
    val location: String?, // 如 "第 3 页" 或 "02:15"
    val score: Int,
)

/**
 * SQLite FTS5 全库正文索引（表名 `library_fts`）。
 *
 * 物理隔离硬红线：
 * - 仅索引普通「库」（`downloads` 表 + `media_knowledge` 逐字稿/摘要 + 普通文档正文）；
 * - 本地加密保险箱（`filesDir/vault/`）内容永远不会写入本表，对 AI 工具与检索完全不可见。
 */
object LibraryFtsIndex {

    /** 确保 `library_fts` 虚拟表存在 */
    fun ensureTable(db: AppDatabase) {
        runCatching {
            db.openHelper.writableDatabase.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS `library_fts` USING fts5(
                    downloadId UNINDEXED,
                    title,
                    tag,
                    body,
                    tokenize = 'unicode61'
                )
                """.trimIndent(),
            )
        }
    }

    /** 写入或更新单条库记录的 FTS5 索引 */
    fun upsert(db: AppDatabase, downloadId: Long, title: String, tag: String, body: String) {
        if (downloadId <= 0L) return
        ensureTable(db)
        val wdb = db.openHelper.writableDatabase
        wdb.execSQL("DELETE FROM `library_fts` WHERE downloadId = ?", arrayOf(downloadId))
        wdb.execSQL(
            "INSERT INTO `library_fts`(downloadId, title, tag, body) VALUES(?, ?, ?, ?)",
            arrayOf(downloadId, title.take(300), tag.take(200), body.take(80_000)),
        )
    }

    /** 删除单条索引（移出库时同步清理） */
    fun delete(db: AppDatabase, downloadId: Long) {
        if (downloadId <= 0L) return
        ensureTable(db)
        runCatching {
            db.openHelper.writableDatabase.execSQL("DELETE FROM `library_fts` WHERE downloadId = ?", arrayOf(downloadId))
        }
    }

    /** 为单条普通文档/笔记构建并刷新 FTS5 正文索引（跳过保险箱与过大二进制） */
    suspend fun indexDocumentIfApplicable(context: Context, db: AppDatabase, item: DownloadEntity) =
        withContext(Dispatchers.IO) {
            val uriStr = item.contentUri ?: return@withContext
            if (uriStr.contains("/vault/", ignoreCase = true)) return@withContext
            if (!LibraryDocumentReader.isReadableDocument(item)) return@withContext
            val read = LibraryDocumentReader.readDocument(context, item, pageStart = 1, pageEnd = 30)
            val body = read.text.take(60_000)
            if (body.isNotBlank()) {
                upsert(db, item.id, item.fileName, item.tag, body)
            } else {
                upsert(db, item.id, item.fileName, item.tag, "")
            }
        }

    /**
     * 「标题模糊 + FTS5 正文全文」混合检索，返回命中片段、来源文件名与精确页码/时间戳。
     */
    fun search(
        db: AppDatabase,
        items: List<DownloadEntity>,
        knowledgeMap: Map<Long, MediaKnowledgeEntity>,
        rawQuery: String,
        limit: Int = 12,
    ): List<LibraryFtsHit> {
        val terms = tokenizeQueryTerms(rawQuery)
        if (terms.isEmpty()) return emptyList()
        ensureTable(db)

        val itemById = items.associateBy { it.id }
        val ftsBodies = LinkedHashMap<Long, String>()

        // 1) SQLite FTS5 原生 MATCH 查询
        val ftsQuery = buildFts5MatchQuery(terms)
        if (ftsQuery.isNotEmpty()) {
            runCatching {
                val rdb = db.openHelper.readableDatabase
                rdb.query(
                    "SELECT downloadId, body FROM `library_fts` WHERE `library_fts` MATCH ? LIMIT 40",
                    arrayOf(ftsQuery),
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val body = c.getString(1).orEmpty()
                        if (id in itemById) ftsBodies[id] = body
                    }
                }
            }
        }

        // 2) 中文连续字符子串补充查询（弥补 unicode61 对无空格中文子串的切词限制）
        val likeNeedle = "%${terms.first().replace("%", "").replace("_", "")}%"
        if (likeNeedle.length >= 3) {
            runCatching {
                val rdb = db.openHelper.readableDatabase
                rdb.query(
                    "SELECT downloadId, body FROM `library_fts` WHERE title LIKE ? OR tag LIKE ? OR body LIKE ? LIMIT 40",
                    arrayOf(likeNeedle, likeNeedle, likeNeedle),
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val body = c.getString(1).orEmpty()
                        if (id in itemById && id !in ftsBodies) ftsBodies[id] = body
                    }
                }
            }
        }

        // 3) 合并标题/标签/逐字稿/FTS5 正文并计算相关性与精确出处（页码或时间戳）
        val hits = mutableListOf<LibraryFtsHit>()
        items.forEach { item ->
            val knowledge = knowledgeMap[item.id]
            val ftsBody = ftsBodies[item.id].orEmpty()
            val combinedBody = buildString {
                if (ftsBody.isNotBlank()) append(ftsBody)
                if (!knowledge?.transcript.isNullOrBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(knowledge!!.transcript)
                }
                if (!knowledge?.summaryJson.isNullOrBlank()) {
                    if (isNotEmpty()) append('\n')
                    append(knowledge!!.summaryJson)
                }
            }
            val titleLow = item.fileName.lowercase()
            val tagLow = item.tag.lowercase()
            val bodyLow = combinedBody.lowercase()

            var score = 0
            terms.forEach { t ->
                if (titleLow.contains(t)) score += 10
                if (tagLow.contains(t)) score += 6
                if (bodyLow.contains(t)) score += 5
            }
            if (item.id in ftsBodies) score += 4

            if (score > 0) {
                val (snippet, location) = extractSnippetWithLocation(combinedBody, terms)
                hits += LibraryFtsHit(
                    downloadId = item.id,
                    title = item.fileName,
                    tag = item.tag,
                    snippet = snippet.ifBlank { item.fileName },
                    location = location,
                    score = score,
                )
            }
        }

        return hits
            .sortedWith(compareByDescending<LibraryFtsHit> { it.score }.thenByDescending { it.downloadId })
            .take(limit)
    }

    /** 拆分搜索词并清理口语噪声（纯 Kotlin 可单测） */
    fun tokenizeQueryTerms(rawQuery: String): List<String> {
        val cleaned = rawQuery.trim()
            .replace(Regex("""[，。！？、,.!?「」『』《》"'()（）\[\]【】:：;；]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.isEmpty()) return emptyList()
        val parts = cleaned.split(' ').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val result = LinkedHashSet<String>()
        result += cleaned.lowercase()
        parts.forEach { p ->
            if (p.length >= 2 || parts.size == 1) result += p
        }
        return result.take(8).toList()
    }

    /** 构造安全的 FTS5 MATCH 查询串（转义特殊符号，防语法异常） */
    fun buildFts5MatchQuery(terms: List<String>): String {
        val safeTerms = terms.mapNotNull { t ->
            val s = t.replace(Regex("""["'*^()\-+:]"""), "").trim()
            if (s.length >= 2) "\"$s\"" else null
        }.distinct().take(6)
        return safeTerms.joinToString(" OR ")
    }

    /**
     * 从正文（逐字稿或带 `[第 N 页]` 标记的文档）中提取命中片段，并向上回溯最近的页码或 `[MM:SS]` 时间戳。
     */
    fun extractSnippetWithLocation(body: String, terms: List<String>): Pair<String, String?> {
        if (body.isBlank() || terms.isEmpty()) return "" to null
        val low = body.lowercase()
        var hitPos = -1
        for (t in terms) {
            val idx = low.indexOf(t)
            if (idx >= 0) {
                hitPos = idx
                break
            }
        }
        if (hitPos < 0) return "" to null
        val start = (hitPos - 40).coerceAtLeast(0)
        val end = (hitPos + 100).coerceAtMost(body.length)
        val snippet = body.substring(start, end).replace(Regex("""\s+"""), " ").trim()

        // 向上查找最近的 [第 N 页] 或 [MM:SS] / [HH:MM:SS]
        val prefix = body.substring(0, (hitPos + 20).coerceAtMost(body.length))
        val pageMatches = Regex("""\[第\s*(\d+)\s*页]""").findAll(prefix).lastOrNull()
        val timeMatches = Regex("""\[(\d{1,2}:\d{2}(?::\d{2})?)]""").findAll(prefix).lastOrNull()
        val location = when {
            pageMatches != null && (timeMatches == null || pageMatches.range.first > timeMatches.range.first) ->
                "第 ${pageMatches.groupValues[1]} 页"
            timeMatches != null -> timeMatches.groupValues[1]
            else -> null
        }
        return snippet to location
    }
}
