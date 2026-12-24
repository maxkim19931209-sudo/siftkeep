package com.bx.xiutanmu.core.diagnostics

import java.util.Locale

/**
 * 统一「人话」错误文案映射层：
 * 禁止向用户直接暴露 `ExceptionInInitializerError`、长堆栈或原始 JSON；
 * 完整脱敏报错仅记录到 [DiagnosticsLog] 供诊断/AI 调试查看。
 */
object ErrorFormatter {

    fun toUserMessage(raw: String?, isEnglish: Boolean = Locale.getDefault().language == "en"): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) {
            return if (isEnglish) "Something went wrong. Please retry." else "操作未完成，可一键重试"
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

            lower.contains("401") || lower.contains("403") || lower.contains("412") ||
                lower.contains("login") || lower.contains("sign in") || lower.contains("cookie") ||
                lower.contains("captcha") || lower.contains("风控") || lower.contains("登录") ->
                if (isEnglish) "Site requires sign-in or verification. Open in Browser to continue."
                else "站点校验登录态或风控，建议在浏览器打开后再试"

            lower.contains("429") || lower.contains("too many requests") || lower.contains("rate limit") ->
                if (isEnglish) "Requests are temporarily rate-limited. Retry later." else "请求过于频繁，稍后再试"

            lower.contains("404") || lower.contains("not found") ->
                if (isEnglish) "Content unavailable or removed." else "内容已失效或不存在"

            lower.contains("unsupported url") || lower.contains("no video formats") || lower.contains("未解析出") ->
                if (isEnglish) "This link is not directly supported yet. Try opening in Browser."
                else "该链接暂不支持直接解析，可在浏览器打开并嗅探"

            lower.contains("drm") || lower.contains("encrypted") || lower.contains("加密") ->
                if (isEnglish) "Protected or encrypted stream cannot be downloaded." else "含加密或版权保护标记，不支持下载"

            lower.contains("http 5") || lower.contains("500") || lower.contains("502") || lower.contains("503") ->
                if (isEnglish) "Remote server is busy. Please retry." else "目标站点服务繁忙，可稍后重试"

            // 若原始文本含 JSON 大括号或异常类名堆栈，则兜底转译，绝不吐给用户
            text.startsWith("{") || text.contains("Exception:") || text.contains("Error:") || text.length > 80 ->
                if (isEnglish) "Request failed. Please retry or open in Browser." else "处理失败，可一键重试或在浏览器中打开"

            else -> text
        }
    }

    fun toUserMessage(throwable: Throwable?, isEnglish: Boolean = Locale.getDefault().language == "en"): String {
        val root = throwable?.let { generateSequence(it) { c -> c.cause }.last() }
        val combined = listOfNotNull(root?.javaClass?.simpleName, root?.message, throwable?.message)
            .joinToString(": ")
        return toUserMessage(combined, isEnglish)
    }
}
