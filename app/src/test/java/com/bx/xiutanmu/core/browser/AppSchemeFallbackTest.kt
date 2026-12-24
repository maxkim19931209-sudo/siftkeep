package com.bx.xiutanmu.core.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppSchemeFallbackTest {

    @Test
    fun `B站与抖音 App Scheme 映射回对应 HTTPS 网页播放页`() {
        assertEquals(
            "https://m.bilibili.com/video/av123456",
            BrowserController.mapAppSchemeToWebUrl("bilibili://video/123456?from=space"),
        )
        assertEquals(
            "https://m.bilibili.com/video/BV1xx411c7mD",
            BrowserController.mapAppSchemeToWebUrl("bilibili://video/BV1xx411c7mD"),
        )
        assertEquals(
            "https://www.iesdouyin.com/share/video/7300000000000000001/",
            BrowserController.mapAppSchemeToWebUrl("snssdk1128://aweme/detail/7300000000000000001"),
        )
        assertEquals(
            "https://m.bilibili.com/video/BV1ab411c7mD",
            BrowserController.mapAppSchemeToWebUrl("intent://video#Intent;S.browser_fallback_url=https%3A%2F%2Fm.bilibili.com%2Fvideo%2FBV1ab411c7mD;end"),
        )
        assertNull(BrowserController.mapAppSchemeToWebUrl("weixin://dl/business/"))
    }

    @Test
    fun `拦截 z_douyin 下载页劫持并改写为网页播放页`() {
        assertEquals(
            "https://www.iesdouyin.com/share/video/7312345678901234567/",
            BrowserController.rewriteDouyinHijackUrl("https://z.douyin.com/dl?aweme_id=7312345678901234567", desktopMode = false),
        )
        assertEquals(
            "https://www.douyin.com/video/7312345678901234567",
            BrowserController.rewriteDouyinHijackUrl("https://z.douyin.com/video/7312345678901234567", desktopMode = true),
        )
        assertNull(BrowserController.rewriteDouyinHijackUrl("https://z.douyin.com/download", desktopMode = false))
    }
}
