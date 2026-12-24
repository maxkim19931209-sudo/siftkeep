package com.bx.xiutanmu.core.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainSuffixMatcherTest {

    private val matcher = DomainSuffixMatcher.fromLines(
        sequenceOf(
            "# 注释行",
            "doubleclick.net",
            "0.0.0.0 tracker.example.com",
            "*.ads.example.org  # 行尾注释",
            ".cdn-ads.io",
            "",
            "localhost",
            "com",
        ),
    )

    @Test
    fun `解析各种格式并忽略无效行`() {
        assertEquals(4, matcher.size)
    }

    @Test
    fun `精确与父域后缀命中`() {
        assertTrue(matcher.matches("doubleclick.net"))
        assertTrue(matcher.matches("stats.g.doubleclick.net"))
        assertTrue(matcher.matches("a.b.tracker.example.com"))
        assertTrue(matcher.matches("x.ads.example.org"))
        assertTrue(matcher.matches("img.cdn-ads.io"))
        assertTrue(matcher.matches("DoubleClick.NET."))
    }

    @Test
    fun `不误伤同名前缀与父域`() {
        assertFalse(matcher.matches("notdoubleclick.net"))
        assertFalse(matcher.matches("example.com"))
        assertFalse(matcher.matches("www.example.com"))
        assertFalse(matcher.matches("example.org"))
        assertFalse(matcher.matches("com"))
        assertFalse(matcher.matches(null))
        assertFalse(matcher.matches(""))
    }

    @Test
    fun `强力净化放行同站系与主流媒体 CDN，不误杀封面图文`() {
        assertTrue(AdBlocker.isAllowedMediaCdn("douyinpic.com", "iesdouyin.com"))
        assertTrue(AdBlocker.isAllowedMediaCdn("byteimg.com", "douyin.com"))
        assertTrue(AdBlocker.isAllowedMediaCdn("hdslb.com", "bilibili.com"))
        assertTrue(AdBlocker.isAllowedMediaCdn("bilivideo.com", "bilibili.com"))
        assertFalse(AdBlocker.isAllowedMediaCdn("random-ad-cdn.xyz", "iesdouyin.com"))
    }
}
