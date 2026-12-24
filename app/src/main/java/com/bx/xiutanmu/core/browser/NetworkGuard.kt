package com.bx.xiutanmu.core.browser

import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.util.Locale

/** 请求来源标记：后台自动发起（HEAD 探测、m3u8 预解析）的请求打上 AUTO 标签 */
enum class NetTag { AUTO }

/** 给后台自动请求打标签 */
fun Request.Builder.autoTagged(): Request.Builder = tag(NetTag::class.java, NetTag.AUTO)

/**
 * 私有网络（SSRF）防护。
 *
 * - 原生 OkHttp：作为 network interceptor，检查「每一跳」实际连接的 IP（防 DNS 重绑定）：
 *   1. 公网地址 302 跳转进内网 → 拦截；
 *   2. 后台自动请求（[NetTag.AUTO]）直连内网 → 拦截（网页无法借嗅探探测驱动 App 扫内网）；
 *   3. 用户主动发起、首跳即为内网（例如自己的 NAS）→ 放行。
 * - WebView：主框架重定向从公网跳到内网字面地址时拦截（见 BrowserController）。
 * - [userAllowedHosts] 为后续「用户主动配置的 NAS 端点」预留放行口子（当前为空）。
 */
class NetworkGuard(
    private val userAllowedHosts: () -> Set<String> = { emptySet() },
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val host = req.url.host.lowercase(Locale.US)
        if (host !in userAllowedHosts()) {
            val route = chain.connection()?.route()
            val resolved = route?.takeIf { it.proxy.type() == Proxy.Type.DIRECT }?.socketAddress?.address
            val targetPrivate = resolved?.let(::isPrivateAddress) ?: isPrivateLiteralHost(host)
            if (targetPrivate) {
                val original = chain.call().request().url
                val isRedirectHop = req.url != original
                if (isRedirectHop && !isPrivateLiteralHost(original.host)) {
                    throw IOException("已阻止从公网跳转到内网地址")
                }
                if (req.tag(NetTag::class.java) == NetTag.AUTO) {
                    throw IOException("已阻止后台自动请求内网地址")
                }
            }
        }
        return chain.proceed(req)
    }

    companion object {
        private val IPV4 = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

        /** 回环、私有、链路本地、未指定地址、CGNAT/Tailscale（100.64.0.0/10）及 IPv6 ULA（fc00::/7）视为内网 */
        fun isPrivateAddress(addr: InetAddress): Boolean {
            if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress) {
                return true
            }
            val bytes = addr.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                // RFC 6598 CGNAT / Tailscale 私有内网段：100.64.0.0/10（100.64.x.x – 100.127.x.x）
                if (b0 == 100 && b1 in 64..127) return true
            }
            if (addr is Inet6Address) {
                val first = bytes[0].toInt() and 0xFE
                if (first == 0xFC) return true
            }
            return false
        }

        /**
         * 仅凭字面判断主机是否为内网（不做 DNS 解析，可在主线程调用）：
         * localhost / *.local / *.localhost / 私有 IPv4 / IPv6 字面量。
         */
        fun isPrivateLiteralHost(host: String?): Boolean {
            if (host.isNullOrBlank()) return false
            val h = host.lowercase(Locale.US).trim('[', ']')
            if (h == "localhost" || h.endsWith(".localhost") || h.endsWith(".local")) return true
            val isLiteral = IPV4.matches(h) || h.contains(':')
            if (!isLiteral) return false
            // 字面量 IP 交给 InetAddress 解析不会触发 DNS 查询
            return runCatching { isPrivateAddress(InetAddress.getByName(h)) }.getOrDefault(false)
        }
    }
}
