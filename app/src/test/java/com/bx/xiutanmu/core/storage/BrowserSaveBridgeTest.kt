package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSaveBridgeTest {

    @Test
    fun normalizeWebSourceKeyStripsProtocolPortPathWwwAndLowercases() {
        assertEquals(
            "web_example.com",
            BrowserSaveBridge.normalizeWebSourceKey("HTTPS://WWW.Example.COM:8443/article/123?ref=top#s1"),
        )
        assertEquals(
            "web_zhihu.com",
            BrowserSaveBridge.normalizeWebSourceKey("https://www.zhihu.com/question/12345"),
        )
        assertEquals(
            "web_sub.github.io",
            BrowserSaveBridge.normalizeWebSourceKey("http://sub.github.io:80/docs/"),
        )
    }

    @Test
    fun normalizeWebSourceKeyFallsBackToUnknownWebForInvalidOrFileSchemes() {
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("file:///sdcard/Download/test.html"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("about:blank"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("javascript:void(0)"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("not a valid url"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey(""))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey(null))
    }

    @Test
    fun buildCleanArticleMarkdownPreservesOriginalUrlAndNormalizesWhitespace() {
        val md = BrowserSaveBridge.buildCleanArticleMarkdown(
            title = "本地优先工具的价值",
            sourceUrl = "https://www.example.com/post/1",
            bodyText = "第一段内容。   \r\n\r\n\r\n\r\n第二段内容。",
            savedAtMs = 1_766_800_000_000L,
        )
        assertTrue(md.startsWith("# 本地优先工具的价值\n"))
        assertTrue(md.contains("> 原文链接：[https://www.example.com/post/1](https://www.example.com/post/1)"))
        assertTrue(md.contains("第一段内容。\n\n第二段内容。"))
        assertFalse(md.contains("\n\n\n"))
    }

    @Test
    fun receiptsUseWarmToneAndAvoidRawStackTraces() {
        val okZh = BrowserSaveBridge.buildSuccessReceipt("来源/zhihu.com", isEnglish = false)
        assertTrue(okZh.contains("来源/zhihu.com"))
        assertTrue(okZh.contains("断网"))

        val failZh = BrowserSaveBridge.buildFailureReceipt(IllegalStateException("NullPointerException at foo"), isEnglish = false)
        assertFalse(failZh.contains("NullPointerException"))
        assertTrue(failZh.contains("原文件没有受影响"))
    }

    @Test
    fun migration9To10AddsReadProgressAndOfflineColumns() {
        val migration = AppDatabase.MIGRATION_9_10
        assertEquals(9, migration.startVersion)
        assertEquals(10, migration.endVersion)

        val executedSql = mutableListOf<String>()
        val proxyDb = java.lang.reflect.Proxy.newProxyInstance(
            androidx.sqlite.db.SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0].toString()
            }
            null
        } as androidx.sqlite.db.SupportSQLiteDatabase

        migration.migrate(proxyDb)
        assertEquals(2, executedSql.size)
        assertTrue(executedSql.any { it.contains("readProgressPercent") && it.contains("DEFAULT 0") })
        assertTrue(executedSql.any { it.contains("isOfflineAvailable") && it.contains("DEFAULT 0") })
    }
}
