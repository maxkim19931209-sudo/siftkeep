package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.library.normalizeComplianceTag
import com.bx.xiutanmu.ui.mine.SIFTKEEP_CHANGELOG
import com.bx.xiutanmu.ui.theme.DarkPalette
import com.bx.xiutanmu.ui.theme.LightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.6.6 / 0.6.7 回归测试：高不透明实底 Tokens、更新日志首条版本、合规标签规范化、extract_page_links 结构化解析。
 */
class Siftkeep066Test {

    @Test
    fun `更新日志首条为当前版本且按版本倒序`() {
        assertTrue(SIFTKEEP_CHANGELOG.isNotEmpty())
        assertEquals("v1.4.0", SIFTKEEP_CHANGELOG.first().version)
        val versions = SIFTKEEP_CHANGELOG.map { it.version.removePrefix("v").split(".").map(String::toInt) }
        assertTrue(versions.zipWithNext().all { (a, b) -> a.zip(b).firstOrNull { it.first != it.second }?.let { it.first > it.second } ?: true })
        assertTrue(SIFTKEEP_CHANGELOG.first().items.isNotEmpty())
    }

    @Test
    fun `高不透明实底卡片与底部抽屉透明度符合规范`() {
        assertTrue(LightPalette.glassSurface.alpha >= 0.94f)
        assertTrue(DarkPalette.glassSurface.alpha >= 0.94f)
        assertTrue(LightPalette.sheetSurface.alpha >= 0.98f)
        assertTrue(DarkPalette.sheetSurface.alpha >= 0.98f)
    }

    @Test
    fun `全局触感开关可安全切换`() {
        val prev = SiftkeepHaptics.enabled
        try {
            SiftkeepHaptics.enabled = false
            assertEquals(false, SiftkeepHaptics.enabled)
            SiftkeepHaptics.enabled = true
            assertEquals(true, SiftkeepHaptics.enabled)
        } finally {
            SiftkeepHaptics.enabled = prev
        }
    }

    @Test
    fun `单版本号 0_6_7 无后缀格式正确`() {
        assertEquals("0.6.7", SiftkeepToolExecutor.formatAppVersion("0.6.7", true))
        assertEquals("0.6.7", SiftkeepToolExecutor.formatAppVersion("0.6.7-full", true))
    }

    @Test
    fun `合规标签自动剥离历史残留的下载字样`() {
        assertEquals("抖音", normalizeComplianceTag("抖音下载"))
        assertEquals("音乐", normalizeComplianceTag("音乐"))
        assertEquals("", normalizeComplianceTag("   "))
    }

    @Test
    fun `extract_page_links 结构化解析同时返回 creators 与 videos`() {
        val raw = """
            {
              "creators":[{"name":"弹簧会长","profile_url":"https://space.bilibili.com/1188554306"}],
              "videos":[{"title":"第一期视频","url":"https://www.bilibili.com/video/BV1xx411c7mD"}]
            }
        """.trimIndent()
        val parsed = com.bx.xiutanmu.core.browser.BrowserController.parsePageLinksJson(raw)
        assertEquals(1, parsed.creators.size)
        assertEquals("弹簧会长", parsed.creators[0].name)
        assertEquals("https://space.bilibili.com/1188554306", parsed.creators[0].profileUrl)
        assertEquals(1, parsed.videos.size)
        assertEquals("第一期视频", parsed.videos[0].title)
        assertEquals("https://www.bilibili.com/video/BV1xx411c7mD", parsed.videos[0].url)

        val summary = com.bx.xiutanmu.ui.mine.summarizeToolJson(
            "extract_page_links",
            """{"ok":true,"creator_count":1,"video_count":12}""",
        )
        assertTrue(summary.contains("1") && summary.contains("12"))
    }

    @Test
    fun `WebDAV 目标 URL 拼接与私网公网策略校验正确`() {
        val target = com.bx.xiutanmu.core.nas.NasPusher.buildWebDavTargetUrl(
            "http://192.168.1.10:5005/videos/",
            "test clip.mp4",
        )
        assertEquals("http://192.168.1.10:5005/videos/test%20clip.mp4", target)
        assertEquals(null, com.bx.xiutanmu.core.nas.NasPusher.validateEndpointPolicy("http://192.168.1.10:5005/videos"))
        assertTrue(com.bx.xiutanmu.core.nas.NasPusher.validateEndpointPolicy("http://example.com/dav") != null)
        assertEquals(null, com.bx.xiutanmu.core.nas.NasPusher.validateEndpointPolicy("https://example.com/dav"))
    }
}
