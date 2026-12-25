package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.MediaKnowledgeEngine
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.download.ThumbnailCache
import com.bx.xiutanmu.core.nas.NasPusher
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.7.1 核心修复项单测：MiMo ASR 路由、裸 HTML 报错过滤、抖音预加载 LIVE 过滤与电子营业执照封面过滤 */
class Siftkeep071Test {

    @Test
    fun detectsMiMoAsrAndNormalizesChatCompletionsEndpoint() {
        assertTrue(MediaKnowledgeEngine.isMiMoAsrEndpoint("https://api.xiaomimimo.com/v1", "mimo-v2.5-asr"))
        assertTrue(MediaKnowledgeEngine.isMiMoAsrEndpoint("https://custom.example/v1", "mimo-v2.5-asr"))
        assertFalse(MediaKnowledgeEngine.isMiMoAsrEndpoint("https://api.siliconflow.cn/v1", "FunAudioLLM/SenseVoiceSmall"))

        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            MediaKnowledgeEngine.normalizeMiMoAsrUrl("https://api.xiaomimimo.com/v1/"),
        )
        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            MediaKnowledgeEngine.normalizeMiMoAsrUrl("https://api.xiaomimimo.com"),
        )

        val payload = MediaKnowledgeEngine.buildMiMoAsrPayload("mimo-v2.5-asr", "SGVsbG8=", "mp3")
        assertEquals("mimo-v2.5-asr", payload.getString("model"))
        assertFalse(payload.has("response_format"))
        assertFalse(payload.has("temperature"))
        assertFalse(payload.has("stream"))
        val content = payload.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        assertEquals(1, content.length())
        assertEquals("input_audio", content.getJSONObject(0).getString("type"))
        val audio = content.getJSONObject(0).getJSONObject("input_audio")
        assertEquals("data:audio/mpeg;base64,SGVsbG8=", audio.getString("data"))
        assertEquals("mp3", audio.getString("format"))
    }

    @Test
    fun enforcesSameRegistrableSiteForWebViewCookieSharing() {
        assertTrue(
            com.bx.xiutanmu.core.resolver.YtDlpBridge.isSameRegistrableSite(
                "https://www.douyin.com/video/7456789012345",
                "https://www.douyin.com/user/MS4wLjABAAAA",
            ),
        )
        assertTrue(
            com.bx.xiutanmu.core.resolver.YtDlpBridge.isSameRegistrableSite(
                "https://www.iesdouyin.com/share/video/7456789012345/",
                "https://www.douyin.com/user/MS4wLjABAAAA",
            ),
        )
        assertFalse(
            com.bx.xiutanmu.core.resolver.YtDlpBridge.isSameRegistrableSite(
                "https://www.douyin.com/video/7456789012345",
                "https://www.bilibili.com/video/BV1xx411c7mD",
            ),
        )
    }

    @Test
    fun stripsOpenRestyAndNginxHtmlErrorsIntoReadableChinese() {
        val rawHtml = "<html><head><title>404 Not Found</title></head><body><center><h1>404 Not Found</h1></center><hr><center>openresty</center></body></html>"
        val cleaned = ErrorFormatter.stripHtmlError(rawHtml, 404)
        assertFalse(cleaned.contains("<html", ignoreCase = true))
        assertFalse(cleaned.contains("openresty", ignoreCase = true))
        assertTrue(cleaned.contains("404"))
    }

    @Test
    fun distinguishesDouyinLivePageAndPreloadedLiveStream() {
        assertTrue(MediaSniffer.isLivePageUrl("https://live.douyin.com/123456"))
        assertTrue(MediaSniffer.isLivePageUrl("https://webcast.amemv.com/douyin/webcast/reflow/123"))
        assertFalse(MediaSniffer.isLivePageUrl("https://www.douyin.com/video/7456789012345"))
        assertTrue(MediaSniffer.isPreloadedDouyinLiveUrl("https://pull-flv-l11.douyincdn.com/stage/stream-123.flv"))
        assertFalse(MediaSniffer.isPreloadedDouyinLiveUrl("https://v26-web.douyinvod.com/abc/video.mp4"))
    }

    @Test
    fun blocksLicenseBeianAndBadgeCoverUrls() {
        assertTrue(ThumbnailCache.isBlockedCoverUrl("https://lf3-static.bytednsdoc.com/obj/eden-cn/beian_license_badge.png"))
        assertTrue(ThumbnailCache.isBlockedCoverUrl("https://example.com/static/gongshang_zhizhao.jpg"))
        assertTrue(ThumbnailCache.isBlockedCoverUrl("https://example.com/favicon.ico"))
        assertFalse(ThumbnailCache.isBlockedCoverUrl("https://p3-sign.douyinpic.com/tos-cn-i-0813/video_poster_1080p.jpeg"))
    }

    @Test
    fun allowsTailscaleCgnatHttpForWebDavAndBlocksAdjacentPublicRange() {
        assertNull(NasPusher.validateEndpointPolicy("http://100.64.0.1:5005/folder"))
        assertNull(NasPusher.validateEndpointPolicy("http://100.127.255.254:5005/folder"))
        assertNotNull(NasPusher.validateEndpointPolicy("http://100.63.255.254:5005/folder"))
        assertNotNull(NasPusher.validateEndpointPolicy("http://100.128.0.1:5005/folder"))
    }
}
