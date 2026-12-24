package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.AiRunResult
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.4-full 核心回归单测：视觉不支持错误识别、6 步上限续跑模型与版本号 */
class Siftkeep064Test {

    @Test
    fun detectsVisionUnsupportedErrors() {
        assertTrue(AiAssistantClient.isVisionUnsupportedError("HTTP 400: image_url is not supported by this model"))
        assertTrue(AiAssistantClient.isVisionUnsupportedError("Invalid parameter: expected a string for content"))
        assertFalse(AiAssistantClient.isVisionUnsupportedError("HTTP 429: rate limit exceeded"))
    }

    @Test
    fun aiRunResultTracksStepLimitFlag() {
        val limited = AiRunResult("已达上限", reachedStepLimit = true)
        assertTrue(limited.reachedStepLimit)
        val normal = AiRunResult("已完成")
        assertFalse(normal.reachedStepLimit)
    }

    @Test
    fun version064FormattedCleanly() {
        assertEquals("0.6.4-full", SiftkeepToolExecutor.formatAppVersion("0.6.4-full", isFull = true))
    }
}
