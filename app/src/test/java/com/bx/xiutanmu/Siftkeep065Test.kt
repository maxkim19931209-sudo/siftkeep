package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.bookmarks.BookmarkRepository
import com.bx.xiutanmu.core.bookmarks.FaviconCache
import com.bx.xiutanmu.ui.library.stripMediaExtension
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 0.6.5 回归测试：书签标题清洗、Favicon 域名提取、库展示去扩展名、单版本格式。
 */
class Siftkeep065Test {

    @Test
    fun `书签标题自动清洗冗长后缀`() {
        assertEquals("抖音", BookmarkRepository.cleanBookmarkTitle("抖音-记录美好生活", "https://www.douyin.com/"))
        assertEquals("哔哩哔哩", BookmarkRepository.cleanBookmarkTitle("哔哩哔哩 (゜-゜)つロ 干杯~-bilibili", "https://www.bilibili.com/"))
        assertEquals("汽水音乐", BookmarkRepository.cleanBookmarkTitle("汽水音乐 - 发现好音乐", "https://music.douyin.com/"))
        assertEquals("YouTube", BookmarkRepository.cleanBookmarkTitle("YouTube", "https://m.youtube.com/"))
        assertEquals("douyin.com", BookmarkRepository.cleanBookmarkTitle("   ", "https://www.douyin.com/"))
    }

    @Test
    fun `库卡片标题展示剥离常见媒体扩展名`() {
        assertEquals("弹簧会长第一期", stripMediaExtension("弹簧会长第一期.mp4"))
        assertEquals("轻音乐", stripMediaExtension("轻音乐.M4A"))
        assertEquals("直播录制", stripMediaExtension("直播录制.ts"))
        assertEquals("无后缀标题", stripMediaExtension("无后缀标题"))
    }

    @Test
    fun `单版本号统一去除 full 和 lite 后缀`() {
        assertEquals("0.6.5", SiftkeepToolExecutor.formatAppVersion("0.6.5", true))
        assertEquals("0.6.5", SiftkeepToolExecutor.formatAppVersion("0.6.5-full", true))
        assertEquals("0.6.5", SiftkeepToolExecutor.formatAppVersion("0.6.5-full-full", true))
        assertEquals("0.6.5", SiftkeepToolExecutor.formatAppVersion("0.6.5-lite", false))
    }

    @Test
    fun `Favicon 域名提取去除 www 并过滤非法输入`() {
        assertEquals("douyin.com", FaviconCache.extractHost("https://www.douyin.com/user/MS4w"))
        assertEquals("m.bilibili.com", FaviconCache.extractHost("https://m.bilibili.com/space/123"))
        assertEquals("music.douyin.com", FaviconCache.extractHost("music.douyin.com"))
        assertNull(FaviconCache.extractHost(""))
        assertNull(FaviconCache.extractHost("localhost"))
    }
}
