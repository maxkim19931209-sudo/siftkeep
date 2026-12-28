package com.bx.xiutanmu.core.ai

import androidx.compose.ui.graphics.Color
import com.bx.xiutanmu.ui.library.buildInlineCodeAnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStudioStepCardTest {

    @Test
    fun stripsFillerChatterAndTrimsAtCompleteSentenceBoundary() {
        val raw = "大家好欢迎来到本期教程。首先把锅烧热倒入花生油。接着下葱姜蒜爆香。别忘了点赞关注收藏，评论区告诉我你的看法，下期再见！"
        val result = MediaStudioEngine.trimToSentenceBoundary(raw, maxChars = 120)

        assertFalse(result.contains("欢迎来到"))
        assertFalse(result.contains("点赞"))
        assertFalse(result.contains("评论区"))
        assertFalse(result.contains("下期再见"))
        assertTrue(result.contains("首先把锅烧热倒入花生油。"))
        assertTrue(result.endsWith("。"))
    }

    @Test
    fun applyAiPolishedJsonUpdatesShortTitleAndCaptionSafely() {
        val offline = listOf(
            StepCardEntry(stepNo = 1, timeSec = 21, caption = "首先打开设置页面。"),
            StepCardEntry(stepNo = 2, timeSec = 65, caption = "然后选择授权目录。"),
        )
        val aiReply = """
            ```json
            [
              {"stepNo": 1, "shortTitle": "打开设置入口", "caption": "先点击右上角齿轮进入设置页。"},
              {"stepNo": 2, "shortTitle": "授权本地目录", "caption": "再通过系统目录选择器授权保存位置。"}
            ]
            ```
        """.trimIndent()

        val polished = MediaStudioEngine.applyAiPolishedJson(offline, aiReply)
        assertEquals("打开设置入口", polished[0].shortTitle)
        assertEquals("先点击右上角齿轮进入设置页。", polished[0].caption)
        assertEquals("授权本地目录", polished[1].shortTitle)

        val md = MediaStudioEngine.exportStepCardMarkdown("演示视频.mp4", polished)
        assertTrue(md.contains("## 步骤 1：打开设置入口 · `00:21`"))
    }

    @Test
    fun inlineCodeRendererRemovesRawBackticksAndStylesTimestamp() {
        val styled = buildInlineCodeAnnotatedString("步骤 1 · `00:21`", Color.LightGray, Color.Black)
        assertFalse(styled.text.contains("`"))
        assertTrue(styled.text.contains("00:21"))
        assertEquals(1, styled.spanStyles.size)
        val tsAnns = styled.getStringAnnotations("ts", 0, styled.length)
        assertEquals(1, tsAnns.size)
        assertEquals("21", tsAnns.first().item)
    }

    @Test
    fun recent24hContextBlockIncludesOnlyActiveRecentRecords() {
        val now = 1_800_000_000_000L
        val recs = listOf(
            com.bx.xiutanmu.core.database.DownloadEntity(
                id = 1L, url = "", fileName = "今天新收文章.md", mimeType = "text/markdown",
                kind = "DOCUMENT", status = "DONE", tag = "效率", createdAt = now - 3600_000L,
            ),
            com.bx.xiutanmu.core.database.DownloadEntity(
                id = 2L, url = "", fileName = "已进回收站.md", mimeType = "text/markdown",
                kind = "DOCUMENT", status = "DONE", deletedAtMs = now - 1000L, createdAt = now - 1800_000L,
            ),
            com.bx.xiutanmu.core.database.DownloadEntity(
                id = 3L, url = "", fileName = "三天前的旧文.md", mimeType = "text/markdown",
                kind = "DOCUMENT", status = "DONE", createdAt = now - 72L * 3600_000L,
            ),
        )
        val block = CompanionGreetingEngine.buildRecent24hContextBlock(recs, nowMs = now, isEn = false)
        assertTrue(block.contains("今天新收文章"))
        assertTrue(block.contains("#效率"))
        assertFalse(block.contains("已进回收站"))
        assertFalse(block.contains("三天前的旧文"))
    }

    @Test
    fun fillerStripNeverWipesOutUnpunctuatedContentAndHandlesPlainTranscriptOrEmpty() {
        // 1. 无标点长句里含“关注/分享”字样绝不能被洗空
        val unpunctuated = "今天重点关注一下本地文件整理的核心原理并分享三个实用技巧"
        val kept = MediaStudioEngine.trimToSentenceBoundary(unpunctuated, maxChars = 180)
        assertTrue(kept.contains("本地文件整理"))

        // 2. 纯文本无 [MM:SS] 时间戳转写稿也能均分给各步骤，绝不变成占位符
        val plainTranscript = "第一步先打开系统设置页面。第二步选择需要授权的文件夹。第三步确认保存并回到首页。"
        val steps = MediaStudioEngine.alignFramesWithTranscript(listOf(5, 20, 45), plainTranscript)
        assertEquals(3, steps.size)
        assertTrue(steps.all { it.caption.isNotBlank() && !it.caption.contains("关键画面节点") })

        // 3. 确实无字幕时导出明确提示，不重复空洞占位符
        val noSubSteps = MediaStudioEngine.alignFramesWithTranscript(listOf(10, 30), "")
        val md = MediaStudioEngine.exportStepCardMarkdown("无声演示.mp4", noSubSteps)
        assertTrue(md.contains("未检测到字幕，仅按关键帧提取"))
        assertFalse(md.contains("关键画面节点"))
    }

    @Test
    fun markdownRendererFormatsBoldAndBlockquoteCleanly() {
        val styled = buildInlineCodeAnnotatedString("1. **陆停渊的人的边界**：见 `00:21`", Color.LightGray, Color.Black)
        assertFalse(styled.text.contains("**"))
        assertFalse(styled.text.contains("`"))
        assertTrue(styled.text.contains("陆停渊的人的边界"))
        assertTrue(styled.spanStyles.any { it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold })
        assertEquals("21", styled.getStringAnnotations("ts", 0, styled.length).first().item)

        val (items, _) = com.bx.xiutanmu.ui.library.TextBookLayoutEngine.parseItems(
            "# 标题\n\n> 未检测到字幕，仅按关键帧提取\n\n普通正文段落",
        )
        val quotes = items.filterIsInstance<com.bx.xiutanmu.ui.library.ReaderItem.Quote>()
        assertEquals(1, quotes.size)
        assertEquals("未检测到字幕，仅按关键帧提取", quotes.first().text)
        assertFalse(quotes.first().text.startsWith(">"))
    }
}
