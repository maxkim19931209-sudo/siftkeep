package com.bx.xiutanmu.core.bookmarks

import com.bx.xiutanmu.core.database.BookmarkDao
import com.bx.xiutanmu.core.database.BookmarkEntity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 书签仓库：首页宫格的全部数据来源，均为用户自定义，无任何内置频道。
 *
 * 所有写操作都包在 [NonCancellable] 中：调用方协程（例如界面的 rememberCoroutineScope）
 * 即使在写入途中被取消（切 Tab、关闭对话框、Activity 销毁），已开始的数据库写入也会完整提交，
 * 不会因取消而丢失书签。
 */
class BookmarkRepository(
    private val dao: BookmarkDao,
    private val backupDir: java.io.File? = null,
) {

    val bookmarks: Flow<List<BookmarkEntity>> = dao.observeAll()

    suspend fun add(title: String, url: String) = write {
        val t = cleanBookmarkTitle(title, url)
        dao.insert(BookmarkEntity(title = t.take(40), url = url.trim(), position = dao.maxPosition() + 1))
    }

    /** 改名 / 改网址 */
    suspend fun edit(id: Long, title: String, url: String) = write {
        val e = dao.getById(id) ?: return@write
        dao.update(e.copy(title = title.trim().ifEmpty { e.title }.take(40), url = url.trim().ifEmpty { e.url }))
    }

    suspend fun delete(id: Long) = write { dao.delete(id) }

    /** 置顶 / 取消置顶。置顶时排到置顶组最前 */
    suspend fun togglePin(id: Long) = write {
        val e = dao.getById(id) ?: return@write
        dao.update(
            if (e.pinned) e.copy(pinned = false) else e.copy(pinned = true, position = dao.minPosition() - 1),
        )
    }

    /**
     * 拖拽排序完成后写回顺序。
     * @param ordered 拖拽后的列表（显示顺序）
     * @param movedId 被拖动的书签；若它被拖入另一分组，则继承落点分组的置顶状态
     */
    suspend fun reorder(ordered: List<BookmarkEntity>, movedId: Long) = write {
        // 以数据库当前数据为准：界面列表可能是旧快照（标题/置顶状态过期、缺少新增条目），
        // 只取其顺序，字段一律使用最新值，未出现在快照中的新增条目追加在末尾，绝不丢失。
        val current = dao.getAll()
        val byId = current.associateBy { it.id }
        val fresh = ordered.mapNotNull { byId[it.id] }
        val freshIds = fresh.map { it.id }.toHashSet()
        val list = (fresh + current.filter { it.id !in freshIds }).toMutableList()

        val idx = list.indexOfFirst { it.id == movedId }
        if (idx >= 0) {
            val moved = list[idx]
            val before = list.getOrNull(idx - 1)
            val after = list.getOrNull(idx + 1)
            val pinned = when {
                before == null -> after?.pinned ?: moved.pinned
                !before.pinned -> false
                after == null || after.pinned -> true
                else -> moved.pinned // 恰好落在两组边界：保持原分组
            }
            list[idx] = moved.copy(pinned = pinned)
        }
        // 保证置顶组在前，避免拖拽造成分组交错（sortedByDescending 为稳定排序）
        dao.applyOrder(list.sortedByDescending { it.pinned })
    }

    suspend fun exportJson(): String =
        BookmarkJson.encode(dao.getAll().map { PortableBookmark(it.title, it.url, it.pinned) })

    /** 导入前预览：返回（待导入条数，当前已有条数） */
    suspend fun previewImport(text: String): Pair<Int, Int> {
        val incoming = BookmarkJson.decode(text)
        return incoming.size to dao.getAll().size
    }

    /**
     * 导入书签 JSON：
     * - 导入前自动本地快照备份（防止误操作丢书签）；
     * - 支持「合并去重」（overwrite=false）与「覆盖」（overwrite=true）双模式；
     * 返回最终写入条数。
     */
    suspend fun importJson(text: String, overwrite: Boolean = false): Int = write {
        val incoming = BookmarkJson.decode(text)
        // 导入前自动本地快照备份
        val dir = backupDir
        if (dir != null) {
            runCatching {
                val current = dao.getAll()
                if (current.isNotEmpty()) {
                    dir.mkdirs()
                    val snapshot = BookmarkJson.encode(current.map { PortableBookmark(it.title, it.url, it.pinned) })
                    java.io.File(dir, "bookmarks_backup_${System.currentTimeMillis()}.json").writeText(snapshot)
                }
            }
        }
        if (overwrite) {
            dao.deleteAll()
            val dedup = LinkedHashSet<String>()
            var pos = 0
            val toInsert = incoming
                .filter { dedup.add(it.url.trimEnd('/')) }
                .map { BookmarkEntity(title = it.title, url = it.url, position = pos++, pinned = it.pinned) }
            if (toInsert.isNotEmpty()) dao.insertAll(toInsert)
            return@write toInsert.size
        }
        val existing = dao.getAll().map { it.url.trimEnd('/') }.toHashSet()
        var pos = dao.maxPosition() + 1
        val toInsert = incoming
            .filter { existing.add(it.url.trimEnd('/')) }
            .map { BookmarkEntity(title = it.title, url = it.url, position = pos++, pinned = it.pinned) }
        if (toInsert.isNotEmpty()) dao.insertAll(toInsert)
        toInsert.size
    }

    private suspend inline fun <T> write(crossinline block: suspend () -> T): T =
        withContext(NonCancellable) { block() }

    companion object {
        private val KNOWN_BRAND_PREFIXES = listOf(
            "抖音精选" to "抖音精选",
            "抖音" to "抖音",
            "汽水音乐" to "汽水音乐",
            "哔哩哔哩" to "哔哩哔哩",
            "小红书" to "小红书",
            "快手" to "快手",
            "微博" to "微博",
            "知乎" to "知乎",
            "豆瓣" to "豆瓣",
        )

        /**
         * 清洗书签默认标题：去除「抖音精选电脑版...」「抖音-记录美好生活」「哔哩哔哩 (゜-゜)つロ 干杯~-bilibili」等冗长副标题。
         */
        fun cleanBookmarkTitle(rawTitle: String, url: String): String {
            val trimmed = rawTitle.trim()
            if (trimmed.isEmpty()) return BookmarkJson.hostOf(url)
            if (trimmed.startsWith("抖音精选")) return "抖音精选"
            for ((prefix, clean) in KNOWN_BRAND_PREFIXES) {
                if (trimmed.startsWith(prefix) && trimmed.length > prefix.length) {
                    val rest = trimmed.substring(prefix.length)
                    if (rest.startsWith("-") || rest.startsWith(" ") || rest.startsWith("_") ||
                        rest.startsWith("|") || rest.startsWith("｜") || rest.startsWith("·") ||
                        rest.startsWith("(") || rest.startsWith("（") || rest.startsWith("—") ||
                        rest.startsWith("电脑版") || rest.startsWith("网页版") || rest.startsWith("官网")
                    ) {
                        return clean
                    }
                }
            }
            val head = trimmed
                .split(" - ", " — ", " | ", "｜", " _ ", "_")
                .firstOrNull { it.trim().length in 2..20 }
                ?.trim()
            if (!head.isNullOrBlank()) return head.take(20)
            return trimmed.take(20)
        }
    }
}
