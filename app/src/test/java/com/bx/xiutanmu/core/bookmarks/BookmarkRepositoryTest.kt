package com.bx.xiutanmu.core.bookmarks

import com.bx.xiutanmu.core.database.BookmarkDao
import com.bx.xiutanmu.core.database.BookmarkEntity
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 内存版 BookmarkDao，模拟带耗时的数据库写入 */
private class FakeBookmarkDao(private val writeDelayMs: Long = 0) : BookmarkDao {
    val rows = MutableStateFlow<List<BookmarkEntity>>(emptyList())
    private var nextId = 1L

    private fun sorted() = rows.value.sortedWith(compareByDescending<BookmarkEntity> { it.pinned }.thenBy { it.position }.thenBy { it.id })

    override fun observeAll(): Flow<List<BookmarkEntity>> = rows
    override suspend fun getAll(): List<BookmarkEntity> = sorted()
    override suspend fun getById(id: Long): BookmarkEntity? = rows.value.firstOrNull { it.id == id }
    override suspend fun maxPosition(): Int = rows.value.maxOfOrNull { it.position } ?: -1
    override suspend fun minPosition(): Int = rows.value.minOfOrNull { it.position } ?: 0

    override suspend fun insert(entity: BookmarkEntity): Long {
        delay(writeDelayMs)
        val id = nextId++
        rows.value = rows.value + entity.copy(id = id)
        return id
    }

    override suspend fun insertAll(entities: List<BookmarkEntity>) {
        entities.forEach { insert(it) }
    }

    override suspend fun update(entity: BookmarkEntity) {
        delay(writeDelayMs)
        rows.value = rows.value.map { if (it.id == entity.id) entity else it }
    }

    override suspend fun updateAll(entities: List<BookmarkEntity>) {
        delay(writeDelayMs)
        val byId = entities.associateBy { it.id }
        rows.value = rows.value.map { byId[it.id] ?: it }
    }

    override suspend fun delete(id: Long) {
        delay(writeDelayMs)
        rows.value = rows.value.filterNot { it.id == id }
    }

    override suspend fun deleteAll() {
        delay(writeDelayMs)
        rows.value = emptyList()
    }
}

class BookmarkRepositoryTest {

    @Test
    fun `调用方协程在写入途中被取消，书签仍完整落库`() = runBlocking {
        val dao = FakeBookmarkDao(writeDelayMs = 80)
        val repo = BookmarkRepository(dao)

        val job = launch { repo.add("示例站", "https://example.com") }
        delay(20) // 写入进行中
        job.cancel() // 模拟切 Tab / 关闭对话框导致界面作用域取消
        job.join()

        assertEquals(1, dao.rows.value.size)
        assertEquals("https://example.com", dao.rows.value.first().url)
    }

    @Test
    fun `拖拽排序使用旧快照时不丢失新增书签，且置顶组始终在前`() = runBlocking {
        val dao = FakeBookmarkDao()
        val repo = BookmarkRepository(dao)
        repo.add("A", "https://a.example.com")
        repo.add("B", "https://b.example.com")
        repo.add("C", "https://c.example.com")
        val snapshot = dao.getAll() // 界面持有的旧快照
        repo.add("D", "https://d.example.com") // 快照之后新增
        repo.togglePin(snapshot[2].id) // C 置顶

        // 用旧快照把 A 拖到最后
        val reordered = listOf(snapshot[1], snapshot[2], snapshot[0])
        repo.reorder(reordered, movedId = snapshot[0].id)

        val after = dao.getAll()
        assertEquals(4, after.size)
        assertTrue(after.any { it.title == "D" })
        assertTrue(after.first().pinned)
        assertEquals("C", after.first().title)
    }

    @Test
    fun `导入 JSON 合并时跳过重复网址`() = runBlocking {
        val dao = FakeBookmarkDao()
        val repo = BookmarkRepository(dao)
        repo.add("已有", "https://example.com/")
        val json = """[{"title":"重复","url":"https://example.com"},{"title":"新站","url":"https://new.example.com"}]"""

        val added = repo.importJson(json)

        assertEquals(1, added)
        assertEquals(2, dao.rows.value.size)
    }
}
