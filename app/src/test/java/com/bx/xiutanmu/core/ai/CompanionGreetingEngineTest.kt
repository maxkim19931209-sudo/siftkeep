package com.bx.xiutanmu.core.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 陪伴式双模式本地零 Token 开场与心理安全护栏单元测试。
 */
class CompanionGreetingEngineTest {

    @Test
    fun `chat greeting matches evening copy and switches to English`() {
        val zh = CompanionGreetingEngine.buildGreeting(
            mode = CompanionMode.CHAT,
            isEn = false,
            hasAiKey = false,
            inVault = false,
            failedTaskCount = 0,
            recent24hCount = 0,
            hourOfDay = 21,
        )
        assertTrue(zh.contains("晚上好，今天有点累吗"))
        assertTrue(zh.contains("要不要随便聊聊"))

        val en = CompanionGreetingEngine.buildGreeting(
            mode = CompanionMode.CHAT,
            isEn = true,
            hasAiKey = false,
            inVault = false,
            failedTaskCount = 0,
            recent24hCount = 0,
            hourOfDay = 21,
        )
        assertTrue(en.contains("Good evening"))
    }

    @Test
    fun `assistant greeting reflects local state and hides details in vault`() {
        val failed = CompanionGreetingEngine.buildGreeting(
            mode = CompanionMode.ASSISTANT,
            isEn = false,
            hasAiKey = true,
            inVault = false,
            failedTaskCount = 2,
            recent24hCount = 5,
            hourOfDay = 15,
        )
        assertTrue(failed.contains("2"))

        val vault = CompanionGreetingEngine.buildGreeting(
            mode = CompanionMode.ASSISTANT,
            isEn = false,
            hasAiKey = true,
            inVault = true,
            failedTaskCount = 3,
            recent24hCount = 8,
            hourOfDay = 15,
        )
        assertFalse(vault.contains("3"))
        assertFalse(vault.contains("8"))
    }

    @Test
    fun `crisis guardrail catches self-harm risk without false positives`() {
        assertTrue(CompanionGreetingEngine.detectCrisisSignal("我觉得活不下去了，不想活了"))
        assertTrue(CompanionGreetingEngine.detectCrisisSignal("I don't want to live anymore"))
        assertFalse(CompanionGreetingEngine.detectCrisisSignal("今天加班累死了，想早点睡"))
        assertFalse(CompanionGreetingEngine.detectCrisisSignal("哈哈哈哈笑死我了"))

        val zhReply = CompanionGreetingEngine.buildCrisisSupportReply(isEn = false)
        assertTrue(zhReply.contains("当地专业支持"))
        assertFalse(zhReply.contains("12356"))
        val enReply = CompanionGreetingEngine.buildCrisisSupportReply(isEn = true)
        assertTrue(enReply.contains("emergency", ignoreCase = true))
        assertFalse(enReply.contains("988"))
    }

    @Test
    fun `chat mode enables tools only when user asks for library or task actions`() {
        assertFalse(CompanionGreetingEngine.shouldEnableToolsInChatMode("今天有点累，随便聊聊"))
        assertTrue(CompanionGreetingEngine.shouldEnableToolsInChatMode("帮我把今天收的内容理一下"))
        assertTrue(CompanionGreetingEngine.shouldEnableToolsInChatMode("Help me sort my day"))
    }
}
