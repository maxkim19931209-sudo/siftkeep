package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiChatMessage
import com.bx.xiutanmu.core.ai.AiChatStore
import com.bx.xiutanmu.core.ai.NativeVoiceHelper
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.ai.SubtitleSummaryHelper
import com.bx.xiutanmu.ui.mine.summarizeToolJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.2-full 核心回归单测：AI 持久化、17 个软件管家工具、TTS 过滤、字幕解析与自动洗标题 */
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
    fun allSeventeenConciergeToolsRegistered() {
        val defs = SiftkeepToolExecutor.toolDefinitionsJson()
        val names = (0 until defs.length()).map { defs.getJSONObject(it).getJSONObject("function").getString("name") }.toSet()
        // 双层安全边界：放开内置浏览器公开网页受控工具 + 库内资料与只读体检，严禁后台批量爬取（batch_download）
        val expected = setOf(
            "open_site_search", "open_author_profile", "click_element_by_text",
            "preview_latest_video", "preview_video", "enqueue_media_url", "extract_page_article",
            "open_url", "reload_current_page", "extract_page_links", "inspect_current_page",
            "parse_url", "download_url",
            "get_download_queue", "control_download",
            "search_library", "compare_library_items", "list_recent_library", "get_item_detail", "read_library_transcript", "read_library_document",
            "read_library_note", "update_library_meta", "create_library_note", "append_library_note",
            "manage_playlist", "remove_library_item", "refresh_library_cover",
            "play_library_item", "play_queue", "control_playback", "set_sleep_timer",
            "update_app_setting", "manage_shield_rule",
            "get_diagnostics", "run_self_check", "check_library_health", "get_recent_errors",
            "search_ai_memory", "save_ai_memory",
            "extract_and_summarize_media", "inspect_video_frames",
            "ffmpeg_extract_audio", "ffmpeg_capture_keyframes", "export_table_file", "trigger_webdav_archive",
        )
        assertEquals(expected, names)
        assertFalse("batch_download" in names)
    }

    @Test
    fun toolSummaryNeverLeaksRawJsonEvenWhenTruncated() {
        val brokenJson = """{"ok":false,"error":"YoutubeDLExcept"""
        val parseSummary = summarizeToolJson("parse_url", brokenJson)
        assertFalse(parseSummary.contains("{"))
        assertFalse(parseSummary.contains("YoutubeDLExcept"))

        val settingSummary = summarizeToolJson("update_app_setting", """{"ok":true,"key":"theme","value":"obsidian"}""")
        assertFalse(settingSummary.contains("{"))

        val extractSummary = summarizeToolJson("extract_page_links", """{"ok":true,"count":8,"items":[]}""")
        assertTrue(extractSummary.contains("8"))
        assertFalse(extractSummary.contains("{"))
    }

    @Test
    fun ttsSanitizerSkipsJsonAndStripsMarkdown() {
        assertNull(NativeVoiceHelper.sanitizeForTts("""{"ok":true}"""))
        val clean = NativeVoiceHelper.sanitizeForTts("已切换至 **曜黑** 模式 `obsidian`")
        assertNotNull(clean)
        assertFalse(clean!!.contains("**"))
        assertFalse(clean.contains("`"))
    }

    @Test
    fun subtitleSummaryAndAutoOrganizeWork() {
        val vtt = """
            WEBVTT

            00:00:05.000 --> 00:00:09.000
            欢迎观看本期教程
        """.trimIndent()
        val formatted = SubtitleSummaryHelper.formatRawSubtitleText(vtt)
        assertTrue(formatted.contains("[00:05] 欢迎观看本期教程"))

        val parsed = SubtitleSummaryHelper.parseSummaryJson(
            """{"bullets":["要点一","要点二","要点三"],"chapters":[{"time_sec":5,"label":"开场介绍"}]}""",
        )
        assertNotNull(parsed)
        assertEquals(3, parsed!!.bullets.size)
        assertEquals(5, parsed.chapters[0].timeSec)

        val (cleanTitle, tag) = SubtitleSummaryHelper.cleanIndexTitleAndSuggestTag("置顶 雨声白噪音助眠 @作者 #助眠.m4a", isAudio = true)
        assertFalse(cleanTitle.contains("置顶"))
        assertFalse(cleanTitle.contains("@作者"))
        assertFalse(cleanTitle.contains("#助眠"))
        assertEquals("助眠", tag)
    }
}
