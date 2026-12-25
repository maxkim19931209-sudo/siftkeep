package com.bx.xiutanmu.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 小米 MiMo-V2.5-TTS 原生分支与云端 TTS 错误码中文映射单元测试。
 */
class MiMoTtsTest {

    @Test
    fun `isMiMoTts matches mimo tts models and xiaomimimo host`() {
        assertTrue(NativeVoiceHelper.isMiMoTts("mimo-v2.5-tts", "https://api.xiaomimimo.com/v1"))
        assertTrue(NativeVoiceHelper.isMiMoTts("mimo-v2-tts", "https://token-plan-cn.xiaomimimo.com/v1"))
        assertTrue(NativeVoiceHelper.isMiMoTts("", "https://api.xiaomimimo.com/v1"))
        assertFalse(NativeVoiceHelper.isMiMoTts("s3-pro", "https://api.fish.audio/v1/tts"))
        assertFalse(NativeVoiceHelper.isMiMoTts("tts-1", "https://api.openai.com/v1"))
    }

    @Test
    fun `normalizeMiMoChatCompletionsUrl supports both CN token plan and global host`() {
        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            NativeVoiceHelper.normalizeMiMoChatCompletionsUrl("https://api.xiaomimimo.com"),
        )
        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            NativeVoiceHelper.normalizeMiMoChatCompletionsUrl("https://api.xiaomimimo.com/v1/"),
        )
        assertEquals(
            "https://token-plan-cn.xiaomimimo.com/v1/chat/completions",
            NativeVoiceHelper.normalizeMiMoChatCompletionsUrl("https://token-plan-cn.xiaomimimo.com/v1"),
        )
        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            NativeVoiceHelper.normalizeMiMoChatCompletionsUrl("https://api.xiaomimimo.com/v1/chat/completions"),
        )
    }

    @Test
    fun `buildMiMoTtsPayload constructs style user message and target assistant message`() {
        val payload = NativeVoiceHelper.buildMiMoTtsPayload(
            cleanText = "你好，欢迎回来。",
            model = "mimo-v2.5-tts",
            voice = "alloy",
            stream = false,
        )
        assertEquals("mimo-v2.5-tts", payload.getString("model"))
        val msgs = payload.getJSONArray("messages")
        assertEquals(2, msgs.length())
        assertEquals("user", msgs.getJSONObject(0).getString("role"))
        assertEquals("assistant", msgs.getJSONObject(1).getString("role"))
        assertEquals("你好，欢迎回来。", msgs.getJSONObject(1).getString("content"))
        val audio = payload.getJSONObject("audio")
        assertEquals("wav", audio.getString("format"))
        assertEquals("mimo_default", audio.getString("voice"))
        assertFalse(payload.optBoolean("stream", false))

        val customVoicePayload = NativeVoiceHelper.buildMiMoTtsPayload(
            cleanText = "测试音色",
            model = "mimo-v2.5-tts",
            voice = "冰糖",
            stream = true,
        )
        assertEquals("冰糖", customVoicePayload.getJSONObject("audio").getString("voice"))
        assertEquals("pcm16", customVoicePayload.getJSONObject("audio").getString("format"))
        assertTrue(customVoicePayload.getBoolean("stream"))
    }

    @Test
    fun `extractMiMoAudioBase64 parses both non-stream message and SSE delta audio`() {
        val nonStream = """{"choices":[{"message":{"audio":{"data":"UklGRgAA"}}}]}"""
        assertEquals("UklGRgAA", NativeVoiceHelper.extractMiMoAudioBase64(nonStream))

        val sse = """
            data: {"choices":[{"delta":{"audio":{"data":"UklG"}}}]}
            data: {"choices":[{"delta":{"audio":{"data":"RgAA"}}}]}
            data: [DONE]
        """.trimIndent()
        assertEquals("UklGRgAA", NativeVoiceHelper.extractMiMoAudioBase64(sse))
    }

    @Test
    fun `formatHttpTtsError maps 402 to friendly bilingual balance message`() {
        assertEquals(
            "API 余额不足",
            NativeVoiceHelper.formatHttpTtsError(402, """{"message":"Insufficient balance"}""", isEn = false),
        )
        assertEquals(
            "Insufficient API credit",
            NativeVoiceHelper.formatHttpTtsError(402, """{"message":"Insufficient balance"}""", isEn = true),
        )
        assertEquals(
            "API Key 无效或已过期 (401)",
            NativeVoiceHelper.formatHttpTtsError(401, "Invalid Token", isEn = false),
        )
    }

    @Test
    fun `diagnostics report switches language and captures HTTP status code`() {
        com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError(
            source = "tts",
            urlOrHost = "fish",
            detail = "HTTP 402: Insufficient balance",
        )
        val snap = com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.snapshot()
        assertTrue(snap.any { it.source == "tts" && it.httpStatus == 402 })

        val enReport = com.bx.xiutanmu.core.diagnostics.DiagnosticsReport.build(
            appVersion = "1.0.0",
            androidRelease = "17",
            sdkInt = 37,
            entries = snap,
            english = true,
        )
        assertTrue(enReport.contains("Siftkeep Diagnostics (sanitized)"))
        assertTrue(enReport.contains("App Version: 1.0.0"))
        assertTrue(enReport.contains("Recent Errors:"))
        assertTrue(enReport.contains("<redacted host>"))
        assertTrue(enReport.contains("HTTP 402"))

        val zhReport = com.bx.xiutanmu.core.diagnostics.DiagnosticsReport.build(
            appVersion = "1.0.0",
            androidRelease = "17",
            sdkInt = 37,
            entries = snap,
            english = false,
        )
        assertTrue(zhReport.contains("澄镜 · Siftkeep 诊断信息（已脱敏）"))
        assertTrue(zhReport.contains("<已脱敏站点>"))
        assertTrue(zhReport.contains("HTTP 402"))
    }

    @Test
    fun `applyAuthHeader uses api-key for xiaomimimo and Bearer for other OpenAI endpoints`() {
        val mimoReq = AiKeyStore.applyAuthHeader(
            okhttp3.Request.Builder().url("https://api.xiaomimimo.com/v1/chat/completions"),
            "https://api.xiaomimimo.com/v1/chat/completions",
            "Bearer dummy_mimo_test_key_123",
        ).build()
        assertEquals("dummy_mimo_test_key_123", mimoReq.header("api-key"))
        assertEquals(null, mimoReq.header("Authorization"))

        val cnMimoReq = AiKeyStore.applyAuthHeader(
            okhttp3.Request.Builder().url("https://token-plan-cn.xiaomimimo.com/v1/chat/completions"),
            "https://token-plan-cn.xiaomimimo.com/v1/chat/completions",
            "dummy_cn_key",
        ).build()
        assertEquals("dummy_cn_key", cnMimoReq.header("api-key"))
        assertEquals(null, cnMimoReq.header("Authorization"))

        val openaiReq = AiKeyStore.applyAuthHeader(
            okhttp3.Request.Builder().url("https://api.deepseek.com/v1/chat/completions"),
            "https://api.deepseek.com/v1/chat/completions",
            "dummy_ds_key",
        ).build()
        assertEquals("Bearer dummy_ds_key", openaiReq.header("Authorization"))
        assertEquals(null, openaiReq.header("api-key"))
    }
}
