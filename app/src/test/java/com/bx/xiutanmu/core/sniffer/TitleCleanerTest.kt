package com.bx.xiutanmu.core.sniffer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleCleanerTest {

    @Test
    fun `候选标题按 og_title 优先于 h1 优先于 document_title`() {
        assertEquals(
            "来自OG的标题",
            TitleCleaner.pickAndClean(ogTitle = "来自OG的标题 - 抖音", h1Title = "H1标题", docTitle = "文档标题"),
        )
        assertEquals(
            "来自H1的标题",
            TitleCleaner.pickAndClean(ogTitle = "   ", h1Title = "来自H1的标题 | 汽水音乐", docTitle = "文档标题"),
        )
        assertEquals(
            "文档标题",
            TitleCleaner.pickAndClean(ogTitle = null, h1Title = "", docTitle = "文档标题_哔哩哔哩_bilibili"),
        )
        assertNull(TitleCleaner.pickAndClean(null, "", "   "))
    }

    @Test
    fun `清洗各大站点后缀`() {
        assertEquals("夜曲现场版", TitleCleaner.clean("夜曲现场版_哔哩哔哩_bilibili"))
        assertEquals("极简桌面改造", TitleCleaner.clean("极简桌面改造 - 小红书"))
        assertEquals("晴天", TitleCleaner.clean("晴天 | 汽水音乐"))
        assertEquals("Lo-Fi Study Beats", TitleCleaner.clean("Lo-Fi Study Beats - YouTube"))
        assertEquals("山间晨雾", TitleCleaner.clean("山间晨雾 - 抖音"))
    }

    @Test
    fun `清洗话题标签、转自标记与非法文件名字符`() {
        val raw = "海边日落/延时摄影（转自摄影师A） #风景 #治愈系*vlog?"
        assertEquals("海边日落 延时摄影", TitleCleaner.clean(raw))
    }

    @Test
    fun `超长标题优先在语义分隔符处截断`() {
        val raw = "2026春季极简效率工具合集 | 附完整配置清单与实测对比评测报告"
        val cleaned = TitleCleaner.clean(raw)
        assertEquals("2026春季极简效率工具合集", cleaned)
        assertTrue(cleaned.length <= TitleCleaner.MAX_LENGTH)
    }

    @Test
    fun `英文超长标题无分隔符时按词边界截断`() {
        val raw = "Building a clean minimalist Android browser application from scratch"
        val cleaned = TitleCleaner.clean(raw)
        assertEquals("Building a clean minimalist", cleaned)
        assertTrue(cleaned.length <= TitleCleaner.MAX_LENGTH)
    }

    @Test
    fun `toFileName 保留扩展名并在空标题时回退原文件名`() {
        assertEquals("夜曲现场版.m4a", TitleCleaner.toFileName("夜曲现场版_哔哩哔哩_bilibili", "m4a", "raw.mp4"))
        assertEquals("raw_123.mp4", TitleCleaner.toFileName("   ", null, "raw_123.mp4"))
    }

    @Test
    fun `跨 CDN 镜像去重：同根域同类型且 Content-Length 一致则合并保留最新项`() {
        val old = SniffedMedia(
            url = "https://v1-dy.douyinvod.com/a1/play.mp4?sign=1",
            kind = MediaKind.VIDEO,
            mimeType = "video/mp4",
            fileName = "旧标题.mp4",
            pageUrl = null,
            source = "network",
            sizeBytes = 12_345_678L,
        )
        val newer = old.copy(
            url = "https://v26-dy.douyinvod.com/b9/play.mp4?sign=2",
            fileName = "新标题.mp4",
        )
        val merged = MediaSniffer.mergeWithMirrorDedup(listOf(old), newer)
        assertEquals(1, merged.size)
        assertEquals(newer.url, merged.first().url)
    }

    @Test
    fun `跨 CDN 镜像去重：同根域同类型且核心 video_id 相同则合并`() {
        val a = SniffedMedia(
            url = "https://cdn1.example.com/play?video_id=v0200fg10000abc&t=1",
            kind = MediaKind.VIDEO,
            mimeType = "video/mp4",
            fileName = "v.mp4",
            pageUrl = null,
            source = "network",
        )
        val b = a.copy(url = "https://cdn9.example.com/stream?video_id=v0200fg10000abc&t=2")
        val merged = MediaSniffer.mergeWithMirrorDedup(listOf(a), b)
        assertEquals(1, merged.size)
        assertEquals(b.url, merged.first().url)
    }

    @Test
    fun `标题黑名单过滤验证码中间页与过渡页标题，回退正文描述`() {
        assertEquals(
            "山间晨雾延时摄影",
            TitleCleaner.pickAndClean(
                ogTitle = "验证码中间页",
                h1Title = "安全验证",
                docTitle = "请稍候",
                descFallback = "山间晨雾延时摄影 - 抖音",
            ),
        )
        assertNull(TitleCleaner.pickAndClean("验证码中间页", "跳转中", "抖音", ""))
    }
}
