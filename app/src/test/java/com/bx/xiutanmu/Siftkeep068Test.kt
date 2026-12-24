package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.MediaKnowledgeEngine
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import com.bx.xiutanmu.core.sniffer.SniffedMedia
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.6.8 回归测试：SEO 垃圾描述屏蔽、抖音流主视频去重优选、ASR 带时间戳解析、逐字稿全文搜索直跳秒数、结构化知识提炼解析。
 */
class Siftkeep068Test {

    @Test
    fun `禁止回退通用 SEO meta description`() {
        assertTrue(TitleCleaner.isBlockedTitle("海量优质视频内容，记录美好生活"))
        assertNull(
            TitleCleaner.pickAndClean(
                ogTitle = "抖音-记录美好生活",
                h1Title = "",
                docTitle = "海量优质视频内容",
                descFallback = "来抖音发现更多精彩",
            ),
        )
        assertEquals("抖音视频 · 12.5 MB.mp4", MediaSniffer.formatDouyinFallbackName((12.5 * 1024 * 1024).toLong()))
    }

    @Test
    fun `douyinvod 同域多条预加载流折叠优先保留体积最大的主视频`() {
        val preload = SniffedMedia(
            url = "https://v26-web.douyinvod.com/a111/video.mp4",
            kind = MediaKind.VIDEO,
            mimeType = "video/mp4",
            fileName = "抖音视频.mp4",
            pageUrl = "https://www.douyin.com/",
            source = "network",
            sizeBytes = 1_200_000L,
        )
        val mainDom = SniffedMedia(
            url = "https://v3-web.douyinvod.com/b222/video.mp4",
            kind = MediaKind.VIDEO,
            mimeType = "video/mp4",
            fileName = "抖音视频.mp4",
            pageUrl = "https://www.douyin.com/",
            source = "dom",
            sizeBytes = 18_500_000L,
        )
        val merged = MediaSniffer.mergeWithMirrorDedup(listOf(preload), mainDom)
        assertEquals(1, merged.size)
        assertEquals(mainDom.url, merged[0].url)
        assertEquals(18_500_000L, merged[0].sizeBytes)
    }

    @Test
    fun `ASR verbose_json 解析为带时间戳逐字稿并支持全文搜索直跳秒数`() {
        val asrRaw = """
            {
              "text":"大家好今天分享核心方法",
              "segments":[
                {"start":0.0,"text":"大家好"},
                {"start":134.5,"text":"这里有一个核心方法叫三步复盘法"}
              ]
            }
        """.trimIndent()
        val transcript = MediaKnowledgeEngine.parseAsrResponseToTimestamped(asrRaw)
        assertTrue(transcript.contains("[02:14]"))
        val hit = MediaKnowledgeEngine.findTranscriptMatch(transcript, "三步复盘法")
        assertNotNull(hit)
        assertEquals(134, hit!!.timeSec)
        assertTrue(hit.snippet.contains("三步复盘法"))
    }

    @Test
    fun `结构化知识提炼 JSON 解析一句话结论要点步骤与章节`() {
        val raw = """
            {
              "one_liner": "建立本地视频知识库能大幅降低重复观看成本",
              "bullets": ["要点1", "要点2", "要点3"],
              "actions": ["配置 ASR", "开启本地缓存"],
              "chapters": [{"time_sec": 75, "label": "核心演示"}]
            }
        """.trimIndent()
        val parsed = MediaKnowledgeEngine.parseSummaryJson(raw, "[01:15] 核心演示", "asr")
        assertNotNull(parsed)
        assertEquals("建立本地视频知识库能大幅降低重复观看成本", parsed!!.oneLiner)
        assertEquals(3, parsed.bullets.size)
        assertEquals(2, parsed.actions.size)
        assertEquals(75, parsed.chapters[0].timeSec)
    }
}
