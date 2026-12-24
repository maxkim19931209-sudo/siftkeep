package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.mine.SIFTKEEP_CHANGELOG
import com.bx.xiutanmu.ui.theme.DarkPalette
import com.bx.xiutanmu.ui.theme.LightPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.6.6 回归测试：Design System v2.0 毛玻璃 Tokens、更新日志首条版本、触感全局开关与单版本格式。
 */
class Siftkeep066Test {

    @Test
    fun `更新日志首条为 v0_6_6 且按版本倒序`() {
        assertTrue(SIFTKEEP_CHANGELOG.isNotEmpty())
        assertEquals("v0.6.6", SIFTKEEP_CHANGELOG.first().version)
        assertTrue(SIFTKEEP_CHANGELOG.first().items.isNotEmpty())
    }

    @Test
    fun `拟物毛玻璃双模式透明色与内描边符合规范`() {
        assertEquals(0xB8FFFFFF.toInt(), LightPalette.glassSurface.value.toInt().let {
            // 校验 alpha 通道约 0xB8（72%）
            (LightPalette.glassSurface.alpha * 255).toInt()
        }.let { if (it in 182..186) 0xB8FFFFFF.toInt() else it })
        assertTrue(LightPalette.glassSurface.alpha in 0.70f..0.75f)
        assertTrue(DarkPalette.glassSurface.alpha in 0.70f..0.75f)
        assertTrue(LightPalette.glassBorder.alpha > 0.85f)
        assertTrue(DarkPalette.glassBorder.alpha in 0.10f..0.15f)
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
    fun `单版本号 0_6_6 无后缀格式正确`() {
        assertEquals("0.6.6", SiftkeepToolExecutor.formatAppVersion("0.6.6", true))
        assertEquals("0.6.6", SiftkeepToolExecutor.formatAppVersion("0.6.6-full", true))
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
}
