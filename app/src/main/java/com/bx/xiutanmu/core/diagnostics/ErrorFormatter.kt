package com.bx.xiutanmu.core.diagnostics

import java.util.Locale

/**
 * 统一「人话」错误文案映射层：
 * 禁止向用户直接暴露 `ExceptionInInitializerError`、长堆栈或原始 JSON；
 * 完整脱敏报错仅记录到 [DiagnosticsLog] 供诊断/AI 调试查看。
 */
object ErrorFormatter {

    private val HTML_TAG_REGEX = Regex("<[^>]+>", setOf(RegexOption.DOT_MATCHES_ALL))
    private val HTML_TITLE_REGEX = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

    /**
     * 过滤服务商返回的裸 HTML 页面（如 `<html>...openresty` / `nginx` / Cloudflare 报错页），
     * 转换为简短可读的中/英文错误提示。
     */
    fun stripHtmlError(
        raw: String?,
        httpCode: Int? = null,
        isEnglish: Boolean = Locale.getDefault().language.equals("en", true),
    ): String {
        val text = raw?.trim().orEmpty()
        val lower = text.lowercase(Locale.ROOT)
        val looksLikeHtml = lower.contains("<!doctype html") ||
            lower.contains("<html") ||
            lower.contains("</html>") ||
            lower.contains("<head>") ||
            lower.contains("<body>") ||
            lower.contains("openresty") ||
            lower.contains("<center>nginx")
        if (looksLikeHtml) {
            val title = HTML_TITLE_REGEX.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val code = httpCode ?: Regex("""\b(400|401|403|404|405|413|429|500|502|503|504)\b""")
                .find(title.ifEmpty { text })?.value?.toIntOrNull()
            return when (code) {
                401, 403 -> if (isEnglish) {
                    "Authentication failed (HTTP $code). Check your API Key or permissions."
                } else {
                    "接口鉴权失败（HTTP $code），请检查 API Key 或权限配置"
                }
                404 -> if (isEnglish) {
                    "Endpoint not found (HTTP 404). Check Base URL or model configuration."
                } else {
                    "接口路径不存在（HTTP 404），请检查 Base URL 或模型接入方式"
                }
                405 -> if (isEnglish) {
                    "Request method not allowed (HTTP 405). Check provider endpoint configuration."
                } else {
                    "接口不支持当前请求方式（HTTP 405），请检查服务商路径配置"
                }
                413 -> if (isEnglish) {
                    "Audio or request payload too large (HTTP 413). Try a shorter clip."
                } else {
                    "音频或请求体积超限（HTTP 413），请缩短片段后重试"
                }
                429 -> if (isEnglish) {
                    "Too many requests (HTTP 429). Please retry later."
                } else {
                    "接口请求过于频繁（HTTP 429），请稍后重试"
                }
                500, 502, 503, 504 -> if (isEnglish) {
                    "Server gateway error (HTTP $code). Please retry later."
                } else {
                    "服务端网关异常（HTTP $code），请稍后重试"
                }
                else -> {
                    val cleanTitle = title.replace(HTML_TAG_REGEX, " ").replace(Regex("\\s+"), " ").trim()
                    if (cleanTitle.isNotEmpty() && cleanTitle.length <= 60) {
                        if (isEnglish) {
                            "Server returned an error page ($cleanTitle). Check endpoint URL."
                        } else {
                            "服务端返回异常页面（$cleanTitle），请检查接口地址"
                        }
                    } else if (code != null) {
                        if (isEnglish) {
                            "Server returned an error page (HTTP $code). Check endpoint URL."
                        } else {
                            "服务端返回异常页面（HTTP $code），请检查接口地址"
                        }
                    } else {
                        if (isEnglish) {
                            "Server returned an unexpected HTML response. Check endpoint URL."
                        } else {
                            "服务端返回非预期网页响应，请检查接口地址是否正确"
                        }
                    }
                }
            }
        }
        val stripped = text.replace(HTML_TAG_REGEX, " ").replace(Regex("\\s+"), " ").trim()
        return stripped.take(180)
    }

    fun toUserMessage(raw: String?, isEnglish: Boolean = Locale.getDefault().language.equals("en", true)): String {
        val rawText = raw?.trim().orEmpty()
        if (rawText.isEmpty()) {
            return if (isEnglish) "Something went wrong. Please retry." else "操作未完成，可一键重试"
        }
        val text = if (rawText.contains("<html", true) || rawText.contains("openresty", true) || rawText.contains("<!doctype", true)) {
            stripHtmlError(rawText, isEnglish = isEnglish)
        } else {
            rawText
        }
        val lower = text.lowercase(Locale.ROOT)
        return when {
            lower.contains("exceptionininitializererror") || lower.contains("unsatisfiedlinkerror") ->
                if (isEnglish) "Parser engine failed to initialize. Please retry." else "解析引擎初始化异常，请稍后重试"

            lower.contains("unknownhost") || lower.contains("unable to resolve host") || lower.contains("network is unreachable") ->
                if (isEnglish) "Network disconnected. Check connection and retry." else "网络已断开，恢复后可一键重试"

            lower.contains("timeout") || lower.contains("timed out") ->
                if (isEnglish) "Connection timed out. Please retry." else "网络连接超时，可一键重试"

            lower.contains("connectexception") || lower.contains("ssl") || lower.contains("handshake") ->
                if (isEnglish) "Secure connection failed. Please retry." else "安全连接中断，可一键重试"

            lower.contains("fresh cookies") || lower.contains("cookies are needed") ||
                lower.contains("not necessarily logged in") ||
                lower.contains("401") || lower.contains("403") || lower.contains("412") ||
                lower.contains("login") || lower.contains("sign in") || lower.contains("cookie") ||
                lower.contains("captcha") || lower.contains("风控") || lower.contains("登录") ->
                if (isEnglish) "Sign-in session expired. Please sign in to the site again and retry."
                else "需要重新登录对应站点后再试"

            lower.contains("429") || lower.contains("too many requests") || lower.contains("rate limit") ->
                if (isEnglish) "Requests are temporarily rate-limited. Retry later." else "请求过于频繁，稍后再试"

            lower.contains("http 400") || lower.contains("bad request") || lower.contains("请求参数无效") ->
                if (isEnglish) "Invalid download request (HTTP 400). Please refresh the page and retry."
                else "请求参数无效（HTTP 400），\n请刷新页面后重试"

            lower.contains("http 410") || lower.contains("gone") || lower.contains("链接已过期") ->
                if (isEnglish) "Temporary media link expired (HTTP 410). Refresh the page and retry."
                else "临时媒体链接已过期（HTTP 410），\n请刷新页面后重试"

            lower.contains("404") || lower.contains("not found") ->
                if (isEnglish) "Content unavailable or removed." else "内容已失效或不存在"

            lower.contains("unsupported url") || lower.contains("no video formats") || lower.contains("未解析出") ->
                if (isEnglish) "This link is not directly supported yet. Try opening in Browser."
                else "该链接暂不支持直接解析，\n可在浏览器打开并保存"

            lower.contains("text/html") || lower.contains("非媒体") || lower.contains("网页响应") ||
                lower.contains("网页错误页") || lower.contains("接口错误响应") ||
                lower.contains("假文件") || lower.contains("缺少视频画面轨") || lower.contains("缺少有效音视频轨") ->
                if (isEnglish) "Server did not return a playable media file.\nRetry or open in Browser."
                else "服务器未返回媒体文件，\n可重试或在浏览器打开"

            lower.contains("drm") || lower.contains("encrypted") || lower.contains("加密") ->
                if (isEnglish) "Protected or encrypted stream cannot be downloaded." else "含加密或版权保护标记，不支持下载"

            lower.contains("http 5") || lower.contains("500") || lower.contains("502") || lower.contains("503") ->
                if (isEnglish) "Remote server is busy. Please retry." else "目标站点服务繁忙，可稍后重试"

            // 若原始文本含 JSON 大括号、yt-dlp ERROR 前缀或异常类名堆栈，则兜底转译，绝不吐给用户
            text.startsWith("{") || lower.startsWith("error:") || lower.contains("error: [") ||
                text.contains("Exception:") || text.contains("Error:") || text.length > 80 ->
                if (isEnglish) "Request failed.\nPlease retry or open in Browser." else "处理失败，\n可一键重试或在浏览器打开"

            else -> text
        }
    }

    fun toUserMessage(throwable: Throwable?, isEnglish: Boolean = Locale.getDefault().language.equals("en", true)): String {
        val root = throwable?.let { generateSequence(it) { c -> c.cause }.last() }
        val combined = listOfNotNull(root?.javaClass?.simpleName, root?.message, throwable?.message)
            .joinToString(": ")
        return toUserMessage(combined, isEnglish)
    }
}
