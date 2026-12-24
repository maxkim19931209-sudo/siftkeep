package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.DistillStyle
import com.bx.xiutanmu.core.ai.VideoFrameExtractor
import com.bx.xiutanmu.ui.mine.ComplianceNotices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.7.0 回归测试：智能抽帧时间点自适应、多帧防重数视觉 Prompt、三风格整理枚举、合规声明零高风险词。
 */
class Siftkeep070Test {

    @Test
    fun `整段视频均匀抽帧时间点按时长自适应`() {
        val short20s = VideoFrameExtractor.computeSampleTimestampsMs(20_000L)
        assertTrue(short20s.size in 5..10)
        assertTrue(short20s.zipWithNext().all { (a, b) -> b > a })

        val long3m = VideoFrameExtractor.computeSampleTimestampsMs(180_000L)
        assertTrue(long3m.size in 8..12)
        assertEquals("02:14", VideoFrameExtractor.formatStamp(134))
    }

    @Test
    fun `多帧视觉 Prompt 包含跨帧去重与不确定性约束`() {
        val multi = AiAssistantClient.buildVisionAntiDoubleCountPrompt(8)
        assertTrue(multi.contains("跨帧去重"))
        assertTrue(multi.contains("严禁把每一帧"))
        assertTrue(multi.contains("不确定性"))
    }

    @Test
    fun `支持学习要点、会议纪要与灵感速记三种整理风格`() {
        val labels = DistillStyle.entries.map { it.label }.toSet()
        assertEquals(setOf("学习要点", "会议纪要", "灵感速记"), labels)
    }

    @Test
    fun `合规声明不包含高风险违规宣传词`() {
        val allText = ComplianceNotices.SHORT_SUMMARY + "\n" +
            ComplianceNotices.FULL_CLAUSES.joinToString("\n") { it.first + it.second }
        val forbidden = listOf("嗅探", "抓取", "批量拉取", "去水印", "破解", "下载神器")
        for (word in forbidden) {
            assertFalse("合规文案不应包含：$word", allText.contains(word))
        }
        assertEquals(5, ComplianceNotices.FULL_CLAUSES.size)
    }
}
