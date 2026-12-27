package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserSaveBridgeTest {

    @Test
    fun normalizeWebSourceKeyStripsProtocolPortPathWwwAndLowercases() {
        assertEquals(
            "web_example.com",
            BrowserSaveBridge.normalizeWebSourceKey("HTTPS://WWW.Example.COM:8443/article/123?ref=top#s1"),
        )
        assertEquals(
            "web_zhihu.com",
            BrowserSaveBridge.normalizeWebSourceKey("https://www.zhihu.com/question/12345"),
        )
        assertEquals(
            "web_sub.github.io",
            BrowserSaveBridge.normalizeWebSourceKey("http://sub.github.io:80/docs/"),
        )
    }

    @Test
    fun normalizeWebSourceKeyFallsBackToUnknownWebForInvalidOrFileSchemes() {
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("file:///sdcard/Download/test.html"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("about:blank"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("javascript:void(0)"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey("not a valid url"))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey(""))
        assertEquals("unknown_web", BrowserSaveBridge.normalizeWebSourceKey(null))
    }

    @Test
    fun buildCleanArticleMarkdownPreservesOriginalUrlAndNormalizesWhitespace() {
        val md = BrowserSaveBridge.buildCleanArticleMarkdown(
            title = "本地优先工具的价值",
            sourceUrl = "https://www.example.com/post/1",
            bodyText = "第一段内容。   \r\n\r\n\r\n\r\n第二段内容。",
            savedAtMs = 1_766_800_000_000L,
        )
        assertTrue(md.startsWith("# 本地优先工具的价值\n"))
        assertTrue(md.contains("- 原文链接：https://www.example.com/post/1"))
        assertFalse(md.contains("[https://www.example.com/post/1](https://www.example.com/post/1)"))
        assertTrue(md.contains("第一段内容。\n\n第二段内容。"))
        assertFalse(md.contains("\n\n\n"))
    }

    @Test
    fun receiptsUseWarmToneAndAvoidRawStackTraces() {
        val okZh = BrowserSaveBridge.buildSuccessReceipt("来源/zhihu.com", isEnglish = false)
        assertTrue(okZh.contains("来源/zhihu.com"))
        assertTrue(okZh.contains("断网"))

        val failZh = BrowserSaveBridge.buildFailureReceipt(IllegalStateException("NullPointerException at foo"), isEnglish = false)
        assertFalse(failZh.contains("NullPointerException"))
        assertTrue(failZh.contains("原文件没有受影响"))
    }

    @Test
    fun migration9To10AddsReadProgressAndOfflineColumns() {
        val migration = AppDatabase.MIGRATION_9_10
        assertEquals(9, migration.startVersion)
        assertEquals(10, migration.endVersion)

        val executedSql = mutableListOf<String>()
        val proxyDb = java.lang.reflect.Proxy.newProxyInstance(
            androidx.sqlite.db.SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(androidx.sqlite.db.SupportSQLiteDatabase::class.java),
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty()) {
                executedSql += args[0].toString()
            }
            null
        } as androidx.sqlite.db.SupportSQLiteDatabase

        migration.migrate(proxyDb)
        assertEquals(2, executedSql.size)
        assertTrue(executedSql.any { it.contains("readProgressPercent") && it.contains("DEFAULT 0") })
        assertTrue(executedSql.any { it.contains("isOfflineAvailable") && it.contains("DEFAULT 0") })
    }

    @Test
    fun rejectsEmptyOrTooShortArticleBody() {
        assertFalse(BrowserSaveBridge.isEffectiveArticleBody(""))
        assertFalse(BrowserSaveBridge.isEffectiveArticleBody("   \n\t  "))
        assertFalse(BrowserSaveBridge.isEffectiveArticleBody("首页 返回 目录"))
        assertTrue(
            BrowserSaveBridge.isEffectiveArticleBody(
                "夜雨敲打着窗棂，书房里只剩一盏昏黄的台灯还亮着，桌上摊开着一页未写完的信。",
            ),
        )
    }

    @Test
    fun buildArticleFileStemCombinesChapterH1AndBookTitleToAvoidDuplicates() {
        val ch1 = BrowserSaveBridge.buildArticleFileStem(
            pageTitle = "《示例小说》作者著-测试小说网",
            headingH1 = "第一章 初遇",
            sourceUrl = "https://h5.17k.com/chapter/1",
        )
        val ch2 = BrowserSaveBridge.buildArticleFileStem(
            pageTitle = "《示例小说》作者著-测试小说网",
            headingH1 = "第二章 重逢",
            sourceUrl = "https://h5.17k.com/chapter/2",
        )
        assertTrue(ch1.contains("第一章 初遇"))
        assertTrue(ch2.contains("第二章 重逢"))
        assertFalse(ch1 == ch2)

        // 当页面标题已包含 h1 时不重复拼接
        val noDup = BrowserSaveBridge.buildArticleFileStem(
            pageTitle = "第一章 初遇 - 《示例小说》",
            headingH1 = "第一章 初遇",
            sourceUrl = "https://h5.17k.com/chapter/1",
        )
        assertEquals("第一章 初遇 - 《示例小说》", noDup)
    }

    @Test
    fun detectBookIdentityGroupsSameBookAndKeepsDifferentBooksSeparate() {
        val bookACh1 = BrowserSaveBridge.detectBookIdentity(
            rawUrl = "https://h5.17k.com/chapter/3448211/50001.html",
            pageTitle = "《示例长篇》作者著-17K小说网",
            headingH1 = "第一章 初遇",
        )
        val bookACh2 = BrowserSaveBridge.detectBookIdentity(
            rawUrl = "https://h5.17k.com/chapter/3448211/50002.html",
            pageTitle = "《示例长篇》作者著-17K小说网",
            headingH1 = "第二章 重逢",
        )
        val bookBCh1 = BrowserSaveBridge.detectBookIdentity(
            rawUrl = "https://h5.17k.com/chapter/9999999/10001.html",
            pageTitle = "《另一本书》作者著-17K小说网",
            headingH1 = "第一章 启程",
        )
        assertTrue(bookACh1 != null && bookACh2 != null && bookBCh1 != null)
        assertEquals(bookACh1!!.bookKey, bookACh2!!.bookKey)
        assertEquals("示例长篇", bookACh1.bookTitle)
        assertFalse(bookACh1.bookKey == bookBCh1!!.bookKey)

        // 普通单篇文章无同书特征，保持独立落盘
        val plainArticle = BrowserSaveBridge.detectBookIdentity(
            rawUrl = "https://example.com/posts/local-first-notes",
            pageTitle = "本地优先工具的设计思考",
            headingH1 = "本地优先工具的设计思考",
        )
        assertEquals(null, plainArticle)
    }

    @Test
    fun directBookDownloadMatchesOnlyTxtEpubMd() {
        assertTrue(BrowserSaveBridge.isDirectBookDownload("https://example.com/dl/book.txt", "text/plain", "book.txt"))
        assertTrue(BrowserSaveBridge.isDirectBookDownload("https://example.com/dl/book.epub", "application/epub+zip", "book.epub"))
        assertTrue(BrowserSaveBridge.isDirectBookDownload("https://example.com/dl/notes.md", "text/markdown", "notes.md"))
        assertFalse(BrowserSaveBridge.isDirectBookDownload("https://example.com/dl/video.mp4", "video/mp4", "video.mp4"))
        assertFalse(BrowserSaveBridge.isDirectBookDownload("https://example.com/dl/app.apk", "application/vnd.android.package-archive", "app.apk"))
    }

    @Test
    fun resolveChapterTitlePrefersBodyFirstLineOverSiteTitle() {
        val identity = BrowserSaveBridge.detectBookIdentity(
            rawUrl = "https://h5.17k.com/chapter/3448211/51234.html",
            pageTitle = "《偷欢》白知书著-17K小说网",
            headingH1 = "《偷欢》白知书著-17K小说网",
            bodyText = "第一章 费钱\n\n夜色刚落，巷口那家小店还亮着暖黄的灯。",
        )
        assertTrue(identity != null)
        assertEquals("偷欢", identity!!.bookTitle)
        assertEquals("第一章 费钱", identity.chapterTitle)
    }

    @Test
    fun autoAppendGateChecksEnabledMinCharsFingerprintAndAppendsCleanly() {
        val longBodyCh1 = "秦军先锋沿着官道疾行，马蹄声震得碎石轻颤。".repeat(15)
        val longBodyCh2 = "夜幕降临，咸阳城头灯火如星，捷报快马穿过城门。".repeat(15)
        val existingMd = MarkdownAutoFormatter.formatBookMarkdown(
            bookTitle = "大秦：我杀敌就能变强",
            chapters = listOf(
                BookChapter("第一章 伐魏", "https://h5.17k.com/chapter/3448211/1001.html", longBodyCh1),
            ),
            updatedAtMs = 1_766_800_000_000L,
        )

        // 1. 未开启 autoAppendEnabled 绝不触发
        val disabled = BrowserSaveBridge.evaluateAutoAppendCandidate(
            autoAppendEnabled = false,
            existingMarkdown = existingMd,
            bookTitle = "大秦：我杀敌就能变强",
            chapterTitle = "第二章 捷报",
            chapterUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            bodyText = longBodyCh2,
        )
        assertFalse(disabled.shouldAppend)
        assertEquals("disabled", disabled.reason)

        // 2. 字数不足 200 字（如目录页、付费墙短提示）不触发
        val tooShort = BrowserSaveBridge.evaluateAutoAppendCandidate(
            autoAppendEnabled = true,
            existingMarkdown = existingMd,
            bookTitle = "大秦：我杀敌就能变强",
            chapterTitle = "第二章 捷报",
            chapterUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            bodyText = "请登录后继续阅读本章完整内容。",
        )
        assertFalse(tooShort.shouldAppend)
        assertEquals("body_too_short", tooShort.reason)

        // 3. SPA DOM 未刷新（不同 URL 但正文 SHA-256 指纹相同）不触发
        val staleDom = BrowserSaveBridge.evaluateAutoAppendCandidate(
            autoAppendEnabled = true,
            existingMarkdown = existingMd,
            bookTitle = "大秦：我杀敌就能变强",
            chapterTitle = "第二章 捷报",
            chapterUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            bodyText = longBodyCh1,
        )
        assertFalse(staleDom.shouldAppend)
        assertEquals("duplicate_body", staleDom.reason)

        // 4. 新章节满足全部条件，自动追加成功并更新目录
        val ok = BrowserSaveBridge.evaluateAutoAppendCandidate(
            autoAppendEnabled = true,
            existingMarkdown = existingMd,
            bookTitle = "大秦：我杀敌就能变强",
            chapterTitle = "第二章 捷报",
            chapterUrl = "https://h5.17k.com/chapter/3448211/1002.html",
            bodyText = longBodyCh2,
        )
        assertTrue(ok.shouldAppend)
        assertEquals("ok", ok.reason)
        assertEquals(2, ok.appendResult?.chapterCount)
        assertTrue(ok.appendResult?.markdown?.contains("## 第二章 捷报") == true)
    }

    @Test
    fun selectActiveVisibleContainerPrefersViewportActiveChapterOverCachedFirstChapter() {
        // 模拟 m.zongheng.com 滑屏缓存多章：第 1 章已滑出视口上方，第 13 章正处于视口中心
        val ch1CachedAbove = VisibleContainerCandidate(
            id = "ch1",
            chapterTitle = "第一章 启程",
            body = "第一章历史缓存正文内容……",
            top = -1800f,
            bottom = -200f,
            width = 360f,
            visible = true,
            containsViewportCenter = false,
        )
        val ch12Hidden = VisibleContainerCandidate(
            id = "ch12",
            chapterTitle = "第十二章 暗流",
            body = "隐藏节点正文……",
            top = 0f,
            bottom = 600f,
            width = 360f,
            visible = false,
            containsViewportCenter = false,
        )
        val ch13Active = VisibleContainerCandidate(
            id = "ch13",
            chapterTitle = "第十三章 破局",
            body = "第十三章当前正在阅读的正文内容……",
            top = 40f,
            bottom = 780f,
            width = 360f,
            visible = true,
            containsViewportCenter = true,
        )

        val picked = BrowserSaveBridge.selectActiveVisibleContainer(
            candidates = listOf(ch1CachedAbove, ch12Hidden, ch13Active),
            viewportHeight = 800f,
        )
        assertTrue(picked != null)
        assertEquals("ch13", picked!!.id)
        assertEquals("第十三章 破局", picked.chapterTitle)
    }

    @Test
    fun spaAutoAppendTriggerDetectsTitleOrUrlSignatureChangeOnlyWhenEnabled() {
        val sigCh1 = "https://m.zongheng.com/chapter/100/1|0|第一章 启程|秦军先锋"
        val sigCh13 = "https://m.zongheng.com/chapter/100/13|1|第十三章 破局|咸阳城头"

        // 未开启不触发
        assertFalse(BrowserSaveBridge.shouldTriggerSpaAutoAppend(sigCh1, sigCh13, autoAppendEnabled = false))
        // 签名未变不触发
        assertFalse(BrowserSaveBridge.shouldTriggerSpaAutoAppend(sigCh1, sigCh1, autoAppendEnabled = true))
        // 章节标题或 URL 变化且已开启，触发检查
        assertTrue(BrowserSaveBridge.shouldTriggerSpaAutoAppend(sigCh1, sigCh13, autoAppendEnabled = true))
    }

    @Test
    fun normalizesMobileSubdomainsAndRejectsPureSiteNames() {
        assertEquals(
            "web_qimao.com",
            BrowserSaveBridge.normalizeWebSourceKey("https://m.qimao.com/shuku/1655407/?hasNavBar=false"),
        )
        assertEquals(
            "web_qimao.com",
            BrowserSaveBridge.normalizeWebSourceKey("https://www.qimao.com/shuku/1655407/"),
        )
        assertEquals(
            "web_qimao.com",
            BrowserSaveBridge.normalizeWebSourceKey("https://wap.qimao.com/shuku/1655407/"),
        )
        assertEquals("", BrowserSaveBridge.extractCleanBookTitle("七猫中文网"))
        assertEquals("", BrowserSaveBridge.extractCleanBookTitle("纵横中文网"))
    }

    @Test
    fun chapterCountUpdatesBroadcastRefreshesTopCapsuleImmediately() {
        BrowserSaveBridge.emitChapterCountUpdate(
            bookKey = "book_h5.17k.com/chapter/3448211/",
            sourceKey = "web_17k.com",
            bookTitle = "一介布衣",
            chapterCount = 2,
            updatedAtMs = 1_766_800_000_000L,
        )
        val event = BrowserSaveBridge.chapterCountUpdates.value
        assertTrue(event != null)
        assertEquals("一介布衣", event!!.bookTitle)
        assertEquals(2, event.chapterCount)
    }

    @Test
    fun parseUniversalObserverTickParsesUrlScrollAndMutationSources() {
        val urlTick = BrowserSaveBridge.parseUniversalObserverTick("3|url|https://ubook.reader.qq.com/read/1#第9章 楔子 北极之墟#极北寒风")
        assertTrue(urlTick != null)
        assertEquals(3L, urlTick!!.seq)
        assertEquals("url", urlTick.source)
        assertTrue(urlTick.signature.contains("第9章 楔子 北极之墟"))

        val scrollTick = BrowserSaveBridge.parseUniversalObserverTick("4|scroll|https://m.zongheng.com/chapter/1/2#第2章#正文")
        assertEquals("scroll", scrollTick!!.source)

        val mutTick = BrowserSaveBridge.parseUniversalObserverTick("5|mutation|https://m.qimao.com/shuku/1/#第4章#正文")
        assertEquals("mutation", mutTick!!.source)

        assertEquals(null, BrowserSaveBridge.parseUniversalObserverTick(""))
    }
}
