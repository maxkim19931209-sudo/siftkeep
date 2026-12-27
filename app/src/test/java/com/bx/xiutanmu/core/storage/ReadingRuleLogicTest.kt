package com.bx.xiutanmu.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingRuleLogicTest {

    @Test
    fun normalizesHostAndSubfolderSafely() {
        assertEquals("blog.example.com", ReadingRuleLogic.normalizeSourceOrHost("https://www.blog.example.com/posts/1?ref=a"))
        assertEquals("reader.site.org", ReadingRuleLogic.normalizeSourceOrHost("http://m.reader.site.org/book/99"))
        assertEquals("阅读/长文", ReadingRuleLogic.normalizeSubfolder("/阅读\\..\\长文/./"))
    }

    @Test
    fun parsesTogglesRenamesAndDeletesAutoAppendRules() {
        val rawPrefs = mapOf(
            "auto_append_site.org:book_1" to true,
            "site.org:book_1" to true,
            "active_auto_host_site.org" to "site.org:book_1",
            "active_auto_title_site.org" to "山海游记",
            "auto_append_other.org:book_2" to false,
        )

        val parsed = ReadingRuleLogic.parseAutoAppendRules(rawPrefs)
        assertEquals(2, parsed.size)
        assertEquals("山海游记", parsed.first().displayTitle)
        assertTrue(parsed.first().autoAppendEnabled)
        assertEquals("site.org", parsed.first().host)

        val toggled = ReadingRuleLogic.toggleRule(parsed, "site.org:book_1", false)
        assertFalse(toggled.first { it.bookKey == "site.org:book_1" }.autoAppendEnabled)

        val renamed = ReadingRuleLogic.renameRule(toggled, "site.org:book_1", "山海游记（精校）")
        assertEquals("山海游记（精校）", renamed.first { it.bookKey == "site.org:book_1" }.displayTitle)

        val deleted = ReadingRuleLogic.deleteRule(renamed, "site.org:book_1")
        assertEquals(1, deleted.size)
        assertEquals("other.org:book_2", deleted.first().bookKey)
    }
}
