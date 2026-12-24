package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiChatMessage
import com.bx.xiutanmu.core.ai.AiChatStore
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.ui.mine.summarizeToolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.2-full 核心回归单测：AI 对话持久化编解码、extract_page_links 工具注册、折叠摘要彻底去 JSON 化 */
class Siftkeep062Test {

    @Test
    fun aiChatStoreRoundTripsMessages() {
        val sample = listOf(
            AiChatMessage(id = 1L, role = "user", content = "去哔哩哔哩搜弹簧会长", timestamp = 1700000001000L),
            AiChatMessage(id = 2L, role = "tool", content = """{"ok":true,"count":5}""", toolName = "extract_page_links", timestamp = 1700000002000L),
            AiChatMessage(id = 3L, role = "assistant", content = "已为你找到 5 条视频", timestamp = 1700000003000L),
        )
        val encoded = AiChatStore.encodeJson(sample)
        val decoded = AiChatStore.decodeJson(encoded)
        assertEquals(3, decoded.size)
        assertEquals("user", decoded[0].role)
        assertEquals("extract_page_links", decoded[1].toolName)
        assertEquals("已为你找到 5 条视频", decoded[2].content)
    }

    @Test
    fun toolDefinitionsIncludeExtractPageLinks() {
        val defs = SiftkeepToolExecutor.toolDefinitionsJson()
        val names = (0 until defs.length()).map { defs.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue(names.contains("open_url"))
        assertTrue(names.contains("extract_page_links"))
        assertTrue(names.contains("download_url"))
        assertTrue(names.contains("search_library"))
        assertTrue(names.contains("get_diagnostics"))
    }

    @Test
    fun toolSummaryNeverLeaksRawJsonEvenWhenTruncated() {
        val brokenJson = """{"ok":false,"error":"YoutubeDLExcept"""
        val parseSummary = summarizeToolJson("parse_url", brokenJson)
        assertFalse(parseSummary.contains("{"))
        assertFalse(parseSummary.contains("YoutubeDLExcept"))

        val diagSummary = summarizeToolJson("get_diagnostics", """{"app_version":"0.6.2-full"}""")
        assertFalse(diagSummary.contains("{"))

        val extractSummary = summarizeToolJson("extract_page_links", """{"ok":true,"count":8,"items":[]}""")
        assertTrue(extractSummary.contains("8"))
        assertFalse(extractSummary.contains("{"))
    }
}
