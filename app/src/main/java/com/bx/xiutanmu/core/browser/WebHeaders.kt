package com.bx.xiutanmu.core.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings

/**
 * 为原生网络请求（HEAD 探测、下载、存图）构造与 WebView 一致的请求头，
 * 以便沿用同一浏览会话；不伪造身份、不注入任何鉴权信息。
 */
class WebHeaders(private val context: Context) {

    @Volatile
    private var cachedUa: String? = null

    fun userAgent(): String =
        cachedUa ?: runCatching { WebSettings.getDefaultUserAgent(context) }
            .getOrDefault("Mozilla/5.0 (Linux; Android) Xiutanmu")
            .also { cachedUa = it }

    fun forUrl(url: String, referer: String?): Map<String, String> = buildMap {
        put("User-Agent", userAgent())
        if (!referer.isNullOrBlank() && referer.startsWith("http")) put("Referer", referer)
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { put("Cookie", it) }
    }
}
