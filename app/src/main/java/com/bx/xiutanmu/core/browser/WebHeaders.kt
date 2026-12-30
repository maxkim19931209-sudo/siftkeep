package com.bx.xiutanmu.core.browser

import android.content.Context
import android.webkit.WebSettings

/**
 * 为原生网络请求（HEAD 探测、下载、存图）构造与 WebView 一致的请求头，
 * 以便沿用同一浏览会话；不伪造身份、不注入任何鉴权信息。
 *
 * 注意：Cookie 不再作为请求头手动附加，统一由 [WebViewCookieJar] 按每一跳的 URL 提供，
 * 防止 302 跨域跳转时把原站 Cookie 带给目标域。
 */
class WebHeaders(private val context: Context) {

    @Volatile
    private var cachedUa: String? = null

    fun userAgent(): String =
        cachedUa ?: runCatching { WebSettings.getDefaultUserAgent(context) }
            .getOrDefault("Mozilla/5.0 (Linux; Android) Xiutanmu")
            .also { cachedUa = it }

    fun forUrl(
        @Suppress("UNUSED_PARAMETER") url: String,
        referer: String?,
        userAgentOverride: String? = null,
    ): Map<String, String> = buildMap {
        val ua = userAgentOverride?.takeIf { it.isNotBlank() } ?: userAgent()
        put("User-Agent", ua)
        if (!referer.isNullOrBlank() && referer.startsWith("http")) {
            put("Referer", referer)
            com.bx.xiutanmu.core.download.DownloadNetworkPolicy.extractOrigin(referer)?.let { origin ->
                put("Origin", origin)
            }
        }
    }
}
