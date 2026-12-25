package com.bx.xiutanmu.core.database

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import com.bx.xiutanmu.core.ai.LibraryDocumentReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 全库正文混合检索命中条目（携带精确出处：页码或时间戳） */
data class LibraryFtsHit(
    val downloadId: Long,
    val title: String,
    val tag: String,
    val snippet: String,
    val location: String?, // 如 "第 3 页" 或 "02:15"
    val score: Int,
)

/**
 * 全机型 100% 兼容的本地全库正文检索表（表名 `library_search_index`，纯标准 SQLite 普通表）。
 *
 * - 不依赖系统 SQLite 可选扩展模块，适配所有 Android 版本与机型（含 Android 16/17）；
 * - 使用 `LIKE '%kw%'` + 内存相关性评分，中文连续子串命中率更高且永不崩溃；
 * - 物理隔离硬红线：仅索引普通「库」（`downloads` + `media_knowledge` + 普通文档正文），
 *   本地加密保险箱（`filesDir/vault/`）内容永远不会写入本表，对 AI 工具与检索完全不可见。
 */
object LibraryFtsIndex {

    const val TABLE_NAME = "library_search_index"

    val CREATE_TABLE_SQL: String = """
        CREATE TABLE IF NOT EXISTS `$TABLE_NAME` (
            `item_id` TEXT NOT NULL PRIMARY KEY,
            `source_type` TEXT NOT NULL DEFAULT '',
            `title` TEXT NOT NULL DEFAULT '',
            `tags` TEXT NOT NULL DEFAULT '',
            `body_text` TEXT NOT NULL DEFAULT '',
            `locator` TEXT NOT NULL DEFAULT '',
            `updated_at` INTEGER NOT NULL DEFAULT 0
        )
    """.trimIndent()

    private const val CREATE_TITLE_INDEX_SQL =
        "CREATE INDEX IF NOT EXISTS `idx_library_search_title` ON `$TABLE_NAME` (`title`)"

    private const val CREATE_UPDATED_INDEX_SQL =
        "CREATE INDEX IF NOT EXISTS `idx_library_search_updated` ON `$TABLE_NAME` (`updated_at`)"

    /** 在 MIGRATION_6_7 与 onCreate 中调用，确保普通检索表与索引就绪 */
    fun createSchema(db: SupportSQLiteDatabase) {
        db.execSQL(CREATE_TABLE_SQL)
        db.execSQL(CREATE_TITLE_INDEX_SQL)
        db.execSQL(CREATE_UPDATED_INDEX_SQL)
    }

    /** 确保 `library_search_index` 普通检索表存在 */
    fun ensureTable(db: AppDatabase) {
        runCatching { createSchema(db.openHelper.writableDatabase) }
    }

    /** 写入或更新单条库记录的全文索引 */
    fun upsert(
        db: AppDatabase,
        downloadId: Long,
        title: String,
        tag: String,
        body: String,
        sourceType: String = "library",
        locator: String = "",
    ) {
        if (downloadId <= 0L) return
        ensureTable(db)
        val wdb = db.openHelper.writableDatabase
        wdb.execSQL(
            """
            INSERT OR REPLACE INTO `$TABLE_NAME`(
                item_id, source_type, title, tags, body_text, locator, updated_at
            ) VALUES(?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                downloadId.toString(),
                sourceType.take(32),
                title.take(300),
                tag.take(200),
                body.take(80_000),
                locator.take(64),
                System.currentTimeMillis(),
            ),
        )
    }

    /** 删除单条索引（移出库时同步清理） */
    fun delete(db: AppDatabase, downloadId: Long) {
        if (downloadId <= 0L) return
        ensureTable(db)
        runCatching {
            db.openHelper.writableDatabase.execSQL(
                "DELETE FROM `$TABLE_NAME` WHERE item_id = ?",
                arrayOf(downloadId.toString()),
            )
        }
    }

    /** 为单条普通文档/笔记构建并刷新全文索引（严格跳过保险箱） */
    suspend fun indexDocumentIfApplicable(context: Context, db: AppDatabase, item: DownloadEntity) =
        withContext(Dispatchers.IO) {
            val uriStr = item.contentUri ?: return@withContext
            if (uriStr.contains("/vault/", ignoreCase = true)) return@withContext
            if (!LibraryDocumentReader.isReadableDocument(item)) return@withContext
            val read = LibraryDocumentReader.readDocument(context, item, pageStart = 1, pageEnd = 30)
            val body = read.text.take(60_000)
            val locator = if (read.totalPages > 0) "共 ${read.totalPages} 页" else ""
            upsert(
                db = db,
                downloadId = item.id,
                title = item.fileName,
                tag = item.tag,
                body = body,
                sourceType = read.format,
                locator = locator,
            )
        }

    /**
     * 「标题模糊 + 正文全文 LIKE」混合检索，返回命中片段、来源文件名与精确页码/时间戳。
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
        val indexedBodies = LinkedHashMap<Long, String>()

        // 1) 标准 SQL LIKE 检索（支持中文连续子串与多词匹配，全机型零崩溃）
        val patterns = buildLikePatterns(terms)
        if (patterns.isNotEmpty()) {
            runCatching {
                val whereClause = patterns.joinToString(" OR ") { "(title LIKE ? OR tags LIKE ? OR body_text LIKE ?)" }
                val bindArgs = patterns.flatMap { p -> listOf(p, p, p) }.toTypedArray()
                val rdb = db.openHelper.readableDatabase
                rdb.query(
                    "SELECT item_id, body_text FROM `$TABLE_NAME` WHERE $whereClause ORDER BY updated_at DESC LIMIT 60",
                    bindArgs,
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)?.toLongOrNull() ?: continue
                        val body = c.getString(1).orEmpty()
                        if (id in itemById) indexedBodies[id] = body
                    }
                }
            }
        }

        // 2) 合并标题/标签/逐字稿/文档正文并计算相关性与精确出处（页码或时间戳）
        val hits = mutableListOf<LibraryFtsHit>()
        items.forEach { item ->
            val knowledge = knowledgeMap[item.id]
            val indexedBody = indexedBodies[item.id].orEmpty()
            val combinedBody = buildString {
                if (indexedBody.isNotBlank()) append(indexedBody)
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
            if (item.id in indexedBodies) score += 4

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

    /** 构造安全的 SQL LIKE 通配查询模式（纯 Kotlin 可单测） */
    fun buildLikePatterns(terms: List<String>): List<String> {
        return terms.mapNotNull { t ->
            val s = t.replace("%", "").replace("_", "").trim()
            if (s.length >= 2 || terms.size == 1 && s.isNotEmpty()) "%$s%" else null
        }.distinct().take(5)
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
