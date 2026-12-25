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

    @Test
    fun mapsDouyinFreshCookiesAndHtmlErrorsToFriendlyChinese() {
        val freshErr = ErrorFormatter.toUserMessage(
            "ERROR: [Douyin] 7722751093252643835: Fresh cookies (not necessarily logged in) are needed",
            isEnglish = false,
        )
        assertEquals("需要重新登录对应站点后再试", freshErr)
        assertFalse(freshErr.contains("ERROR", ignoreCase = true))

        val htmlErr = ErrorFormatter.toUserMessage(
            "服务器未返回媒体文件（HTTP 200 · text/html · www.douyin.com）",
            isEnglish = false,
        )
        assertTrue(htmlErr.contains("服务器未返回媒体文件"))
    }

    @Test
    fun computesFourOverlappingSegmentsFor104SecAudioAndMergesOverlap() {
        val ranges = com.bx.xiutanmu.core.resolver.YtDlpBridge.computeSegmentRanges(
            totalDurationSec = 104L,
            segmentSeconds = 28,
            overlapSeconds = 1,
        )
        assertEquals(4, ranges.size)
        assertEquals(0 to 28, ranges[0])
        assertEquals(27 to 28, ranges[1])
        assertEquals(54 to 28, ranges[2])
        assertEquals(81 to 23, ranges[3])

        val merged = MediaKnowledgeEngine.mergeOverlappingTranscriptChunks(
            listOf(
                0 to "[00:00] 今天我们聊聊时间管理的核心方法",
                27 to "[00:00] 核心方法其实非常简单，第一步是先记录",
                54 to "[00:00] 先记录每天真正花掉的两小时",
            ),
        )
        assertTrue(merged.contains("[00:00] 今天我们聊聊时间管理的核心方法"))
        assertTrue(merged.contains("[00:27] 其实非常简单，第一步是先记录"))
        assertTrue(merged.contains("[00:54] 每天真正花掉的两小时"))
    }

    @Test
    fun splitsLongReplyForFastFirstAudioUnder45Chars() {
        val longReply = "你好，我已经帮你把这段视频整理好了，核心观点非常清晰。第一点是建立稳定的日常节奏，每天固定二十分钟做复盘和沉淀，这样能够大幅减少信息焦虑。" +
            "第二点是把零散灵感立刻收进本地媒体库，用标签和播单串联起来，以后随时可以检索和回听。第三点是坚持小步迭代，不用一次追求完美，先跑通最小闭环最重要。"
        val chunks = com.bx.xiutanmu.core.ai.NativeVoiceHelper.splitForFastFirstAudio(longReply)
        assertTrue(chunks.size >= 2)
        assertTrue("首句应控制在 45 字以内以抢播，实际=${chunks.first().length}", chunks.first().length in 10..45)
        assertEquals(longReply.replace(" ", ""), chunks.joinToString("").replace(" ", ""))
    }

    @Test
    fun exposesOpenAuthorProfileAndClickElementTools() {
        val defs = com.bx.xiutanmu.core.ai.SiftkeepToolExecutor.toolDefinitionsJson()
        val names = (0 until defs.length()).map {
            defs.getJSONObject(it).getJSONObject("function").getString("name")
        }
        assertTrue("open_author_profile" in names)
        assertTrue("click_element_by_text" in names)
    }

    @Test
    fun shortensDouyinJingxuanDesktopBookmarkTitleWithoutEllipsis() {
        assertEquals(
            "抖音精选",
            com.bx.xiutanmu.core.bookmarks.BookmarkRepository.cleanBookmarkTitle(
                "抖音精选电脑版 - 发现更多精彩视频",
                "https://www.douyin.com/",
            ),
        )
        assertEquals(
            "抖音",
            com.bx.xiutanmu.core.bookmarks.BookmarkRepository.cleanBookmarkTitle(
                "抖音网页版",
                "https://www.douyin.com/",
            ),
        )
    }

    @Test
    fun blocksZombieTtsPlaybackWhenMutedHiddenOrGenerationStale() {
        assertTrue(
            com.bx.xiutanmu.core.ai.NativeVoiceHelper.canStartPlayback(
                currentGeneration = 3L,
                expectedGeneration = 3L,
                voiceEnabled = true,
                pageVisible = true,
            ),
        )
        assertFalse(
            com.bx.xiutanmu.core.ai.NativeVoiceHelper.canStartPlayback(
                currentGeneration = 4L,
                expectedGeneration = 3L,
                voiceEnabled = true,
                pageVisible = true,
            ),
        )
        assertFalse(
            com.bx.xiutanmu.core.ai.NativeVoiceHelper.canStartPlayback(
                currentGeneration = 3L,
                expectedGeneration = 3L,
                voiceEnabled = false,
                pageVisible = true,
            ),
        )
        assertFalse(
            com.bx.xiutanmu.core.ai.NativeVoiceHelper.canStartPlayback(
                currentGeneration = 3L,
                expectedGeneration = 3L,
                voiceEnabled = true,
                pageVisible = false,
            ),
        )
    }

    @Test
    fun resolvesContextSuggestionsAndExcludesVaultItems() {
        val (webKind, webSuggestions) = com.bx.xiutanmu.core.ai.ContextSuggestionResolver.resolve(
            browserActive = true,
            browserUrl = "https://www.douyin.com/search/test",
            browserTitle = "抖音搜索",
            recentItem = null,
            inVault = false,
        )
        assertEquals(com.bx.xiutanmu.core.ai.ContextSuggestionResolver.SceneKind.WEB_PAGE, webKind)
        assertEquals(3, webSuggestions.size)

        val vaultFake = com.bx.xiutanmu.core.database.DownloadEntity(
            id = 99L,
            url = "local://vault",
            fileName = "secret_note.md",
            mimeType = "text/markdown",
            kind = "NOTE",
            status = "DONE",
            contentUri = "file:///data/user/0/com.bx.xiutanmu/files/vault/99.enc",
        )
        val (vaultKind, _) = com.bx.xiutanmu.core.ai.ContextSuggestionResolver.resolve(
            browserActive = false,
            browserUrl = "",
            browserTitle = "",
            recentItem = vaultFake,
            inVault = false,
        )
        assertEquals(com.bx.xiutanmu.core.ai.ContextSuggestionResolver.SceneKind.DEFAULT, vaultKind)
    }

    @Test
    fun persistsChatSourcesAndFiltersVaultReferences() {
        val msg = com.bx.xiutanmu.core.ai.AiChatMessage(
            id = 101L,
            role = "assistant",
            content = "已为你对比 2 条资料。",
            sources = listOf(
                com.bx.xiutanmu.core.ai.AiChatSource(12L, "时间管理笔记", "笔记"),
                com.bx.xiutanmu.core.ai.AiChatSource(15L, "复盘会议录音", "音频"),
            ),
        )
        val encoded = com.bx.xiutanmu.core.ai.AiChatStore.encodeJson(listOf(msg))
        val decoded = com.bx.xiutanmu.core.ai.AiChatStore.decodeJson(encoded)
        assertEquals(1, decoded.size)
        assertEquals(2, decoded.first().sources.size)
        assertEquals(12L, decoded.first().sources[0].itemId)
        assertEquals("时间管理笔记", decoded.first().sources[0].title)

        val extracted = com.bx.xiutanmu.core.ai.AiAssistantClient.extractSourcesFromToolResult(
            """{"ok":true,"sources":[{"item_id":7,"title":"正常资料","locator":"笔记"},{"item_id":8,"title":"/vault/secret","locator":"私密"}]}""",
        )
        assertEquals(1, extracted.size)
        assertEquals(7L, extracted.first().itemId)
    }

    @Test
    fun formatsFriendlyToolLabelsWithoutRawUnderscores() {
        val label = com.bx.xiutanmu.ui.mine.friendlyToolLabel("compare_library_items", isEn = false)
        assertEquals("跨条目对比资料", label)
        assertFalse(label.contains("_"))
    }
}
