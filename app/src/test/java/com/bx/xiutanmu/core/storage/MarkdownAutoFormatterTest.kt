package com.bx.xiutanmu.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownAutoFormatterTest {

    @Test
    fun cleansIndentsCompressesBlankLinesFiltersNoiseAndFormatsLinks() {
        val raw = """
            　　第一段正文内容，保留原话和人名林清远。   



            　　第二段继续推进剧情。
            投诉
            立即领取
            返回顶部
            [https://example.com/a](https://example.com/a)
        """.trimIndent()

        val formatted = MarkdownAutoFormatter.formatSingleArticle(
            title = "## 示例文章",
            sourceUrl = "https://example.com/a",
            rawBody = raw,
            savedAtMs = 1_766_800_000_000L,
        )

        assertTrue(formatted.startsWith("# 示例文章\n\n- 原文链接：https://example.com/a\n"))
        assertFalse(formatted.contains("[https://example.com/a](https://example.com/a)"))
        assertFalse(formatted.contains("　　"))
        assertFalse(formatted.contains("\n投诉\n"))
        assertFalse(formatted.contains("立即领取"))
        assertFalse(formatted.contains("返回顶部"))
        assertFalse(formatted.contains("\n\n\n"))
        assertTrue(formatted.contains("第一段正文内容，保留原话和人名林清远。\n\n第二段继续推进剧情。"))
    }

    @Test
    fun appendsBookChaptersDeduplicatesByUrlAndMaintainsTopToc() {
        val ch1 = BookChapter(
            title = "第一章 初遇",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1001.html",
            body = "第一段。\n\n第二段。",
        )
        val initial = MarkdownAutoFormatter.formatBookMarkdown("示例长篇", listOf(ch1), 1_766_800_000_000L)
        assertEquals(1, MarkdownAutoFormatter.extractChapterCount(initial))
        // 仅 1 章时不生成多余目录
        assertFalse(initial.contains("## 目录"))

        // 重复追加同一 URL 不应增加章节
        val dup = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "示例长篇", ch1)
        assertTrue(dup.alreadyExists)
        assertEquals(1, dup.chapterCount)

        // 追加第 2 章后自动维护顶部标准 Markdown 锚点目录
        val ch2 = BookChapter(
            title = "第二章 夜雨",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            body = "雨声渐密。\n\n灯光未熄。",
        )
        val appended = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "示例长篇", ch2)
        assertFalse(appended.alreadyExists)
        assertEquals(2, appended.chapterCount)
        assertEquals(2, MarkdownAutoFormatter.extractChapterCount(appended.markdown))
        assertTrue(appended.markdown.contains("## 目录"))
        assertTrue(appended.markdown.contains("- [第一章 初遇](#第一章-初遇)"))
        assertTrue(appended.markdown.contains("- [第二章 夜雨](#第二章-夜雨)"))
        assertTrue(appended.markdown.contains("## 第二章 夜雨"))
    }

    @Test
    fun cleanPreviewLinksStripsDuplicateMarkdownUrls() {
        val legacy = "> 原文链接：[https://h5.17k.com/chapter/3448211/1.html](https://h5.17k.com/chapter/3448211/1.html)"
        val cleaned = MarkdownAutoFormatter.cleanPreviewLinks(legacy)
        assertEquals("> 原文链接：https://h5.17k.com/chapter/3448211/1.html", cleaned)

        val anchor = "- [第一章 费钱](#第一章-费钱)"
        assertEquals("- 第一章 费钱", MarkdownAutoFormatter.cleanPreviewLinks(anchor))
    }

    @Test
    fun cleanPreviewMarkdownHidesDuplicateTocAndStripsAnchors() {
        val md = MarkdownAutoFormatter.formatBookMarkdown(
            bookTitle = "偷欢",
            chapters = listOf(
                BookChapter("第一章 费钱", "https://h5.17k.com/chapter/3448211/1.html", "正文一。"),
                BookChapter("第二章 夜雨", "https://h5.17k.com/chapter/3448211/2.html", "正文二。"),
            ),
            updatedAtMs = 1_766_800_000_000L,
        )
        val preview = MarkdownAutoFormatter.cleanPreviewMarkdown(md, hideTocSection = true)
        assertFalse(preview.contains("## 目录"))
        assertFalse(preview.contains("](#"))
        assertTrue(preview.contains("## 第一章 费钱"))
        assertTrue(preview.contains("## 第二章 夜雨"))
    }

    @Test
    fun blocksDuplicateBodyAcrossDifferentUrlsAndStripsLeadingRepeatedTitle() {
        val ch1 = BookChapter(
            title = "第一章 伐魏",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1001.html",
            // 正文第一行故意重复章节标题
            body = "第一章 伐魏\n\n大秦铁骑整装待发，旗帜猎猎作响。",
        )
        val initial = MarkdownAutoFormatter.formatBookMarkdown("大秦：我杀敌就能变强", listOf(ch1), 1_766_800_000_000L)
        // 章首重复标题已被自动剔除（正文不再紧跟一行相同的「第一章 伐魏」）
        val occurrences = Regex("""第一章 伐魏""").findAll(initial).count()
        assertEquals(1, occurrences)

        // 模拟 SPA URL 已变但 DOM 正文未刷新：不同 URL 但正文完全相同，禁止重复追加
        val staleSpaChapter = BookChapter(
            title = "第二章 新URL但旧正文",
            sourceUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            body = "大秦铁骑整装待发，旗帜猎猎作响。",
        )
        val res = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "大秦：我杀敌就能变强", staleSpaChapter)
        assertTrue(res.alreadyExists)
        assertTrue(res.isDuplicateBody)
        assertEquals(1, res.chapterCount)
    }

    @Test
    fun singleUrlReaderAppendsDifferentBodyAndBlocksIdenticalBody() {
        val sharedUrl = "https://m.qimao.com/shuku/1655407/?hasNavBar=false&full_screen=3"
        val ch1 = BookChapter(
            title = "第一章 初入宗门",
            sourceUrl = sharedUrl,
            body = "山门外云雾缭绕，少年背着旧行囊拾级而上。",
        )
        val initial = MarkdownAutoFormatter.formatBookMarkdown("示例仙侠", listOf(ch1), 1_766_800_000_000L)

        // 1. 同一 URL + 不同正文指纹（典型单 URL SPA 如 m.qimao.com 翻到第 4 章）-> 正常追加为 2 章
        val ch4 = BookChapter(
            title = "第四章 剑鸣山谷",
            sourceUrl = sharedUrl,
            body = "清晨剑气破雾，试剑石上留下一道深痕。",
        )
        val appended = MarkdownAutoFormatter.appendChapterIfAbsent(initial, "示例仙侠", ch4, 1_766_800_010_000L)
        assertFalse(appended.alreadyExists)
        assertEquals(2, appended.chapterCount)
        assertTrue(appended.markdown.contains("## 第一章 初入宗门"))
        assertTrue(appended.markdown.contains("## 第四章 剑鸣山谷"))

        // 2. 同一 URL + 相同正文指纹 -> 拦截重复（isDuplicateBody = false 表示同一章已收过）
        val dupSameUrl = MarkdownAutoFormatter.appendChapterIfAbsent(appended.markdown, "示例仙侠", ch4)
        assertTrue(dupSameUrl.alreadyExists)
        assertFalse(dupSameUrl.isDuplicateBody)
        assertEquals(2, dupSameUrl.chapterCount)
    }

    @Test
    fun qimaoMultiChapterSplitDedupsRepeatedChapter1CleansNoiseAndSyncsSidecarToc() {
        val url = "https://m.qimao.com/shuku/12647139/?hasNavBar=false&full_screen=3"
        val rawQimaoBlob = """
            作品评分
            9.4分
            正在阅读
            12.3万人阅读
            累计人气
            更新字数
            128.5万字
            作品简介
            下载【七猫免费小说】
            下载并打开七猫免费小说App
            取消
            去阅读
            第1章 三个不够，我要五个
            殿中烛火摇曳，陆沉抬头望向高台，语气平静却字字铿锵，说出的条件令满座皆惊，众人纷纷侧目低声议论起来。
            第2章 暗流涌动
            夜雨打湿长街青石，府中暗卫悄然回报城外动静，一场围绕王位的较量已经悄然拉开了序幕。
        """.trimIndent()

        val split = MarkdownAutoFormatter.splitMultiChapterBody("让你当个替身，你咋君临天下", url, rawQimaoBlob)
        assertEquals(2, split.size)
        assertEquals("第1章 三个不够，我要五个", split[0].title)
        assertEquals("第2章 暗流涌动", split[1].title)

        val now = 1_766_800_000_000L
        val bookMd = MarkdownAutoFormatter.formatBookMarkdown("让你当个替身，你咋君临天下", split, now)
        assertFalse(bookMd.contains("作品评分"))
        assertFalse(bookMd.contains("下载【七猫免费小说】"))
        assertFalse(bookMd.contains("\uE615"))
        assertEquals(2, MarkdownAutoFormatter.extractChapterCount(bookMd))

        // 1. 再次传入纯目录列表（第2～50章）必须被拦截跳过
        val catalogNoise = (2..15).joinToString("\n") { "第${it}章 章节名$it" }
        assertTrue(MarkdownAutoFormatter.isCatalogOrIntroOnly(catalogNoise))

        // 2. 再次传入重复的第1章（哪怕正文稍有不同或章号写成「第一章」），严格按章号/标题去重拦截
        val dupCh1 = BookChapter(
            title = "第一章 三个不够，我要五个",
            sourceUrl = url,
            body = "殿中烛火摇曳，陆沉抬头望向高台，语气平静却字字铿锵，说出的条件令满座皆惊，众人纷纷侧目低声议论起来。",
        )
        val afterDup = MarkdownAutoFormatter.appendChapterIfAbsent(bookMd, "让你当个替身，你咋君临天下", dupCh1, now + 1000L)
        assertTrue(afterDup.alreadyExists)
        assertEquals(2, afterDup.chapterCount)

        // 3. 验证 .md 与 .meta.md 章数、完整章节目录与时间戳严格一致
        val parsedChapters = MarkdownAutoFormatter.parseBookChapters(bookMd)
        val metaMd = SidecarMetadataWriter.renderMetaMarkdown(
            SidecarMetaDocument(
                sourceFileName = "让你当个替身，你咋君临天下.md",
                sourceUrl = url,
                sourceKey = "web_qimao.com",
                oneLiner = "《让你当个替身，你咋君临天下》已收 ${parsedChapters.size} 章",
                bullets = parsedChapters.mapIndexed { idx, c -> "${idx + 1}. ${c.title}" },
                updatedAtMs = now,
            ),
        )
        assertTrue(metaMd.contains("已收 2 章"))
        assertTrue(metaMd.contains("- 1. 第1章 三个不够，我要五个"))
        assertTrue(metaMd.contains("- 2. 第2章 暗流涌动"))
    }

    @Test
    fun sortsOutOfOrderChaptersAscendingFiltersBookIntroAndSyncsSidecarSnapshot() {
        val url = "https://m.qimao.com/shuku/12647139/?hasNavBar=false&full_screen=3"
        val now = 1_766_800_123_000L
        val unordered = listOf(
            // 简介节点（标题为书名、无章号）应被过滤
            BookChapter("让你当个替身，你咋君临天下", url, "这是一段书本简介内容，介绍主角穿越成替身的故事。"),
            BookChapter("第5章 破局", url, "第五章正文内容，局势逆转。"),
            BookChapter("序章 缘起", url, "序章正文内容，一切从那夜开始。"),
            BookChapter("第1章 三个不够，我要五个", url, "第一章正文内容，大殿之上。"),
            BookChapter("第6章 登临", url, "第六章正文内容，剑指苍穹。"),
            BookChapter("第3章 暗流", url, "第三章正文内容，夜雨长街。"),
        )
        val bookMd = MarkdownAutoFormatter.formatBookMarkdown("让你当个替身，你咋君临天下", unordered, now)
        val parsed = MarkdownAutoFormatter.parseBookChapters(bookMd)
        assertEquals(5, parsed.size)
        // 无章号序章排最前，有章号严格升序（1 -> 3 -> 5 -> 6），简介已被过滤
        assertEquals(
            listOf("序章 缘起", "第1章 三个不够，我要五个", "第3章 暗流", "第5章 破局", "第6章 登临"),
            parsed.map { it.title },
        )

        // 使用同一快照同步生成 .meta.md，章数、时间戳、目录完全一致
        val metaMd = SidecarMetadataWriter.renderMetaMarkdown(
            SidecarMetaDocument(
                sourceFileName = "让你当个替身，你咋君临天下.md",
                sourceUrl = url,
                oneLiner = "《让你当个替身，你咋君临天下》已收 ${parsed.size} 章",
                bullets = parsed.mapIndexed { i, c -> "${i + 1}. ${c.title}" },
                updatedAtMs = now,
            ),
        )
        assertTrue(metaMd.contains("已收 5 章"))
        assertTrue(metaMd.contains("- 3. 第3章 暗流"))
        assertTrue(metaMd.contains("- 5. 第6章 登临"))
    }

    @Test
    fun canonicalBookTitlePreservesExistingH1AndNeverOverwritesWithChapterHeading() {
        val existingMd = MarkdownAutoFormatter.formatBookMarkdown(
            bookTitle = "一介布衣",
            chapters = listOf(
                BookChapter("第一章 初入京城", "https://h5.17k.com/chapter/3448211/43892845.html", "少年背着书箱走进长安城门，街巷喧嚣。"),
            ),
            updatedAtMs = 1_766_800_000_000L,
        )
        // 模拟第 7 章网页标题被提取成单章名「第七章 千古第一骈文」
        val canonical = MarkdownAutoFormatter.resolveCanonicalBookTitle(
            existingMarkdown = existingMd,
            existingFileName = "一介布衣.md",
            fallbackBookTitle = "第七章 千古第一骈文",
        )
        assertEquals("一介布衣", canonical)

        val appended = MarkdownAutoFormatter.appendChapterIfAbsent(
            existingMarkdown = existingMd,
            bookTitle = canonical,
            newChapter = BookChapter(
                title = "第七章 千古第一骈文",
                sourceUrl = "https://h5.17k.com/chapter/3448211/43927885.html",
                body = "落霞与孤鹜齐飞，秋水共长天一色，满堂宾客无不拍案叫绝。",
            ),
            updatedAtMs = 1_766_800_050_000L,
        )
        assertFalse(appended.alreadyExists)
        assertTrue(appended.markdown.startsWith("# 一介布衣\n"))
        assertFalse(appended.markdown.startsWith("# 第七章"))
    }
}
