package com.bx.xiutanmu.core.echo

import com.bx.xiutanmu.core.database.DailyActivityEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class StoryDeckEngineTest {

    private fun baseStats(
        range: EchoRange = EchoRange.WEEK,
        totalDurationSeconds: Long = 1800L,
        totalEvents: Int = 5,
        videoCount: Int = 2,
        audioCount: Int = 1,
        documentCount: Int = 1,
        noteCount: Int = 1,
        videoDurationSeconds: Long = 900L,
        audioDurationSeconds: Long = 500L,
        docNoteDurationSeconds: Long = 400L,
        topReplayedTitle: String? = "建筑漫游.mp4",
        topReplayedCount: Int = 4,
        topReplayedItemType: String? = "video",
        latestActiveTime: String? = "20:30",
        latestNightTime: String? = null,
        latestNightTitle: String? = null,
    ) = EchoStats(
        range = range,
        startDate = "2026-12-23",
        endDate = "2026-12-29",
        totalDurationSeconds = totalDurationSeconds,
        totalEvents = totalEvents,
        videoCount = videoCount,
        audioCount = audioCount,
        documentCount = documentCount,
        noteCount = noteCount,
        aiActionCount = 0,
        mutedPopupsCount = 0,
        topReplayedTitle = topReplayedTitle,
        topReplayedCount = topReplayedCount,
        latestActiveTime = latestActiveTime,
        activeDaysCount = if (totalEvents > 0) 4 else 0,
        videoDurationSeconds = videoDurationSeconds,
        audioDurationSeconds = audioDurationSeconds,
        docNoteDurationSeconds = docNoteDurationSeconds,
        topReplayedItemId = 42L,
        topReplayedItemType = topReplayedItemType,
        latestNightTime = latestNightTime,
        latestNightTitle = latestNightTitle,
    )

    @Test
    fun emptyPeriodReturnsOnlyUnsealedSlideWithIntactChineseCopy() {
        val empty = baseStats(
            totalDurationSeconds = 0L,
            totalEvents = 0,
            videoCount = 0,
            audioCount = 0,
            documentCount = 0,
            noteCount = 0,
            topReplayedTitle = null,
            topReplayedCount = 0,
            latestActiveTime = null,
        )
        val deck = StoryDeckEngine.buildDeck(
            stats = empty,
            companionDays = 12L,
            today = LocalDate.of(2026, 12, 29),
        )
        assertEquals(1, deck.size)
        val unsealed = deck.first() as StorySlide.UnsealedEmpty
        // 禁止文案拆断「记下一笔」等关键词，且无禁用词
        assertTrue(unsealed.body.contains("记下一笔"))
        assertFalse(unsealed.body.contains("记下\n一笔"))
        assertFalse(unsealed.body.contains("0 次"))
    }

    @Test
    fun autoSkipsMissingTopNightAndQuoteSlides() {
        // 1. 有主角但无深夜、无高亮 -> 自动裁掉 P3 与 P4，仅剩 3 页
        val noNightNoQuote = StoryDeckEngine.buildDeck(
            stats = baseStats(latestNightTime = null),
            companionDays = 20L,
            quotes = emptyList(),
            today = LocalDate.of(2026, 12, 29),
        )
        assertEquals(listOf("cover", "top_companion", "personal_sign"), noNightNoQuote.map { it.pageKey })

        // 2. 无主角、无深夜、无高亮 -> 仅留 P1 封面与 P5 终页
        val minimal = StoryDeckEngine.buildDeck(
            stats = baseStats(topReplayedTitle = null, topReplayedCount = 0, latestNightTime = null),
            companionDays = 20L,
            quotes = emptyList(),
            today = LocalDate.of(2026, 12, 29),
        )
        assertEquals(listOf("cover", "personal_sign"), minimal.map { it.pageKey })

        // 3. 数据齐备（含 23:47 深夜记录 + 非保险箱高亮）-> 完整 5 页
        val full = StoryDeckEngine.buildDeck(
            stats = baseStats(latestNightTime = "23:47", latestNightTitle = "夜航船.md"),
            companionDays = 20L,
            quotes = listOf(
                StoryQuoteSource(
                    quote = "把复杂留给后台，把清净留给自己，才是软件该有的礼貌。",
                    sourceTitle = "设计随笔.md",
                    chapterTitle = "第一章",
                    note = "很打动我",
                    downloadId = 7L,
                ),
            ),
            today = LocalDate.of(2026, 12, 29),
        )
        assertEquals(
            listOf("cover", "top_companion", "late_night", "marked_light", "personal_sign"),
            full.map { it.pageKey },
        )
        val night = full[2] as StorySlide.LateNightSlice
        assertEquals("23:47", night.timeText)
        assertEquals("夜航船", night.companionTitle)
        val quoteSlide = full[3] as StorySlide.MarkedLight
        assertEquals("设计随笔", quoteSlide.sourceTitle)
    }

    @Test
    fun aggregateStatsDetectsLateNightOnlyWithinNightWindow() {
        val zone = ZoneId.of("Asia/Shanghai")
        val dayTs = ZonedDateTime.of(2026, 12, 28, 20, 47, 0, 0, zone).toInstant().toEpochMilli()
        val daytimeOnly = DailyEchoRepository.aggregateStats(
            range = EchoRange.WEEK,
            startDate = "2026-12-23",
            endDate = "2026-12-29",
            records = listOf(
                DailyActivityEntity(
                    date = "2026-12-28", itemId = 1L, itemType = "video", title = "午后短片.mp4",
                    action = "play", durationSeconds = 300, activeHour = 20, timestamp = dayTs,
                ),
            ),
            zoneId = zone,
        )
        assertNull(daytimeOnly.latestNightTime)

        val ts23 = ZonedDateTime.of(2026, 12, 28, 23, 40, 0, 0, zone).toInstant().toEpochMilli()
        val ts01 = ZonedDateTime.of(2026, 12, 29, 1, 15, 0, 0, zone).toInstant().toEpochMilli()
        val nightStats = DailyEchoRepository.aggregateStats(
            range = EchoRange.WEEK,
            startDate = "2026-12-23",
            endDate = "2026-12-29",
            records = listOf(
                DailyActivityEntity(
                    date = "2026-12-28", itemId = 2L, itemType = "audio", title = "睡前播客.m4a",
                    action = "play", durationSeconds = 600, activeHour = 23, timestamp = ts23,
                ),
                DailyActivityEntity(
                    date = "2026-12-29", itemId = 3L, itemType = "note", title = "深夜笔记.md",
                    action = "read", durationSeconds = 420, activeHour = 1, timestamp = ts01,
                ),
            ),
            zoneId = zone,
        )
        assertEquals("01:15", nightStats.latestNightTime)
        assertEquals("深夜笔记.md", nightStats.latestNightTitle)
        assertEquals(3L, nightStats.latestNightItemId)
    }

    @Test
    fun personaSignatureMapsRhythmAndDominantContentWithoutNumberRepetition() {
        val night = StoryDeckEngine.resolvePersonaSignature(
            baseStats(latestNightTime = "23:47", totalDurationSeconds = 1200L),
            isEn = false,
        )
        assertEquals("夜行思考者", night.keyword)
        assertFalse(night.subtitle.any { it.isDigit() })

        val reader = StoryDeckEngine.resolvePersonaSignature(
            baseStats(
                videoDurationSeconds = 100L,
                audioDurationSeconds = 100L,
                docNoteDurationSeconds = 1000L,
                latestActiveTime = "16:00",
            ),
            isEn = false,
        )
        assertEquals("深读漫游", reader.keyword)

        val audio = StoryDeckEngine.resolvePersonaSignature(
            baseStats(
                videoDurationSeconds = 100L,
                audioDurationSeconds = 1000L,
                docNoteDurationSeconds = 100L,
                latestActiveTime = "16:00",
            ),
            isEn = false,
        )
        assertEquals("声波收藏家", audio.keyword)

        val video = StoryDeckEngine.resolvePersonaSignature(
            baseStats(
                videoDurationSeconds = 1200L,
                audioDurationSeconds = 200L,
                docNoteDurationSeconds = 100L,
                latestActiveTime = "16:00",
            ),
            isEn = false,
        )
        assertEquals("光影拾光者", video.keyword)

        val balanced = StoryDeckEngine.resolvePersonaSignature(
            baseStats(
                videoDurationSeconds = 400L,
                audioDurationSeconds = 400L,
                docNoteDurationSeconds = 400L,
                latestActiveTime = "16:00",
            ),
            isEn = false,
        )
        assertEquals("静水深流", balanced.keyword)
    }

    @Test
    fun allPresetsAndDynamicPalettesSatisfyWcagContrastAndSafeFallback() {
        // 1. 全部 5 套预设杂志色盘必须满足高对比度（主文本 >= 7.0, 次文本 >= 4.5）
        for (preset in StoryAtmospherePreset.entries) {
            val p = StoryDeckEngine.paletteOf(preset)
            val cPrimaryTop = StoryDeckEngine.contrastRatio(p.textPrimary, p.bgTop)
            val cPrimaryBot = StoryDeckEngine.contrastRatio(p.textPrimary, p.bgBottom)
            val cSecTop = StoryDeckEngine.contrastRatio(p.textSecondary, p.bgTop)
            val cSecBot = StoryDeckEngine.contrastRatio(p.textSecondary, p.bgBottom)
            assertTrue("${preset.id} primary contrast top=$cPrimaryTop", cPrimaryTop >= 7.0)
            assertTrue("${preset.id} primary contrast bot=$cPrimaryBot", cPrimaryBot >= 7.0)
            assertTrue("${preset.id} secondary contrast top=$cSecTop", cSecTop >= 4.5)
            assertTrue("${preset.id} secondary contrast bot=$cSecBot", cSecBot >= 4.5)
        }

        // 2. 封面动态取色：有代表色时输出动态色盘且通过对比度；纯灰/空像素安全回退
        val fallback = StoryDeckEngine.paletteOf(StoryAtmospherePreset.DEEP_SEA)
        val warmOrangePixels = IntArray(64) { 0xFFD96B38.toInt() }
        val dynamic = StoryDeckEngine.extractDynamicAtmosphere(warmOrangePixels, fallback)
        assertTrue(dynamic.id.startsWith("dynamic_"))
        assertTrue(StoryDeckEngine.contrastRatio(dynamic.textPrimary, dynamic.bgTop) >= 7.0)
        assertTrue(StoryDeckEngine.contrastRatio(dynamic.textPrimary, dynamic.bgBottom) >= 7.0)
        assertTrue(StoryDeckEngine.contrastRatio(dynamic.textSecondary, dynamic.bgBottom) >= 4.5)

        val pureGrayPixels = IntArray(64) { 0xFF888888.toInt() }
        assertEquals(fallback, StoryDeckEngine.extractDynamicAtmosphere(pureGrayPixels, fallback))
        assertEquals(fallback, StoryDeckEngine.extractDynamicAtmosphere(IntArray(0), fallback))
    }
}
