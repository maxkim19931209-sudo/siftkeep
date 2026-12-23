package com.bx.xiutanmu.core.bookmarks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkJsonTest {

    @Test
    fun `导出后可完整导入`() {
        val src = listOf(
            PortableBookmark("示例站", "https://example.com", pinned = true),
            PortableBookmark("Docs", "https://developer.android.com/", pinned = false),
        )
        assertEquals(src, BookmarkJson.decode(BookmarkJson.encode(src)))
    }

    @Test
    fun `兼容简化数组格式并过滤非法条目`() {
        val text = """[{"url":"https://a.example.com"},{"title":"bad","url":"javascript:alert(1)"},{"title":"x"}]"""
        val out = BookmarkJson.decode(text)
        assertEquals(1, out.size)
        assertEquals("a.example.com", out[0].title)
    }

    @Test
    fun `非法 JSON 抛出 IllegalArgumentException`() {
        val r = runCatching { BookmarkJson.decode("not json") }
        assertTrue(r.exceptionOrNull() is IllegalArgumentException)
    }
}
