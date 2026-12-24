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
class BookmarkRepository(private val dao: BookmarkDao) {

    val bookmarks: Flow<List<BookmarkEntity>> = dao.observeAll()

    suspend fun add(title: String, url: String) = write {
        val t = title.trim().ifEmpty { BookmarkJson.hostOf(url) }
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

    /** 合并导入，跳过已存在的相同网址，返回新增条数 */
    suspend fun importJson(text: String): Int = write {
        val incoming = BookmarkJson.decode(text)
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
}
