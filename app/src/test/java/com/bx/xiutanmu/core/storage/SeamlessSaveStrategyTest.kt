package com.bx.xiutanmu.core.storage

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class SeamlessSaveStrategyTest {

    @Test
    fun silentChapterAutoAppenderRespectsEnabledMinCharsFingerprintAndDebounces() = runBlocking {
        val seenFingerprints = mutableSetOf<String>()
        var appendedCount = 1
        val updates = mutableListOf<Int>()

        val appender = SilentChapterAutoAppender(
            scope = this,
            minBodyChars = 200,
            settleDelayMs = 40L,
            isAutoAppendEnabled = { it == "book_enabled" },
            hasBodyFingerprint = { _, fp -> fp in seenFingerprints },
            appendChapter = { snap ->
                seenFingerprints += snap.bodyFingerprint
                appendedCount += 1
                appendedCount
            },
            onSilentCountUpdated = { updates += it },
        )

        val longBody = "秦军先锋沿着官道疾行，马蹄声震得碎石轻颤。".repeat(15)
        val fp1 = MarkdownAutoFormatter.bodyFingerprint(longBody)

        // 1. 未开启不触发
        appender.onActiveContentChanged {
            ChapterSnapshot("https://m.qimao.com/shuku/1/", "book_disabled", "第2章", longBody, fp1)
        }
        delay(80L)
        assertTrue(updates.isEmpty())

        // 2. 不足 200 字不触发
        appender.onActiveContentChanged {
            ChapterSnapshot("https://m.qimao.com/shuku/1/", "book_enabled", "第2章", "短提示", "fp_short")
        }
        delay(80L)
        assertTrue(updates.isEmpty())

        // 3. 满足条件且指纹全新 -> 防抖后静默追加
        appender.onActiveContentChanged {
            ChapterSnapshot("https://m.qimao.com/shuku/1/", "book_enabled", "第2章", longBody, fp1)
        }
        delay(80L)
        assertEquals(listOf(2), updates)

        // 4. 相同指纹不重复追加
        appender.onActiveContentChanged(contentKey = "url_1") {
            ChapterSnapshot("https://m.qimao.com/shuku/1/", "book_enabled", "第2章", longBody, fp1)
        }
        delay(80L)
        assertEquals(listOf(2), updates)

        // 5. 多章独立 URL（如 17K 43892845.html -> 43892846.html -> 43892847.html）顺序触发不互相取消、不漏章
        val bodyCh3 = "第三章独立正文内容，春风十里扬州路，卷上珠帘总不如。".repeat(12)
        val bodyCh4 = "第四章独立正文内容，金戈铁马气吞万里如虎。".repeat(12)
        appender.onActiveContentChanged(contentKey = "https://h5.17k.com/chapter/1/43892846.html") {
            ChapterSnapshot("https://h5.17k.com/chapter/1/43892846.html", "book_enabled", "第3章", bodyCh3, MarkdownAutoFormatter.bodyFingerprint(bodyCh3))
        }
        appender.onActiveContentChanged(contentKey = "https://h5.17k.com/chapter/1/43892847.html") {
            ChapterSnapshot("https://h5.17k.com/chapter/1/43892847.html", "book_enabled", "第4章", bodyCh4, MarkdownAutoFormatter.bodyFingerprint(bodyCh4))
        }
        delay(120L)
        assertEquals(listOf(2, 3, 4), updates)
    }

    @Test
    fun oneTapBackgroundSaverEmitsQuietToastOnSuccessDuplicateAndFailure() = runBlocking {
        val toasts = mutableListOf<String>()

        OneTapBackgroundSaver(
            ioScope = this,
            extractFormatAndSave = { OneTapBackgroundSaver.SaveOutcome.Saved("测试文章.md") },
            onQuietToast = { toasts += it },
        ).saveAndKeepBrowsing()

        OneTapBackgroundSaver(
            ioScope = this,
            extractFormatAndSave = { OneTapBackgroundSaver.SaveOutcome.Duplicate("这页已经存过啦") },
            onQuietToast = { toasts += it },
        ).saveAndKeepBrowsing()

        OneTapBackgroundSaver(
            ioScope = this,
            extractFormatAndSave = { throw IllegalStateException("disk full") },
            onQuietToast = { toasts += it },
        ).saveAndKeepBrowsing()

        delay(50L)
        assertEquals(listOf("收好了", "这页已经存过啦", "这一页暂时没存下来，稍后再试试"), toasts)
    }

    @Test
    fun wifiTempMediaCacheEnforcesPolicyPrunesExpiredLruAndPromotes() = runBlocking {
        val tmpDir = Files.createTempDirectory("siftkeep_temp_cache_test").toFile()
        try {
            var onWifi = false
            val policy = TempCachePolicy(
                maxSingleBytes = 100L,
                maxTotalBytes = 150L,
                ttlDays = 7L,
                requireWifi = true,
            )
            val cache = WifiTempMediaCache(
                cacheRootProvider = { tmpDir },
                unmeteredWifiProvider = { onWifi },
                policy = policy,
            )

            // 非 Wi-Fi 或未收藏完播均拒绝
            assertFalse(cache.shouldSilentlyCache(userFavoritedOrCompleted = true, expectedSizeBytes = 50L))
            onWifi = true
            assertFalse(cache.shouldSilentlyCache(userFavoritedOrCompleted = false, expectedSizeBytes = 50L))
            // 超过单条上限 100B 拒绝
            assertFalse(cache.shouldSilentlyCache(userFavoritedOrCompleted = true, expectedSizeBytes = 101L))
            assertTrue(cache.shouldSilentlyCache(userFavoritedOrCompleted = true, expectedSizeBytes = 80L))

            // 过期清理 + 超总上限按最久未修改优先淘汰
            val now = 1_766_800_000_000L
            val expired = File(tmpDir, "expired.mp4").apply {
                writeBytes(ByteArray(60))
                setLastModified(now - TimeUnit.DAYS.toMillis(8))
            }
            val older = File(tmpDir, "older.mp4").apply {
                writeBytes(ByteArray(90))
                setLastModified(now - TimeUnit.DAYS.toMillis(2))
            }
            val newer = File(tmpDir, "newer.mp4").apply {
                writeBytes(ByteArray(90))
                setLastModified(now - TimeUnit.DAYS.toMillis(1))
            }
            cache.pruneExpiredAndOverQuota(now)
            assertFalse(expired.exists())
            assertFalse(older.exists())
            assertTrue(newer.exists())

            // promoteToLibrary 转正成功后自动删除临时副本
            var promotedBytes = 0L
            val ok = cache.promoteToLibrary(newer) { f ->
                promotedBytes = f.length()
                true
            }
            assertTrue(ok)
            assertEquals(90L, promotedBytes)
            assertFalse(newer.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun computeMaxTempCacheBytesClampsBetweenOneAndFiveGbAndHonorsOverride() {
        val gb = 1024L * 1024L * 1024L
        // 剩余 10 GB -> 5% = 0.5 GB -> 钳位下限 1 GB
        assertEquals(1L * gb, WifiTempMediaCache.computeMaxTempCacheBytes(availableBytes = 10L * gb))
        // 剩余 60 GB -> 5% = 3 GB
        assertEquals(3L * gb, WifiTempMediaCache.computeMaxTempCacheBytes(availableBytes = 60L * gb))
        // 剩余 200 GB -> 5% = 10 GB -> 钳位上限 5 GB
        assertEquals(5L * gb, WifiTempMediaCache.computeMaxTempCacheBytes(availableBytes = 200L * gb))
        // 用户手动覆盖优先
        assertEquals(2L * gb, WifiTempMediaCache.computeMaxTempCacheBytes(availableBytes = 200L * gb, userOverrideBytes = 2L * gb))
    }
}
