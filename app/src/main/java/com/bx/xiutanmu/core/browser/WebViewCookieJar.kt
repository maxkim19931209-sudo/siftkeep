package com.bx.xiutanmu.core.browser

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * 以 WebView CookieManager 为数据源的只读 CookieJar。
 *
 * 修复点：此前把 Cookie 作为普通请求头手动附加，OkHttp 跟随 302 跨域跳转时只会移除 Authorization，
 * 不会移除自定义 Cookie 头，导致原站 Cookie 泄漏给跳转目标域。
 * 改为 CookieJar 后，OkHttp 在「每一跳」都按该跳的 URL 重新取 Cookie，跨域跳转天然只带目标域自己的 Cookie。
 * 只读：不把下载/探测响应中的 Set-Cookie 回写 WebView，避免后台请求改动浏览会话。
 */
class WebViewCookieJar : CookieJar {

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val raw = runCatching { CookieManager.getInstance().getCookie(url.toString()) }.getOrNull()
        if (raw.isNullOrBlank()) return emptyList()
        return parse(url, raw)
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit

    companion object {
        /** 解析 `a=1; b=2` 形式的 Cookie 串，非法项直接跳过 */
        fun parse(url: HttpUrl, raw: String): List<Cookie> = raw.split(';').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) return@mapNotNull null
            val name = part.substring(0, eq).trim()
            val value = part.substring(eq + 1).trim()
            runCatching {
                Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).path("/").build()
            }.getOrNull()
        }
    }
}
