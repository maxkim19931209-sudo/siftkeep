package com.bx.xiutanmu

import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.settings.AppLanguage
import com.bx.xiutanmu.core.settings.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.0 Design System v1.0 核心单测：主题/语言命名、人话错误映射与防堆栈泄漏 */
class Siftkeep060Test {

    @Test
    fun themeModeUsesChalkAndObsidianLabels() {
        assertEquals("跟随系统", ThemeMode.SYSTEM.label)
        assertEquals("素白", ThemeMode.PAPER.label)
        assertEquals("曜黑", ThemeMode.DARKROOM.label)
    }

    @Test
    fun appLanguageTagsMatchLocaleConfig() {
        assertEquals("", AppLanguage.SYSTEM.tag)
        assertEquals("zh-CN", AppLanguage.ZH_CN.tag)
        assertEquals("en", AppLanguage.EN.tag)
    }

    @Test
    fun errorFormatterHidesRawExceptionAndJson() {
        val initMsg = ErrorFormatter.toUserMessage("java.lang.ExceptionInInitializerError: native lib missing", isEnglish = false)
        assertFalse(initMsg.contains("ExceptionInInitializerError"))
        assertTrue(initMsg.contains("重试"))

        val authMsg = ErrorFormatter.toUserMessage("HTTP 412: login required", isEnglish = false)
        assertTrue(authMsg.contains("重新登录") || authMsg.contains("登录"))

        val jsonMsg = ErrorFormatter.toUserMessage("""{"code": -352, "message": "risk"}""", isEnglish = false)
        assertFalse(jsonMsg.contains("{"))

        val enNetMsg = ErrorFormatter.toUserMessage("java.net.SocketTimeoutException: timeout", isEnglish = true)
        assertTrue(enNetMsg.contains("timed out", ignoreCase = true))
    }
}
