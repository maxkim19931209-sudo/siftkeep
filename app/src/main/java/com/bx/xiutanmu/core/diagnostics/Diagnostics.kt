package com.bx.xiutanmu.core.diagnostics

import java.net.URI
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/** 一条脱敏后的错误记录：来源、域名、HTTP 状态码与简短脱敏原因（绝不含 Cookie/Key/私密路径） */
data class DiagEntry(
    val source: String,
    val host: String,
    val httpStatus: Int?,
    val time: Long = System.currentTimeMillis(),
    val detail: String? = null,
)

/**
 * 脱敏错误黑匣子（进程内 30 条环形缓冲，不落盘、不上传）。
 * 统一记录：网页 HTTP/SSL 错误、播放器解码错误、假文件校验失败、yt-dlp 解析异常与媒体识别超时。
 */
object DiagnosticsLog {
    private const val CAPACITY = 30
    private val buffer = ArrayDeque<DiagEntry>()

    @Synchronized
    fun recordWebError(url: String?, httpStatus: Int?) {
        val host = DiagnosticsReport.sanitizeHost(url) ?: return
        addEntry(DiagEntry("网页", host, httpStatus, detail = httpStatus?.let { "HTTP $it" }))
    }

    @Synchronized
    fun recordRuntimeError(source: String, urlOrHost: String?, detail: String?, httpStatus: Int? = null) {
        val host = DiagnosticsReport.sanitizeHost(urlOrHost)
            ?: urlOrHost?.trim()?.takeIf { it.isNotEmpty() && !it.contains('/') && !it.contains('?') }?.take(48)
            ?: "local"
        val cleanDetail = detail.orEmpty()
            .replace(Regex("(?i)(cookie|authorization|token|api[_-]?key|password)=[^&\\s]+"), "$1=***")
            .replace(Regex("/storage/emulated/\\d+/[^\\s]+"), "<local_path>")
            .replace(Regex("/data/user/\\d+/[^\\s]+"), "<app_path>")
            .trim()
            .take(120)
            .ifEmpty { null }
        addEntry(DiagEntry(source, host, httpStatus, detail = cleanDetail))
    }

    private fun addEntry(entry: DiagEntry) {
        if (buffer.size >= CAPACITY) buffer.removeFirst()
        buffer.addLast(entry)
    }

    @Synchronized
    fun snapshot(): List<DiagEntry> = buffer.toList()
}

/**
 * 脱敏诊断报告生成器（纯 Kotlin，可单元测试）。
 *
 * 只输出：应用版本、Android 版本、出错域名、HTTP 状态码。
 * 绝不输出 Cookie、Token、查询参数、URL 路径或本地文件路径；内网 IP 统一显示为「内网地址」。
 */
object DiagnosticsReport {

    private val HTTP_CODE = Regex("""\bHTTP\s+(\d{3})\b""")
    private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.\d{1,3}\.\d{1,3}$""")

    fun build(
        appVersion: String,
        androidRelease: String,
        sdkInt: Int,
        entries: List<DiagEntry>,
        maxEntries: Int = 10,
        includeHost: Boolean = false,
    ): String = buildString {
        appendLine("澄镜 · Siftkeep 诊断信息（已脱敏）")
        appendLine("应用版本：$appVersion")
        appendLine("Android：$androidRelease（API $sdkInt）")
        val recent = entries.sortedByDescending { it.time }.take(maxEntries)
        if (recent.isEmpty()) {
            append("最近错误：无")
        } else {
            appendLine("最近错误：")
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.US)
            recent.forEachIndexed { i, e ->
                val status = e.httpStatus?.let { "HTTP $it" } ?: "无 HTTP 状态"
                val hostPart = if (includeHost) " · ${e.host}" else " · <已脱敏站点>"
                append("- ${fmt.format(Date(e.time))} · ${e.source}$hostPart · $status")
                if (i != recent.lastIndex) appendLine()
            }
        }
    }

    /** 由下载失败记录（url + 错误消息）生成脱敏条目；错误消息只提取 HTTP 状态码 */
    fun fromDownloadError(url: String, errorMessage: String?, time: Long): DiagEntry? {
        val host = sanitizeHost(url) ?: return null
        val code = errorMessage?.let { HTTP_CODE.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        return DiagEntry("下载", host, code, time)
    }

    /** 只保留主机名；去掉协议、账号、端口、路径与查询参数；内网地址统一遮蔽 */
    fun sanitizeHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val host = runCatching { URI(url.trim()).host }.getOrNull()
            ?.lowercase(Locale.US)
            ?.trim('[', ']')
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        if (isPrivateLiteral(host)) return "内网地址"
        return host
    }

    private fun isPrivateLiteral(host: String): Boolean {
        if (host == "localhost" || host.endsWith(".local") || host.contains(':')) return true
        val m = IPV4.matchEntire(host) ?: return false
        val a = m.groupValues[1].toInt()
        val b = m.groupValues[2].toInt()
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 169 && b == 254)
    }
}
