package com.bx.xiutanmu.core.ai

import java.util.Locale

/**
 * 统一 AI 模块语种判断助手：
 * 与 AppCompatDelegate.setApplicationLocales 联动的默认 Locale 保持一致，
 * 确保英文模式下工具日志、提示词、建议胶囊与系统回复规则完全对齐英文。
 */
object AiLocale {
    fun isEnglish(): Boolean = Locale.getDefault().language.equals("en", ignoreCase = true)

    fun pick(zh: String, en: String): String = if (isEnglish()) en else zh

    fun systemLanguageRule(): String = if (isEnglish()) {
        "Respond concisely in English unless the user explicitly writes in another language."
    } else {
        "默认使用简洁自然的简体中文回复，除非用户明确使用其他语言。"
    }
}
