package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.NativeVoiceHelper
import com.bx.xiutanmu.core.audio.NativePlayerController
import com.bx.xiutanmu.core.audio.PlayMode
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.storage.StorageAuditEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.8.0 核心单测：播单四态切歌逻辑 + 两级空间体检第二级审阅分类（大文件/疑似重复/敏感关键词） */
class Siftkeep080Test {

    @Test
    fun computesNextQueueIndexForAllPlayModes() {
        assertEquals(1, NativePlayerController.computeNextIndex(3, 0, PlayMode.SEQUENTIAL))
        assertEquals(-1, NativePlayerController.computeNextIndex(3, 2, PlayMode.SEQUENTIAL))
        assertEquals(0, NativePlayerController.computeNextIndex(3, 2, PlayMode.REPEAT_ALL))
        assertEquals(1, NativePlayerController.computeNextIndex(3, 1, PlayMode.REPEAT_ONE))
        val shuf = NativePlayerController.computeNextIndex(3, 1, PlayMode.SHUFFLE)
        assertTrue(shuf in listOf(0, 2))
    }

    @Test
    fun classifiesStorageAuditTierTwoReviewBucketsWithoutAutoDeleting() {
        val items = listOf(
            DownloadEntity(
                id = 1,
                url = "",
                fileName = "4K演示视频.mp4",
                mimeType = "video/mp4",
                kind = "VIDEO",
                status = DownloadStatus.DONE,
                totalBytes = 80L * 1024L * 1024L,
            ),
            DownloadEntity(
                id = 2,
                url = "",
                fileName = "会议录音.m4a",
                mimeType = "audio/mp4",
                kind = "AUDIO",
                status = DownloadStatus.DONE,
                totalBytes = 2L * 1024L * 1024L,
            ),
            DownloadEntity(
                id = 3,
                url = "",
                fileName = "会议录音.mp3",
                mimeType = "audio/mpeg",
                kind = "AUDIO",
                status = DownloadStatus.DONE,
                totalBytes = 2L * 1024L * 1024L,
            ),
            DownloadEntity(
                id = 4,
                url = "",
                fileName = "身份证扫描件.pdf",
                mimeType = "application/pdf",
                kind = "DOCUMENT",
                status = DownloadStatus.DONE,
                totalBytes = 500_000L,
            ),
        )
        val (large, dups, sensitive) = StorageAuditEngine.classifyReviewItems(items)
        assertEquals(listOf(1L), large.map { it.downloadId })
        assertEquals(listOf(3L), dups.map { it.downloadId })
        assertEquals(listOf(4L), sensitive.map { it.downloadId })
    }

    @Test
    fun ttsSanitizerStripsMarkdownAndSplitsNaturalSentences() {
        val raw = "## 总结\n- **要点一**：请看 [文档](https://example.com) 的 `关键代码`。\n· 要点二：明天继续！"
        val clean = NativeVoiceHelper.ttsSanitizer(raw)!!
        assertTrue(!clean.contains("**"))
        assertTrue(!clean.contains("##"))
        assertTrue(!clean.contains("`"))
        assertTrue(!clean.contains("https://"))
        val chunks = NativeVoiceHelper.splitIntoNaturalSentences(clean)
        assertTrue(chunks.size >= 2)
        assertEquals("https://api.example.com/v1/audio/speech", NativeVoiceHelper.normalizeSpeechUrl("https://api.example.com/v1/"))

        assertTrue(NativeVoiceHelper.isFishAudioUrl("https://api.fish.audio"))
        assertEquals("https://api.fish.audio/v1/tts", NativeVoiceHelper.normalizeFishAudioUrl("https://api.fish.audio/"))
        val fishWithVoice = NativeVoiceHelper.buildFishAudioPayload("测试语音", "ref_123")
        assertEquals("mp3", fishWithVoice.getString("format"))
        assertEquals("ref_123", fishWithVoice.getString("reference_id"))
        val fishNoVoice = NativeVoiceHelper.buildFishAudioPayload("测试语音", "   ")
        assertTrue(!fishNoVoice.has("reference_id"))
        // 校验脱敏错误摘要绝不泄露 API Key 且剥离 HTML
        val masked = NativeVoiceHelper.sanitizeTtsError("<html>401 Invalid token sk-secret1234567890</html>", "sk-secret1234567890")
        assertTrue(!masked.contains("sk-secret"))
        assertTrue(!masked.contains("<html>"))
        assertEquals("连接超时 (25s)", NativeVoiceHelper.mapTtsThrowable(java.net.SocketTimeoutException("timeout")))
        // 校验 Key 清洗：剔除重复 Bearer 前缀、引号、换行符与零宽字符
        assertEquals("sk-fish-abc123", com.bx.xiutanmu.core.ai.AiKeyStore.normalizeApiKey("  Bearer Bearer \"sk-fish-abc123\"\r\n"))
        assertEquals("sk-fish-xyz", com.bx.xiutanmu.core.ai.AiKeyStore.normalizeApiKey("\uFEFFbearer sk-fish-xyz\u200B"))
    }

    @Test
    fun searchEngineTemplatesResolveCorrectUrls() {
        val bing = com.bx.xiutanmu.core.resolver.LinkResolver.resolveInput("澄镜", com.bx.xiutanmu.core.settings.SearchEngine.BING.template)!!
        val ddg = com.bx.xiutanmu.core.resolver.LinkResolver.resolveInput("澄镜", com.bx.xiutanmu.core.settings.SearchEngine.DUCKDUCKGO.template)!!
        val baidu = com.bx.xiutanmu.core.resolver.LinkResolver.resolveInput("澄镜", com.bx.xiutanmu.core.settings.SearchEngine.BAIDU.template)!!
        val google = com.bx.xiutanmu.core.resolver.LinkResolver.resolveInput("澄镜", com.bx.xiutanmu.core.settings.SearchEngine.GOOGLE.template)!!
        assertTrue(bing.startsWith("https://www.bing.com/search?q="))
        assertTrue(ddg.startsWith("https://duckduckgo.com/?q="))
        assertTrue(baidu.startsWith("https://www.baidu.com/s?wd="))
        assertTrue(google.startsWith("https://www.google.com/search?q="))

        val (bSite, bUrl) = com.bx.xiutanmu.core.ai.SiftkeepToolExecutor.buildSiteSearchUrl("bilibili", "弹簧会长")
        assertEquals("bilibili", bSite)
        assertTrue(bUrl.startsWith("https://search.bilibili.com/all?keyword="))
        val (dSite, dUrl) = com.bx.xiutanmu.core.ai.SiftkeepToolExecutor.buildSiteSearchUrl("douyin", "极简")
        assertEquals("douyin", dSite)
        assertTrue(dUrl.startsWith("https://www.douyin.com/search/"))
        val (ySite, yUrl) = com.bx.xiutanmu.core.ai.SiftkeepToolExecutor.buildSiteSearchUrl("youtube", "ambient")
        assertEquals("youtube", ySite)
        assertEquals("https://www.youtube.com/results?search_query=ambient", yUrl)
        val (xSite, xUrl) = com.bx.xiutanmu.core.ai.SiftkeepToolExecutor.buildSiteSearchUrl("xiaohongshu", "桌面")
        assertEquals("xiaohongshu", xSite)
        assertTrue(xUrl.startsWith("https://www.xiaohongshu.com/search_result?keyword="))
        val (defSite, defUrl) = com.bx.xiutanmu.core.ai.SiftkeepToolExecutor.buildSiteSearchUrl("unknown", "test")
        assertEquals("bing", defSite)
        assertEquals("https://www.bing.com/search?q=test", defUrl)
    }
}
