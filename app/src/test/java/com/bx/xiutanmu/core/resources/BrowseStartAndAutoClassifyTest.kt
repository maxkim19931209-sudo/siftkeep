package com.bx.xiutanmu.core.resources

import com.bx.xiutanmu.core.download.DownloadAutoClassifier
import com.bx.xiutanmu.core.download.DownloadCategory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BrowseStartAndAutoClassifyTest {

    @Test
    fun defaultPresetsContainElevenLegalOpenSourcesAcrossFiveCategories() {
        val state = ResourceNavState.defaults()
        assertEquals(11, state.sites.size)
        val groups = state.groups()
        assertEquals(5, groups.size)
        assertEquals(3, groups.first { it.id == ResourceCategories.VIDEO }.sites.size)
        assertEquals(2, groups.first { it.id == ResourceCategories.EBOOK }.sites.size)
        assertEquals(2, groups.first { it.id == ResourceCategories.IMAGE }.sites.size)
        assertEquals(2, groups.first { it.id == ResourceCategories.AUDIO }.sites.size)
        assertEquals(2, groups.first { it.id == ResourceCategories.SOFTWARE }.sites.size)
        assertTrue(state.sites.all { SiteUrlPolicy.normalize(it.url) != null })
    }

    @Test
    fun customSiteCrudCustomCategoryPinMoveAndPrivateHostBlockWork() {
        var state = ResourceNavState.defaults()

        // 1. 无限自定义添加 + 自建分类
        val add1 = state.addSite("My Blog", "https://blog.example.org/posts", ResourceCategories.CUSTOM_PREFIX, "学习资料")
        assertTrue(add1.ok)
        state = add1.state
        assertEquals(12, state.sites.size)
        val customSite = state.sites.last()
        assertEquals("学习资料", customSite.categoryLabel)

        // 2. 再添同自建分类站点、置顶与排序
        val add2 = state.addSite("Docs Hub", "https://docs.example.org/", ResourceCategories.CUSTOM_PREFIX, "学习资料")
        assertTrue(add2.ok)
        state = add2.state
        val second = state.sites.last()
        state = state.move(second.id, -1).state
        val groupAfterMove = state.groups().first { it.label == "学习资料" }.sites
        assertEquals(second.id, groupAfterMove.first().id)

        state = state.togglePin(customSite.id).state
        val groupAfterPin = state.groups().first { it.label == "学习资料" }.sites
        assertEquals(customSite.id, groupAfterPin.first().id)

        // 3. 预设与自建平权：可编辑/删除预设、清空预设保留自定义、恢复默认
        val presetId = state.sites.first { it.isPreset }.id
        val edited = state.editSite(presetId, "My Archive", "https://archive.org/details/movies", ResourceCategories.VIDEO)
        assertTrue(edited.ok)
        state = edited.state
        assertFalse(state.findSite(presetId)!!.isPreset)

        state = state.clearPresets().state
        assertTrue(state.sites.none { it.isPreset })
        assertTrue(state.sites.any { it.id == customSite.id })

        state = state.restoreDefaults().state
        assertTrue(state.sites.size >= 11)

        // 4. SSRF / 私网地址校验拦截
        assertNull(SiteUrlPolicy.normalize("http://127.0.0.1:8080/admin"))
        assertNull(SiteUrlPolicy.normalize("http://192.168.1.1/"))
        assertNull(SiteUrlPolicy.normalize("http://10.0.0.1/secret"))
        assertNull(SiteUrlPolicy.normalize("http://localhost/test"))
        assertNull(SiteUrlPolicy.normalize("javascript:alert(1)"))
    }

    @Test
    fun jsonExportAndImportRoundTripPreservesSitesAndSkipsInvalid() {
        var state = ResourceNavState.defaults()
        state = state.addSite("Open Library", "https://openlibrary.org/", ResourceCategories.EBOOK).state
        state = state.addSite("Indie Radio", "https://radio.example.net/", ResourceCategories.CUSTOM_PREFIX, "电台").state
        val exported = ResourceNavJson.exportSites(state)

        // 替换模式导入往返
        val fresh = ResourceNavState()
        val replaced = ResourceNavJson.importSites(fresh, exported, replace = true)
        assertTrue(replaced.ok)
        assertEquals(state.sites.size, replaced.state.sites.size)
        assertTrue(replaced.state.sites.any { it.url == "https://openlibrary.org/" })
        assertTrue(replaced.state.sites.any { it.categoryLabel == "电台" })

        // 合并模式不产生重复
        val mergedAgain = ResourceNavJson.importSites(replaced.state, exported, replace = false)
        assertTrue(mergedAgain.ok)
        assertEquals(0, mergedAgain.added)
        assertEquals(state.sites.size, mergedAgain.state.sites.size)
    }

    @Test
    fun autoClassifierMapsExtensionsMimesAndArchiveFoldersAccurately() {
        assertEquals(DownloadCategory.VIDEO, DownloadAutoClassifier.classify("movie.mp4", "application/octet-stream"))
        assertEquals(DownloadCategory.VIDEO, DownloadAutoClassifier.classify("clip.mkv", null))
        assertEquals(DownloadCategory.AUDIO, DownloadAutoClassifier.classify("track.flac", null))
        assertEquals(DownloadCategory.AUDIO, DownloadAutoClassifier.classify("voice.opus", "application/octet-stream"))
        assertEquals(DownloadCategory.BOOK, DownloadAutoClassifier.classify("novel.epub", "application/octet-stream"))
        assertEquals(DownloadCategory.BOOK, DownloadAutoClassifier.classify("manual.pdf", null))
        assertEquals(DownloadCategory.BOOK, DownloadAutoClassifier.classify("book.azw3", null))
        assertEquals(DownloadCategory.IMAGE, DownloadAutoClassifier.classify("photo.webp", null))
        assertEquals(DownloadCategory.IMAGE, DownloadAutoClassifier.classify("vector.svg", null))
        assertEquals(DownloadCategory.INSTALLER, DownloadAutoClassifier.classify("app.apk", "application/octet-stream"))
        assertTrue(DownloadAutoClassifier.isInstaller("fdroid.apk", null))
        assertEquals(DownloadAutoClassifier.APK_MIME, DownloadAutoClassifier.canonicalMime("fdroid.apk", "application/octet-stream"))

        // 预设站点归档子目录提示
        val defaults = ResourceNavState.defaults()
        assertEquals(
            "视频/电影",
            DownloadAutoClassifier.subfolderFor(DownloadCategory.VIDEO, "https://archive.org/details/movies", isEnglish = false, hints = defaults::archiveFolderFor),
        )
        assertEquals(
            "书籍/电子书",
            DownloadAutoClassifier.subfolderFor(DownloadCategory.BOOK, "https://standardebooks.org/ebooks/demo", isEnglish = false, hints = defaults::archiveFolderFor),
        )
        assertEquals(
            "软件/安装包",
            DownloadAutoClassifier.subfolderFor(DownloadCategory.INSTALLER, "https://f-droid.org/repo/app.apk", isEnglish = false, hints = defaults::archiveFolderFor),
        )
    }

    @Test
    fun incognitoModeStrictlyIsolatesRecentsAndDiskPersistence() = runBlocking {
        val dir = Files.createTempDirectory("siftkeep_nav_test").toFile()
        try {
            val file = File(dir, "resource_nav.json")
            val repo = ResourceNavRepository(file, nowProvider = { 1_700_000_000_000L })

            // 无痕会话下不记录、不写盘
            repo.recordVisit("https://pexels.com/photo/1", "Pexels Photo", incognito = true)
            assertTrue(repo.state.value.recents.isEmpty())
            assertFalse(file.exists())

            // 常规会话下记录且最多 6 条
            for (i in 1..8) {
                repo.recordVisit("https://example.org/p$i", "Page $i", incognito = false)
            }
            assertEquals(ResourceNavState.MAX_RECENTS, repo.state.value.recents.size)
            assertEquals("Page 8", repo.state.value.recents.first().title)
            assertTrue(file.exists())

            // 关闭最近访问开关后立即清空
            repo.setShowRecents(false)
            assertTrue(repo.state.value.recents.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun incognitoAdBlockStaysEnabledHitsRulesAndNeverPersistsToDisk() {
        val matcher = com.bx.xiutanmu.core.adblock.DomainSuffixMatcher.fromLines(
            sequenceOf("doubleclick.net", "googlesyndication.com", "adservice.example.com"),
        )
        // 即使普通模式曾关闭盾牌或放行过某站，无痕模式下仍默认强制启用拦截
        val session = com.bx.xiutanmu.core.adblock.IncognitoAdBlockSession(
            matcher = matcher,
            normalEnabled = false,
            normalAllowedHosts = mutableSetOf("news.example.org"),
        )
        assertFalse(session.shouldBlock("ads.doubleclick.net", "news.example.org"))

        // 切入无痕模式：盾牌启用且广告域名正常命中拦截
        session.setIncognito(true)
        assertTrue(session.isShieldEnabled())
        assertTrue(session.shouldBlock("ads.doubleclick.net", "news.example.org"))
        assertTrue(session.shouldBlock("pagead2.googlesyndication.com", "news.example.org"))
        assertEquals(2, session.blockedCount)

        // 无痕内按单站放行：仅内存生效，零落盘，不污染普通模式白名单
        assertTrue(session.toggleHostAllowed("video.example.org"))
        assertFalse(session.shouldBlock("ads.doubleclick.net", "video.example.org"))
        assertEquals(0, session.diskWrites)
        assertFalse("video.example.org" in session.currentNormalAllowedHosts())

        // 退出无痕再重进：内存单站放行已清空，重新恢复拦截
        session.setIncognito(false)
        assertEquals(0, session.blockedCount)
        session.setIncognito(true)
        assertTrue(session.shouldBlock("ads.doubleclick.net", "video.example.org"))
    }
}
