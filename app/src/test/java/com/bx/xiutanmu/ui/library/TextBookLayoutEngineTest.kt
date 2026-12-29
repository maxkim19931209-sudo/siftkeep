package com.bx.xiutanmu.ui.library

import com.bx.xiutanmu.core.storage.BookChapter
import com.bx.xiutanmu.core.storage.MarkdownAutoFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBookLayoutEngineTest {

    @Test
    fun parsesLazyItemsAndComputesStableProgressAndChapterSwitching() {
        val md = MarkdownAutoFormatter.formatBookMarkdown(
            bookTitle = "大秦：我杀敌就能变强",
            chapters = listOf(
                BookChapter("第一章 启程", "https://example.com/book/1/1", "第一段内容。\n\n第二段内容。"),
                BookChapter("第二章 交锋", "https://example.com/book/1/2", "第三段内容。\n\n第四段内容。"),
                BookChapter("第三章 凯旋", "https://example.com/book/1/3", "第五段内容。\n\n第六段内容。"),
            ),
            updatedAtMs = 1_766_800_000_000L,
        )

        val (items, anchors) = TextBookLayoutEngine.parseItems(md)
        assertEquals(3, anchors.size)
        assertTrue(items.size >= 9)

        // 顶部起始严格为 0% 且第 1/3 章
        val start = TextBookLayoutEngine.computeProgress(0, items.size, anchors)
        assertEquals(0, start.percent)
        assertEquals(1, start.chapterNo)
        assertEquals(3, start.totalChapters)

        // 滚到第 2 章锚点位置时，章节号精准切换为第 2 章
        val ch2 = TextBookLayoutEngine.computeProgress(anchors[1].itemIndex, items.size, anchors)
        assertEquals(2, ch2.chapterNo)
        assertTrue(ch2.percent in 1..99)

        // 滚到末尾严格为 100% 且第 3 章
        val end = TextBookLayoutEngine.computeProgress(items.size - 1, items.size, anchors)
        assertEquals(100, end.percent)
        assertEquals(3, end.chapterNo)

        // 百分比恢复位置反算稳定
        assertEquals(0, TextBookLayoutEngine.itemIndexForPercent(0, items.size))
        assertEquals(items.size - 1, TextBookLayoutEngine.itemIndexForPercent(100, items.size))
    }

    @Test
    fun twentyChaptersCountMatchesExactlyBetweenFormatterCardAndReaderToc() {
        val chapters = (1..20).map { i ->
            BookChapter(
                title = "## 第${i}章 剑道宗师$i",
                sourceUrl = "https://m.qimao.com/shuku/219040/?hasNavBar=false&full_screen=3",
                body = "第${i}章正文第一段，剑意初成。\n\n第二段，破境而出，数值编号 $i。",
            )
        }
        val md = MarkdownAutoFormatter.formatBookMarkdown("极道剑尊", chapters, 1_766_800_000_000L)
        val formatterCount = MarkdownAutoFormatter.extractChapterCount(md)
        val (_, readerAnchors) = TextBookLayoutEngine.parseItems(md)
        val txtToc = com.bx.xiutanmu.core.storage.TxtBookReaderSupport.extractChapterToc(md)

        assertEquals(20, formatterCount)
        assertEquals(20, readerAnchors.size)
        assertEquals(20, txtToc.size)
        // 无重复嵌套的 `##` 标题
        assertTrue(readerAnchors.none { it.title.startsWith("#") })
    }

    @Test
    fun resolvesChineseSubheadingsConsistentlyEvenWithoutMarkdownPrefix() {
        val rawDoc = """
            # 关于住宿业发展的说明

            前言简介段落。

            （一）出台背景

            我市住宿业近年来保持稳步增长，需进一步规范服务标准。

            ## （二）起草过程

            起草组先后调研了十二家重点单位，广泛听取了行业协会意见。

            一、总体要求

            坚持本地优先、简洁透明的原则推进落地。
        """.trimIndent()

        val (items, anchors) = TextBookLayoutEngine.parseItems(rawDoc)

        val introIdx = items.indexOfFirst { it is ReaderItem.Paragraph && it.text.contains("前言简介") }
        val bgParaIdx = items.indexOfFirst { it is ReaderItem.Paragraph && it.text.contains("我市住宿业") }
        val draftParaIdx = items.indexOfFirst { it is ReaderItem.Paragraph && it.text.contains("起草组先后") }
        val reqParaIdx = items.indexOfFirst { it is ReaderItem.Paragraph && it.text.contains("坚持本地优先") }

        // 无上级小标题时返回空（不误取全文 H1）
        assertEquals("", TextBookLayoutEngine.resolveSectionTitle(items, anchors, introIdx))
        // 纯段落形态的「（一）出台背景」也能一致回溯
        assertEquals("（一）出台背景", TextBookLayoutEngine.resolveSectionTitle(items, anchors, bgParaIdx))
        // 标准 ## 形态的「（二）起草过程」一致回溯
        assertEquals("（二）起草过程", TextBookLayoutEngine.resolveSectionTitle(items, anchors, draftParaIdx))
        // 纯段落形态的「一、总体要求」也能一致回溯
        assertEquals("一、总体要求", TextBookLayoutEngine.resolveSectionTitle(items, anchors, reqParaIdx))

        // 叙述长句即使包含序号特征也不误判为小标题
        assertTrue(TextBookLayoutEngine.isInlineHeadingText("（一）出台背景"))
        assertTrue(TextBookLayoutEngine.isInlineHeadingText("一、总体要求"))
        assertTrue(!TextBookLayoutEngine.isInlineHeadingText("（一）近年来我市住宿业稳步增长，服务质量持续提升。"))
    }
}
