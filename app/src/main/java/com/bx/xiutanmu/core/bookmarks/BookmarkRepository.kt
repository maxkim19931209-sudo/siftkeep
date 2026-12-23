package com.bx.xiutanmu.core.bookmarks

import com.bx.xiutanmu.core.database.BookmarkDao
import com.bx.xiutanmu.core.database.BookmarkEntity
import kotlinx.coroutines.flow.Flow

/**
 * 书签仓库：首页宫格的全部数据来源，均为用户自定义，无任何内置频道。
 */
class BookmarkRepository(private val dao: BookmarkDao) {

    val bookmarks: Flow<List<BookmarkEntity>> = dao.observeAll()

    suspend fun add(title: String, url: String) {
        val t = title.trim().ifEmpty { BookmarkJson.hostOf(url) }
        dao.insert(BookmarkEntity(title = t.take(40), url = url.trim(), position = dao.maxPosition() + 1))
    }

    /** 改名 / 改网址 */
    suspend fun edit(id: Long, title: String, url: String) {
        val e = dao.getById(id) ?: return
        dao.update(e.copy(title = title.trim().ifEmpty { e.title }.take(40), url = url.trim().ifEmpty { e.url }))
    }

    suspend fun delete(id: Long) = dao.delete(id)

    /** 置顶 / 取消置顶。置顶时排到置顶组最前 */
    suspend fun togglePin(id: Long) {
        val e = dao.getById(id) ?: return
        dao.update(
            if (e.pinned) e.copy(pinned = false) else e.copy(pinned = true, position = dao.minPosition() - 1),
        )
    }

    /**
     * 拖拽排序完成后写回顺序。
     * @param ordered 拖拽后的完整列表（显示顺序）
     * @param movedId 被拖动的书签；若它被拖入另一分组，则继承落点分组的置顶状态
     */
    suspend fun reorder(ordered: List<BookmarkEntity>, movedId: Long) {
        val idx = ordered.indexOfFirst { it.id == movedId }
        val adjusted = if (idx < 0) ordered else {
            val moved = ordered[idx]
            val before = ordered.getOrNull(idx - 1)
            val after = ordered.getOrNull(idx + 1)
            val pinned = when {
                before == null -> after?.pinned ?: moved.pinned
                !before.pinned -> false
                after == null || after.pinned -> true
                else -> moved.pinned // 恰好落在两组边界：保持原分组
            }
            ordered.toMutableList().also { it[idx] = moved.copy(pinned = pinned) }
        }
        // 保证置顶组在前，避免拖拽造成分组交错
        dao.applyOrder(adjusted.sortedByDescending { it.pinned })
    }

    suspend fun exportJson(): String =
        BookmarkJson.encode(dao.getAll().map { PortableBookmark(it.title, it.url, it.pinned) })

    /** 合并导入，跳过已存在的相同网址，返回新增条数 */
    suspend fun importJson(text: String): Int {
        val incoming = BookmarkJson.decode(text)
        val existing = dao.getAll().map { it.url.trimEnd('/') }.toHashSet()
        var pos = dao.maxPosition() + 1
        val toInsert = incoming
            .filter { existing.add(it.url.trimEnd('/')) }
            .map { BookmarkEntity(title = it.title, url = it.url, position = pos++, pinned = it.pinned) }
        if (toInsert.isNotEmpty()) dao.insertAll(toInsert)
        return toInsert.size
    }
}
