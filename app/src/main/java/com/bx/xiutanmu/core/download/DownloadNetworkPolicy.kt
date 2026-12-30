package com.bx.xiutanmu.core.download

import com.bx.xiutanmu.core.sniffer.MediaKind
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Locale

/** 明确不可重试的 HTTP 客户端错误（如 400 / 403 / 410），立即终止重试并携带可读原因 */
class HttpClientFatalException(
    val statusCode: Int,
    val host: String,
    message: String,
) : IOException(message)

/** 文件头魔数识别结果 */
enum class MagicPayloadKind {
    MEDIA,
    HTML_ERROR,
    JSON_ERROR,
    UNKNOWN,
}

/** 响应体媒体校验结论 */
data class MediaResponseCheck(
    val accepted: Boolean,
    val magicKind: MagicPayloadKind,
    val inferredMime: String? = null,
    val rejectReasonZh: String? = null,
    val rejectReasonEn: String? = null,
)

/**
 * 下载链路网络规范化、魔数校验、重试策略与日志脱敏引擎（纯 Kotlin，便于全量单测覆盖）。
 */
object DownloadNetworkPolicy {

    /** 可恢复错误的最大退避重试次数 */
    const val MAX_RETRIES = 2

    /** 手动跨协议重定向最大跳数 */
    const val MAX_REDIRECTS = 5

    private val SENSITIVE_QUERY_KEYS = setOf(
        "token", "access_token", "auth", "auth_key", "key", "api_key", "apikey",
        "sig", "sign", "signature", "cookie", "session", "sessionid", "sessdata",
        "ticket", "credential", "password", "passwd", "secret", "x-amz-signature",
        "x-amz-credential", "x-amz-security-token", "b_lsid", "dedeuserid", "bili_jct",
    )

    private val SENSITIVE_HEADER_KEYS = setOf(
        "cookie", "set-cookie", "authorization", "proxy-authorization", "x-api-key", "x-auth-token",
    )

    private val HEX_PERCENT_REGEX = Regex("%[0-9A-Fa-f]{2}")

    /**
     * 规范化下载 URL，严防双重 URL 编码（Double Encoding）：
     * - 保留已经存在的合法 `%XX` 百分号编码序列，绝不将 `%` 二次编码成 `%25`；
     * - 仅对裸空格、非 ASCII 字符及不安全字符做单次最小必要编码。
     */
    fun normalizeDownloadUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return trimmed
        val sb = StringBuilder(trimmed.length + 16)
        var i = 0
        while (i < trimmed.length) {
            val ch = trimmed[i]
            when {
                // 保留已合法编码的 %XX，杜绝双重编码
                ch == '%' && i + 2 < trimmed.length &&
                    isHexDigit(trimmed[i + 1]) && isHexDigit(trimmed[i + 2]) -> {
                    sb.append(trimmed, i, i + 3)
                    i += 3
                }
                ch == ' ' -> {
                    sb.append("%20")
                    i++
                }
                ch == '"' || ch == '<' || ch == '>' || ch == '{' || ch == '}' ||
                    ch == '|' || ch == '\\' || ch == '^' || ch == '`' || ch.code > 0x7E -> {
                    val encoded = URLEncoder.encode(ch.toString(), "UTF-8").replace("+", "%20")
                    sb.append(encoded)
                    i++
                }
                else -> {
                    sb.append(ch)
                    i++
                }
            }
        }
        return sb.toString()
    }

    private fun isHexDigit(c: Char): Boolean =
        (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')

    /** 从合法 Referer URL 提取 Origin（如 `https://example.com` 或 `https://example.com:8443`） */
    fun extractOrigin(referer: String?): String? {
        val raw = referer?.trim()?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
            ?: return null
        return runCatching {
            val u = URI(raw)
            val scheme = u.scheme?.lowercase(Locale.ROOT) ?: return null
            val host = u.host?.takeIf { it.isNotBlank() } ?: return null
            val port = u.port
            if (port > 0 && !((scheme == "http" && port == 80) || (scheme == "https" && port == 443))) {
                "$scheme://$host:$port"
            } else {
                "$scheme://$host"
            }
        }.getOrNull()
    }

    /**
     * 判断 HTTP 状态码是否允许退避重试：
     * - 400 / 401 / 403 / 404 / 410 / 451 等明确客户端错误立即停止重试；
     * - 仅对 408 / 429 / 5xx 允许最多 [MAX_RETRIES] 次退避重试。
     */
    fun shouldRetryHttpStatus(statusCode: Int): Boolean = when {
        statusCode in 500..599 -> true
        statusCode == 408 || statusCode == 429 -> true
        statusCode in 400..499 -> false
        else -> false
    }

    /** 计算指数退避等待毫秒（attempt 从 1 开始） */
    fun retryDelayMs(attempt: Int): Long = when (attempt.coerceAtLeast(1)) {
        1 -> 800L
        else -> 1_600L
    }

    /** 将明确的客户端 HTTP 错误码格式化为用户可读说明 */
    fun clientErrorMessage(statusCode: Int, host: String, isEnglish: Boolean): String {
        val safeHost = host.ifBlank { "server" }
        return when (statusCode) {
            400 -> if (isEnglish) "Invalid download request (HTTP 400 · $safeHost)." else "请求参数无效或链接格式异常（HTTP 400 · $safeHost）"
            401, 403 -> if (isEnglish) "Access denied or sign-in expired (HTTP $statusCode · $safeHost)." else "访问受限或登录态已过期（HTTP $statusCode · $safeHost）"
            404 -> if (isEnglish) "Media file not found (HTTP 404 · $safeHost)." else "目标媒体不存在或已删除（HTTP 404 · $safeHost）"
            410 -> if (isEnglish) "Media link has expired (HTTP 410 · $safeHost)." else "临时媒体链接已过期，请刷新页面后重试（HTTP 410 · $safeHost）"
            416 -> if (isEnglish) "Range request out of bounds (HTTP 416 · $safeHost)." else "分段范围校验失败（HTTP 416 · $safeHost）"
            else -> if (isEnglish) "Client request rejected (HTTP $statusCode · $safeHost)." else "服务器拒绝了当前请求（HTTP $statusCode · $safeHost）"
        }
    }

    /**
     * 解析并校验 `Content-Range` 头，例如 `bytes 0-0/123456` 或 `bytes 100-199/123456`：
     * 返回总字节数，格式非法或总长度 <= 0 返回 -1L。
     */
    fun parseContentRangeTotal(contentRange: String?, expectedStart: Long? = null): Long {
        if (contentRange.isNullOrBlank()) return -1L
        val m = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE).matchEntire(contentRange.trim())
            ?: return -1L
        val start = m.groupValues[1].toLongOrNull() ?: return -1L
        val end = m.groupValues[2].toLongOrNull() ?: return -1L
        if (end < start) return -1L
        if (expectedStart != null && start != expectedStart) return -1L
        val totalStr = m.groupValues[3]
        if (totalStr == "*") return -1L
        val total = totalStr.toLongOrNull() ?: return -1L
        return if (total > 0L && end < total) total else -1L
    }

    /**
     * 基于文件头前若干字节魔数识别真实负载类型：
     * 兼容 `application/octet-stream` 下发真实音视频，同时精准拦截 HTML / JSON 错误页。
     */
    fun inspectMagicBytes(head: ByteArray?): Pair<MagicPayloadKind, String?> {
        if (head == null || head.isEmpty()) return MagicPayloadKind.UNKNOWN to null
        val len = head.size

        // 1. 先检查常见二进制媒体魔数
        // MP4 / M4A / MOV: offset 4 == "ftyp"
        if (len >= 12 && head[4] == 'f'.code.toByte() && head[5] == 't'.code.toByte() &&
            head[6] == 'y'.code.toByte() && head[7] == 'p'.code.toByte()
        ) {
            return MagicPayloadKind.MEDIA to "video/mp4"
        }
        // WebM / MKV (EBML): 1A 45 DF A3
        if (len >= 4 && head[0] == 0x1A.toByte() && head[1] == 0x45.toByte() &&
            head[2] == 0xDF.toByte() && head[3] == 0xA3.toByte()
        ) {
            return MagicPayloadKind.MEDIA to "video/webm"
        }
        // FLV: "FLV"
        if (len >= 4 && head[0] == 'F'.code.toByte() && head[1] == 'L'.code.toByte() && head[2] == 'V'.code.toByte()) {
            return MagicPayloadKind.MEDIA to "video/x-flv"
        }
        // MPEG-TS: 0x47 sync byte (and 188 bytes later if present)
        if (head[0] == 0x47.toByte() && (len < 189 || head[188] == 0x47.toByte())) {
            return MagicPayloadKind.MEDIA to "video/mp2t"
        }
        // MP3: "ID3" or MPEG frame sync FF FB / FF F3 / FF F2 / FF E3
        if (len >= 3 && head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
            return MagicPayloadKind.MEDIA to "audio/mpeg"
        }
        if (len >= 2 && head[0] == 0xFF.toByte() &&
            ((head[1].toInt() and 0xE0) == 0xE0)
        ) {
            val b1 = head[1].toInt() and 0xFF
            if (b1 == 0xFB || b1 == 0xF3 || b1 == 0xF2 || b1 == 0xFA) {
                return MagicPayloadKind.MEDIA to "audio/mpeg"
            }
            if (b1 == 0xF1 || b1 == 0xF9) {
                return MagicPayloadKind.MEDIA to "audio/aac"
            }
        }
        // OGG: "OggS"
        if (len >= 4 && head[0] == 'O'.code.toByte() && head[1] == 'g'.code.toByte() &&
            head[2] == 'g'.code.toByte() && head[3] == 'S'.code.toByte()
        ) {
            return MagicPayloadKind.MEDIA to "audio/ogg"
        }
        // FLAC: "fLaC"
        if (len >= 4 && head[0] == 'f'.code.toByte() && head[1] == 'L'.code.toByte() &&
            head[2] == 'a'.code.toByte() && head[3] == 'C'.code.toByte()
        ) {
            return MagicPayloadKind.MEDIA to "audio/flac"
        }
        // RIFF (WAV / AVI / WEBP)
        if (len >= 12 && head[0] == 'R'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == 'F'.code.toByte()
        ) {
            val tag = String(head, 8, 4, Charsets.US_ASCII)
            return when (tag) {
                "WAVE" -> MagicPayloadKind.MEDIA to "audio/wav"
                "AVI " -> MagicPayloadKind.MEDIA to "video/x-msvideo"
                "WEBP" -> MagicPayloadKind.MEDIA to "image/webp"
                else -> MagicPayloadKind.MEDIA to null
            }
        }
        // JPEG: FF D8 FF
        if (len >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) {
            return MagicPayloadKind.MEDIA to "image/jpeg"
        }
        // PNG: 89 50 4E 47
        if (len >= 4 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte() &&
            head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()
        ) {
            return MagicPayloadKind.MEDIA to "image/png"
        }
        // GIF: "GIF8"
        if (len >= 4 && head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() &&
            head[2] == 'F'.code.toByte() && head[3] == '8'.code.toByte()
        ) {
            return MagicPayloadKind.MEDIA to "image/gif"
        }

        // 2. 文本前缀检测（去除 BOM 与前导空白）
        val textPrefix = String(head, 0, minOf(len, 256), Charsets.UTF_8)
            .removePrefix("\uFEFF")
            .trimStart()
        val lower = textPrefix.lowercase(Locale.ROOT)
        if (lower.startsWith("#extm3u")) {
            return MagicPayloadKind.MEDIA to "application/vnd.apple.mpegurl"
        }
        if (lower.startsWith("<!doctype html") || lower.startsWith("<html") ||
            lower.startsWith("<head") || lower.startsWith("<body") ||
            lower.startsWith("<script") || lower.startsWith("<?xml") && lower.contains("<error")
        ) {
            return MagicPayloadKind.HTML_ERROR to "text/html"
        }
        if (textPrefix.startsWith("{") || textPrefix.startsWith("[")) {
            val looksErrorJson = lower.contains("\"error\"") || lower.contains("\"code\"") ||
                lower.contains("\"message\"") || lower.contains("\"msg\"") || lower.contains("\"status\"")
            if (looksErrorJson) {
                return MagicPayloadKind.JSON_ERROR to "application/json"
            }
        }
        return MagicPayloadKind.UNKNOWN to null
    }

    /**
     * 综合 Content-Type 与文件头魔数判定响应体是否为真实媒体文件：
     * - 兼容 `application/octet-stream` 或空 Content-Type，借助魔数二次确认放行真实媒体；
     * - 坚决拦截 HTML / JSON 错误页，绝不当作媒体文件落盘。
     */
    fun evaluateResponsePayload(
        statusCode: Int,
        contentType: String?,
        headBytes: ByteArray?,
        kind: MediaKind,
    ): MediaResponseCheck {
        if (kind != MediaKind.VIDEO && kind != MediaKind.AUDIO && kind != MediaKind.IMAGE) {
            return MediaResponseCheck(accepted = true, magicKind = MagicPayloadKind.UNKNOWN)
        }
        val ct = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val (magic, inferredMime) = inspectMagicBytes(headBytes)

        // 无论 Content-Type 是什么，只要文件头魔数是 HTML/JSON 错误页，一律拦截
        if (magic == MagicPayloadKind.HTML_ERROR) {
            return MediaResponseCheck(
                accepted = false,
                magicKind = magic,
                rejectReasonZh = "服务器返回了网页错误页而非媒体文件（HTTP $statusCode）",
                rejectReasonEn = "Server returned an HTML error page instead of media (HTTP $statusCode).",
            )
        }
        if (magic == MagicPayloadKind.JSON_ERROR) {
            return MediaResponseCheck(
                accepted = false,
                magicKind = magic,
                rejectReasonZh = "服务器返回了接口错误响应而非媒体文件（HTTP $statusCode）",
                rejectReasonEn = "Server returned a JSON error response instead of media (HTTP $statusCode).",
            )
        }

        // 魔数已确认是真实媒体：即使服务器返回了 application/octet-stream、binary/octet-stream 或空 Content-Type，均予以放行
        if (magic == MagicPayloadKind.MEDIA) {
            return MediaResponseCheck(
                accepted = true,
                magicKind = magic,
                inferredMime = inferredMime,
            )
        }

        // 显式 HTML / JSON / 纯文本 Content-Type 且魔数未证明为媒体 → 拦截
        val isExplicitNonMedia = ct == "text/html" || ct == "application/xhtml+xml" ||
            ct == "application/json" || ct == "text/plain"
        if (isExplicitNonMedia) {
            return MediaResponseCheck(
                accepted = false,
                magicKind = if (ct.contains("json")) MagicPayloadKind.JSON_ERROR else MagicPayloadKind.HTML_ERROR,
                rejectReasonZh = "服务器未返回媒体文件（HTTP $statusCode · $ct）",
                rejectReasonEn = "Server did not return a media file (HTTP $statusCode · $ct).",
            )
        }

        // 常规媒体类型或 octet-stream（尚无前导字节）默认放行，交由后续落盘音视频轨与魔数复核
        return MediaResponseCheck(accepted = true, magicKind = magic, inferredMime = inferredMime)
    }

    /** 脱敏日志 URL：剥离或掩码敏感查询参数（Cookie / Token / Signature / Key 等），禁止原样落日志 */
    fun sanitizeUrlForLog(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val qIdx = trimmed.indexOf('?')
        if (qIdx < 0) return trimmed
        val base = trimmed.substring(0, qIdx)
        val query = trimmed.substring(qIdx + 1)
        if (query.isEmpty()) return base
        val masked = query.split('&').joinToString("&") { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) {
                pair
            } else {
                val k = pair.substring(0, eq)
                val kl = k.lowercase(Locale.ROOT)
                val isSensitive = kl in SENSITIVE_QUERY_KEYS ||
                    kl.contains("token") || kl.contains("auth") || kl.contains("cookie") ||
                    kl.contains("secret") || kl.contains("sign") || kl.contains("key") || kl.contains("session")
                if (isSensitive) "$k=***" else pair
            }
        }
        return "$base?$masked"
    }

    /** 脱敏请求头：隐藏 Cookie / Authorization / Token 等敏感头值 */
    fun sanitizeHeadersForLog(headers: Map<String, String>): Map<String, String> =
        headers.mapValues { (k, v) ->
            val kl = k.lowercase(Locale.ROOT)
            if (kl in SENSITIVE_HEADER_KEYS || kl.contains("token") || kl.contains("auth") || kl.contains("cookie")) {
                "***"
            } else {
                v
            }
        }
}
