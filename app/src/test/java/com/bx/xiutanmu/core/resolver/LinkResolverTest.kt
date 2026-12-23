package com.bx.xiutanmu.core.resolver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkResolverTest {

    @Test
    fun `从中文分享文案中提取链接`() {
        val text = "【标题很长的视频】 https://b23.tv/AbC123 复制此链接，打开App观看"
        assertEquals("https://b23.tv/AbC123", LinkResolver.extractFirstUrl(text))
    }

    @Test
    fun `链接紧贴中文与全角标点时正确截断`() {
        assertEquals("https://example.com/v/1", LinkResolver.extractFirstUrl("看这个https://example.com/v/1，很好看"))
        assertEquals("https://example.com/a?b=1", LinkResolver.extractFirstUrl("(https://example.com/a?b=1)."))
    }

    @Test
    fun `地址栏输入解析`() {
        assertEquals("https://example.com", LinkResolver.resolveInput("example.com"))
        assertEquals("https://m.example.com/path?q=1", LinkResolver.resolveInput("m.example.com/path?q=1"))
        assertEquals("http://192.168.1.2:8080/x", LinkResolver.resolveInput("http://192.168.1.2:8080/x"))
        assertEquals("https://www.bing.com/search?q=hello+world", LinkResolver.resolveInput("hello world"))
        assertNull(LinkResolver.resolveInput("   "))
    }

    @Test
    fun `剪贴板识别只接受链接或域名`() {
        assertEquals("https://example.com", LinkResolver.detectLink(" example.com "))
        assertNull(LinkResolver.detectLink("只是普通文字"))
        assertNull(LinkResolver.detectLink("version 1.2"))
    }
}
