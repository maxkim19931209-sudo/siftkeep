package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.5.5-full 核心回归单元测试：抖音桌面改写、推广动效屏蔽、yt-dlp -J 解析、AI 脱敏与端点规范化 */
class Siftkeep055Test {

    @Test
    fun douyinShareUserUrlRewritesToDesktop() {
        val raw = "https://www.iesdouyin.com/share/user/MS4wLjABAAAA_test_uid?from=share"
        assertEquals(
            "https://www.douyin.com/user/MS4wLjABAAAA_test_uid",
            AuthorFeedFetcher.normalizeAuthorUrl(raw),
        )
        assertTrue(AuthorFeedFetcher.isDouyinUserPage(raw))
        assertTrue(AuthorFeedFetcher.isDouyinUserPage("https://www.douyin.com/user/MS4wLjABAAAA_test_uid"))
    }

    @Test
    fun youtubeVideoUrlDetected() {
        assertTrue(AuthorFeedFetcher.isYouTubeVideoUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(AuthorFeedFetcher.isYouTubeVideoUrl("https://www.youtube.com/shorts/abc123"))
        assertTrue(AuthorFeedFetcher.isYouTubeVideoUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertFalse(AuthorFeedFetcher.isYouTubeVideoUrl("https://www.bilibili.com/video/BV1xx411c7mD"))
    }

    @Test
    fun bytednsdocPromoVideoIsBlacklisted() {
        assertTrue(MediaSniffer.isBlacklistedMediaHost("https://lf3-static.bytednsdoc.com/obj/eden-cn/promo.mp4"))
        assertFalse(MediaSniffer.isBlacklistedMediaHost("https://v26-web.douyinvod.com/abc/video.mp4"))
    }

    @Test
    fun titleCleanerFiltersSitePromoTitle() {
        assertNull(TitleCleaner.pickAndClean("抖音精选电脑版", null, "下载抖音精选"))
    }

    @Test
    fun ytDlpParseFlatJsonHandlesSingleObjectEntries() {
        val json = """
            {
              "id": "space_123",
              "title": "测试UP主",
              "entries": [
                {
                  "id": "BV1xx411c7mD",
                  "title": "第一条测试视频",
                  "webpage_url": "https://www.bilibili.com/video/BV1xx411c7mD",
                  "thumbnail": "https://i0.hdslb.com/bfs/archive/test.jpg",
                  "duration": 185.0
                },
                {
                  "id": "BV1yy411c7mE",
                  "title": "第二条测试视频",
                  "url": "BV1yy411c7mE",
                  "duration": 62
                }
              ]
            }
        """.trimIndent()
        val list = YtDlpBridge.parseFlatJson(json)
        assertEquals(2, list.size)
        assertEquals("第一条测试视频", list[0].title)
        assertEquals("https://i0.hdslb.com/bfs/archive/test.jpg", list[0].coverUrl)
        assertEquals(185L, list[0].durationSec)
        assertEquals("https://www.bilibili.com/video/BV1yy411c7mE", list[1].url)
    }

    @Test
    fun aiDiagnosticsAndUrlSanitizationStripSecrets() {
        val cleanUrl = SiftkeepToolExecutor.sanitizeUrlForAi(
            "https://example.com/watch?v=123&token=secret_abc&api_key=sk-999&cookie=sid",
        )
        assertTrue(cleanUrl.contains("v=123"))
        assertFalse(cleanUrl.contains("secret_abc"))
        assertFalse(cleanUrl.contains("sk-999"))
        assertFalse(cleanUrl.contains("sid"))

        val diag = SiftkeepToolExecutor.buildSanitizedDiagnosticsJson(
            appVersion = "0.5.5-full",
            androidRelease = "Android 14 (SDK 34)",
            currentUrl = "https://example.com/page?token=abc",
            desktopUa = false,
            blockedArray = JSONArray().put("ads.example.com"),
            detectedMediaArray = JSONArray(),
            navLog = "load /storage/emulated/0/Movies/Siftkeep/a.mp4 token=xyz123",
        )
        assertFalse(diag.contains("/storage/emulated/0"))
        assertFalse(diag.contains("xyz123"))
        assertFalse(diag.contains("token=abc"))
    }

    @Test
    fun aiCompletionsUrlNormalized() {
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            AiAssistantClient.normalizeCompletionsUrl("https://api.deepseek.com/v1/"),
        )
        assertEquals(
            "http://192.168.1.10:11434/v1/chat/completions",
            AiAssistantClient.normalizeCompletionsUrl("http://192.168.1.10:11434/v1/chat/completions"),
        )
    }
}
